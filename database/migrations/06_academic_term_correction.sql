-- =============================================================================
-- EduCore Migration 06: Academic Term (ODD/EVEN) & Academic Year Progression
-- =============================================================================
-- PURPOSE:
--   Safely migrates an existing Oracle EDUCORE (or EDUCORE_VERIFY) schema that
--   was seeded with hardcoded 'ODD' terms for semesters 1..8 so that:
--     1. Odd semesters (1,3,5,7) have term = 'ODD' and even semesters (2,4,6,8)
--        have term = 'EVEN'.
--     2. Single-step seed-style COMPLETED enrollments for EVEN semesters (2,4,6)
--        that share the same academic_year as a student's ACTIVE ODD semester
--        (3,5,7) are remapped to the immediately preceding consecutive academic
--        year (e.g., 2025-2026 EVEN) without modifying enrollment_id, dates,
--        or status, and without inventing admission years.
--     3. Complete multi-semester enrollment histories are validated across every
--        student; any ambiguous or inconsistent multi-row history aborts with
--        ROLLBACK before commit for manual DBA review.
--     4. Every eligible current ACTIVE semester (semester_number < 8) across all
--        academic batches has its required next promotion target semester created
--        idempotently (e.g., Sem 2 2026-2027 EVEN -> Sem 3 2027-2028 ODD for ECE001).
--     5. Explicit pre-commit assertions verify all 9 integrity invariants before
--        COMMIT; idempotent CHECK constraints are added ONLY AFTER COMMIT so
--        Oracle DDL implicit commits cannot commit half-migrated state.
--
-- DATA PRESERVATION GUARANTEES:
--   * Preserves ALL rows in departments, students, users (including password_hash),
--     enrollments (same enrollment_id, enrollment_date, status), and audit_log.
--   * Never drops or truncates tables. Never disables foreign key constraints.
--   * Safe to re-run (idempotent): creates no duplicate semesters and skips
--     constraints that already exist in user_constraints.
--
-- =============================================================================
-- WINDOWS POWERSHELL BACKUP & ISOLATED RECOVERY GUIDE (DOCKER: educore-oracle)
-- =============================================================================
-- IMPORTANT: NEVER pass database passwords on the command line (CLI arguments
-- appear in process lists and PowerShell history). Use interactive prompts.
--
-- STEP 1 — Verify Data Pump directory and privileges (connect interactively):
--   docker exec -it educore-oracle sqlplus EDUCORE@//localhost:1521/FREEPDB1
--   SQL> SELECT directory_name, directory_path FROM all_directories
--        WHERE directory_name = 'DATA_PUMP_DIR';
--   SQL> SELECT privilege FROM user_tab_privs
--        WHERE table_name = 'DATA_PUMP_DIR';
--   (Requires READ and WRITE on DATA_PUMP_DIR, plus DATAPUMP_EXP_FULL_DATABASE
--    or schema-level export privileges.)
--
-- STEP 2 — Take a uniquely named backup (never overwrites previous backups):
--   $ts = Get-Date -Format "yyyyMMdd_HHmmss"
--   $dmp = "educore_pre_mig06_$ts.dmp"
--   $log = "educore_pre_mig06_$ts.log"
--   docker exec -it educore-oracle expdp "EDUCORE@//localhost:1521/FREEPDB1" `
--     directory=DATA_PUMP_DIR schemas=EDUCORE dumpfile=$dmp logfile=$log
--   (Enter the EDUCORE password interactively when prompted by expdp.)
--
-- STEP 3 — Verify backup file and export log before running any migration:
--   docker exec educore-oracle sh -lc "ls -lh /opt/oracle/admin/FREE/dpdump/$dmp"
--   docker exec educore-oracle sh -lc "tail -n 20 /opt/oracle/admin/FREE/dpdump/$log"
--   (Confirm non-zero .dmp file size and 'successfully completed' in the log.)
--
-- STEP 4 — Restore into an ISOLATED verification schema FIRST (non-destructive):
--   Create a fresh empty EDUCORE_VERIFY schema, then import with REMAP_SCHEMA:
--   docker exec -it educore-oracle impdp "SYSTEM@//localhost:1521/FREEPDB1" `
--     directory=DATA_PUMP_DIR dumpfile=$dmp `
--     logfile="verify_restore_$ts.log" `
--     remap_schema=EDUCORE:EDUCORE_VERIFY
--   Test this migration script + database/05_promotion_procedure.sql inside
--   EDUCORE_VERIFY first, and run all verification suites before touching EDUCORE.
--
-- STEP 5 — Live recovery (ONLY if live EDUCORE ever requires restore):
--   Do NOT run destructive overwrite imports blindly. First verify the isolated
--   EDUCORE_VERIFY restore from Step 4, stop the EduCore Swing app, export any
--   post-incident state to a separate dump file, and then perform a controlled
--   schema restore under DBA supervision.
-- =============================================================================

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

