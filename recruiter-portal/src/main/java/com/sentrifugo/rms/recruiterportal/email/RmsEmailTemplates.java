package com.sentrifugo.rms.recruiterportal.email;

import com.sentrifugo.rms.common.service.MailService;
import com.sentrifugo.rms.common.service.PdfConverterService;
import com.sentrifugo.rms.common.util.IstTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * SCL-branded HTML email bodies (and matching PDF copies) for RMS notification scenarios.
 * Wording follows client templates under SCLEmail notification / Offer Letter revised.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RmsEmailTemplates {

    private final MailService mailService;
    private final PdfConverterService pdfConverterService;

    @Value("${app.company.name:Sagar Cements Limited}")
    private String companyName;

    public record BuiltEmail(String subject, String html) {}

    public void sendAsync(String to, BuiltEmail email) {
        sendAsync(to, email, false, null);
    }

    public void sendAsync(String to, BuiltEmail email, boolean attachPdf, String pdfFileName) {
        dispatch(to, email, attachPdf, pdfFileName, null, false, true);
    }

    /** Candidate mail still leaves through SMTP. Every other send is captured in Mailpit. */
    public void sendCandidateAsync(String to, BuiltEmail email, boolean attachPdf, String pdfFileName) {
        dispatch(to, email, attachPdf, pdfFileName, null, true, true);
    }

    public void sendSyncWithAttachments(String to, BuiltEmail email, List<MailService.Attachment> extra) {
        dispatch(to, email, false, null, extra, false, false);
    }

    public void sendCandidateSyncWithAttachments(String to, BuiltEmail email, List<MailService.Attachment> extra) {
        dispatch(to, email, false, null, extra, true, false);
    }

    public void sendAsyncWithAttachments(String to, BuiltEmail email, List<MailService.Attachment> extra) {
        dispatch(to, email, false, null, extra, false, true);
    }

    private void dispatch(String to, BuiltEmail email, boolean attachPdf, String pdfFileName,
                          List<MailService.Attachment> extra, boolean candidate, boolean async) {
        if (to == null || to.isBlank() || email == null) {
            return;
        }
        try {
            List<MailService.Attachment> attachments = new ArrayList<>();
            if (extra != null) {
                attachments.addAll(extra);
            }
            if (attachPdf) {
                try {
                    byte[] pdf = pdfConverterService.convertHtmlStringToPdf(wrapPrintable(email.html()));
                    attachments.add(new MailService.Attachment(
                            pdfFileName != null ? pdfFileName : "notification.pdf", pdf, "application/pdf"));
                } catch (Exception e) {
                    log.warn("PDF attach failed for {}: {}", email.subject(), e.getMessage());
                }
            }
            List<MailService.Attachment> files = attachments.isEmpty() ? null : attachments;
            if (candidate && async) {
                mailService.sendCandidateHtmlEmailAsync(to, email.subject(), email.html(), files);
            } else if (candidate) {
                mailService.sendCandidateHtmlEmail(to, email.subject(), email.html(), files);
            } else if (async) {
                mailService.sendHtmlEmailAsync(to, email.subject(), email.html(), files);
            } else {
                mailService.sendHtmlEmail(to, email.subject(), email.html(), files);
            }
        } catch (Exception e) {
            log.warn("Failed to queue email '{}' to {}: {}", email.subject(), to, e.getMessage());
        }
    }

    // ── Candidate shortlist ───────────────────────────────────────────────

    public BuiltEmail shortlisted(String candidateName, String positionName, String locationName) {
        String subject = "You have been shortlisted – " + nz(positionName) + " | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Thank you for your interest in " + bold(esc(companyName))
                + " and for taking the time to apply for the " + bold(esc(positionName)) + " position.")
                + candidateRoleDetails(positionName, locationName)
                + p("We are pleased to inform you that you have been " + bold("shortlisted")
                + " for the next stage of our selection process. Our team will contact you with further details shortly.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail onHold(String candidateName, String positionName, String locationName) {
        String subject = "Update on Your Application – " + nz(positionName) + " | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Thank you for your interest in " + bold(esc(companyName))
                + " and for taking the time to apply for the " + bold(esc(positionName)) + " position.")
                + candidateRoleDetails(positionName, locationName)
                + p("Your application is currently " + bold("on hold")
                + ". We will update you as soon as there is further progress.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail shortlistRejected(String candidateName, String positionName, String locationName) {
        String subject = "Update on Your Application – " + nz(positionName) + " | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Thank you for your interest in " + bold(esc(companyName))
                + " and for taking the time to apply for the " + bold(esc(positionName)) + " position.")
                + candidateRoleDetails(positionName, locationName)
                + p("After reviewing your application, we regret to inform you that we will not be progressing your application to the next stage of the selection process at this time.")
                + p("We appreciate your interest in joining " + bold(esc(companyName))
                + ". We will retain your resume in our talent database, and if a suitable opportunity arises in the future that matches your experience and profile, we will be happy to get in touch with you.")
                + p("We wish you the very best in your future career endeavours.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    // ── Interview invite / reschedule (candidate) ─────────────────────────

    /**
     * Candidate interview invite. Round 1 and Round 2+ use different client wording;
     * {@code reschedule=true} uses the reschedule draft for any round.
     */
    public BuiltEmail interviewInvite(String candidateName, String positionName, int round, String roundName,
                                      LocalDate date, LocalTime start, LocalTime end, String location,
                                      String panelName, String acceptUrl, String declineUrl, boolean reschedule) {
        return interviewInvite(candidateName, positionName, round, roundName, date, start, end, location,
                panelName, acceptUrl, declineUrl, reschedule, "ONLINE", null);
    }

    /**
     * Candidate interview invite with Plant_10 mode details.
     * ONLINE / ANY → join link; OFFLINE → location only (no Teams link).
     */
    public BuiltEmail interviewInvite(String candidateName, String positionName, int round, String roundName,
                                      LocalDate date, LocalTime start, LocalTime end, String location,
                                      String panelName, String acceptUrl, String declineUrl, boolean reschedule,
                                      String interviewMode, String meetingLink) {
        int safeRound = Math.max(round, 1);
        String name = cleanRoundName(roundName);
        // Subject: "Round 1 - Technical" (avoid nested brackets). Body Stage keeps "Round 1 (Technical)".
        String stageSubject = formatRoundStageSubject(safeRound, name);
        String timeLabel = IstTime.formatTime(start) + " – " + IstTime.formatTime(end);
        String details = interviewDetailsListHtml(safeRound, name, date, timeLabel, location,
                interviewMode, meetingLink);
        boolean offline = interviewMode != null && interviewMode.trim().equalsIgnoreCase("OFFLINE");
        String prep = interviewPrepAndConfirm(offline);

        String subject;
        String body;
        if (reschedule) {
            // Client template E: subject has position only — round stays in the body Stage line.
            subject = "Interview Invitation: " + nz(positionName) + " – " + companyName;
            body = p("Dear " + bold(esc(candidateName)) + ",")
                    + p("Please note that your upcoming interview for the " + bold(esc(positionName))
                    + " position at " + bold(esc(companyName))
                    + " has been rescheduled. Please ignore the earlier schedule and find the updated details below.")
                    + details
                    + prep
                    + calendarNote()
                    + actionButtons(acceptUrl, "Accept Interview", "#1b7a3d", declineUrl, "Decline Interview", "#a20e37")
                    + teamHrSignOff();
        } else if (safeRound <= 1) {
            subject = "Interview Invitation: " + nz(positionName) + " – " + companyName
                    + " (" + stageSubject + ")";
            body = p("Dear " + bold(esc(candidateName)) + ",")
                    + p("Thank you for your interest in " + bold(esc(companyName))
                    + ". We are pleased to invite you to the first round of interviews for the "
                    + bold(esc(positionName)) + " position.")
                    + details
                    + prep
                    + calendarNote()
                    + actionButtons(acceptUrl, "Accept Interview", "#1b7a3d", declineUrl, "Decline Interview", "#a20e37")
                    + teamHrSignOff();
        } else {
            subject = stageSubject + " Interview Invitation: " + nz(positionName) + " – " + companyName;
            body = p("Dear " + bold(esc(candidateName)) + ",")
                    + p("Thank you for taking the time to speak with our team during the previous round. "
                    + "Based on our conversation, we are pleased to invite you to the next stage of the selection process for the "
                    + bold(esc(positionName)) + " position at " + bold(esc(companyName)) + ".")
                    + details
                    + prep
                    + calendarNote()
                    + actionButtons(acceptUrl, "Accept Interview", "#1b7a3d", declineUrl, "Decline Interview", "#a20e37")
                    + teamHrSignOff();
        }
        return new BuiltEmail(sanitizeHeader(subject), frame(sanitizeHeader(subject), body));
    }

    /** @deprecated Prefer {@link #interviewInvite(String, String, int, String, LocalDate, LocalTime, LocalTime, String, String, String, String, boolean)} */
    public BuiltEmail interviewInvite(String candidateName, String positionName, int round, String roundName,
                                      LocalDate date, LocalTime start, LocalTime end, String location,
                                      String panelName, String acceptUrl, String declineUrl) {
        return interviewInvite(candidateName, positionName, round, roundName, date, start, end, location,
                panelName, acceptUrl, declineUrl, false);
    }

    // ── Qualify / Disqualify ──────────────────────────────────────────────

    public BuiltEmail interviewOutcome(String candidateName, String positionName, String locationName,
                                       int round, String roundName,
                                       boolean qualified, LocalDate interviewDate) {
        String outcome = qualified ? "Qualified" : "Disqualified";
        String name = cleanRoundName(roundName);
        String subject = "Interview Result – " + formatRoundStageSubject(round, name)
                + " | " + nz(positionName);
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Thank you for attending the interview with " + bold(esc(companyName))
                + " for the position of " + bold(esc(positionName)) + ".")
                + candidateRoleDetails(positionName, locationName)
                + "<p style='margin:16px 0 6px;'><b><u>Result Details</u></b></p>"
                + "<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>"
                + "<li><b>Round:</b> Round " + round
                + (roundName != null && !roundName.isBlank() ? " (" + esc(roundName) + ")" : "") + "</li>"
                + (interviewDate != null ? "<li><b>Interview Date:</b> " + IstTime.formatDate(interviewDate) + "</li>" : "")
                + "<li><b>Outcome:</b> " + bold(outcome) + "</li>"
                + "</ul>"
                + (qualified
                ? p("We are pleased to inform you that you have " + bold("qualified") + " for the next stage of our process. Our team will be in touch with further details.")
                : p("After careful evaluation, we will not be progressing your application further at this time. We appreciate your interest and wish you the very best in your future career endeavours."))
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    // ── Offer to candidate ────────────────────────────────────────────────

    public BuiltEmail offerLetter(String candidateName, String designation, String location,
                                  LocalDate joiningDate, LocalDate validUntil,
                                  String acceptUrl, String declineUrl, String hrContact) {
        // Client Offer Rollout draft — wording kept word-for-word (Accept/Decline buttons are product-only).
        String subject = "Offer of Employment – " + nz(designation) + " | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("With reference to your application and Interview process, we are delighted to offer you the opportunity to join "
                + bold(esc(companyName)) + " as " + bold(esc(designation))
                + " at our " + bold(esc(nz(location))) + " location.")
                + p("Please find the " + bold("Offer Letter")
                + " attached for your review. It includes complete details regarding your proposed employment, compensation, and applicable terms and conditions.")
                + p("You will be given a detailed appointment order upon joining the company. Once we receive your acceptance, we will share a link for the Pre-Medical Examination, which is mandatory to complete before joining. Additionally, please ensure that your PAN is linked with your Aadhaar to enable us to complete the onboarding process.")
                + "<p style='margin:16px 0 6px;'><b>Offer Details:</b></p>"
                + "<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>"
                + "<li><b>Position:</b> " + esc(nz(designation)) + "</li>"
                + "<li><b>Location:</b> " + esc(nz(location)) + "</li>"
                + "<li><b>Proposed Joining Date:</b> " + IstTime.formatDate(joiningDate) + "</li>"
                + "<li><b>Offer Valid Until Date:</b> " + IstTime.formatDate(validUntil) + "</li>"
                + "</ul>"
                + p("Please review the attached " + bold("Offer Letter")
                + " and confirm your acceptance within " + bold("3 working days")
                + " of receiving this email.")
                + actionButtons(acceptUrl, "Accept Offer", "#1b7a3d", declineUrl, "Decline Offer", "#a20e37")
                + p("We look forward to having you join the " + bold("Sagar Cements family")
                + " and wish you a rewarding journey with us.")
                + teamHrSignOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail offerAccepted(String candidateName, String designation, String location, LocalDate joiningDate) {
        String subject = "Offer Acceptance Confirmation – " + nz(designation) + " | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Congratulations &amp; Warm welcome to " + bold(esc(companyName)) + ".!")
                + p("Thank you for accepting our offer to join " + bold(esc(companyName)) + ".")
                + p("We are pleased to have you join us as " + bold(esc(nz(designation)))
                + " at " + bold(esc(nz(location)))
                + ". Your acceptance has been successfully recorded, and our team will be in touch with you regarding the next steps and joining formalities.")
                + "<p style='margin:16px 0 6px;'><b>Offer Details:</b></p>"
                + "<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>"
                + "<li><b>Position:</b> " + esc(nz(designation)) + "</li>"
                + "<li><b>Location:</b> " + esc(nz(location)) + "</li>"
                + "<li><b>Proposed Joining Date:</b> " + IstTime.formatDate(joiningDate) + "</li>"
                + "</ul>"
                + p("We are pleased to welcome you to the " + bold("Sagar Cements family")
                + " and look forward to your journey with the organization.")
                + teamHrSignOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail offerDeclined(String candidateName, String designation, String location) {
        String subject = "Offer Decision Acknowledgement | " + companyName;
        String body = p("Dear " + bold(esc(candidateName)) + ",")
                + p("Thank you for taking the time to consider the opportunity with " + bold(esc(companyName)) + ".")
                + candidateRoleDetails(designation, location)
                + p("We acknowledge your decision to decline our offer for the position of "
                + bold(esc(nz(designation))) + " and appreciate your interest in joining us.")
                + p(bold("Wish you the very best in your future career endeavours."))
                + warmSignOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    // ── Internal: recruiter / approver / interviewer ──────────────────────

    /** Context block for hiring-team emails (candidate + req + pos + location). */
    public record HiringDetails(String candidateName, String requisitionCode, String positionName, String locationName) {
        public static HiringDetails of(String candidateName, String requisitionCode, String positionName, String locationName) {
            return new HiringDetails(candidateName, requisitionCode, positionName, locationName);
        }
    }

    public BuiltEmail recruiterInviteResponse(String recruiterName, String candidateName, String positionName,
                                              String requisitionCode, String locationName,
                                              int round, String roundName, LocalDate interviewDate,
                                              LocalTime start, LocalTime end, boolean accepted) {
        String verb = accepted ? "accepted" : "declined";
        String when = interviewDate == null ? ""
                : " scheduled on " + bold(esc(IstTime.formatDate(interviewDate)))
                + (start != null && end != null
                        ? ", " + bold(esc(IstTime.formatTime(start) + " – " + IstTime.formatTime(end))) : "");
        String subject = "Candidate " + verb + " interview invite – " + nz(candidateName);
        String body = p("Hi " + esc(nz(recruiterName)) + ",")
                + p(bold(esc(candidateName)) + " has " + bold(verb) + " the interview invitation"
                + " (Round " + round
                + (roundName != null && !roundName.isBlank() ? " – " + esc(roundName) : "") + ")" + when + ".")
                + hiringTeamDetails(HiringDetails.of(candidateName, requisitionCode, positionName, locationName))
                + p("Please log in to Sagar Recruitment Hub to review the updated status.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail recruiterOfferResponse(String recruiterName, String candidateName, String designation,
                                             String requisitionCode, String locationName, boolean accepted) {
        String verb = accepted ? "accepted" : "declined";
        String subject = "Candidate " + verb + " offer – " + nz(candidateName);
        String body = p("Hi " + esc(nz(recruiterName)) + ",")
                + p(bold(esc(candidateName)) + " has " + bold(verb) + " the offer.")
                + hiringTeamDetails(HiringDetails.of(candidateName, requisitionCode, designation, locationName))
                + p("Please log in to Sagar Recruitment Hub to review the updated status.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail approverSubmission(String approverName, String itemType, String level, HiringDetails details) {
        String subjectLabel = details != null && notBlank(details.candidateName())
                ? details.candidateName()
                : (details != null && notBlank(details.requisitionCode()) ? details.requisitionCode() : itemType);
        String subject = itemType + " submitted for " + level + " approval – " + nz(subjectLabel);
        String body = p("Hi " + esc(nz(approverName)) + ",")
                + p("A " + esc(itemType).toLowerCase() + " has been submitted for your " + bold(esc(level)) + " approval.")
                + hiringTeamDetails(details)
                + p("Please log in to Sagar Recruitment Hub to review and take action.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail approvalDecisionNotice(String recipientName, String itemType, String decidedByLevel,
                                             boolean approved, String nextHint, HiringDetails details) {
        String verb = approved ? "approved" : "rejected";
        String subjectLabel = details != null && notBlank(details.candidateName())
                ? details.candidateName()
                : (details != null && notBlank(details.requisitionCode()) ? details.requisitionCode() : itemType);
        String subject = itemType + " " + verb + " by " + decidedByLevel + " – " + nz(subjectLabel);
        String body = p("Hi " + esc(nz(recipientName)) + ",")
                + p("The following " + esc(itemType).toLowerCase() + " was " + bold(verb) + " by "
                + bold(esc(decidedByLevel)) + ".")
                + hiringTeamDetails(details)
                + (nextHint != null && !nextHint.isBlank() ? p(esc(nextHint)) : "")
                + p("Please log in to Sagar Recruitment Hub for details.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    public BuiltEmail panelDaySchedule(String memberName, String dayLabel, int dayCount, List<String> interviewLines) {
        String subject = "Interview scheduled — " + dayLabel;
        StringBuilder list = new StringBuilder();
        if (interviewLines != null && !interviewLines.isEmpty()) {
            list.append("<p style='margin:16px 0 6px;'><b><u>Interviews</u></b></p>")
                    .append("<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>");
            for (String line : interviewLines) {
                if (line != null && !line.isBlank()) {
                    list.append("<li>").append(esc(line)).append("</li>");
                }
            }
            list.append("</ul>");
        }
        String body = p("Hi " + esc(nz(memberName)) + ",")
                + p("You have " + bold(String.valueOf(dayCount)) + " interview"
                + (dayCount == 1 ? "" : "s") + " on " + bold(esc(dayLabel)) + ".")
                + list
                + calendarNote()
                + p("Please log in to Sagar Recruitment Hub for full details. Candidates appear on your interview list only after they " + bold("Accept") + " the invite.")
                + signOff();
        return new BuiltEmail(subject, frame(subject, body));
    }

    // ── HTML helpers ──────────────────────────────────────────────────────

    private String candidateRoleDetails(String positionName, String locationName) {
        if (!notBlank(positionName) && !notBlank(locationName)) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<p style='margin:16px 0 6px;'><b><u>Role Details</u></b></p>")
                .append("<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>");
        if (notBlank(positionName)) {
            sb.append("<li><b>Position:</b> ").append(esc(positionName)).append("</li>");
        }
        if (notBlank(locationName)) {
            sb.append("<li><b>Location:</b> ").append(esc(locationName)).append("</li>");
        }
        sb.append("</ul>");
        return sb.toString();
    }

    private String hiringTeamDetails(HiringDetails details) {
        if (details == null) {
            return "";
        }
        boolean any = notBlank(details.candidateName()) || notBlank(details.requisitionCode())
                || notBlank(details.positionName()) || notBlank(details.locationName());
        if (!any) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("<p style='margin:16px 0 6px;'><b><u>Details</u></b></p>")
                .append("<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>");
        if (notBlank(details.candidateName())) {
            sb.append("<li><b>Candidate:</b> ").append(esc(details.candidateName())).append("</li>");
        }
        if (notBlank(details.requisitionCode())) {
            sb.append("<li><b>Requisition:</b> ").append(esc(details.requisitionCode())).append("</li>");
        }
        if (notBlank(details.positionName())) {
            sb.append("<li><b>Position:</b> ").append(esc(details.positionName())).append("</li>");
        }
        if (notBlank(details.locationName())) {
            sb.append("<li><b>Location:</b> ").append(esc(details.locationName())).append("</li>");
        }
        sb.append("</ul>");
        return sb.toString();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private String frame(String title, String bodyHtml) {
        return "<!DOCTYPE html><html><head><meta charset='UTF-8'/></head>"
                + "<body style='margin:0;padding:0;background:#f4f6f5;font-family:Segoe UI,Arial,sans-serif;color:#222;'>"
                + "<div style='max-width:640px;margin:24px auto;background:#fff;border:1px solid #dde3df;border-radius:8px;overflow:hidden;'>"
                + "<div style='background:linear-gradient(90deg,#14532d,#1b7a3d);color:#fff;padding:16px 22px;'>"
                + "<div style='font-size:18px;font-weight:700;letter-spacing:0.3px;'>" + esc(companyName) + "</div>"
                + "<div style='font-size:12px;opacity:0.9;margin-top:2px;'>Recruitment Notification</div>"
                + "</div>"
                + "<div style='padding:22px 24px;font-size:14px;line-height:1.55;'>"
                + bodyHtml
                + "</div>"
                + "<div style='background:#f7faf8;border-top:1px solid #e5ebe7;padding:12px 24px;font-size:11px;color:#6b7280;'>"
                + "This is an automated message from Sagar Recruitment Hub. Please do not reply to this email."
                + "</div></div></body></html>";
    }

    private String wrapPrintable(String html) {
        // Already a full HTML document from frame().
        return html;
    }

    private String signOff() {
        return "<p style='margin-top:22px;'>Regards,<br/><b>Human Resources</b><br/><b>"
                + esc(companyName) + "</b></p>";
    }

    private String warmSignOff() {
        return "<p style='margin-top:22px;'>Warm regards,<br/><b>Human Resources</b><br/><b>"
                + esc(companyName) + "</b></p>";
    }

    private String teamHrSignOff() {
        return "<p style='margin-top:22px;'>Regards,<br/><b>Team HR</b><br/>"
                + esc(companyName) + "</p>";
    }

    /** Plain text stage label — Interview Pool / email body style: {@code Round 2 (Managerial)}. */
    private static String formatRoundStage(int round, String roundName) {
        String base = "Round " + Math.max(round, 1);
        if (roundName == null || roundName.isBlank()) {
            return base;
        }
        return base + " (" + roundName + ")";
    }

    /** Subject-line stage: {@code Round 2 - Managerial} (no nested parentheses). */
    private static String formatRoundStageSubject(int round, String roundName) {
        String base = "Round " + Math.max(round, 1);
        if (roundName == null || roundName.isBlank()) {
            return base;
        }
        return base + " - " + roundName;
    }

    private static String cleanRoundName(String roundName) {
        if (roundName == null) {
            return null;
        }
        String trimmed = roundName.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * Interview Details list — Dec-2026 client drafts + Plant_10 Any + Mode for all modes:
     * Online: Mode, Location (name), Teams link.
     * Offline: Mode, Location as {@code Name - Address} (no Teams link).
     * Any: Mode, Location as {@code Name - Address}, Teams link.
     * Same helper for Round 1 / Round 2+ / reschedule.
     */
    private String interviewDetailsListHtml(int round, String roundName, LocalDate date, String timeLabel,
                                            String location, String interviewMode, String meetingLink) {
        String stageHtml = "Round " + Math.max(round, 1);
        if (roundName != null && !roundName.isBlank()) {
            stageHtml = stageHtml + " (" + esc(roundName) + ")";
        }
        String modeRaw = interviewMode != null
                ? interviewMode.trim().toUpperCase(java.util.Locale.ROOT)
                : "ONLINE";
        boolean offline = "OFFLINE".equals(modeRaw);
        boolean any = "ANY".equals(modeRaw);
        StringBuilder extra = new StringBuilder();
        if (offline) {
            // Client offline draft: Mode + Name-Address; no join link.
            extra.append("<li><b>Mode of Interview:</b> In-Person / Offline Interview</li>");
            extra.append("<li><b>Interview Location:</b> ").append(esc(nz(location))).append("</li>");
        } else if (any) {
            // Any: Mode + Name-Address + Teams link (same location shape as Offline).
            extra.append("<li><b>Mode of Interview:</b> Any (Online or in person)</li>");
            extra.append("<li><b>Interview Location:</b> ").append(esc(nz(location))).append("</li>");
            String linkHtml = notBlank(meetingLink)
                    ? "<a href=\"" + escAttr(meetingLink.trim()) + "\" style=\"color:#1b5e3b;font-weight:600;\">Join Microsoft Teams meeting</a>"
                    : "-";
            extra.append("<li><b>Interview link to join:</b> ").append(linkHtml).append("</li>");
        } else {
            // Online: Mode + name + Teams link (Mode added for parity with Offline/Any).
            extra.append("<li><b>Mode of Interview:</b> Online Interview</li>");
            extra.append("<li><b>Interview Location:</b> ").append(esc(nz(location))).append("</li>");
            String linkHtml = notBlank(meetingLink)
                    ? "<a href=\"" + escAttr(meetingLink.trim()) + "\" style=\"color:#1b5e3b;font-weight:600;\">Join Microsoft Teams meeting</a>"
                    : "-";
            extra.append("<li><b>Interview link to join:</b> ").append(linkHtml).append("</li>");
        }
        return "<p style='margin:16px 0 6px;'><b>Interview Details:</b></p>"
                + "<ul style='margin:0 0 16px;padding-left:18px;line-height:1.6;'>"
                + "<li><b>Stage:</b> " + stageHtml + "</li>"
                + "<li><b>Date:</b> " + IstTime.formatDate(date) + "</li>"
                + "<li><b>Time:</b> " + esc(timeLabel) + "</li>"
                + extra
                + "</ul>";
    }

    /** Escape for use inside HTML attribute values. */
    private static String escAttr(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Strip CR/LF/tabs so values never split email subject/headers. */
    private static String sanitizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
    }

    private String interviewPrepAndConfirm(boolean offline) {
        // Offline draft (Dec-2026): venue 10 minutes prior. Online: login 5 minutes + attire.
        // Accept/Decline confirm line kept for all modes (product — not in paper offline draft).
        if (offline) {
            return p(bold("Please be available at the venue 10 minutes prior to the scheduled time."))
                    + p("Please confirm your availability by clicking one of the response buttons below so your decision is recorded in our system:");
        }
        String prep = "To ensure a smooth start, please login 5 minutes prior to your scheduled interview time. "
                + "We also request that you dress in professional attire for the interview.";
        return p(bold(prep))
                + p("Please confirm your availability by clicking one of the response buttons below so your decision is recorded in our system:");
    }

    private String calendarNote() {
        return "<div style='background:#fff8e6;border:2px solid #e6a800;border-radius:6px;padding:12px 14px;margin:16px 0;'>"
                + "<p style='margin:0;font-size:13px;color:#5c4500;line-height:1.45;'>"
                + "The attached <b>.ics</b> calendar file is a reminder only. "
                + "Opening or adding it does <b>not</b> confirm your response. "
                + "Use the Accept / Decline buttons in this email to record your decision in our system."
                + "</p></div>";
    }

    /** Screening Pool — invite candidate to upload documents via public portal + Access Code. */
    public BuiltEmail documentSubmissionInvite(String candidateName, String accessCode, String portalUrl) {
        String subject = sanitizeHeader("Document submission request – " + companyName);
        String body = p("Dear " + bold(esc(nz(candidateName))) + ",")
                + p("Thank you for progressing through our interview process. Please submit the documents "
                        + "requested by our recruitment team using the secure link below.")
                + "<div style='background:#f0f7f2;border:1px solid #c5ddd0;border-radius:6px;padding:14px 16px;margin:16px 0;'>"
                + "<p style='margin:0 0 8px;font-size:13px;color:#14532d;'><b>Your Access Code</b></p>"
                + "<p style='margin:0;font-size:20px;letter-spacing:1px;font-weight:700;color:#14532d;font-family:Consolas,Menlo,monospace;'>"
                + esc(accessCode) + "</p>"
                + "<p style='margin:10px 0 0;font-size:12px;color:#4b5563;'>Enter this code on the document page after opening the link. "
                + "Do not share it with others.</p>"
                + "</div>"
                + p("Click the button below to open the document submission page:")
                + singleActionButton(portalUrl, "Submit Documents", "#1b7a3d")
                + p("If the button does not work, copy and paste this address into your browser:<br/>"
                        + "<span style='word-break:break-all;color:#14532d;'>" + esc(portalUrl) + "</span>")
                + signOff();
        return new BuiltEmail(subject, frame("Document Submission", body));
    }

    private String singleActionButton(String url, String label, String color) {
        // Table-wrapped anchor — reliable across common mail clients.
        return "<table role='presentation' cellspacing='0' cellpadding='0' border='0' style='margin:20px 0;'>"
                + "<tr><td align='center' bgcolor='" + color + "' style='border-radius:4px;'>"
                + "<a href='" + esc(url) + "' style='background:" + color
                + ";color:#ffffff;padding:12px 28px;text-decoration:none;border-radius:4px;"
                + "display:inline-block;font-weight:bold;font-size:14px;'>" + esc(label) + "</a>"
                + "</td></tr></table>";
    }

    private String actionButtons(String primaryUrl, String primaryLabel, String primaryColor,
                                 String secondaryUrl, String secondaryLabel, String secondaryColor) {
        return "<p style='margin-top:20px;'>"
                + "<a href='" + esc(primaryUrl) + "' style='background:" + primaryColor
                + ";color:#fff;padding:12px 26px;text-decoration:none;border-radius:4px;margin-right:10px;"
                + "display:inline-block;font-weight:bold;'>" + esc(primaryLabel) + "</a>"
                + "<a href='" + esc(secondaryUrl) + "' style='background:" + secondaryColor
                + ";color:#fff;padding:12px 26px;text-decoration:none;border-radius:4px;"
                + "display:inline-block;font-weight:bold;'>" + esc(secondaryLabel) + "</a>"
                + "</p>";
    }

    private static String p(String inner) {
        return "<p style='margin:0 0 12px;'>" + inner + "</p>";
    }

    private static String bold(String inner) {
        return "<b>" + inner + "</b>";
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String nz(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
