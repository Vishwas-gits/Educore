-- =============================================================================
-- SQL Test 10: Arrear-Protected Promotion & Atomic Selective Group Rollback
-- Expected outcome: Pending arrear blocks promote_student_semester (-20011);
--                   clearing final arrear restores promotion; mixed batch rolls back completely.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_dept   NUMBER;
    v_b      NUMBER;
    v_sec    NUMBER;
    v_u      NUMBER;
    v_sem1   NUMBER;
    v_sem2   NUMBER;
    v_stu1   NUMBER;
    v_stu2   NUMBER;
    v_enr1   NUMBER;
    v_enr2   NUMBER;
    v_subj   NUMBER;
    v_ds     NUMBER;
    v_arr    NUMBER;
    v_failed BOOLEAN;
    v_sem_chk NUMBER;
BEGIN
    SAVEPOINT sp_t10;

    INSERT INTO departments (department_code, department_name) VALUES ('T10D', 'Test Dept 10') RETURNING department_id INTO v_dept;
    INSERT INTO batches (admission_year, graduation_year) VALUES (2043, 2047) RETURNING batch_id INTO v_b;
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept, v_b, 'A', 60) RETURNING section_id INTO v_sec;
    INSERT INTO users (username, password_hash, user_role) VALUES ('t10_admin', 'hash', 'ADMIN') RETURNING user_id INTO v_u;
    INSERT INTO semesters (semester_number, academic_year, term) VALUES (1, '2043-2044', 'ODD') RETURNING semester_id INTO v_sem1;
    INSERT INTO semesters (semester_number, academic_year, term) VALUES (2, '2043-2044', 'EVEN') RETURNING semester_id INTO v_sem2;
    INSERT INTO students (register_number, student_name, email, department_id, section_id) VALUES ('T10S1', 'Eligible Stu', 't10s1@test.edu', v_dept, v_sec) RETURNING student_id INTO v_stu1;
    INSERT INTO students (register_number, student_name, email, department_id, section_id) VALUES ('T10S2', 'Blocked Stu', 't10s2@test.edu', v_dept, v_sec) RETURNING student_id INTO v_stu2;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_stu1, v_sem1, 'ACTIVE') RETURNING enrollment_id INTO v_enr1;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_stu2, v_sem1, 'ACTIVE') RETURNING enrollment_id INTO v_enr2;
    INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('T10SUB', 'Test Subj 10', 4) RETURNING subject_id INTO v_subj;
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_dept, v_subj, 1) RETURNING department_subject_id INTO v_ds;
    INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_date, reported_by)
    VALUES (v_enr2, v_ds, DATE '2026-10-01', v_u) RETURNING arrear_id INTO v_arr;

    -- 1. Pending arrear blocks promotion (-20011)
    v_failed := FALSE;
    BEGIN
        promote_student_semester(v_stu2, v_sem2, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20011 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20919, 'FAIL: Student with pending arrear was promoted.'); END IF;

    -- 2. Atomic batch rollback: promote stu1 then fail on stu2 -> rollback to savepoint restores stu1
    SAVEPOINT sp_batch;
    v_failed := FALSE;
    BEGIN
        promote_student_semester(v_stu1, v_sem2, v_u);
        promote_student_semester(v_stu2, v_sem2, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20011 THEN
            ROLLBACK TO sp_batch;
            v_failed := TRUE;
        ELSE RAISE;
        END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20920, 'FAIL: Mixed group promotion did not fail on blocked student.'); END IF;
    SELECT semester_id INTO v_sem_chk FROM enrollments WHERE student_id = v_stu1 AND status = 'ACTIVE';
    IF v_sem_chk <> v_sem1 THEN RAISE_APPLICATION_ERROR(-20921, 'FAIL: stu1 was not rolled back after group failure.'); END IF;

    -- 3. Clear arrear -> promotion succeeds
    UPDATE student_arrears SET arrear_status = 'CLEARED', cleared_date = DATE '2026-11-01', cleared_by = v_u WHERE arrear_id = v_arr;
    promote_student_semester(v_stu2, v_sem2, v_u);
    SELECT semester_id INTO v_sem_chk FROM enrollments WHERE student_id = v_stu2 AND status = 'ACTIVE';
    IF v_sem_chk <> v_sem2 THEN RAISE_APPLICATION_ERROR(-20922, 'FAIL: stu2 was not promoted after clearing arrear.'); END IF;

    ROLLBACK TO sp_t10;
    DBMS_OUTPUT.PUT_LINE('[PASS] 10_selective_promotion_tests: All arrear-protection & atomic rollback checks passed.');
END;
/
