package com.sentrifugo.rms.common.service;

import com.sentrifugo.rms.db.entity.RequisitionApproverEntity;
import com.sentrifugo.rms.db.entity.UserEntity;
import com.sentrifugo.rms.db.enums.ApproverRole;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Topbar / role-summary labels derived from privilege flags (not legacy UserRole).
 */
public final class PrivilegeLabels {

    private PrivilegeLabels() {
    }

    public static List<String> sectionLabels(UserEntity user, boolean isApprover) {
        List<String> labels = new ArrayList<>();
        if (Boolean.TRUE.equals(user.getPrivManageUsers()) || Boolean.TRUE.equals(user.getPrivManageMasters())) {
            labels.add("Admin");
        }
        if (Boolean.TRUE.equals(user.getPrivManageRequisitions())
                || Boolean.TRUE.equals(user.getPrivManageCandidates())
                || Boolean.TRUE.equals(user.getPrivManagePanels())) {
            labels.add("Recruiter");
        }
        if (Boolean.TRUE.equals(user.getPrivInterviewer())) {
            labels.add("Interviewer");
        }
        if (isApprover) {
            labels.add("Approver");
        }
        return labels;
    }

    /**
     * Profile-menu breakdown: section → concrete privilege lines (not the same summary as the pill).
     */
    public static Map<String, List<String>> accessDetails(UserEntity user, RequisitionApproverEntity slot) {
        Map<String, List<String>> sections = new LinkedHashMap<>();
        if (Boolean.TRUE.equals(user.getPrivManageUsers()) || Boolean.TRUE.equals(user.getPrivManageMasters())) {
            List<String> admin = new ArrayList<>();
            if (Boolean.TRUE.equals(user.getPrivManageUsers())) {
                admin.add("Manage users");
            }
            if (Boolean.TRUE.equals(user.getPrivManageMasters())) {
                admin.add("Manage master data");
            }
            sections.put("Admin", admin);
        }
        List<String> recruitment = new ArrayList<>();
        if (Boolean.TRUE.equals(user.getPrivManageRequisitions())) {
            String scope = formatRequisitionScope(user);
            recruitment.add(scope == null ? "Manage requisitions" : "Manage requisitions (" + scope + ")");
        }
        if (Boolean.TRUE.equals(user.getPrivManageCandidates())) {
            recruitment.add("Candidate management");
        }
        if (Boolean.TRUE.equals(user.getPrivManagePanels())) {
            recruitment.add("Panel management");
        }
        if (!recruitment.isEmpty()) {
            sections.put("Recruitment", recruitment);
        }
        if (Boolean.TRUE.equals(user.getPrivInterviewer())) {
            List<String> interviews = new ArrayList<>();
            interviews.add("Interviewer");
            if (Boolean.TRUE.equals(user.getPrivCompetencyRequired())) {
                interviews.add("Must fill competency assessment");
            }
            sections.put("Interviews", interviews);
        }
        if (slot != null && slot.getApproverRole() != null) {
            List<String> approvals = new ArrayList<>();
            ApproverRole role = slot.getApproverRole();
            if (role == ApproverRole.L1 && Boolean.TRUE.equals(slot.getIsGenericL1())) {
                approvals.add("Generic L1 (Corporate → plant jobs)");
            } else if (role == ApproverRole.L1) {
                String dept = slot.getDepartmentName();
                String loc = slot.getLocationName();
                if (dept != null && !dept.isBlank()) {
                    approvals.add("L1 Approver — " + dept + (loc != null && !loc.isBlank() ? " @ " + loc : ""));
                } else {
                    approvals.add("L1 Approver" + (loc != null && !loc.isBlank() ? " @ " + loc : ""));
                }
            } else if (role == ApproverRole.L2) {
                String loc = slot.getLocationName();
                approvals.add("L2 Approver" + (loc != null && !loc.isBlank() ? " @ " + loc : ""));
            } else if (role == ApproverRole.L3) {
                String lane = slot.getL3Lane() == null ? "" : slot.getL3Lane().replace('_', ' ');
                String scope = slot.getL3Scope() == null ? "" : slot.getL3Scope();
                String detail = "L3 Approver";
                if (!lane.isBlank()) {
                    detail += " — " + capitalizeWords(lane.toLowerCase());
                }
                if (!scope.isBlank()) {
                    detail += " (" + capitalizeWords(scope.toLowerCase()) + ")";
                }
                approvals.add(detail);
            } else {
                approvals.add(role.name() + " Approver");
            }
            sections.put("Approvals", approvals);
        }
        return sections;
    }

    private static String formatRequisitionScope(UserEntity user) {
        List<String> parts = new ArrayList<>();
        if (user.getScopeLocationName() != null && !user.getScopeLocationName().isBlank()) {
            parts.add(user.getScopeLocationName().trim());
        }
        if (user.getScopeDepartmentName() != null && !user.getScopeDepartmentName().isBlank()) {
            parts.add(user.getScopeDepartmentName().trim());
        }
        if (user.getScopePositionTitleName() != null && !user.getScopePositionTitleName().isBlank()) {
            parts.add(user.getScopePositionTitleName().trim());
        }
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    private static String capitalizeWords(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String[] words = value.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String w : words) {
            if (w.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0)));
            if (w.length() > 1) {
                sb.append(w.substring(1));
            }
        }
        return sb.toString();
    }

    /**
     * Join privilege section labels for topbar / {@code role} column.
     * Examples: {@code Admin}; {@code Admin and Recruiter}; {@code Admin, Recruiter and Interviewer}
     * (lowercase {@code and}, no comma before {@code and}).
     */
    public static String formatTopbar(List<String> labels) {
        if (labels == null || labels.isEmpty()) {
            return "User";
        }
        if (labels.size() == 1) {
            return labels.get(0);
        }
        if (labels.size() == 2) {
            return labels.get(0) + " and " + labels.get(1);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < labels.size(); i++) {
            if (i > 0) {
                sb.append(i == labels.size() - 1 ? " and " : ", ");
            }
            sb.append(labels.get(i));
        }
        return sb.toString();
    }

    public static String summarizeRole(UserEntity user, boolean isApprover) {
        return formatTopbar(sectionLabels(user, isApprover));
    }
}
