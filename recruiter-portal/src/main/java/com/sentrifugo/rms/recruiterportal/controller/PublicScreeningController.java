package com.sentrifugo.rms.recruiterportal.controller;

import com.sentrifugo.rms.common.dto.ApiResponse;
import com.sentrifugo.rms.recruiterportal.service.ScreeningPoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.multipart.MultipartHttpServletRequest;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Tag(name = "Public - Screening Documents")
@RestController
@RequestMapping("/api/v1/public/screening")
@RequiredArgsConstructor
public class PublicScreeningController {

    private final ScreeningPoolService screeningPoolService;

    @Operation(summary = "Static Sagar Cements logo for the screening portal header")
    @GetMapping(value = "/assets/sagar-cements-logo.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<Resource> logo() {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(1)).cachePublic())
                .body(new ClassPathResource("public/screening-portal/sagar-cements-logo.png"));
    }

    @Operation(summary = "Candidate profile photo (session via header or ?session=)")
    @GetMapping("/{token}/photo")
    public ResponseEntity<Resource> photo(
            @PathVariable UUID token,
            @RequestHeader(value = "X-Screening-Session", required = false) UUID sessionHeader,
            @RequestParam(value = "session", required = false) UUID sessionQuery) {
        UUID sessionToken = sessionHeader != null ? sessionHeader : sessionQuery;
        Resource resource = screeningPoolService.loadPublicPhoto(token, sessionToken);
        String filename = resource.getFilename() != null ? resource.getFilename() : "photo.jpg";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType(filename)))
                .cacheControl(CacheControl.noStore())
                .body(resource);
    }

    @Operation(summary = "Candidate document portal HTML page")
    @GetMapping(value = "/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> portal(@PathVariable UUID token) {
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_HTML)
                .cacheControl(CacheControl.noStore())
                .body(screeningPoolService.portalHtml(token));
    }

    @Operation(summary = "Gate meta — masked identity only until Access Code unlock; reports expired links")
    @GetMapping("/{token}/meta")
    public ResponseEntity<ApiResponse<Map<String, Object>>> meta(@PathVariable UUID token) {
        return ResponseEntity.ok(ApiResponse.ok(screeningPoolService.publicMeta(token), "OK"));
    }

    @Operation(summary = "Unlock with Access Code from email")
    @PostMapping("/{token}/unlock")
    public ResponseEntity<ApiResponse<Map<String, Object>>> unlock(
            @PathVariable UUID token,
            @RequestBody UnlockRequest body) {
        return ResponseEntity.ok(ApiResponse.ok(
                screeningPoolService.unlock(token, body != null ? body.getAccessCode() : null),
                "Unlocked"));
    }

    @Operation(summary = "Requirements and submitted docs (requires session)")
    @GetMapping("/{token}/requirements-and-docs")
    public ResponseEntity<ApiResponse<Map<String, Object>>> requirementsAndDocs(
            @PathVariable UUID token,
            @RequestHeader("X-Screening-Session") UUID sessionToken) {
        return ResponseEntity.ok(ApiResponse.ok(
                screeningPoolService.publicRequirementsAndDocs(token, sessionToken),
                "OK"));
    }

    @Operation(summary = "Submit every document in one request (manifest JSON + file parts)")
    @PostMapping(value = "/{token}/submit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<Void>> submit(
            @PathVariable UUID token,
            @RequestHeader("X-Screening-Session") UUID sessionToken,
            @RequestParam("manifest") String manifest,
            MultipartHttpServletRequest request) {
        Map<String, MultipartFile> files = request.getFileMap();
        screeningPoolService.submit(token, sessionToken, manifest, files);
        return ResponseEntity.ok(ApiResponse.ok("Submitted"));
    }

    @Operation(summary = "View or download a submitted file (session via header or ?session=)")
    @GetMapping("/{token}/files/{documentId}")
    public ResponseEntity<Resource> file(
            @PathVariable UUID token,
            @PathVariable UUID documentId,
            @RequestHeader(value = "X-Screening-Session", required = false) UUID sessionHeader,
            @RequestParam(value = "session", required = false) UUID sessionQuery,
            @RequestParam(value = "download", required = false, defaultValue = "false") boolean download) {
        UUID sessionToken = sessionHeader != null ? sessionHeader : sessionQuery;
        Resource resource = screeningPoolService.loadPublicFile(token, sessionToken, documentId);
        String filename = screeningPoolService.publicFileName(documentId);
        if (filename == null || filename.isBlank()) {
            filename = resource.getFilename() != null ? resource.getFilename() : "document";
        }
        ContentDisposition disposition = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(filename, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType(filename)))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(resource);
    }

    private static String contentType(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".pdf")) {
            return MediaType.APPLICATION_PDF_VALUE;
        }
        if (lower.endsWith(".png")) {
            return MediaType.IMAGE_PNG_VALUE;
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return MediaType.IMAGE_JPEG_VALUE;
        }
        if (lower.endsWith(".docx")) {
            return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        }
        if (lower.endsWith(".doc")) {
            return "application/msword";
        }
        return MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    @Data
    public static class UnlockRequest {
        private String accessCode;
    }
}