PROMPT === PRE-MIGRATION SNAPSHOT (READ-ONLY) ===
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

SELECT
    (SELECT COUNT(*) FROM departments) AS dept_cnt,
    (SELECT COUNT(*) FROM students)    AS student_cnt,
    (SELECT COUNT(*) FROM semesters)   AS sem_cnt,
    (SELECT COUNT(*) FROM enrollments) AS enr_cnt,
    (SELECT COUNT(*) FROM users)       AS user_cnt,
    (SELECT COUNT(*) FROM audit_log)   AS audit_cnt
FROM dual;

SELECT semester_id, semester_number, academic_year, term
FROM semesters
ORDER BY academic_year DESC, semester_number ASC, term ASC;

-- =============================================================================
-- PHASE A: TRANSACTIONAL PRE-CHECKS, DML MIGRATION & PRE-COMMIT ASSERTIONS
--          (NO DDL IN THIS BLOCK — FULL ROLLBACK ON ANY ERROR)
-- =============================================================================
DECLARE
    TYPE t_enr_rec IS RECORD (
        student_id      enrollments.student_id%TYPE,
        semester_id     enrollments.semester_id%TYPE,
        enrollment_date enrollments.enrollment_date%TYPE,
        status          enrollments.status%TYPE
    );
    TYPE t_enr_map     IS TABLE OF t_enr_rec INDEX BY PLS_INTEGER;
    TYPE t_hash_map    IS TABLE OF VARCHAR2(64) INDEX BY PLS_INTEGER;
    TYPE t_flag_map    IS TABLE OF BOOLEAN INDEX BY PLS_INTEGER;

    v_enr_snap         t_enr_map;
    v_stu_snap         t_hash_map;
    v_usr_snap         t_hash_map;
    v_aud_snap         t_hash_map;
    v_allowed_remaps   t_flag_map;

    v_pre_students         NUMBER := 0;
    v_pre_enrollments      NUMBER := 0;
    v_pre_users            NUMBER := 0;
    v_pre_audit            NUMBER := 0;

    v_post_students        NUMBER := 0;
    v_post_enrollments     NUMBER := 0;
    v_post_users           NUMBER := 0;
    v_post_audit           NUMBER := 0;
    v_cur_hash             VARCHAR2(64);

    v_invalid_year_cnt     NUMBER;
    v_invalid_parity_cnt   NUMBER;
    v_dup_sem_cnt          NUMBER;
    v_dup_active_cnt       NUMBER;
    v_ambiguous_cnt        NUMBER;
    v_bad_history_cnt      NUMBER;
    v_missing_target_cnt   NUMBER;
    v_conflict_cnt         NUMBER;

    v_target_sem_id        semesters.semester_id%TYPE;
    v_expected_term        VARCHAR2(12);
    v_prev_year            VARCHAR2(9);
    v_next_sem_num         NUMBER;
    v_next_term            VARCHAR2(12);
    v_next_year            VARCHAR2(9);
    v_start_year           NUMBER;

    v_fixed_sems           NUMBER := 0;
    v_merged_dups          NUMBER := 0;
    v_remapped_enrs        NUMBER := 0;
    v_created_targets      NUMBER := 0;
