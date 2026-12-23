package com.sentrifugo.rms.recruiterportal.controller;

import com.sentrifugo.rms.common.dto.ApiResponse;
import com.sentrifugo.rms.db.enums.CandidateStatus;
import com.sentrifugo.rms.recruiterportal.dto.InterviewScheduleDTO;
import com.sentrifugo.rms.recruiterportal.dto.ScoreSubmitRequest;
import com.sentrifugo.rms.recruiterportal.service.InterviewPoolService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@Tag(name = "Interview Pool")
@RestController
@RequestMapping("${recruiter.api.base.path}/interview-pool")
@RequiredArgsConstructor
public class InterviewPoolController {

    private final InterviewPoolService interviewPoolService;

    @Operation(summary = "List interview pool candidates for a position (server-side paginated)")
    @GetMapping("/search")
    public ResponseEntity<ApiResponse<Page<InterviewScheduleDTO>>> search(
            @RequestParam UUID positionId,
            @RequestParam(required = false) List<String> statuses,
            @RequestParam(required = false) Integer round,
            @RequestParam(required = false, defaultValue = "") String searchText,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        List<CandidateStatus> statusList = statuses == null || statuses.isEmpty() ? null :
                statuses.stream().map(CandidateStatus::valueOf).toList();
        return ResponseEntity.ok(ApiResponse.ok(
                interviewPoolService.getInterviewPool(positionId, statusList, round, searchText, page, size),
                "Interview pool fetched successfully"));
    }

    @Operation(summary = "Interviewer feedback (all scored rounds) for one candidate - the (i) popup in every pool")
    @GetMapping("/feedback/{candidateId}")
    public ResponseEntity<ApiResponse<InterviewScheduleDTO>> feedback(@PathVariable UUID candidateId) {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getInterviewFeedback(candidateId),
                "Interview feedback fetched successfully"));
    }

    @Operation(summary = "Interview rounds (R1, R2, ...) present in a position's Interview Pool - for the status filter")
    @GetMapping("/rounds")
    public ResponseEntity<ApiResponse<List<Integer>>> rounds(@RequestParam UUID positionId) {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getInterviewPoolRounds(positionId),
                "Interview rounds fetched successfully"));
    }

    @Operation(summary = "All (requisition, position) rows with interviews on the current interviewer's panel(s) — Location/Department/Requisition/Position dropdown options")
    @GetMapping("/my-scope")
    public ResponseEntity<ApiResponse<List<com.sentrifugo.rms.recruiterportal.dto.ApprovalScopeRowDTO>>> myScope() {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getMyInterviewScope(), "Your interview scope fetched successfully"));
    }

    @Operation(summary = "Requisitions that have interviews scheduled on the current interviewer's panel(s) - for the Interviewer Schedule dropdown")
    @GetMapping("/my-requisitions")
    public ResponseEntity<ApiResponse<List<com.sentrifugo.rms.recruiterportal.dto.JobRequisitionDTO>>> myRequisitions() {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getMyInterviewRequisitions(), "Your requisitions fetched successfully"));
    }

    @Operation(summary = "Position ids under a requisition that have interviews scheduled on the current interviewer's panel(s)")
    @GetMapping("/my-position-ids")
    public ResponseEntity<ApiResponse<List<UUID>>> myPositionIds(@RequestParam UUID requisitionId) {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getMyInterviewPositionIds(requisitionId), "Your positions fetched successfully"));
    }

    @Operation(summary = "Positions under a requisition with interviews on the current interviewer's panel(s) — Interviewer Schedule dropdown")
    @GetMapping("/my-positions")
    public ResponseEntity<ApiResponse<List<com.sentrifugo.rms.recruiterportal.dto.JobPositionDTO>>> myPositions(
            @RequestParam UUID requisitionId) {
        return ResponseEntity.ok(ApiResponse.ok(
                interviewPoolService.getMyInterviewPositions(requisitionId),
                "Your positions fetched successfully"));
    }

    @Operation(summary = "List candidates scheduled with the current interviewer's panel(s) for a position, optionally filtered to one interview date")
    @GetMapping("/my-interviews")
    public ResponseEntity<ApiResponse<List<InterviewScheduleDTO>>> myInterviews(
            @RequestParam UUID positionId,
            @RequestParam(required = false) java.time.LocalDate interviewDate) {
        return ResponseEntity.ok(ApiResponse.ok(interviewPoolService.getMyInterviews(positionId, interviewDate), "Your interviews fetched successfully"));
    }

    @Operation(summary = "Submit a score/comment for a candidate as the currently logged-in panel member")
    @PostMapping("/score")
    public ResponseEntity<ApiResponse<Void>> submitScore(@Valid @RequestBody ScoreSubmitRequest request) {
        interviewPoolService.submitScore(request);
        return ResponseEntity.ok(ApiResponse.ok("Score submitted successfully"));
    }

    @Operation(summary = "Submit scores for multiple candidates in one batch")
    @PostMapping("/score-batch")
    public ResponseEntity<ApiResponse<Void>> submitScoreBatch(@Valid @RequestBody List<ScoreSubmitRequest> requests) {
        interviewPoolService.submitScores(requests);
        return ResponseEntity.ok(ApiResponse.ok("Scores submitted successfully"));
    }
}
