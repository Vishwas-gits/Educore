-- =============================================================================
-- SQL Test 15: Record-Level SHA-256 Migration Preservation Verification
-- Usage:
--   1. Before running migrations 07-09 on a disposable legacy clone, run this
--      script with mode = CAPTURE (creates temporary table TMP_MIG_SNAPSHOT).
--   2. Run migrations 07, 08, 09, 04, 05 (and re-run 07-09 for idempotency).
--   3. Verify every single legacy row (student_id, register_number, student_name,
--      email, department_id, enrollment_id, enrollment_date, status, user_id,
--      username, password_hash digest, audit_log, semesters, departments) matches
--      byte-for-byte without printing any password hashes!
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

CREATE OR REPLACE PROCEDURE verify_legacy_preservation(p_mode IN VARCHAR2) IS
    v_cnt NUMBER;
    v_missing NUMBER;
    v_altered NUMBER;
    v_extra   NUMBER;
BEGIN
    IF UPPER(p_mode) = 'CAPTURE' THEN
        SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'TMP_MIG_SNAPSHOT';
        IF v_cnt > 0 THEN
            EXECUTE IMMEDIATE 'DROP TABLE tmp_mig_snapshot';
        END IF;
        EXECUTE IMMEDIATE '
            CREATE TABLE tmp_mig_snapshot (
                entity_type VARCHAR2(20) NOT NULL,
                entity_id   NUMBER NOT NULL,
                row_digest  VARCHAR2(64) NOT NULL,
                PRIMARY KEY (entity_type, entity_id)
            )';

        EXECUTE IMMEDIATE q'[
            INSERT INTO tmp_mig_snapshot (entity_type, entity_id, row_digest)
            SELECT 'DEPARTMENT', department_id,
                   RAWTOHEX(STANDARD_HASH(department_code || '|' || department_name, 'SHA256'))
            FROM departments
            UNION ALL
            SELECT 'STUDENT', student_id,
                   RAWTOHEX(STANDARD_HASH(
                       register_number || '|' || student_name || '|' || email || '|' ||
                       NVL(phone, '~') || '|' || NVL(TO_CHAR(date_of_birth, 'YYYY-MM-DD'), '~') || '|' ||
                       department_id || '|' || status, 'SHA256'))
            FROM students
            UNION ALL
            SELECT 'SEMESTER', semester_id,
                   RAWTOHEX(STANDARD_HASH(semester_number || '|' || academic_year || '|' || term, 'SHA256'))
            FROM semesters
            UNION ALL
            SELECT 'ENROLLMENT', enrollment_id,
                   RAWTOHEX(STANDARD_HASH(
                       student_id || '|' || semester_id || '|' ||
                       TO_CHAR(enrollment_date, 'YYYY-MM-DD HH24:MI:SS') || '|' || status, 'SHA256'))
            FROM enrollments
            UNION ALL
            SELECT 'USER', user_id,
                   RAWTOHEX(STANDARD_HASH(username || '|' || password_hash || '|' || user_role, 'SHA256'))
            FROM users
            UNION ALL
            SELECT 'AUDIT', log_id,
                   RAWTOHEX(STANDARD_HASH(
                       user_id || '|' || action_type || '|' || table_name || '|' ||
                       record_id || '|' || TO_CHAR(action_time, 'YYYY-MM-DD HH24:MI:SS.FF9'), 'SHA256'))
            FROM audit_log
        ]';
        COMMIT;
        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tmp_mig_snapshot' INTO v_cnt;
        DBMS_OUTPUT.PUT_LINE('[CAPTURE] Recorded SHA-256 digests for ' || v_cnt || ' legacy rows (zero credentials printed).');

    ELSIF UPPER(p_mode) = 'VERIFY' THEN
        EXECUTE IMMEDIATE q'[
            WITH current_snap AS (
                SELECT 'DEPARTMENT' AS entity_type, department_id AS entity_id,
                       RAWTOHEX(STANDARD_HASH(department_code || '|' || department_name, 'SHA256')) AS row_digest
                FROM departments
                UNION ALL
                SELECT 'STUDENT', student_id,
                       RAWTOHEX(STANDARD_HASH(
                           register_number || '|' || student_name || '|' || email || '|' ||
                           NVL(phone, '~') || '|' || NVL(TO_CHAR(date_of_birth, 'YYYY-MM-DD'), '~') || '|' ||
                           department_id || '|' || status, 'SHA256'))
                FROM students
                UNION ALL
                SELECT 'SEMESTER', semester_id,
                       RAWTOHEX(STANDARD_HASH(semester_number || '|' || academic_year || '|' || term, 'SHA256'))
                FROM semesters
                UNION ALL
                SELECT 'ENROLLMENT', enrollment_id,
                       RAWTOHEX(STANDARD_HASH(
                           student_id || '|' || semester_id || '|' ||
                           TO_CHAR(enrollment_date, 'YYYY-MM-DD HH24:MI:SS') || '|' || status, 'SHA256'))
                FROM enrollments
                UNION ALL
                SELECT 'USER', user_id,
                       RAWTOHEX(STANDARD_HASH(username || '|' || password_hash || '|' || user_role, 'SHA256'))
                FROM users
                UNION ALL
                SELECT 'AUDIT', log_id,
                       RAWTOHEX(STANDARD_HASH(
                           user_id || '|' || action_type || '|' || table_name || '|' ||
                           record_id || '|' || TO_CHAR(action_time, 'YYYY-MM-DD HH24:MI:SS.FF9'), 'SHA256'))
                FROM audit_log
            )
            SELECT
                (SELECT COUNT(*) FROM tmp_mig_snapshot pre
                  WHERE NOT EXISTS (SELECT 1 FROM current_snap cur WHERE cur.entity_type = pre.entity_type AND cur.entity_id = pre.entity_id)),
                (SELECT COUNT(*) FROM tmp_mig_snapshot pre
                  JOIN current_snap cur ON cur.entity_type = pre.entity_type AND cur.entity_id = pre.entity_id
                  WHERE cur.row_digest <> pre.row_digest),
                (SELECT COUNT(*) FROM current_snap cur
                  WHERE NOT EXISTS (SELECT 1 FROM tmp_mig_snapshot pre WHERE pre.entity_type = cur.entity_type AND pre.entity_id = cur.entity_id))
            FROM dual
        ]' INTO v_missing, v_altered, v_extra;

        IF v_missing > 0 OR v_altered > 0 OR v_extra > 0 THEN
            RAISE_APPLICATION_ERROR(-20960,
                'FAIL: Legacy record preservation failed! missing=' || v_missing ||
                ', altered=' || v_altered || ', unexpected_extra=' || v_extra);
        END IF;

        EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM tmp_mig_snapshot' INTO v_cnt;
        EXECUTE IMMEDIATE 'DROP TABLE tmp_mig_snapshot';
        DBMS_OUTPUT.PUT_LINE('[PASS] 15_migration_preservation_rehearsal: All ' || v_cnt || ' legacy rows verified byte-for-byte identical via SHA-256.');
    END IF;
END;
/