BEGIN
    -- Capture record-level pre-DML snapshots (never prints credentials or hashes)
    FOR s IN (
        SELECT student_id,
               RAWTOHEX(STANDARD_HASH(
                   register_number || '|' || student_name || '|' || email || '|' ||
                   NVL(phone, '~') || '|' || NVL(TO_CHAR(date_of_birth, 'YYYY-MM-DD'), '~') || '|' ||
                   department_id || '|' || status,
                   'SHA256'
               )) AS row_hash
        FROM students
    ) LOOP
        v_stu_snap(s.student_id) := s.row_hash;
        v_pre_students := v_pre_students + 1;
    END LOOP;

    FOR e IN (
        SELECT enrollment_id, student_id, semester_id, enrollment_date, status
        FROM enrollments
    ) LOOP
        v_enr_snap(e.enrollment_id).student_id      := e.student_id;
        v_enr_snap(e.enrollment_id).semester_id     := e.semester_id;
        v_enr_snap(e.enrollment_id).enrollment_date := e.enrollment_date;
        v_enr_snap(e.enrollment_id).status          := e.status;
        v_pre_enrollments := v_pre_enrollments + 1;
    END LOOP;

    FOR u IN (
        SELECT user_id,
               RAWTOHEX(STANDARD_HASH(username || '|' || password_hash || '|' || user_role, 'SHA256')) AS row_hash
        FROM users
    ) LOOP
        v_usr_snap(u.user_id) := u.row_hash;
        v_pre_users := v_pre_users + 1;
    END LOOP;

    FOR a IN (
        SELECT log_id,
               RAWTOHEX(STANDARD_HASH(
                   user_id || '|' || action_type || '|' || table_name || '|' ||
                   record_id || '|' || TO_CHAR(action_time, 'YYYY-MM-DD HH24:MI:SS.FF9'),
                   'SHA256'
               )) AS row_hash
        FROM audit_log
    ) LOOP
        v_aud_snap(a.log_id) := a.row_hash;
        v_pre_audit := v_pre_audit + 1;
    END LOOP;

    -- 1. Abort immediately if any semester has an invalid or non-consecutive academic_year
    --    (never silently invent or guess academic years)
    SELECT COUNT(*)
    INTO v_invalid_year_cnt
    FROM semesters
    WHERE NOT REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
       OR TO_NUMBER(SUBSTR(academic_year, 6, 4)) <> TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1;

    IF v_invalid_year_cnt > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20091,
            'Migration aborted: found ' || v_invalid_year_cnt ||
            ' semester(s) with invalid or non-consecutive academic_year. Manual correction required.'
        );
    END IF;

    -- 2. Correct invalid ODD/EVEN term values on semesters (handling duplicate target rows safely)
    FOR r IN (
        SELECT semester_id, semester_number, academic_year, term
        FROM semesters
        WHERE NOT (
            (MOD(semester_number, 2) = 1 AND term = 'ODD')
         OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
        )
        ORDER BY semester_id
    ) LOOP
        v_expected_term := CASE WHEN MOD(r.semester_number, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;

        BEGIN
            SELECT semester_id
            INTO v_target_sem_id
            FROM semesters
            WHERE semester_number = r.semester_number
              AND academic_year = r.academic_year
              AND term = v_expected_term
              AND semester_id <> r.semester_id;
        EXCEPTION
            WHEN NO_DATA_FOUND THEN
                v_target_sem_id := NULL;
        END;

        IF v_target_sem_id IS NULL THEN
            UPDATE semesters
            SET term = v_expected_term
            WHERE semester_id = r.semester_id;
            v_fixed_sems := v_fixed_sems + 1;
        ELSE
            SELECT COUNT(*)
            INTO v_conflict_cnt
            FROM enrollments e_bad
            JOIN enrollments e_good
              ON e_good.student_id = e_bad.student_id
             AND e_good.semester_id = v_target_sem_id
            WHERE e_bad.semester_id = r.semester_id;

            IF v_conflict_cnt > 0 THEN
                RAISE_APPLICATION_ERROR(
                    -20092,
                    'Migration aborted: ' || v_conflict_cnt || ' student(s) have enrollments in both invalid semester_id=' ||
                    r.semester_id || ' and valid semester_id=' || v_target_sem_id || '. Resolve manually.'
                );
            END IF;

            FOR rem IN (SELECT enrollment_id FROM enrollments WHERE semester_id = r.semester_id) LOOP
                v_allowed_remaps(rem.enrollment_id) := TRUE;
            END LOOP;

            UPDATE enrollments
            SET semester_id = v_target_sem_id
            WHERE semester_id = r.semester_id;

            DELETE FROM semesters
            WHERE semester_id = r.semester_id;

            v_merged_dups := v_merged_dups + 1;
        END IF;
    END LOOP;

    -- 3. Detect ambiguous multi-semester historical chains BEFORE remapping:
    --    Only a deterministic single-COMPLETED-row seed pattern (1 COMPLETED row for active-1
    --    sharing the same academic_year as an ACTIVE odd semester 3/5/7) is auto-remapped.
    --    If any student has >1 COMPLETED row AND any same-year EVEN->ODD anomaly, abort for DBA review.
    SELECT COUNT(*)
    INTO v_ambiguous_cnt
    FROM (
        SELECT e_act.student_id
        FROM enrollments e_act
        JOIN semesters s_act ON s_act.semester_id = e_act.semester_id
        JOIN enrollments e_prev ON e_prev.student_id = e_act.student_id AND e_prev.status = 'COMPLETED'
        JOIN semesters s_prev ON s_prev.semester_id = e_prev.semester_id
        WHERE e_act.status = 'ACTIVE'
          AND MOD(s_act.semester_number, 2) = 1
          AND s_act.semester_number > 1
          AND s_prev.semester_number = s_act.semester_number - 1
          AND s_prev.academic_year = s_act.academic_year
          AND (
              SELECT COUNT(*)
              FROM enrollments e_all
              WHERE e_all.student_id = e_act.student_id
                AND e_all.status = 'COMPLETED'
          ) > 1
        GROUP BY e_act.student_id
    );

    IF v_ambiguous_cnt > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20093,
            'Migration aborted: detected ' || v_ambiguous_cnt ||
            ' student(s) with multi-row COMPLETED history containing same-year EVEN->ODD transitions. ' ||
            'Refusing to invent admission years; resolve manually.'
        );
    END IF;

    -- 4. Remap deterministic single-COMPLETED-row seed-style EVEN enrollments (2,4,6) sharing
    --    the same academic_year as the student's ACTIVE ODD enrollment (3,5,7) into (start_year-1)-(start_year) EVEN.
    --    Preserves enrollment_id, student_id, enrollment_date, and status.
    FOR h IN (
        SELECT
            e_prev.enrollment_id,
            e_prev.student_id,
            s_prev.semester_number AS prev_sem_num,
            s_act.academic_year    AS act_acad_year
        FROM enrollments e_act
        JOIN semesters s_act ON s_act.semester_id = e_act.semester_id
        JOIN enrollments e_prev ON e_prev.student_id = e_act.student_id AND e_prev.status = 'COMPLETED'
        JOIN semesters s_prev ON s_prev.semester_id = e_prev.semester_id
        WHERE e_act.status = 'ACTIVE'
          AND MOD(s_act.semester_number, 2) = 1
          AND s_act.semester_number > 1
          AND s_prev.semester_number = s_act.semester_number - 1
          AND s_prev.academic_year = s_act.academic_year
        ORDER BY e_prev.enrollment_id
    ) LOOP
        v_start_year := TO_NUMBER(SUBSTR(h.act_acad_year, 1, 4));
        v_prev_year  := TO_CHAR(v_start_year - 1) || '-' || TO_CHAR(v_start_year);

        BEGIN
            SELECT semester_id
            INTO v_target_sem_id
            FROM semesters
            WHERE semester_number = h.prev_sem_num
              AND academic_year = v_prev_year
              AND term = 'EVEN';
        EXCEPTION
            WHEN NO_DATA_FOUND THEN
                INSERT INTO semesters (semester_number, academic_year, term)
                VALUES (h.prev_sem_num, v_prev_year, 'EVEN')
                RETURNING semester_id INTO v_target_sem_id;
        END;

        SELECT COUNT(*)
        INTO v_conflict_cnt
        FROM enrollments
        WHERE student_id = h.student_id
          AND semester_id = v_target_sem_id
          AND enrollment_id <> h.enrollment_id;

        IF v_conflict_cnt > 0 THEN
            RAISE_APPLICATION_ERROR(
                -20094,
                'Migration aborted: student_id=' || h.student_id ||
                ' already has an enrollment in target prior semester_id=' || v_target_sem_id || '.'
            );
        END IF;

        v_allowed_remaps(h.enrollment_id) := TRUE;

        UPDATE enrollments
        SET semester_id = v_target_sem_id
        WHERE enrollment_id = h.enrollment_id;

        v_remapped_enrs := v_remapped_enrs + 1;
    END LOOP;

    -- 5. Ensure every eligible current ACTIVE semester (semester_number < 8) across ALL
    --    academic batches has its required next promotion target semester available.
    --    Example: ECE001 in Sem 2 (2026-2027 EVEN) -> ensures Sem 3 (2027-2028 ODD) exists.
    FOR act IN (
        SELECT DISTINCT
            s.semester_number,
            s.academic_year
        FROM enrollments e
        JOIN semesters s ON s.semester_id = e.semester_id
        WHERE e.status = 'ACTIVE'
          AND s.semester_number < 8
        ORDER BY s.academic_year, s.semester_number
    ) LOOP
        v_next_sem_num := act.semester_number + 1;
        v_next_term    := CASE WHEN MOD(v_next_sem_num, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
        v_start_year   := TO_NUMBER(SUBSTR(act.academic_year, 1, 4));
        IF MOD(act.semester_number, 2) = 1 THEN
            v_next_year := act.academic_year;
        ELSE
            v_next_year := TO_CHAR(v_start_year + 1) || '-' || TO_CHAR(v_start_year + 2);
        END IF;

        SELECT COUNT(*)
        INTO v_conflict_cnt
        FROM semesters
        WHERE semester_number = v_next_sem_num
          AND academic_year = v_next_year
          AND term = v_next_term;

        IF v_conflict_cnt = 0 THEN
            INSERT INTO semesters (semester_number, academic_year, term)
            VALUES (v_next_sem_num, v_next_year, v_next_term);
            v_created_targets := v_created_targets + 1;
        END IF;
    END LOOP;

    -- 6. Validate COMPLETE CHRONOLOGICAL historical enrollment consistency across ALL students.
    --    Ordered strictly by enrollment_date ASC, enrollment_id ASC (first recorded semester
    --    need not be Semester 1; legitimate incomplete early histories are preserved).
    --    Detects: skipped semesters, backward transitions, duplicate semester progression,
    --    wrong ODD->EVEN year, wrong EVEN->ODD year, and ACTIVE preceding COMPLETED.
    SELECT COUNT(*)
    INTO v_bad_history_cnt
    FROM (
        WITH ordered_hist AS (
            SELECT
                e.student_id,
                e.status,
                s.semester_number,
                TO_NUMBER(SUBSTR(s.academic_year, 1, 4)) AS start_yr,
                LAG(s.semester_number) OVER (
                    PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
                ) AS prev_sem,
                LAG(TO_NUMBER(SUBSTR(s.academic_year, 1, 4))) OVER (
                    PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
                ) AS prev_yr,
                LAG(e.status) OVER (
                    PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
                ) AS prev_status
            FROM enrollments e
            JOIN semesters s ON s.semester_id = e.semester_id
            WHERE e.status IN ('COMPLETED', 'ACTIVE')
        )
        SELECT student_id
        FROM ordered_hist
        WHERE prev_sem IS NOT NULL
          AND (
              semester_number <> prev_sem + 1
              OR prev_status = 'ACTIVE'
              OR (MOD(prev_sem, 2) = 1 AND start_yr <> prev_yr)
              OR (MOD(prev_sem, 2) = 0 AND start_yr <> prev_yr + 1)
          )
    );

    IF v_bad_history_cnt > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20095,
            'Migration aborted: ' || v_bad_history_cnt ||
            ' chronological enrollment transition(s) violate sequential semester/academic-year progression ' ||
            '(skipped, backward, duplicate, or invalid year transition). Manual DBA review required.'
        );
    END IF;

    -- 7. EXPLICIT RECORD-LEVEL PRE-COMMIT INTEGRITY ASSERTIONS (MUST PASS BEFORE COMMIT)
    -- 7a. Verify every student record is byte-for-byte preserved
    FOR s IN (
        SELECT student_id,
               RAWTOHEX(STANDARD_HASH(
                   register_number || '|' || student_name || '|' || email || '|' ||
                   NVL(phone, '~') || '|' || NVL(TO_CHAR(date_of_birth, 'YYYY-MM-DD'), '~') || '|' ||
                   department_id || '|' || status,
                   'SHA256'
               )) AS row_hash
        FROM students
    ) LOOP
        v_post_students := v_post_students + 1;
        IF NOT v_stu_snap.EXISTS(s.student_id) OR v_stu_snap(s.student_id) <> s.row_hash THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: student record modified or added (student_id=' || s.student_id || ').');
        END IF;
    END LOOP;
    IF v_post_students <> v_pre_students THEN
        RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: student record count changed.');
    END IF;

    -- 7b. Verify every enrollment preserves enrollment_id, student_id, enrollment_date, status,
    --     and only explicitly remapped rows changed semester_id
    FOR e IN (
        SELECT enrollment_id, student_id, semester_id, enrollment_date, status
        FROM enrollments
    ) LOOP
        v_post_enrollments := v_post_enrollments + 1;
        IF NOT v_enr_snap.EXISTS(e.enrollment_id) THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: unexpected enrollment_id=' || e.enrollment_id || '.');
        END IF;
        IF v_enr_snap(e.enrollment_id).student_id <> e.student_id
           OR v_enr_snap(e.enrollment_id).enrollment_date <> e.enrollment_date
           OR v_enr_snap(e.enrollment_id).status <> e.status THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: enrollment attributes altered (enrollment_id=' || e.enrollment_id || ').');
        END IF;
        IF v_enr_snap(e.enrollment_id).semester_id <> e.semester_id
           AND NOT v_allowed_remaps.EXISTS(e.enrollment_id) THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: unapproved semester_id change (enrollment_id=' || e.enrollment_id || ').');
        END IF;
    END LOOP;
    IF v_post_enrollments <> v_pre_enrollments THEN
        RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: enrollment record count changed.');
    END IF;

    -- 7c. Verify every user record and credential hash is preserved (without printing credentials)
    FOR u IN (
        SELECT user_id,
               RAWTOHEX(STANDARD_HASH(username || '|' || password_hash || '|' || user_role, 'SHA256')) AS row_hash
        FROM users
    ) LOOP
        v_post_users := v_post_users + 1;
        IF NOT v_usr_snap.EXISTS(u.user_id) OR v_usr_snap(u.user_id) <> u.row_hash THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: user record modified or added (user_id=' || u.user_id || ').');
        END IF;
    END LOOP;
    IF v_post_users <> v_pre_users THEN
        RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: user record count changed.');
    END IF;

    -- 7d. Verify every audit_log record is preserved
    FOR a IN (
        SELECT log_id,
               RAWTOHEX(STANDARD_HASH(
                   user_id || '|' || action_type || '|' || table_name || '|' ||
                   record_id || '|' || TO_CHAR(action_time, 'YYYY-MM-DD HH24:MI:SS.FF9'),
                   'SHA256'
               )) AS row_hash
        FROM audit_log
    ) LOOP
        v_post_audit := v_post_audit + 1;
        IF NOT v_aud_snap.EXISTS(a.log_id) OR v_aud_snap(a.log_id) <> a.row_hash THEN
            RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: audit_log record modified or added (log_id=' || a.log_id || ').');
        END IF;
    END LOOP;
    IF v_post_audit <> v_pre_audit THEN
        RAISE_APPLICATION_ERROR(-20096, 'Pre-commit assertion failed: audit_log record count changed.');
    END IF;

    SELECT COUNT(*)
    INTO v_dup_sem_cnt
    FROM (
        SELECT semester_number, academic_year, UPPER(term)
        FROM semesters
        GROUP BY semester_number, academic_year, UPPER(term)
        HAVING COUNT(*) > 1
    );

    SELECT COUNT(*)
    INTO v_invalid_parity_cnt
    FROM semesters
    WHERE NOT (
        (MOD(semester_number, 2) = 1 AND term = 'ODD')
     OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
    );

    SELECT COUNT(*)
    INTO v_dup_active_cnt
    FROM (
        SELECT student_id
        FROM enrollments
        WHERE status = 'ACTIVE'
        GROUP BY student_id
        HAVING COUNT(*) > 1
    );

    SELECT COUNT(*)
    INTO v_missing_target_cnt
    FROM (
        SELECT DISTINCT s.semester_number, s.academic_year
        FROM enrollments e
        JOIN semesters s ON s.semester_id = e.semester_id
        WHERE e.status = 'ACTIVE'
          AND s.semester_number < 8
    ) req
    WHERE NOT EXISTS (
        SELECT 1
        FROM semesters t
        WHERE t.semester_number = req.semester_number + 1
          AND t.term = CASE WHEN MOD(req.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
          AND t.academic_year = CASE
              WHEN MOD(req.semester_number, 2) = 1 THEN req.academic_year
              ELSE TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 1) || '-' ||
                   TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 2)
          END
    );

    IF v_dup_sem_cnt > 0 OR v_invalid_parity_cnt > 0 OR v_dup_active_cnt > 0 OR v_missing_target_cnt > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20097,
            'Pre-commit assertion failed: dup_sems=' || v_dup_sem_cnt ||
            ', invalid_parity=' || v_invalid_parity_cnt ||
            ', dup_active=' || v_dup_active_cnt ||
            ', missing_targets=' || v_missing_target_cnt
        );
    END IF;

    COMMIT;
    DBMS_OUTPUT.PUT_LINE(
        'DML Phase Committed Safely: fixed_semesters=' || v_fixed_sems ||
        ', merged_duplicates=' || v_merged_dups ||
        ', remapped_prior_enrollments=' || v_remapped_enrs ||
        ', created_future_targets=' || v_created_targets
    );
