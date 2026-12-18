package com.sentrifugo.rms.recruiterportal.controller;

import com.sentrifugo.rms.common.dto.ApiResponse;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningDocumentViewDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningInviteRequest;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningPoolRowDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScreeningRequirementsDTO;
import com.sentrifugo.rms.recruiterportal.service.ScreeningPoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@Tag(name = "Screening Pool")
@RestController
@RequestMapping("${recruiter.api.base.path}/screening-pool")
@RequiredArgsConstructor
public class ScreeningPoolController {

    private final ScreeningPoolService screeningPoolService;

    @Operation(summary = "Default document checklist for a position (experience items depend on min years)")
    @GetMapping("/default-requirements")
    public ResponseEntity<ApiResponse<ScreeningRequirementsDTO>> defaultRequirements(@RequestParam UUID positionId) {
        return ResponseEntity.ok(ApiResponse.ok(
                screeningPoolService.defaultRequirements(positionId),
                "Default requirements fetched"));
    }

    @Operation(summary = "Invite one QUALIFIED candidate to submit documents")
    @PostMapping("/invite")
    public ResponseEntity<ApiResponse<Void>> invite(@Valid @RequestBody ScreeningInviteRequest request) {
        screeningPoolService.invite(request);
        return ResponseEntity.ok(ApiResponse.ok("Document invitation sent"));
    }

    @Operation(summary = "List Screening Pool rows for a position (includes moved-further candidates)")
    @GetMapping("/search")
    public ResponseEntity<ApiResponse<List<ScreeningPoolRowDTO>>> search(
            @RequestParam UUID positionId,
            @RequestParam(required = false, defaultValue = "") String searchText) {
        return ResponseEntity.ok(ApiResponse.ok(
                screeningPoolService.search(positionId, searchText),
                "Screening pool fetched successfully"));
    }

    @Operation(summary = "Update document requirements while invite is open or documents submitted")
    @PutMapping("/{candidateId}/requirements")
    public ResponseEntity<ApiResponse<Void>> updateRequirements(
            @PathVariable UUID candidateId,
            @RequestBody ScreeningRequirementsDTO requirements) {
        screeningPoolService.updateRequirements(candidateId, requirements);
        return ResponseEntity.ok(ApiResponse.ok("Requirements updated"));
    }

    @Operation(summary = "List uploaded screening documents for recruiter review")
    @GetMapping("/{candidateId}/documents")
    public ResponseEntity<ApiResponse<List<ScreeningDocumentViewDTO>>> documents(@PathVariable UUID candidateId) {
        return ResponseEntity.ok(ApiResponse.ok(
                screeningPoolService.listDocuments(candidateId),
                "Documents fetched"));
    }

    @Operation(summary = "Approve submitted documents")
    @PostMapping("/{candidateId}/approve")
    public ResponseEntity<ApiResponse<Void>> approve(@PathVariable UUID candidateId) {
        screeningPoolService.approve(candidateId);
        return ResponseEntity.ok(ApiResponse.ok("Documents approved"));
    }

    @Operation(summary = "Reject submitted documents (can be switched until moved to Compensation)")
    @PostMapping("/{candidateId}/reject")
    public ResponseEntity<ApiResponse<Void>> reject(@PathVariable UUID candidateId) {
        screeningPoolService.reject(candidateId);
        return ResponseEntity.ok(ApiResponse.ok("Documents rejected"));
    }

    @Operation(summary = "Reopen a decided pack (back to DOCUMENTS_SUBMITTED) while the candidate link is still valid")
    @PostMapping("/{candidateId}/reopen")
    public ResponseEntity<ApiResponse<Void>> reopen(@PathVariable UUID candidateId) {
        screeningPoolService.reopen(candidateId);
        return ResponseEntity.ok(ApiResponse.ok("Reopened for the candidate"));
    }

    @Operation(summary = "Restart screening: discard documents, expire old link, send a fresh invite")
    @PostMapping("/{candidateId}/restart")
    public ResponseEntity<ApiResponse<Void>> restart(
            @PathVariable UUID candidateId,
            @RequestBody(required = false) ScreeningRequirementsDTO requirements) {
        screeningPoolService.restart(candidateId, requirements);
        return ResponseEntity.ok(ApiResponse.ok("Screening restarted — new invite sent"));
    }

    @Operation(summary = "Cancel screening: discard documents and return the candidate to the Interview Pool")
    @PostMapping("/{candidateId}/cancel")
    public ResponseEntity<ApiResponse<Void>> cancel(@PathVariable UUID candidateId) {
        screeningPoolService.cancel(candidateId);
        return ResponseEntity.ok(ApiResponse.ok("Screening cancelled"));
    }
}
