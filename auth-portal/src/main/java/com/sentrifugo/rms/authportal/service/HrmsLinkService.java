package com.sentrifugo.rms.authportal.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sentrifugo.rms.authportal.dto.HrmsAccessResponse;
import com.sentrifugo.rms.authportal.dto.LoginResponse;
import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.common.service.JwtTokenService;
import com.sentrifugo.rms.common.service.PrivilegeLabels;
import com.sentrifugo.rms.common.service.UserLocationService;
import com.sentrifugo.rms.common.util.LocationScope;
import com.sentrifugo.rms.common.util.SecurityUtils;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * The HRMS access token is checked with IAM the same way the HRMS app checks it.
 * IAM accepts a valid token even when Valkey has no session row, so this link does not
 * read Valkey.
 *
 * Email comes from IAM {@code /auth/me}. Employee code comes from IAM {@code /employees/},
 * because the office {@code /directory} search returns nobody. Both values must match one RMS user.
 * The employee list payload includes private HR fields, so search results passed to RMS
 * keep only name, work email, employee code, and designation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HrmsLinkService {

    private final UserRepository userRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final JwtTokenService jwtTokenService;
    private final SecurityUtils securityUtils;
    private final UserLocationService userLocationService;
    private final ObjectMapper objectMapper;

    @Value("${hrms.iam.base-url}")
    private String iamBaseUrl;

    private final RestClient restClient = RestClient.builder()
            .requestFactory(directoryRequestFactory())
            .build();

    private static JdkClientHttpRequestFactory directoryRequestFactory() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return factory;
    }

    public HrmsAccessResponse access(String authorization) {
        String token = bearer(authorization);
        Optional<UserEntity> user = matchRmsUser(identity(token));
        if (user.isEmpty() || !hasRmsAccess(user.get())) {
            return notListed();
        }
        UserEntity found = user.get();
        return HrmsAccessResponse.builder()
                .listed(true)
                .role(found.getRole())
                .privileges(approverPrivilege(found))
                .hasUpcomingInterviews(false)
                .build();
    }

    public LoginResponse enter(String authorization) {
        String token = bearer(authorization);
        SessionIdentity identity = identity(token);
        UserEntity user = matchRmsUser(identity)
                .filter(this::hasRmsAccess)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Not authorized for Recruitment."));
        user = syncLocationFromIam(user, token, identity);
        String rmsToken = jwtTokenService.issueAccessToken(user);
        return LoginResponse.builder()
                .accessToken(rmsToken)
                .tokenType("Bearer")
                .expiresInHours(jwtTokenService.getExpiryHours())
                .user(toUserInfo(user))
                .build();
    }

    private UserEntity syncLocationFromIam(UserEntity user, String accessToken, SessionIdentity identity) {
        JsonNode row = findEmployeeRow(accessToken, identity.email(), identity.empCode());
        if (row == null) {
            return user;
        }
        String buId = firstText(row, "businessUnitId", "business_unit_id");
        String buName = firstText(row, "businessUnitName", "business_unit_name");
        return userLocationService.applyHrmsBusinessUnit(user, buId, buName);
    }

    private LoginResponse.UserInfo toUserInfo(UserEntity user) {
        LocationScope scope = LocationScope.of(user);
        return LoginResponse.UserInfo.builder()
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .role(user.getRole())
                .employeeId(user.getEmployeeId())
                .locationId(user.getLocationId())
                .locationHrmsId(user.getLocationHrmsId())
                .locationName(user.getLocationName())
                .corporateAccess(scope.corporate())
                .privileges(securityUtils.getPrivileges(user.getId()))
                .accessDetails(PrivilegeLabels.accessDetails(
                        user, requisitionApproverRepository.findByApproverId(user.getId()).orElse(null)))
                .build();
    }

    private JsonNode findEmployeeRow(String accessToken, String email, String empCode) {
        for (JsonNode item : employeeRows(employees(accessToken, email))) {
            String itemEmail = firstText(item, "workEmail", "work_email", "email");
            String code = firstText(item, "empCode", "emp_code");
            boolean emailOk = itemEmail != null && itemEmail.equalsIgnoreCase(email);
            boolean codeOk = empCode != null && code != null && empCode.equalsIgnoreCase(code);
            if (emailOk || codeOk) {
                return item;
            }
        }
        return null;
    }

    /** Validates the HRMS Bearer token with IAM (no RMS user match required). */
    public void requireValidSession(String authorization) {
        authMe(bearer(authorization));
    }

    /** One employee-list search. Caller must already be an RMS admin (enforced on the controller). */
    public JsonNode searchEmployees(String hrmsToken, String search) {
        String query = search == null ? "" : search.trim();
        if (query.length() < 3) {
            throw new CommonException("Enter at least 3 characters.");
        }
        if (hrmsToken == null || hrmsToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS session is missing.");
        }
        return employeeCards(employees(hrmsToken.trim(), query));
    }

    private SessionIdentity identity(String accessToken) {
        JsonNode me = authMe(accessToken);
        String email = firstText(me, "email");
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS login has no email.");
        }
        String empCode = employeeCode(accessToken, email.trim());
        return new SessionIdentity(email.trim(), empCode);
    }

    private JsonNode authMe(String accessToken) {
        String base = iamBase();
        log.debug("IAM /auth/me → calling {}/auth/me", base);
        try {
            String body = restClient.get()
                    .uri(base + "/auth/me")
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(body == null ? "{}" : body);
            JsonNode data = root.get("data");
            if ((text(root, "email") == null) && data != null && data.isObject()) {
                return data;
            }
            return root;
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().is4xxClientError()) {
                log.warn("IAM /auth/me → {} {}: {}", base, ex.getStatusCode().value(),
                        ex.getResponseBodyAsString());
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS login is not valid.");
            }
            log.warn("IAM /auth/me failed: {}", ex.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "HRMS identity service is unavailable.");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("IAM /auth/me failed: {}", ex.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "HRMS identity service is unavailable.");
        }
    }

    /** Null when this login has no employee row. An employee-list outage still fails the call. */
    private String employeeCode(String accessToken, String email) {
        for (JsonNode item : employeeRows(employees(accessToken, email))) {
            String itemEmail = firstText(item, "workEmail", "work_email", "email");
            if (itemEmail == null || !itemEmail.equalsIgnoreCase(email)) {
                continue;
            }
            String code = firstText(item, "empCode", "emp_code");
            if (code != null && !code.isBlank()) {
                return code.trim();
            }
        }
        return null;
    }

    private JsonNode employees(String accessToken, String search) {
        String base = iamBase();
        try {
            String body = restClient.get()
                    .uri(base + "/employees/?search={search}&skip=0&limit=20", search)
                    .header("Authorization", "Bearer " + accessToken)
                    .retrieve()
                    .body(String.class);
            return objectMapper.readTree(body == null ? "[]" : body);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode().value() == 401) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS login is not valid.");
            }
            if (ex.getStatusCode().value() == 403) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This HRMS login cannot read the employee list.");
            }
            log.warn("IAM employee list failed: {}", ex.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "HRMS employee list is unavailable.");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("IAM employee list failed: {}", ex.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "HRMS employee list is unavailable.");
        }
    }

    private JsonNode employeeCards(JsonNode body) {
        ArrayNode items = objectMapper.createArrayNode();
        for (JsonNode row : employeeRows(body)) {
            String email = firstText(row, "workEmail", "work_email", "email");
            String code = firstText(row, "empCode", "emp_code");
            String name = displayName(row);
            if ((email == null || email.isBlank()) && (code == null || code.isBlank()) && (name == null || name.isBlank())) {
                continue;
            }
            ObjectNode card = objectMapper.createObjectNode();
            card.put("fullName", name == null ? "" : name);
            card.put("empCode", code == null ? "" : code);
            card.put("email", email == null ? "" : email);
            String designation = firstText(row, "designationName", "designation_name", "designation");
            card.put("designation", designation == null ? "" : designation);
            String buId = firstText(row, "businessUnitId", "business_unit_id");
            String buName = firstText(row, "businessUnitName", "business_unit_name");
            card.put("businessUnitId", buId == null ? "" : buId);
            card.put("businessUnitName", buName == null ? "" : buName);
            items.add(card);
        }
        ObjectNode result = objectMapper.createObjectNode();
        result.set("items", items);
        result.put("total", items.size());
        return result;
    }

    private static Iterable<JsonNode> employeeRows(JsonNode body) {
        if (body == null || body.isNull()) {
            return java.util.List.of();
        }
        if (body.isArray()) {
            return body;
        }
        JsonNode items = body.path("items");
        if (!items.isArray()) {
            items = body.path("results");
        }
        if (!items.isArray() && body.path("data").isArray()) {
            items = body.path("data");
        }
        return items.isArray() ? items : java.util.List.of();
    }

    private static String displayName(JsonNode row) {
        String name = firstText(row, "fullName", "full_name");
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        String first = firstText(row, "firstName", "first_name");
        String middle = firstText(row, "middleName", "middle_name");
        String last = firstText(row, "lastName", "last_name");
        StringBuilder joined = new StringBuilder();
        for (String part : new String[] {first, middle, last}) {
            if (part == null || part.isBlank()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append(' ');
            }
            joined.append(part.trim());
        }
        return joined.length() == 0 ? null : joined.toString();
    }

    private String iamBase() {
        return iamBaseUrl.endsWith("/") ? iamBaseUrl.substring(0, iamBaseUrl.length() - 1) : iamBaseUrl;
    }

    /**
     * Prefer email + employee-code match. Fall back to either alone so IAM directory
     * gaps (missing emp code on /auth/me path) do not falsely deny listed RMS users.
     */
    private Optional<UserEntity> matchRmsUser(SessionIdentity identity) {
        String email = identity.email();
        String empCode = identity.empCode() == null ? null : identity.empCode().trim();
        if ((email == null || email.isBlank()) && (empCode == null || empCode.isBlank())) {
            return Optional.empty();
        }
        if (email != null && !email.isBlank() && empCode != null && !empCode.isBlank()) {
            Optional<UserEntity> both = userRepository.findByEmailIgnoreCase(email.trim())
                    .filter(user -> employeeIdsMatch(user.getEmployeeId(), empCode));
            if (both.isPresent()) {
                return both;
            }
        }
        if (empCode != null && !empCode.isBlank()) {
            Optional<UserEntity> byEmp = userRepository.findByEmployeeIdIgnoreCase(empCode);
            if (byEmp.isPresent()) {
                return byEmp;
            }
            // IAM sometimes zero-pads codes (01737 vs 1737).
            String stripped = empCode.replaceFirst("^0+(?!$)", "");
            if (!stripped.equals(empCode)) {
                Optional<UserEntity> byStripped = userRepository.findByEmployeeIdIgnoreCase(stripped);
                if (byStripped.isPresent()) {
                    return byStripped;
                }
            }
        }
        if (email != null && !email.isBlank()) {
            return userRepository.findByEmailIgnoreCase(email.trim());
        }
        return Optional.empty();
    }

    private static boolean employeeIdsMatch(String stored, String fromIam) {
        if (stored == null || fromIam == null) {
            return false;
        }
        if (stored.equalsIgnoreCase(fromIam)) {
            return true;
        }
        String a = stored.replaceFirst("^0+(?!$)", "");
        String b = fromIam.replaceFirst("^0+(?!$)", "");
        return a.equalsIgnoreCase(b);
    }

    private static HrmsAccessResponse notListed() {
        return HrmsAccessResponse.builder()
                .listed(false)
                .hasUpcomingInterviews(false)
                .build();
    }

    private String approverPrivilege(UserEntity user) {
        var privileges = securityUtils.getPrivileges(user.getId());
        boolean l1 = Boolean.TRUE.equals(privileges.get("L1Approval"));
        boolean l2 = Boolean.TRUE.equals(privileges.get("L2Approval"));
        boolean l3 = Boolean.TRUE.equals(privileges.get("L3Approval"));
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (l1) {
            parts.add("l1_approver");
        }
        if (l2) {
            parts.add("l2_approver");
        }
        if (l3) {
            parts.add("l3_approver");
        }
        return parts.isEmpty() ? null : String.join(",", parts);
    }

    /** Any privilege flag or approver slot grants RMS entry (privilege remake). */
    private boolean hasRmsAccess(UserEntity user) {
        if (user == null) {
            return false;
        }
        if (Boolean.TRUE.equals(user.getPrivManageUsers())
                || Boolean.TRUE.equals(user.getPrivManageMasters())
                || Boolean.TRUE.equals(user.getPrivManageRequisitions())
                || Boolean.TRUE.equals(user.getPrivManageCandidates())
                || Boolean.TRUE.equals(user.getPrivManagePanels())
                || Boolean.TRUE.equals(user.getPrivInterviewer())) {
            return true;
        }
        if (userRepository.findById(user.getId()).isPresent()
                && securityUtils.getPrivileges(user.getId()).values().stream().anyMatch(Boolean.TRUE::equals)) {
            return true;
        }
        // Legacy role fallback while older rows still rely on role only
        String role = user.getRole();
        if (role == null) {
            return false;
        }
        String normalized = role.trim().toLowerCase(Locale.ROOT);
        return normalized.equals("admin")
                || normalized.equals("recruiter")
                || normalized.equals("committee_member")
                || normalized.contains("admin")
                || normalized.contains("recruiter")
                || normalized.contains("interviewer")
                || normalized.contains("approver");
    }

    private static String bearer(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS access token is required.");
        }
        String token = authorization.substring(7).trim();
        if (token.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "HRMS access token is required.");
        }
        return token;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String firstText(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = text(node, field);
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private record SessionIdentity(String email, String empCode) {
    }
}