END;
/

-- =============================================================================
-- PHASE B: IDEMPOTENT DDL CONSTRAINTS (EXECUTED ONLY AFTER DML COMMITS)
-- =============================================================================
DECLARE
    v_exists NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_exists
    FROM user_constraints
    WHERE table_name = 'SEMESTERS'
      AND constraint_name = 'CHK_SEMESTERS_TERM_PARITY';

    IF v_exists = 0 THEN
        EXECUTE IMMEDIATE '
            ALTER TABLE semesters ADD CONSTRAINT chk_semesters_term_parity CHECK (
                (MOD(semester_number, 2) = 1 AND term = ''ODD'')
                OR (MOD(semester_number, 2) = 0 AND term = ''EVEN'')
            )';
        DBMS_OUTPUT.PUT_LINE('Added constraint CHK_SEMESTERS_TERM_PARITY.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Constraint CHK_SEMESTERS_TERM_PARITY already exists (skipped).');
    END IF;

    SELECT COUNT(*) INTO v_exists
    FROM user_constraints
    WHERE table_name = 'SEMESTERS'
      AND constraint_name = 'CHK_SEMESTERS_ACADEMIC_YEAR';

    IF v_exists = 0 THEN
        EXECUTE IMMEDIATE '
            ALTER TABLE semesters ADD CONSTRAINT chk_semesters_academic_year CHECK (
                REGEXP_LIKE(academic_year, ''^[0-9]{4}-[0-9]{4}$'')
                AND TO_NUMBER(SUBSTR(academic_year, 6, 4)) = TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1
            )';
        DBMS_OUTPUT.PUT_LINE('Added constraint CHK_SEMESTERS_ACADEMIC_YEAR.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Constraint CHK_SEMESTERS_ACADEMIC_YEAR already exists (skipped).');
    END IF;
