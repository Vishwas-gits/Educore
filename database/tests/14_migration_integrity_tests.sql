-- =============================================================================
-- SQL Test 14: Post-Migration Schema Integrity Verification
-- Expected outcome: All 11 core tables present, 0 invalid objects, 0 disabled/unvalidated constraints,
--                   0 department-section mismatches, 0 over-capacity sections.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_tables      NUMBER;
    v_invalid     NUMBER;
    v_bad_cons    NUMBER;
    v_mismatches  NUMBER;
    v_over_cap    NUMBER;
    v_dup_active  NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_tables FROM user_tables WHERE table_name IN (
        'DEPARTMENTS','BATCHES','SECTIONS','STUDENTS','SEMESTERS',
        'ENROLLMENTS','USERS','AUDIT_LOG','SUBJECTS','DEPARTMENT_SUBJECTS','STUDENT_ARREARS'
    );
    SELECT COUNT(*) INTO v_invalid FROM user_objects WHERE status <> 'VALID';
    SELECT COUNT(*) INTO v_bad_cons FROM user_constraints WHERE status <> 'ENABLED' OR validated <> 'VALIDATED';
    SELECT COUNT(*) INTO v_mismatches FROM students s JOIN sections sec ON sec.section_id = s.section_id WHERE s.department_id <> sec.department_id;
    SELECT COUNT(*) INTO v_over_cap FROM v_section_capacity_report WHERE occupied_seats > capacity;
    SELECT COUNT(*) INTO v_dup_active FROM (SELECT student_id FROM enrollments WHERE status = 'ACTIVE' GROUP BY student_id HAVING COUNT(*) > 1);

    IF v_tables <> 11 OR v_invalid > 0 OR v_bad_cons > 0 OR v_mismatches > 0 OR v_over_cap > 0 OR v_dup_active > 0 THEN
        RAISE_APPLICATION_ERROR(-20950,
            'FAIL: Migration integrity check failed: tables=' || v_tables ||
            ', invalid_objects=' || v_invalid || ', bad_cons=' || v_bad_cons ||
            ', mismatches=' || v_mismatches || ', over_cap=' || v_over_cap ||
            ', dup_active=' || v_dup_active);
    END IF;

    DBMS_OUTPUT.PUT_LINE('[PASS] 14_migration_integrity_tests: All 11 tables, constraints, views, procedures and triggers verified.');
END;
/
