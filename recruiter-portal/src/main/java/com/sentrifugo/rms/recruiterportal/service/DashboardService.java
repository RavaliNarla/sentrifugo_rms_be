package com.sentrifugo.rms.recruiterportal.service;

import com.sentrifugo.rms.common.exception.CommonException;
import com.sentrifugo.rms.db.entity.*;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.enums.OfferStatus;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import com.sentrifugo.rms.db.repository.*;
import com.sentrifugo.rms.recruiterportal.dto.DashboardDetailDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Detail rows for dashboard metric tiles — filters match DashboardController summary counts.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private final JobRequisitionRepository jobRequisitionRepository;
    private final CandidateRepository candidateRepository;
    private final CandidateOfferRepository candidateOfferRepository;
    private final JobPositionRepository jobPositionRepository;
    private final PositionTitleRepository positionTitleRepository;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final PlantDataAccess plantDataAccess;

    public DashboardDetailDTO details(String metricKey) {
        if (metricKey == null || metricKey.isBlank()) {
            throw new CommonException("Metric is required.");
        }
        String key = metricKey.trim().toUpperCase(Locale.ROOT);
        Set<UUID> visiblePositions = plantDataAccess.visiblePositionIdsOrNull();
        return switch (key) {
            case "TOTAL_REQUISITIONS" -> requisitionDetails(
                    "TOTAL_REQUISITIONS", "Total Requisitions",
                    plantDataAccess.filterRequisitions(jobRequisitionRepository.findAll()));
            case "PENDING_APPROVAL", "REQUISITIONS_PENDING_APPROVAL" -> requisitionDetails(
                    "REQUISITIONS_PENDING_APPROVAL", "Requisitions Pending Approval",
                    plantDataAccess.filterRequisitions(jobRequisitionRepository.findByStatusIn(
                            List.of(RequisitionStatus.L1_PENDING, RequisitionStatus.L2_PENDING))));
            case "APPROVED" -> requisitionDetails(
                    "APPROVED", "Approved Requisitions",
                    plantDataAccess.filterRequisitions(jobRequisitionRepository.findByStatus(RequisitionStatus.APPROVED)));
            case "FULFILLED" -> requisitionDetails(
                    "FULFILLED", "Fulfilled Requisitions",
                    plantDataAccess.filterRequisitions(jobRequisitionRepository.findByStatus(RequisitionStatus.FULFILLED)));
            case "TOTAL_CANDIDATES" -> candidateDetails(
                    "TOTAL_CANDIDATES", "Total Candidates", scopedCandidates(visiblePositions, null));
            case "SHORTLISTED" -> candidateDetails(
                    "SHORTLISTED", "Shortlisted",
                    scopedCandidates(visiblePositions, CandidateStatus.SHORTLISTED));
            case "SCHEDULED" -> candidateDetails(
                    "SCHEDULED", "Scheduled for Interview",
                    scopedCandidates(visiblePositions, CandidateStatus.SCHEDULED));
            case "QUALIFIED" -> candidateDetails(
                    "QUALIFIED", "Qualified",
                    scopedCandidates(visiblePositions, CandidateStatus.QUALIFIED));
            case "OFFERS_PENDING_APPROVAL" -> offerDetails(
                    "OFFERS_PENDING_APPROVAL", "Offers Pending Approval",
                    scopedOffers(visiblePositions, List.of(OfferStatus.L1_PENDING, OfferStatus.L2_PENDING)));
            case "OFFERS_SENT" -> offerDetails(
                    "OFFERS_SENT", "Offers Sent",
                    scopedOffers(visiblePositions, List.of(
                            OfferStatus.SENT, OfferStatus.ACCEPTED, OfferStatus.SENT_TO_ONBOARDING)));
            default -> throw new CommonException("Unknown dashboard metric: " + metricKey);
        };
    }

    private List<CandidateEntity> scopedCandidates(Set<UUID> visiblePositions, CandidateStatus status) {
        return candidateRepository.findAll().stream()
                .filter(c -> visiblePositions == null || visiblePositions.contains(c.getPositionId()))
                .filter(c -> status == null || c.getStatus() == status)
                .toList();
    }

    private List<CandidateOfferEntity> scopedOffers(Set<UUID> visiblePositions, List<OfferStatus> statuses) {
        Set<OfferStatus> wanted = new HashSet<>(statuses);
        return candidateOfferRepository.findAll().stream()
                .filter(o -> wanted.contains(o.getStatus()))
                .filter(o -> {
                    if (visiblePositions == null) return true;
                    return candidateRepository.findById(o.getCandidateId())
                            .map(c -> visiblePositions.contains(c.getPositionId()))
                            .orElse(false);
                })
                .toList();
    }

    private DashboardDetailDTO requisitionDetails(String metric, String title, List<JobRequisitionEntity> list) {
        List<String> columns = List.of("Code", "Title", "Status", "Start date", "Expected fulfilment");
        List<Map<String, String>> rows = list.stream()
                .sorted(Comparator.comparing(JobRequisitionEntity::getCreatedDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(r -> {
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("Code", nullToDash(r.getRequisitionCode()));
                    row.put("Title", nullToDash(r.getTitle()));
                    row.put("Status", r.getStatus() != null ? r.getStatus().name().replace('_', ' ') : "-");
                    row.put("Start date", r.getStartDate() != null ? r.getStartDate().toString() : "-");
                    row.put("Expected fulfilment",
                            r.getExpectedFulfilmentDate() != null ? r.getExpectedFulfilmentDate().toString() : "-");
                    return row;
                })
                .collect(Collectors.toList());
        return DashboardDetailDTO.builder().metric(metric).title(title).columns(columns).rows(rows).build();
    }

    private DashboardDetailDTO candidateDetails(String metric, String title, List<CandidateEntity> list) {
        List<String> columns = List.of("Name", "Email", "Phone", "Status", "Requisition", "Position");
        Set<UUID> positionIds = list.stream().map(CandidateEntity::getPositionId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, PositionContext> contexts = resolvePositionContexts(positionIds);

        List<Map<String, String>> rows = list.stream()
                .sorted(Comparator.comparing(CandidateEntity::getCreatedDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(c -> {
                    PositionContext ctx = contexts.get(c.getPositionId());
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("Name", nullToDash(c.getName()));
                    row.put("Email", nullToDash(c.getEmail()));
                    row.put("Phone", nullToDash(c.getPhone()));
                    row.put("Status", formatCandidateStatus(c));
                    row.put("Requisition", ctx != null ? nullToDash(ctx.requisition()) : "-");
                    row.put("Position", ctx != null ? nullToDash(ctx.positionTitle()) : "-");
                    row.put("_candidateId", c.getId().toString());
                    return row;
                })
                .collect(Collectors.toList());
        return DashboardDetailDTO.builder().metric(metric).title(title).columns(columns).rows(rows).build();
    }

    private String formatCandidateStatus(CandidateEntity c) {
        if (c.getStatus() == null) {
            return "-";
        }
        String base = c.getStatus().name().replace('_', ' ');
        if (c.getStatus() != CandidateStatus.INVITE_SENT
                && c.getStatus() != CandidateStatus.SCHEDULED
                && c.getStatus() != CandidateStatus.DECLINED
                && c.getStatus() != CandidateStatus.QUALIFIED
                && c.getStatus() != CandidateStatus.DISQUALIFIED) {
            return base;
        }
        int round = interviewScheduleRepository.findByCandidateId(c.getId())
                .map(s -> s.getRound() != null ? s.getRound() : 1)
                .orElse(1);
        return "R" + round + " " + base;
    }

    private DashboardDetailDTO offerDetails(String metric, String title, List<CandidateOfferEntity> list) {
        boolean isOffersSent = "OFFERS_SENT".equals(metric);
        List<String> columns = isOffersSent
                ? List.of("Candidate", "Email", "Location", "Department", "Requisition", "Position", "Status", "Sent date", "Accept before", "Joining date")
                : List.of("Candidate", "Email", "Requisition", "Position", "Status", "Accept before", "Joining date");
        Set<UUID> candidateIds = list.stream().map(CandidateOfferEntity::getCandidateId).collect(Collectors.toSet());
        Map<UUID, CandidateEntity> candidates = candidateIds.isEmpty() ? Map.of()
                : candidateRepository.findByIdIn(new ArrayList<>(candidateIds)).stream()
                .collect(Collectors.toMap(CandidateEntity::getId, c -> c, (a, b) -> a));
        Set<UUID> positionIds = candidates.values().stream()
                .map(CandidateEntity::getPositionId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, PositionContext> contexts = resolvePositionContexts(positionIds);

        List<Map<String, String>> rows = list.stream()
                .sorted(Comparator.comparing(CandidateOfferEntity::getSentDate, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(o -> {
                    CandidateEntity c = candidates.get(o.getCandidateId());
                    PositionContext ctx = c != null ? contexts.get(c.getPositionId()) : null;
                    Map<String, String> row = new LinkedHashMap<>();
                    row.put("Candidate", c != null ? nullToDash(c.getName()) : "-");
                    row.put("Email", c != null ? nullToDash(c.getEmail()) : "-");
                    if (isOffersSent) {
                        row.put("Location", ctx != null ? nullToDash(ctx.locationName()) : "-");
                        row.put("Department", ctx != null ? nullToDash(ctx.departmentName()) : "-");
                    }
                    row.put("Requisition", ctx != null ? nullToDash(ctx.requisition()) : "-");
                    row.put("Position", ctx != null ? nullToDash(ctx.positionTitle()) : "-");
                    String statusLabel;
                    if (o.getStatus() == OfferStatus.SENT) {
                        statusLabel = "OFFER LETTER SENT";
                    } else if (o.getStatus() == OfferStatus.ACCEPTED) {
                        statusLabel = "OFFER ACCEPTED";
                    } else if (o.getStatus() == OfferStatus.SENT_TO_ONBOARDING) {
                        statusLabel = "SENT TO ONBOARDING";
                    } else if (o.getStatus() == OfferStatus.REJECTED) {
                        statusLabel = "OFFER REJECTED";
                    } else {
                        statusLabel = o.getStatus() != null ? o.getStatus().name().replace('_', ' ') : "-";
                    }
                    row.put("Status", statusLabel);
                    if (isOffersSent) {
                        row.put("Sent date", o.getSentDate() != null ? o.getSentDate().toLocalDate().toString() : "-");
                    }
                    row.put("Accept before", o.getAcceptBeforeDate() != null ? o.getAcceptBeforeDate().toString() : "-");
                    row.put("Joining date", o.getJoiningDate() != null ? o.getJoiningDate().toString() : "-");
                    return row;
                })
                .collect(Collectors.toList());
        return DashboardDetailDTO.builder().metric(metric).title(title).columns(columns).rows(rows).build();
    }

    private record PositionContext(String requisition, String positionTitle, String locationName, String departmentName) {
    }

    private Map<UUID, PositionContext> resolvePositionContexts(Set<UUID> positionIds) {
        if (positionIds == null || positionIds.isEmpty()) {
            return Map.of();
        }
        List<JobPositionEntity> positions = jobPositionRepository.findAllById(positionIds);
        Set<UUID> titleIds = positions.stream().map(JobPositionEntity::getPositionTitleId).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<UUID> requisitionIds = positions.stream().map(JobPositionEntity::getRequisitionId).filter(Objects::nonNull).collect(Collectors.toSet());

        Map<UUID, String> titleNames = titleIds.isEmpty() ? Map.of()
                : positionTitleRepository.findAllById(titleIds).stream()
                .collect(Collectors.toMap(PositionTitleEntity::getId, PositionTitleEntity::getName, (a, b) -> a));
        Map<UUID, JobRequisitionEntity> requisitions = requisitionIds.isEmpty() ? Map.of()
                : jobRequisitionRepository.findAllById(requisitionIds).stream()
                .collect(Collectors.toMap(JobRequisitionEntity::getId, r -> r, (a, b) -> a));

        Map<UUID, PositionContext> result = new HashMap<>();
        for (JobPositionEntity position : positions) {
            String title = titleNames.get(position.getPositionTitleId());
            JobRequisitionEntity req = requisitions.get(position.getRequisitionId());
            String requisitionLabel = "-";
            if (req != null) {
                String code = req.getRequisitionCode();
                String reqTitle = req.getTitle();
                if (code != null && !code.isBlank() && reqTitle != null && !reqTitle.isBlank()) {
                    requisitionLabel = code + " — " + reqTitle;
                } else if (code != null && !code.isBlank()) {
                    requisitionLabel = code;
                } else if (reqTitle != null && !reqTitle.isBlank()) {
                    requisitionLabel = reqTitle;
                }
            }
            String locName = position.getLocationName() != null && !position.getLocationName().isBlank()
                    ? position.getLocationName()
                    : (req != null ? req.getLocationName() : null);
            String deptName = position.getDepartmentName() != null && !position.getDepartmentName().isBlank()
                    ? position.getDepartmentName()
                    : (req != null ? req.getDepartmentName() : null);
            result.put(position.getId(), new PositionContext(requisitionLabel, title, locName, deptName));
        }
        return result;
    }

    private static String nullToDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