END;
/

-- =============================================================================
-- PHASE C: POST-MIGRATION VERIFICATION (READ-ONLY)
-- =============================================================================
PROMPT === POST-MIGRATION COUNTS (MUST MATCH PRE-MIGRATION STUDENTS/ENROLLMENTS/USERS/AUDIT) ===
SELECT
    (SELECT COUNT(*) FROM departments) AS dept_cnt,
    (SELECT COUNT(*) FROM students)    AS student_cnt,
    (SELECT COUNT(*) FROM semesters)   AS sem_cnt,
    (SELECT COUNT(*) FROM enrollments) AS enr_cnt,
    (SELECT COUNT(*) FROM users)       AS user_cnt,
    (SELECT COUNT(*) FROM audit_log)   AS audit_cnt
FROM dual;

PROMPT === POST-MIGRATION INVALID SEMESTER ROWS (MUST BE 0) ===
SELECT COUNT(*) AS invalid_semester_rows
FROM semesters
WHERE NOT (
        (MOD(semester_number, 2) = 1 AND term = 'ODD')
     OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
      )
   OR NOT REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
   OR TO_NUMBER(SUBSTR(academic_year, 6, 4)) <> TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1;

PROMPT === POST-MIGRATION MISSING PROMOTION TARGETS FOR ACTIVE STUDENTS < SEM 8 (MUST BE 0) ===
SELECT COUNT(*) AS missing_promotion_targets
FROM (
    SELECT DISTINCT s.semester_number, s.academic_year
    FROM enrollments e
    JOIN semesters s ON s.semester_id = e.semester_id
    WHERE e.status = 'ACTIVE'
      AND s.semester_number < 8
) req
WHERE NOT EXISTS (
    SELECT 1
    FROM semesters t
    WHERE t.semester_number = req.semester_number + 1
      AND t.term = CASE WHEN MOD(req.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
      AND t.academic_year = CASE
          WHEN MOD(req.semester_number, 2) = 1 THEN req.academic_year
          ELSE TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 1) || '-' ||
               TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 2)
      END
);

PROMPT === POST-MIGRATION ACTIVE-PER-STUDENT CHECK (MUST BE 0 ROWS) ===
SELECT student_id, COUNT(*) AS active_count
FROM enrollments
WHERE status = 'ACTIVE'
GROUP BY student_id
HAVING COUNT(*) > 1;

PROMPT === POST-MIGRATION SEMESTERS TABLE ===
SELECT semester_id, semester_number, academic_year, term
FROM semesters
ORDER BY academic_year DESC, semester_number ASC, term ASC;

PROMPT === REMINDER: Re-run database/05_promotion_procedure.sql after this migration ===
