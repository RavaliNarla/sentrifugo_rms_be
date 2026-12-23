package com.sentrifugo.rms.recruiterportal.controller;

import com.sentrifugo.rms.common.dto.ApiResponse;
import com.sentrifugo.rms.db.entity.CandidateEntity;
import com.sentrifugo.rms.db.entity.CandidateOfferEntity;
import com.sentrifugo.rms.db.entity.JobRequisitionEntity;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.db.enums.OfferStatus;
import com.sentrifugo.rms.db.enums.RequisitionStatus;
import com.sentrifugo.rms.db.repository.CandidateOfferRepository;
import com.sentrifugo.rms.db.repository.CandidateRepository;
import com.sentrifugo.rms.db.repository.JobRequisitionRepository;
import com.sentrifugo.rms.recruiterportal.dto.DashboardDetailDTO;
import com.sentrifugo.rms.recruiterportal.dto.DashboardSummaryDTO;
import com.sentrifugo.rms.recruiterportal.service.DashboardService;
import com.sentrifugo.rms.recruiterportal.service.PlantDataAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Tag(name = "Dashboard")
@RestController
@RequestMapping("${recruiter.api.base.path}/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final JobRequisitionRepository jobRequisitionRepository;
    private final CandidateRepository candidateRepository;
    private final CandidateOfferRepository candidateOfferRepository;
    private final DashboardService dashboardService;
    private final PlantDataAccess plantDataAccess;

    @Operation(summary = "Simple counts for the dashboard landing page")
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<DashboardSummaryDTO>> summary() {
        List<JobRequisitionEntity> requisitions = plantDataAccess.filterRequisitions(jobRequisitionRepository.findAll());
        Set<UUID> visiblePositions = plantDataAccess.visiblePositionIdsOrNull();

        long total = requisitions.size();
        long pendingRequisitions = requisitions.stream()
                .filter(r -> r.getStatus() == RequisitionStatus.L1_PENDING || r.getStatus() == RequisitionStatus.L2_PENDING)
                .count();
        long approved = requisitions.stream().filter(r -> r.getStatus() == RequisitionStatus.APPROVED).count();
        long fulfilled = requisitions.stream().filter(r -> r.getStatus() == RequisitionStatus.FULFILLED).count();

        List<CandidateEntity> candidates = candidateRepository.findAll().stream()
                .filter(c -> visiblePositions == null || visiblePositions.contains(c.getPositionId()))
                .collect(Collectors.toList());
        long totalCandidates = candidates.size();
        long shortlisted = candidates.stream().filter(c -> c.getStatus() == CandidateStatus.SHORTLISTED).count();
        long scheduled = candidates.stream().filter(c -> c.getStatus() == CandidateStatus.SCHEDULED).count();
        long qualified = candidates.stream().filter(c -> c.getStatus() == CandidateStatus.QUALIFIED).count();

        List<CandidateOfferEntity> offers = candidateOfferRepository.findAll().stream()
                .filter(o -> {
                    if (visiblePositions == null) return true;
                    CandidateEntity c = candidates.stream()
                            .filter(x -> x.getId().equals(o.getCandidateId()))
                            .findFirst().orElse(null);
                    // fallback: load by joining candidates list already filtered; if not in list, check position via repo path
                    if (c != null) return true;
                    return candidateRepository.findById(o.getCandidateId())
                            .map(cand -> visiblePositions.contains(cand.getPositionId()))
                            .orElse(false);
                })
                .collect(Collectors.toList());

        long pendingOffers = offers.stream()
                .filter(o -> o.getStatus() == OfferStatus.L1_PENDING || o.getStatus() == OfferStatus.L2_PENDING)
                .count();
        long offersSent = offers.stream()
                .filter(o -> o.getStatus() == OfferStatus.SENT
                        || o.getStatus() == OfferStatus.ACCEPTED
                        || o.getStatus() == OfferStatus.SENT_TO_ONBOARDING)
                .count();

        DashboardSummaryDTO summary = DashboardSummaryDTO.builder()
                .totalRequisitions(total)
                .pendingApprovalRequisitions(pendingRequisitions)
                .pendingApprovalOffers(pendingOffers)
                .approvedRequisitions(approved)
                .fulfilledRequisitions(fulfilled)
                .totalCandidates(totalCandidates)
                .shortlistedCandidates(shortlisted)
                .scheduledCandidates(scheduled)
                .qualifiedCandidates(qualified)
                .offersSent(offersSent)
                .build();

        return ResponseEntity.ok(ApiResponse.ok(summary, "Dashboard summary fetched successfully"));
    }

    @Operation(summary = "Rows for a dashboard metric tile (same filters as summary counts)")
    @GetMapping("/details")
    public ResponseEntity<ApiResponse<DashboardDetailDTO>> details(@RequestParam String metric) {
        return ResponseEntity.ok(ApiResponse.ok(dashboardService.details(metric), "Dashboard details fetched successfully"));
    }
}
