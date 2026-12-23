package com.sentrifugo.rms.recruiterportal.controller;

import com.sentrifugo.rms.common.dto.ApiResponse;
import com.sentrifugo.rms.recruiterportal.dto.CandidateHistoryDTO;
import com.sentrifugo.rms.recruiterportal.service.CandidateHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@Tag(name = "Candidate History")
@RestController
@RequestMapping("${recruiter.api.base.path}/candidates")
@RequiredArgsConstructor
public class CandidateHistoryController {

    private final CandidateHistoryService candidateHistoryService;

    @Operation(summary = "Full candidate journey: status dates, interview rounds, documents, compensation and offer")
    @GetMapping("/{candidateId}/history")
    public ResponseEntity<ApiResponse<CandidateHistoryDTO>> history(@PathVariable UUID candidateId) {
        return ResponseEntity.ok(ApiResponse.ok(candidateHistoryService.getHistory(candidateId),
                "Candidate history fetched"));
    }
}
