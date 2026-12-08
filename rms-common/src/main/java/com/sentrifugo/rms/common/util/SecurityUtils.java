package com.sentrifugo.rms.common.util;

import com.sentrifugo.rms.db.entity.InterviewPanelMemberEntity;
import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;
import com.sentrifugo.rms.db.repository.InterviewPanelMemberRepository;
import com.sentrifugo.rms.db.repository.InterviewRoundMetaRepository;
import com.sentrifugo.rms.db.repository.InterviewScheduleRepository;
import com.sentrifugo.rms.db.repository.RequisitionApproverRepository;
import com.sentrifugo.rms.db.repository.UserRepository;
import com.sentrifugo.rms.common.approver.ApproverLane;
import com.sentrifugo.rms.common.approver.ApproverScope;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class SecurityUtils {

    private final UserRepository userRepository;
    private final RequisitionApproverRepository requisitionApproverRepository;
    private final InterviewPanelMemberRepository interviewPanelMemberRepository;
    private final InterviewScheduleRepository interviewScheduleRepository;
    private final InterviewRoundMetaRepository interviewRoundMetaRepository;

    public UUID getCurrentUserId() {
        Object principal = SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        return (UUID) principal;
    }

    public UserEntity getCurrentUser() {
        return userRepository.findById(getCurrentUserId())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found in hr.users"));
    }

    public String getCurrentUserRole() {
        return getCurrentUser().getRole();
    }

    /**
     * Screen-level privileges for the frontend. Driven by {@code priv_*} flags + approver slots
     * (not legacy role strings).
     */
    public Map<String, Boolean> getPrivileges(UUID userId) {
        Map<String, Boolean> privileges = new LinkedHashMap<>();
        privileges.put("Admin", false);
        privileges.put("MasterData", false);
        privileges.put("JobPostings", false);
        privileges.put("CandidatePool", false);
        privileges.put("InterviewPool", false);
        privileges.put("CompensationPool", false);
        privileges.put("OfferPool", false);
        privileges.put("CommitteeManagement", false);
        privileges.put("Interview", false);
        privileges.put("L1Approval", false);
        privileges.put("L2Approval", false);
        privileges.put("L3Approval", false);
        privileges.put("RequisitionApprovals", false);
        privileges.put("OfferApprovals", false);
        privileges.put("Dashboard", false);
        privileges.put("CompetencyRequired", false);

        UserEntity user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return privileges;
        }

        boolean manageUsers = Boolean.TRUE.equals(user.getPrivManageUsers());
        boolean manageMasters = Boolean.TRUE.equals(user.getPrivManageMasters());
        boolean requisitions = Boolean.TRUE.equals(user.getPrivManageRequisitions());
        boolean candidates = Boolean.TRUE.equals(user.getPrivManageCandidates());
        boolean panels = Boolean.TRUE.equals(user.getPrivManagePanels());
        boolean interviewer = Boolean.TRUE.equals(user.getPrivInterviewer());

        // One checkbox → one primary screen flag (no cross-bundling).
        if (manageUsers) {
            privileges.put("Admin", true);
            privileges.put("Dashboard", true);
        }
        if (manageMasters) {
            privileges.put("MasterData", true);
            privileges.put("Dashboard", true);
        }
        if (requisitions) {
            privileges.put("JobPostings", true);
            privileges.put("Dashboard", true);
        }
        // Candidate management is one product privilege covering the four workflow tabs.
        if (candidates) {
            privileges.put("CandidatePool", true);
            privileges.put("InterviewPool", true);
            privileges.put("CompensationPool", true);
            privileges.put("OfferPool", true);
            privileges.put("Dashboard", true);
        }
        if (panels) {
            privileges.put("CommitteeManagement", true);
            privileges.put("Dashboard", true);
        }
        if (interviewer || hasInterviewScheduleAccess(userId)) {
            privileges.put("Interview", true);
        }
        if (Boolean.TRUE.equals(user.getPrivCompetencyRequired())) {
            privileges.put("CompetencyRequired", true);
        }

        // Approvers do NOT inherit Job Postings (recruiter create/list). They use Approvals
        // menus; view-only req/position routes accept L1/L2/L3 separately.
        Optional<RequisitionApproverEntity> approver = requisitionApproverRepository.findByApproverId(userId);
        if (approver.isPresent()) {
            privileges.put("Dashboard", true);
            RequisitionApproverEntity slot = approver.get();
            ApproverRole role = slot.getApproverRole();
            if (role == ApproverRole.L1) {
                privileges.put("L1Approval", true);
                privileges.put("RequisitionApprovals", true);
                privileges.put("OfferApprovals", true);
            } else if (role == ApproverRole.L2) {
                privileges.put("L2Approval", true);
                privileges.put("RequisitionApprovals", true);
                privileges.put("OfferApprovals", true);
            } else if (role == ApproverRole.L3) {
                privileges.put("L3Approval", true);
                boolean corporateOfferLane = ApproverLane.CORPORATE_OFFICE.equalsIgnoreCase(slot.getL3Lane());
                if (corporateOfferLane || ApproverScope.coversOffer(slot.getL3Scope())) {
                    privileges.put("OfferApprovals", true);
                }
                if (!corporateOfferLane && ApproverScope.coversRequisition(slot.getL3Scope())) {
                    privileges.put("RequisitionApprovals", true);
                }
            }
        }

        return privileges;
    }

    /** True when the user belongs to any panel that has (or had) an interview scheduled. */
    private boolean hasInterviewScheduleAccess(UUID userId) {
        List<UUID> panelIds = interviewPanelMemberRepository.findByUserId(userId).stream()
                .map(InterviewPanelMemberEntity::getPanelId)
                .distinct()
                .toList();
        for (UUID panelId : panelIds) {
            if (interviewScheduleRepository.existsByPanelId(panelId)
                    || interviewRoundMetaRepository.existsByPanelId(panelId)) {
                return true;
            }
        }
        return false;
    }

    /** Whether this L3 slot covers requisition approvals. */
    public static boolean isRequisitionL3(RequisitionApproverEntity a) {
        return a != null
                && a.getApproverRole() == ApproverRole.L3
                && ApproverLane.PLANT.equalsIgnoreCase(a.getL3Lane())
                && ApproverScope.coversRequisition(a.getL3Scope());
    }
}
