package com.sentrifugo.rms.recruiterportal.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Keep Postgres CHECK constraints in sync with enums; backfill renamed statuses. */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class SchemaConstraintFixer implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    /** Shared with master-portal SchemaConstraintFixer — avoid dual-portal DROP/ADD races. */
    private static final long CANDIDATES_STATUS_LOCK = 874201315L;

    @Override
    public void run(String... args) {
        try {
            jdbcTemplate.execute("SELECT pg_advisory_lock(" + CANDIDATES_STATUS_LOCK + ")");
            jdbcTemplate.execute("ALTER TABLE recruitment.candidates DROP CONSTRAINT IF EXISTS candidates_status_check");
            // Backfill old shortlist-reject label before re-adding the CHECK.
            int updated = jdbcTemplate.update(
                    "UPDATE recruitment.candidates SET status = 'REJECTED' WHERE status = 'NOT_SHORTLISTED'");
            if (updated > 0) {
                log.info("Backfilled {} candidate(s) from NOT_SHORTLISTED → REJECTED", updated);
            }
            // Bulk-imported candidates without a resume: DRAFT was renamed to RESUME_PENDING.
            int resumePending = jdbcTemplate.update(
                    "UPDATE recruitment.candidates SET status = 'RESUME_PENDING' WHERE status = 'DRAFT'");
            if (resumePending > 0) {
                log.info("Backfilled {} candidate(s) from DRAFT → RESUME_PENDING", resumePending);
            }
            // 'DRAFT' stays allowed only while teammates' portals on the shared DB still run pre-rename code.
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.candidates ADD CONSTRAINT candidates_status_check CHECK (
                      status::text = ANY (ARRAY[
                        'RESUME_PENDING','DRAFT','ADDED','SHORTLISTED','REJECTED','ON_HOLD','INVITE_SENT','SCHEDULED','DECLINED',
                        'QUALIFIED','DISQUALIFIED','SENT_TO_ONBOARDING',
                        'DOCUMENT_INVITATION_SENT','DOCUMENTS_SUBMITTED','DOCUMENTS_REJECTED','DOCUMENTS_APPROVED',
                        'COMPENSATION_PENDING','COMPENSATION_SUBMITTED','MOVED_TO_OFFER'
                      ]::text[])
                    )
                    """);
            log.info("Ensured recruitment.candidates_status_check includes DOCUMENT_* screening statuses");
            // Undo P_19 interview-stage push: candidate SENT_TO_ONBOARDING belonged only to that flow.
            // Offer-pool onboarding uses candidate_offers.status (kept). Return those rows to QUALIFIED.
            int reverted = jdbcTemplate.update(
                    "UPDATE recruitment.candidates SET status = 'QUALIFIED' WHERE status = 'SENT_TO_ONBOARDING'");
            if (reverted > 0) {
                log.info("Reverted {} candidate(s) SENT_TO_ONBOARDING → QUALIFIED (onboarding is Offer Pool again)",
                        reverted);
            }
        } catch (Exception e) {
            log.warn("Could not refresh candidates_status_check: {}", e.getMessage());
        } finally {
            try {
                jdbcTemplate.execute("SELECT pg_advisory_unlock(" + CANDIDATES_STATUS_LOCK + ")");
            } catch (Exception ignored) {
                // best-effort unlock
            }
        }

        try {
            jdbcTemplate.execute("ALTER TABLE recruitment.candidate_offers DROP CONSTRAINT IF EXISTS candidate_offers_status_check");
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.candidate_offers ADD CONSTRAINT candidate_offers_status_check CHECK (
                      status::text = ANY (ARRAY[
                        'GENERATED','L1_PENDING','L2_PENDING','L3_PENDING','L1_REJECTED','L2_REJECTED','L3_REJECTED',
                        'SENT','ACCEPTED','SENT_TO_ONBOARDING','REJECTED','EXPIRED'
                      ]::text[])
                    )
                    """);
            // Backfill: ACCEPTED + already pushed to HRMS → SENT_TO_ONBOARDING
            jdbcTemplate.execute("""
                    UPDATE recruitment.candidate_offers
                    SET status = 'SENT_TO_ONBOARDING'
                    WHERE status = 'ACCEPTED'
                      AND hrms_onboarding_id IS NOT NULL
                      AND btrim(hrms_onboarding_id) <> ''
                    """);
            log.info("Ensured recruitment.candidate_offers_status_check includes SENT_TO_ONBOARDING");
        } catch (Exception e) {
            log.warn("Could not refresh candidate_offers_status_check: {}", e.getMessage());
        }

        // Interview rounds: add column if missing, backfill 1, then enforce NOT NULL.
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                    ADD COLUMN IF NOT EXISTS round integer
                    """);
            jdbcTemplate.execute("UPDATE recruitment.interview_schedule SET round = 1 WHERE round IS NULL");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ALTER COLUMN round SET DEFAULT 1");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ALTER COLUMN round SET NOT NULL");
            log.info("Ensured recruitment.interview_schedule.round exists and defaults to 1");
        } catch (Exception e) {
            log.warn("Could not ensure interview_schedule.round: {}", e.getMessage());
        }

        // Interview invite Accept/Decline token columns (Hibernate may also add; IF NOT EXISTS is safe).
        try {
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ADD COLUMN IF NOT EXISTS accept_token uuid");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ADD COLUMN IF NOT EXISTS superseded_tokens varchar(4000)");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ADD COLUMN IF NOT EXISTS invite_sent_at timestamp");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_schedule ADD COLUMN IF NOT EXISTS invite_responded_at timestamp");
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS ux_interview_schedule_accept_token
                    ON recruitment.interview_schedule (accept_token)
                    WHERE accept_token IS NOT NULL
                    """);
            log.info("Ensured recruitment.interview_schedule invite token columns");
        } catch (Exception e) {
            log.warn("Could not ensure interview_schedule invite columns: {}", e.getMessage());
        }
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.panel_member_scores
                    ADD COLUMN IF NOT EXISTS round integer
                    """);
            jdbcTemplate.execute("UPDATE recruitment.panel_member_scores SET round = 1 WHERE round IS NULL");
            jdbcTemplate.execute("ALTER TABLE recruitment.panel_member_scores ALTER COLUMN round SET DEFAULT 1");
            jdbcTemplate.execute("ALTER TABLE recruitment.panel_member_scores ALTER COLUMN round SET NOT NULL");
            log.info("Ensured recruitment.panel_member_scores.round exists and defaults to 1");
        } catch (Exception e) {
            log.warn("Could not ensure panel_member_scores.round: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                    ADD COLUMN IF NOT EXISTS round_name varchar(120)
                    """);
            log.info("Ensured recruitment.interview_schedule.round_name exists");
        } catch (Exception e) {
            log.warn("Could not ensure interview_schedule.round_name: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                      ADD COLUMN IF NOT EXISTS interview_mode varchar(16),
                      ADD COLUMN IF NOT EXISTS meeting_link varchar(1024),
                      ADD COLUMN IF NOT EXISTS venue_address varchar(1000),
                      ADD COLUMN IF NOT EXISTS reporting_time time,
                      ADD COLUMN IF NOT EXISTS offline_details varchar(2000)
                    """);
            // Plant_10: backfill every schedule to ONLINE (default virtual).
            jdbcTemplate.execute("""
                    UPDATE recruitment.interview_schedule
                       SET interview_mode = 'ONLINE'
                     WHERE interview_mode IS NULL
                        OR btrim(interview_mode) = ''
                        OR upper(btrim(interview_mode)) NOT IN ('ONLINE', 'OFFLINE', 'ANY')
                    """);
            // Older DBs only allowed ONLINE/OFFLINE — widen CHECK so ANY schedules succeed.
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                    DROP CONSTRAINT IF EXISTS interview_schedule_interview_mode_check
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                    ADD CONSTRAINT interview_schedule_interview_mode_check
                    CHECK (interview_mode IS NULL
                       OR upper(btrim(interview_mode)) IN ('ONLINE', 'OFFLINE', 'ANY'))
                    """);
            log.info("Ensured recruitment.interview_schedule Plant_10 mode columns + ANY check");
        } catch (Exception e) {
            log.warn("Could not ensure interview_schedule mode columns: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS recruitment.interview_round_meta (
                      id uuid PRIMARY KEY,
                      candidate_id uuid NOT NULL,
                      round integer NOT NULL,
                      round_name varchar(120),
                      panel_id uuid,
                      interview_date date,
                      start_time time,
                      end_time time,
                      duration_minutes integer,
                      created_by uuid,
                      created_date timestamp,
                      modified_by uuid,
                      modified_date timestamp,
                      is_active boolean DEFAULT true
                    )
                    """);
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS panel_id uuid");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS interview_date date");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS start_time time");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS end_time time");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS duration_minutes integer");
            jdbcTemplate.execute("ALTER TABLE recruitment.interview_round_meta ADD COLUMN IF NOT EXISTS interview_mode varchar(16)");
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS ux_interview_round_meta_candidate_round
                    ON recruitment.interview_round_meta (candidate_id, round)
                    WHERE is_active = true
                    """);
            // Prefer live schedule when the same candidate+round still matches.
            jdbcTemplate.update("""
                    UPDATE recruitment.interview_round_meta m
                       SET interview_mode = upper(btrim(s.interview_mode))
                      FROM recruitment.interview_schedule s
                     WHERE m.candidate_id = s.candidate_id
                       AND m.round = COALESCE(s.round, 1)
                       AND COALESCE(m.is_active, true) = true
                       AND COALESCE(s.is_active, true) = true
                       AND s.interview_mode IS NOT NULL
                       AND btrim(s.interview_mode) <> ''
                       AND (m.interview_mode IS NULL OR btrim(m.interview_mode) = '')
                    """);
            // Prior rounds (no longer on the live schedule) — default Online so history always has a mode.
            int defaulted = jdbcTemplate.update("""
                    UPDATE recruitment.interview_round_meta
                       SET interview_mode = 'ONLINE'
                     WHERE COALESCE(is_active, true) = true
                       AND (interview_mode IS NULL OR btrim(interview_mode) = '')
                    """);
            if (defaulted > 0) {
                log.info("Defaulted interview_mode=ONLINE on {} interview_round_meta row(s)", defaulted);
            }
            // Seed current live schedules so Panel Management history is not empty after deploy.
            jdbcTemplate.execute("""
                    INSERT INTO recruitment.interview_round_meta (
                      id, candidate_id, round, round_name, panel_id, interview_date,
                      start_time, end_time, duration_minutes, is_active, created_date
                    )
                    SELECT gen_random_uuid(), s.candidate_id, COALESCE(s.round, 1), s.round_name, s.panel_id,
                           s.interview_date, s.start_time, s.end_time, s.duration_minutes, true, NOW()
                    FROM recruitment.interview_schedule s
                    WHERE COALESCE(s.is_active, true) = true
                      AND NOT EXISTS (
                        SELECT 1 FROM recruitment.interview_round_meta m
                        WHERE m.candidate_id = s.candidate_id
                          AND m.round = COALESCE(s.round, 1)
                          AND COALESCE(m.is_active, true) = true
                      )
                    """);
            log.info("Ensured recruitment.interview_round_meta exists (with schedule snapshot columns)");
        } catch (Exception e) {
            log.warn("Could not ensure interview_round_meta: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("ALTER TABLE hr.notifications ADD COLUMN IF NOT EXISTS source_user_id uuid");
            log.info("Ensured hr.notifications.source_user_id exists");
        } catch (Exception e) {
            log.warn("Could not ensure notifications.source_user_id: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("ALTER TABLE recruitment.panel_member_scores ADD COLUMN IF NOT EXISTS competency_json text");
            jdbcTemplate.execute("ALTER TABLE recruitment.panel_member_scores ADD COLUMN IF NOT EXISTS key_observations text");
            log.info("Ensured recruitment.panel_member_scores competency columns");
        } catch (Exception e) {
            log.warn("Could not ensure panel_member_scores competency columns: {}", e.getMessage());
        }

        // Formal (template1) is the only active offer letter. Deactivate Standard + Appointment.
        try {
            jdbcTemplate.update("""
                    UPDATE common.offer_templates
                    SET file_name = 'template1.html', name = 'Formal Offer Letter'
                    WHERE LOWER(COALESCE(name, '')) LIKE '%formal%'
                    """);
            int deactivated = jdbcTemplate.update("""
                    UPDATE common.offer_templates
                    SET is_active = false
                    WHERE COALESCE(is_active, true) = true
                      AND (
                        LOWER(COALESCE(name, '')) LIKE '%standard%'
                        OR LOWER(COALESCE(name, '')) LIKE '%appointment%'
                      )
                    """);
            log.info("Aligned Formal→template1; deactivated Standard/Appointment rows={}", deactivated);
        } catch (Exception e) {
            log.warn("Could not align offer template mapping: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("ALTER TABLE recruitment.job_requisitions ADD COLUMN IF NOT EXISTS department_id uuid");
            jdbcTemplate.execute("ALTER TABLE recruitment.job_requisitions ADD COLUMN IF NOT EXISTS location_id uuid");
            log.info("Ensured recruitment.job_requisitions optional department_id / location_id");
        } catch (Exception e) {
            log.warn("Could not ensure job_requisitions department/location columns: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    ALTER TABLE hr.users
                      ADD COLUMN IF NOT EXISTS location_id uuid,
                      ADD COLUMN IF NOT EXISTS location_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS location_name varchar(255)
                    """);
            log.info("Ensured hr.users location scope columns");
        } catch (Exception e) {
            log.warn("Could not ensure hr.users location columns: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    ALTER TABLE hr.requisition_approvers
                      ADD COLUMN IF NOT EXISTS location_id uuid,
                      ADD COLUMN IF NOT EXISTS location_name varchar(255)
                    """);
            log.info("Ensured hr.requisition_approvers location columns");
        } catch (Exception e) {
            log.warn("Could not ensure approver location columns: {}", e.getMessage());
        }

        // Plant_13 (also run from master fixer): keep recruiter portal self-sufficient on shared DB
        try {
            jdbcTemplate.update("""
                    UPDATE hr.requisition_approvers
                       SET department_id = NULL, department_name = NULL
                     WHERE department_id IS NOT NULL OR department_name IS NOT NULL
                    """);
            jdbcTemplate.update("UPDATE hr.requisition_approvers SET is_generic_l1 = false WHERE is_generic_l1 = true");
            jdbcTemplate.update("""
                    UPDATE hr.requisition_approvers
                       SET l3_lane = 'PLANT', l3_scope = 'BOTH'
                     WHERE approver_role = 'L3'
                       AND (l3_lane IS DISTINCT FROM 'PLANT' OR l3_scope IS DISTINCT FROM 'BOTH'
                            OR l3_lane IS NULL OR l3_scope IS NULL)
                    """);
            log.info("Plant_13 approver slot normalize (recruiter fixer)");
        } catch (Exception e) {
            log.warn("Plant_13 approver normalize skipped: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("ALTER TABLE recruitment.job_requisitions DROP CONSTRAINT IF EXISTS job_requisitions_status_check");
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.job_requisitions ADD CONSTRAINT job_requisitions_status_check CHECK (
                      status::text = ANY (ARRAY[
                        'NEW','L1_PENDING','L2_PENDING','L3_PENDING','APPROVED',
                        'L1_REJECTED','L2_REJECTED','L3_REJECTED','FULFILLED'
                      ]::text[])
                    )
                    """);
            log.info("Ensured job_requisitions_status_check includes L3");
        } catch (Exception e) {
            log.warn("Could not refresh job_requisitions_status_check: {}", e.getMessage());
        }

        ensureScreeningTables();
    }

    /** Screening Pool document packs (Hibernate ddl-auto also creates; IF NOT EXISTS is safe). */
    private void ensureScreeningTables() {
        try {
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS recruitment.candidate_screening_packs (
                      id uuid PRIMARY KEY,
                      candidate_id uuid NOT NULL UNIQUE,
                      position_id uuid NOT NULL,
                      access_token uuid NOT NULL UNIQUE,
                      access_code_hash varchar(200) NOT NULL,
                      requirements_json text NOT NULL,
                      still_employed boolean,
                      review_locked boolean NOT NULL DEFAULT false,
                      moved_further boolean NOT NULL DEFAULT false,
                      invited_at timestamp NOT NULL,
                      submitted_at timestamp,
                      reviewed_at timestamp,
                      reviewed_by uuid,
                      session_token uuid,
                      session_expires_at timestamp,
                      created_by uuid,
                      modified_by uuid,
                      created_date timestamp,
                      modified_date timestamp,
                      is_active boolean DEFAULT true
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE TABLE IF NOT EXISTS recruitment.candidate_screening_documents (
                      id uuid PRIMARY KEY,
                      pack_id uuid NOT NULL,
                      doc_key varchar(64) NOT NULL,
                      slot_index integer NOT NULL DEFAULT 0,
                      blob_url varchar(1000) NOT NULL,
                      original_filename varchar(500),
                      uploaded_at timestamp NOT NULL,
                      created_by uuid,
                      modified_by uuid,
                      created_date timestamp,
                      modified_date timestamp,
                      is_active boolean DEFAULT true
                    )
                    """);
            jdbcTemplate.execute("""
                    CREATE INDEX IF NOT EXISTS ix_screening_docs_pack
                    ON recruitment.candidate_screening_documents (pack_id)
                    """);
            log.info("Ensured recruitment.candidate_screening_packs / documents tables");
        } catch (Exception e) {
            log.warn("Could not ensure screening tables: {}", e.getMessage());
        }
    }
}
