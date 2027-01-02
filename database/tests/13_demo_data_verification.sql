-- =============================================================================
-- SQL Test 13: Synthetic 2,160-Student Demo Dataset Integrity Verification
-- Expected outcome: Exact counts (5 depts, 4 batches, 36 sections, 2160 students)
--                   and 0 integrity violations across all 12 invariant checks.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_depts        NUMBER;
    v_batches      NUMBER;
    v_sections     NUMBER;
    v_students     NUMBER;
    v_bad_batch    NUMBER;
    v_dept_sec_mis NUMBER;
    v_over_cap     NUMBER;
    v_bad_term     NUMBER;
    v_dup_active   NUMBER;
    v_bad_arrear   NUMBER;
    v_grad_active  NUMBER;
    v_invalid_obj  NUMBER;
    v_bad_cons     NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_depts    FROM departments;
    SELECT COUNT(*) INTO v_batches  FROM batches;
    SELECT COUNT(*) INTO v_sections FROM sections;
    SELECT COUNT(*) INTO v_students FROM students;

    IF v_depts <> 5 OR v_batches <> 4 OR v_sections <> 36 OR v_students <> 2160 THEN
        RAISE_APPLICATION_ERROR(-20940,
            'FAIL: Expected 5 depts/4 batches/36 sections/2160 students, got ' ||
            v_depts || '/' || v_batches || '/' || v_sections || '/' || v_students);
    END IF;

    SELECT COUNT(*) INTO v_bad_batch FROM batches WHERE graduation_year <> admission_year + 4;
    SELECT COUNT(*) INTO v_dept_sec_mis FROM students s JOIN sections sec ON sec.section_id = s.section_id WHERE s.department_id <> sec.department_id;
    SELECT COUNT(*) INTO v_over_cap FROM v_section_capacity_report WHERE occupied_seats > capacity;
    SELECT COUNT(*) INTO v_bad_term FROM semesters WHERE NOT ((MOD(semester_number,2)=1 AND term='ODD') OR (MOD(semester_number,2)=0 AND term='EVEN'));
    SELECT COUNT(*) INTO v_dup_active FROM (SELECT student_id FROM enrollments WHERE status='ACTIVE' GROUP BY student_id HAVING COUNT(*) > 1);
    SELECT COUNT(*) INTO v_bad_arrear FROM student_arrears sa
      JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
      JOIN students s ON s.student_id = e.student_id
      JOIN semesters t ON t.semester_id = e.semester_id
      JOIN department_subjects ds ON ds.department_subject_id = sa.department_subject_id
     WHERE s.department_id <> ds.department_id OR t.semester_number <> ds.semester_number;
    SELECT COUNT(*) INTO v_grad_active FROM students s JOIN enrollments e ON e.student_id = s.student_id WHERE s.status = 'GRADUATED' AND e.status = 'ACTIVE';
    SELECT COUNT(*) INTO v_invalid_obj FROM user_objects WHERE status <> 'VALID';
    SELECT COUNT(*) INTO v_bad_cons FROM user_constraints WHERE status <> 'ENABLED' OR validated <> 'VALIDATED';

    IF v_bad_batch + v_dept_sec_mis + v_over_cap + v_bad_term + v_dup_active + v_bad_arrear + v_grad_active + v_invalid_obj + v_bad_cons > 0 THEN
        RAISE_APPLICATION_ERROR(-20941,
            'FAIL: Integrity violations detected: bad_batch=' || v_bad_batch ||
            ', dept_sec=' || v_dept_sec_mis || ', over_cap=' || v_over_cap ||
            ', bad_term=' || v_bad_term || ', dup_active=' || v_dup_active ||
            ', bad_arrear=' || v_bad_arrear || ', grad_active=' || v_grad_active ||
            ', invalid_obj=' || v_invalid_obj || ', bad_cons=' || v_bad_cons);
    END IF;

    DBMS_OUTPUT.PUT_LINE('[PASS] 13_demo_data_verification: 2,160-student dataset passed all integrity invariants.');
END;
/
