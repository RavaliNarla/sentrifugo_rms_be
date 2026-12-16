package com.sentrifugo.rms.masterportal.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import com.sentrifugo.rms.common.util.MasterCodeUtil;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hibernate ddl-auto=update does not revise Postgres CHECK constraints.
 * Keep candidates_status_check aligned with CandidateStatus (incl. REJECTED).
 */
@Slf4j
@Component
@Order(1)
@RequiredArgsConstructor
public class SchemaConstraintFixer implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    /** Shared with recruiter-portal SchemaConstraintFixer — avoid dual-portal DROP/ADD races. */
    private static final long CANDIDATES_STATUS_LOCK = 874201315L;

    @Override
    public void run(String... args) {
        try {
            jdbcTemplate.execute("SELECT pg_advisory_lock(" + CANDIDATES_STATUS_LOCK + ")");
            jdbcTemplate.execute("ALTER TABLE recruitment.candidates DROP CONSTRAINT IF EXISTS candidates_status_check");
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
                        'QUALIFIED','DISQUALIFIED','SENT_TO_ONBOARDING','COMPENSATION_PENDING','COMPENSATION_SUBMITTED','MOVED_TO_OFFER'
                      ]::text[])
                    )
                    """);
            log.info("Ensured recruitment.candidates_status_check includes SENT_TO_ONBOARDING");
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

        ensureMasterCodes();
        ensureHrmsMasterColumns();
        ensureUserLocationColumns();
        ensureUserPrivilegeColumns();
        ensureApproverLocationColumns();
        ensureApproverRemakeColumns();
        ensureApproverRoleCheck();
        plant13ApproverBackfill();
        ensureInterviewLocationColumns();
        ensureRequisitionStatusCheck();
    }

    /**
     * Plant_13: multi L1/L2, no department/Generic; all L3 → plant BOTH.
     * Also re-stamp requisition approval_location for Corporate creators.
     */
    private void plant13ApproverBackfill() {
        try {
            int clearedDept = jdbcTemplate.update("""
                    UPDATE hr.requisition_approvers
                       SET department_id = NULL,
                           department_name = NULL
                     WHERE department_id IS NOT NULL OR department_name IS NOT NULL
                    """);
            int clearedGeneric = jdbcTemplate.update("""
                    UPDATE hr.requisition_approvers
                       SET is_generic_l1 = false
                     WHERE is_generic_l1 = true
                    """);
            int l3Norm = jdbcTemplate.update("""
                    UPDATE hr.requisition_approvers
                       SET l3_lane = 'PLANT',
                           l3_scope = 'BOTH'
                     WHERE approver_role = 'L3'
                       AND (l3_lane IS DISTINCT FROM 'PLANT' OR l3_scope IS DISTINCT FROM 'BOTH'
                            OR l3_lane IS NULL OR l3_scope IS NULL)
                    """);
            // Corporate-created requisitions: approval_location → Corporate Office
            int stamped = jdbcTemplate.update("""
                    UPDATE recruitment.job_requisitions r
                       SET approval_location_id = corp.id
                      FROM hr.users u,
                           LATERAL (
                             SELECT id FROM common.locations
                              WHERE upper(coalesce(name,'')) LIKE '%CORPORATE%'
                                 OR upper(coalesce(code,'')) = 'CRP'
                              ORDER BY name
                              LIMIT 1
                           ) corp
                     WHERE r.created_by = u.id
                       AND (upper(coalesce(u.location_name,'')) LIKE '%CORPORATE%'
                            OR upper(coalesce(u.location_hrms_id,'')) LIKE '%CRP%')
                       AND (r.approval_location_id IS DISTINCT FROM corp.id)
                    """);
            // Plant-created: approval_location → header location when missing/mismatched
            int plantStamp = jdbcTemplate.update("""
                    UPDATE recruitment.job_requisitions r
                       SET approval_location_id = r.location_id
                      FROM hr.users u
                     WHERE r.created_by = u.id
                       AND NOT (upper(coalesce(u.location_name,'')) LIKE '%CORPORATE%'
                            OR upper(coalesce(u.location_hrms_id,'')) LIKE '%CRP%')
                       AND r.location_id IS NOT NULL
                       AND (r.approval_location_id IS DISTINCT FROM r.location_id)
                    """);
            log.info("Plant_13 approver backfill: clearedDept={} clearedGeneric={} l3Norm={} corpStamp={} plantStamp={}",
                    clearedDept, clearedGeneric, l3Norm, stamped, plantStamp);
        } catch (Exception e) {
            log.warn("Plant_13 approver backfill skipped: {}", e.getMessage());
        }
    }

    /** Privilege remake: L3 is a first-class approver_role (legacy check was L1/L2 only). */
    private void ensureApproverRoleCheck() {
        try {
            jdbcTemplate.execute(
                    "ALTER TABLE hr.requisition_approvers DROP CONSTRAINT IF EXISTS requisition_approvers_approver_role_check");
            jdbcTemplate.execute("""
                    ALTER TABLE hr.requisition_approvers
                      ADD CONSTRAINT requisition_approvers_approver_role_check
                      CHECK (approver_role::text = ANY (ARRAY['L1','L2','L3']::text[]))
                    """);
            log.info("Ensured requisition_approvers_approver_role_check includes L3");
        } catch (Exception e) {
            log.warn("Could not refresh requisition_approvers_approver_role_check: {}", e.getMessage());
        }
    }

    /** Privilege remake: flags + manage-requisitions scopes on hr.users. */
    private void ensureUserPrivilegeColumns() {
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE hr.users
                      ADD COLUMN IF NOT EXISTS priv_manage_users boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_manage_masters boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_manage_requisitions boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_manage_candidates boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_manage_panels boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_interviewer boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS priv_competency_required boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS scope_location_id uuid,
                      ADD COLUMN IF NOT EXISTS scope_location_name varchar(255),
                      ADD COLUMN IF NOT EXISTS scope_department_id uuid,
                      ADD COLUMN IF NOT EXISTS scope_department_name varchar(255),
                      ADD COLUMN IF NOT EXISTS scope_position_title_id uuid,
                      ADD COLUMN IF NOT EXISTS scope_position_title_name varchar(255)
                    """);
            log.info("Ensured hr.users privilege / scope columns");
        } catch (Exception e) {
            log.warn("Could not ensure hr.users privilege columns: {}", e.getMessage());
        }
    }

    /** Privilege remake: dept L1, Generic L1, L3 lane/scope. */
    private void ensureApproverRemakeColumns() {
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE hr.requisition_approvers
                      ADD COLUMN IF NOT EXISTS department_id uuid,
                      ADD COLUMN IF NOT EXISTS department_name varchar(255),
                      ADD COLUMN IF NOT EXISTS is_generic_l1 boolean NOT NULL DEFAULT false,
                      ADD COLUMN IF NOT EXISTS l3_lane varchar(32),
                      ADD COLUMN IF NOT EXISTS l3_scope varchar(32)
                    """);
            log.info("Ensured hr.requisition_approvers remake columns");
        } catch (Exception e) {
            log.warn("Could not ensure approver remake columns: {}", e.getMessage());
        }
    }

    private void ensureInterviewLocationColumns() {
        try {
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                      ADD COLUMN IF NOT EXISTS interview_location_id uuid,
                      ADD COLUMN IF NOT EXISTS interview_location_name varchar(255)
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.interview_schedule
                      ADD COLUMN IF NOT EXISTS interview_mode varchar(16),
                      ADD COLUMN IF NOT EXISTS meeting_link varchar(1024),
                      ADD COLUMN IF NOT EXISTS venue_address varchar(1000),
                      ADD COLUMN IF NOT EXISTS reporting_time time,
                      ADD COLUMN IF NOT EXISTS offline_details varchar(2000)
                    """);
            // Plant_10: backfill blank/invalid modes to ONLINE (default virtual).
            jdbcTemplate.execute("""
                    UPDATE recruitment.interview_schedule
                       SET interview_mode = 'ONLINE'
                     WHERE interview_mode IS NULL
                        OR btrim(interview_mode) = ''
                        OR upper(btrim(interview_mode)) NOT IN ('ONLINE', 'OFFLINE', 'ANY')
                    """);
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
            log.info("Ensured interview_schedule interview_location + Plant_10 mode columns + ANY check");
        } catch (Exception e) {
            log.warn("Could not ensure interview_location/mode columns: {}", e.getMessage());
        }
    }

    /** Plant scope (UAT_24/25): work location mirrored from HRMS BU onto hr.users. */
    private void ensureUserLocationColumns() {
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
    }

    /** UAT_34: L1/L2 slots are per location. */
    private void ensureApproverLocationColumns() {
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
    }

    private void ensureRequisitionStatusCheck() {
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
    }

    /** HRMS sync columns + relax old constraints that conflict with unlinked designations. */
    private void ensureHrmsMasterColumns() {
        try {
            jdbcTemplate.execute("ALTER TABLE common.departments ADD COLUMN IF NOT EXISTS hrms_id varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.locations ADD COLUMN IF NOT EXISTS hrms_id varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.position_titles ADD COLUMN IF NOT EXISTS hrms_id varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.departments ADD COLUMN IF NOT EXISTS hrms_business_unit_ids text");
            jdbcTemplate.execute("ALTER TABLE common.departments ALTER COLUMN code TYPE varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.locations ALTER COLUMN code TYPE varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.locations ALTER COLUMN state_id DROP NOT NULL");
            // Drop trailing ", Country" after a postal-code segment (HRMS used to join country into address).
            int stripped = jdbcTemplate.update("""
                    UPDATE common.locations
                       SET address = regexp_replace(btrim(address), ',\\s*[^,0-9]+\\s*$', '')
                     WHERE address ~ ',\\s*[0-9][^,]*,\\s*[^,0-9]+\\s*$'
                    """);
            if (stripped > 0) {
                log.info("Stripped trailing country from {} location address(es)", stripped);
            }
            // Prefer "state - pincode" over "state, pincode".
            int hyphenated = jdbcTemplate.update("""
                    UPDATE common.locations
                       SET address = regexp_replace(btrim(address), ',\\s*(\\d[\\d\\s-]*)\\s*$', ' - \\1')
                     WHERE address ~ ',\\s*\\d[\\d\\s-]*\\s*$'
                    """);
            if (hyphenated > 0) {
                log.info("Normalized postal separator on {} location address(es)", hyphenated);
            }
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_departments_hrms_id
                    ON common.departments (hrms_id) WHERE hrms_id IS NOT NULL
                    """);
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_locations_hrms_id
                    ON common.locations (hrms_id) WHERE hrms_id IS NOT NULL
                    """);
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_position_titles_hrms_id
                    ON common.position_titles (hrms_id) WHERE hrms_id IS NOT NULL
                    """);
            // Old uniqueness was (name, department_id); designations are global and may share names across links.
            jdbcTemplate.execute("""
                    DO $$
                    DECLARE r record;
                    BEGIN
                      FOR r IN
                        SELECT c.conname
                        FROM pg_constraint c
                        JOIN pg_class t ON c.conrelid = t.oid
                        JOIN pg_namespace n ON t.relnamespace = n.oid
                        WHERE n.nspname = 'common' AND t.relname = 'position_titles'
                          AND c.contype = 'u'
                          AND pg_get_constraintdef(c.oid) ILIKE '%department_id%'
                      LOOP
                        EXECUTE 'ALTER TABLE common.position_titles DROP CONSTRAINT IF EXISTS ' || quote_ident(r.conname);
                      END LOOP;
                    END $$;
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.job_requisitions
                      ADD COLUMN IF NOT EXISTS department_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS department_name varchar(255),
                      ADD COLUMN IF NOT EXISTS location_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS location_name varchar(255)
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.job_positions
                      ADD COLUMN IF NOT EXISTS department_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS department_name varchar(255),
                      ADD COLUMN IF NOT EXISTS location_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS location_name varchar(255),
                      ADD COLUMN IF NOT EXISTS position_title_hrms_id varchar(64),
                      ADD COLUMN IF NOT EXISTS position_title_name varchar(255),
                      ADD COLUMN IF NOT EXISTS hiring_type varchar(32),
                      ADD COLUMN IF NOT EXISTS jd_doc_url varchar(512),
                      ADD COLUMN IF NOT EXISTS min_experience_years integer,
                      ADD COLUMN IF NOT EXISTS max_experience_years integer,
                      ADD COLUMN IF NOT EXISTS min_ctc numeric(12,2),
                      ADD COLUMN IF NOT EXISTS max_ctc numeric(12,2)
                    """);
            jdbcTemplate.execute("""
                    UPDATE recruitment.job_positions
                       SET min_experience_years = experience_years
                     WHERE min_experience_years IS NULL
                       AND experience_years IS NOT NULL
                    """);
            jdbcTemplate.execute("""
                    UPDATE recruitment.job_positions
                       SET hiring_type = 'NEW_POSITION'
                     WHERE hiring_type IS NULL OR btrim(hiring_type) = ''
                    """);
            jdbcTemplate.execute("""
                    ALTER TABLE recruitment.job_positions
                      ADD COLUMN IF NOT EXISTS qualification_groups text
                    """);
            // Plant_01/08: one-time — while legacy edu/spec/cert columns exist, force every
            // position to one group / 10th / SSC, then drop those columns. Later startups
            // only fill blank qualification_groups (never overwrite edited JSON).
            final String tenthGroupsJson =
                    "[{\"educations\":[{\"educationQualificationId\":\"29a6ca74-9afc-4ff3-a0df-30df09d3bcc9\",\"specializationIds\":[],\"certificationIds\":[]}]}]";
            Boolean hasLegacyEdu = jdbcTemplate.queryForObject("""
                    SELECT EXISTS (
                      SELECT 1 FROM information_schema.columns
                       WHERE table_schema = 'recruitment'
                         AND table_name = 'job_positions'
                         AND column_name = 'education_qualification_id'
                    )
                    """, Boolean.class);
            if (Boolean.TRUE.equals(hasLegacyEdu)) {
                jdbcTemplate.update(
                        "UPDATE recruitment.job_positions SET qualification_groups = ?",
                        tenthGroupsJson);
                jdbcTemplate.execute("""
                        ALTER TABLE recruitment.job_positions
                          DROP COLUMN IF EXISTS education_qualification_id,
                          DROP COLUMN IF EXISTS specialization_id,
                          DROP COLUMN IF EXISTS certification_id
                        """);
            }
            jdbcTemplate.update("""
                    UPDATE recruitment.job_positions
                       SET qualification_groups = ?
                     WHERE qualification_groups IS NULL
                        OR btrim(qualification_groups) = ''
                        OR btrim(qualification_groups) = 'null'
                        OR btrim(qualification_groups) = '[]'
                    """, tenthGroupsJson);
            jdbcTemplate.execute("""
                    ALTER TABLE common.position_titles
                      ADD COLUMN IF NOT EXISTS jd_doc_url varchar(512),
                      ADD COLUMN IF NOT EXISTS maximum_experience_years integer
                    """);
            log.info("Ensured HRMS master sync columns and relaxed position_titles uniqueness");
        } catch (Exception e) {
            log.warn("Could not ensure HRMS master columns: {}", e.getMessage());
        }
    }

    /** Ensure department/location code columns exist (variable length from HRMS) and backfill blanks. */
    private void ensureMasterCodes() {
        try {
            jdbcTemplate.execute("ALTER TABLE common.departments ADD COLUMN IF NOT EXISTS code varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.locations ADD COLUMN IF NOT EXISTS code varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.departments ALTER COLUMN code TYPE varchar(64)");
            jdbcTemplate.execute("ALTER TABLE common.locations ALTER COLUMN code TYPE varchar(64)");
        } catch (Exception e) {
            log.warn("Could not add master code columns: {}", e.getMessage());
            return;
        }

        try {
            backfillCodes("common.departments");
            backfillCodes("common.locations");
        } catch (Exception e) {
            log.warn("Could not backfill master codes: {}", e.getMessage());
        }

        try {
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_departments_code
                    ON common.departments (upper(code)) WHERE code IS NOT NULL
                    """);
            jdbcTemplate.execute("""
                    CREATE UNIQUE INDEX IF NOT EXISTS uq_locations_code
                    ON common.locations (upper(code)) WHERE code IS NOT NULL
                    """);
        } catch (Exception e) {
            log.warn("Could not ensure master code unique indexes: {}", e.getMessage());
        }
    }

    private void backfillCodes(String table) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, name, code FROM " + table + " ORDER BY created_date NULLS LAST, name");
        Set<String> used = new HashSet<>();
        for (Map<String, Object> row : rows) {
            Object existing = row.get("code");
            if (existing != null && !existing.toString().isBlank()) {
                used.add(existing.toString().trim().toUpperCase(Locale.ROOT));
            }
        }
        int updated = 0;
        for (Map<String, Object> row : rows) {
            Object existing = row.get("code");
            if (existing != null && !existing.toString().isBlank()) {
                continue;
            }
            String name = row.get("name") != null ? row.get("name").toString() : "";
            String code = MasterCodeUtil.suggestFromName(name, used);
            used.add(code);
            jdbcTemplate.update("UPDATE " + table + " SET code = ? WHERE id = ?", code, row.get("id"));
            updated++;
        }
        if (updated > 0) {
            log.info("Backfilled {} code(s) on {}", updated, table);
        }
    }
}
