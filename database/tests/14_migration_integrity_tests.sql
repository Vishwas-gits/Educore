-- =============================================================================
-- SQL Test 14: Comprehensive Post-Migration Integrity Verification
-- Checks: 11 core tables, invalid objects, disabled/unvalidated constraints,
--         orphan rows, missing academic targets, invalid chronological histories,
--         invalid arrears & clearance dates, graduated students with active enrollment,
--         overcapacity sections, and section/batch inconsistencies.
-- Expected outcome: 0 violations across every check; exits 0.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_tables         NUMBER;
    v_invalid_obj    NUMBER;
    v_bad_cons       NUMBER;
    v_mismatches     NUMBER;
    v_over_cap       NUMBER;
    v_dup_active     NUMBER;
    v_bad_batch      NUMBER;
    v_bad_term       NUMBER;
    v_missing_target NUMBER;
    v_bad_history    NUMBER;
    v_bad_arrear     NUMBER;
    v_bad_clearance  NUMBER;
    v_grad_active    NUMBER;
    v_orphans        NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_tables FROM user_tables WHERE table_name IN (
        'DEPARTMENTS','BATCHES','SECTIONS','STUDENTS','SEMESTERS',
        'ENROLLMENTS','USERS','AUDIT_LOG','SUBJECTS','DEPARTMENT_SUBJECTS','STUDENT_ARREARS'
    );
    SELECT COUNT(*) INTO v_invalid_obj FROM user_objects WHERE status <> 'VALID';
    SELECT COUNT(*) INTO v_bad_cons FROM user_constraints WHERE status <> 'ENABLED' OR validated <> 'VALIDATED';
    SELECT COUNT(*) INTO v_mismatches FROM students s JOIN sections sec ON sec.section_id = s.section_id WHERE s.department_id <> sec.department_id;
    SELECT COUNT(*) INTO v_over_cap FROM v_section_capacity_report WHERE occupied_seats > capacity;
    SELECT COUNT(*) INTO v_dup_active FROM (SELECT student_id FROM enrollments WHERE status = 'ACTIVE' GROUP BY student_id HAVING COUNT(*) > 1);
    SELECT COUNT(*) INTO v_bad_batch FROM batches WHERE graduation_year <> admission_year + 4;
    SELECT COUNT(*) INTO v_bad_term FROM semesters WHERE NOT ((MOD(semester_number,2)=1 AND term='ODD') OR (MOD(semester_number,2)=0 AND term='EVEN'))
        OR NOT REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
        OR TO_NUMBER(SUBSTR(academic_year, 6, 4)) <> TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1;

    -- Missing promotion targets for active students < Sem 8
    SELECT COUNT(*) INTO v_missing_target
    FROM (
        SELECT DISTINCT s.semester_number, s.academic_year
        FROM enrollments e
        JOIN semesters s ON s.semester_id = e.semester_id
        WHERE e.status = 'ACTIVE' AND s.semester_number < 8
    ) req
    WHERE NOT EXISTS (
        SELECT 1 FROM semesters t
        WHERE t.semester_number = req.semester_number + 1
          AND t.term = CASE WHEN MOD(req.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
          AND t.academic_year = CASE
              WHEN MOD(req.semester_number, 2) = 1 THEN req.academic_year
              ELSE TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 1) || '-' ||
                   TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 2)
          END
    );

    -- Invalid chronological academic histories
    SELECT COUNT(*) INTO v_bad_history
    FROM (
        WITH ordered_hist AS (
            SELECT e.student_id, e.status, s.semester_number,
                   TO_NUMBER(SUBSTR(s.academic_year, 1, 4)) AS start_yr,
                   LAG(s.semester_number) OVER (PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC) AS prev_sem,
                   LAG(TO_NUMBER(SUBSTR(s.academic_year, 1, 4))) OVER (PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC) AS prev_yr,
                   LAG(e.status) OVER (PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC) AS prev_status
            FROM enrollments e
            JOIN semesters s ON s.semester_id = e.semester_id
            WHERE e.status IN ('COMPLETED', 'ACTIVE')
        )
        SELECT student_id FROM ordered_hist
        WHERE prev_sem IS NOT NULL
          AND (semester_number <> prev_sem + 1
               OR prev_status = 'ACTIVE'
               OR (MOD(prev_sem, 2) = 1 AND start_yr <> prev_yr)
               OR (MOD(prev_sem, 2) = 0 AND start_yr <> prev_yr + 1))
    );

    -- Invalid arrear mappings & clearance dates
    SELECT COUNT(*) INTO v_bad_arrear
    FROM student_arrears sa
    JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
    JOIN students s ON s.student_id = e.student_id
    JOIN semesters t ON t.semester_id = e.semester_id
    JOIN department_subjects ds ON ds.department_subject_id = sa.department_subject_id
    WHERE s.department_id <> ds.department_id OR t.semester_number <> ds.semester_number;

    SELECT COUNT(*) INTO v_bad_clearance
    FROM student_arrears
    WHERE (arrear_status = 'PENDING' AND (cleared_date IS NOT NULL OR cleared_by IS NOT NULL))
       OR (arrear_status = 'CLEARED' AND (cleared_date IS NULL OR cleared_by IS NULL OR cleared_date < reported_date));

    -- Graduated students with active enrollment
    SELECT COUNT(*) INTO v_grad_active
    FROM students s
    JOIN enrollments e ON e.student_id = s.student_id
    WHERE s.status = 'GRADUATED' AND e.status = 'ACTIVE';

    -- Orphan checks across FKs
    SELECT
        (SELECT COUNT(*) FROM enrollments e WHERE NOT EXISTS (SELECT 1 FROM students s WHERE s.student_id = e.student_id)) +
        (SELECT COUNT(*) FROM enrollments e WHERE NOT EXISTS (SELECT 1 FROM semesters t WHERE t.semester_id = e.semester_id)) +
        (SELECT COUNT(*) FROM students s WHERE s.section_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM sections sec WHERE sec.section_id = s.section_id)) +
        (SELECT COUNT(*) FROM student_arrears sa WHERE NOT EXISTS (SELECT 1 FROM enrollments e WHERE e.enrollment_id = sa.enrollment_id))
    INTO v_orphans FROM dual;

    IF v_tables <> 11 OR v_invalid_obj > 0 OR v_bad_cons > 0 OR v_mismatches > 0 OR v_over_cap > 0
       OR v_dup_active > 0 OR v_bad_batch > 0 OR v_bad_term > 0 OR v_missing_target > 0
       OR v_bad_history > 0 OR v_bad_arrear > 0 OR v_bad_clearance > 0 OR v_grad_active > 0 OR v_orphans > 0 THEN
        RAISE_APPLICATION_ERROR(-20950,
            'FAIL: Migration integrity check failed: tables=' || v_tables ||
            ', invalid_obj=' || v_invalid_obj || ', bad_cons=' || v_bad_cons ||
            ', mismatches=' || v_mismatches || ', over_cap=' || v_over_cap ||
            ', dup_active=' || v_dup_active || ', bad_batch=' || v_bad_batch ||
            ', bad_term=' || v_bad_term || ', missing_target=' || v_missing_target ||
            ', bad_history=' || v_bad_history || ', bad_arrear=' || v_bad_arrear ||
            ', bad_clearance=' || v_bad_clearance || ', grad_active=' || v_grad_active ||
            ', orphans=' || v_orphans);
    END IF;

    DBMS_OUTPUT.PUT_LINE('[PASS] 14_migration_integrity_tests: All 14 structural & data invariants verified (0 violations).');
END;
/
