-- =============================================================================
-- SQL Test 09: Subject-Wise Arrear Lifecycle & Validation Trigger Tests
-- Expected outcome: Wrong dept (-20034), wrong sem (-20035), duplicate, bad clearance date,
--                   and re-clearing (-20032) are all rejected.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_d1     NUMBER;
    v_d2     NUMBER;
    v_b      NUMBER;
    v_sec    NUMBER;
    v_u      NUMBER;
    v_sem1   NUMBER;
    v_stu    NUMBER;
    v_enr    NUMBER;
    v_s1     NUMBER;
    v_ds_ok  NUMBER;
    v_ds_d2  NUMBER;
    v_ds_s2  NUMBER;
    v_arr    NUMBER;
    v_failed BOOLEAN;
BEGIN
    SAVEPOINT sp_t09;

    INSERT INTO departments (department_code, department_name) VALUES ('T09D1', 'Test Dept 09 A') RETURNING department_id INTO v_d1;
    INSERT INTO departments (department_code, department_name) VALUES ('T09D2', 'Test Dept 09 B') RETURNING department_id INTO v_d2;
    INSERT INTO batches (admission_year, graduation_year) VALUES (2042, 2046) RETURNING batch_id INTO v_b;
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_d1, v_b, 'A', 60) RETURNING section_id INTO v_sec;
    INSERT INTO users (username, password_hash, user_role) VALUES ('t09_admin', 'hash', 'ADMIN') RETURNING user_id INTO v_u;
    INSERT INTO semesters (semester_number, academic_year, term) VALUES (1, '2042-2043', 'ODD') RETURNING semester_id INTO v_sem1;
    INSERT INTO students (register_number, student_name, email, department_id, section_id) VALUES ('T09S1', 'Arrear Student', 't09s1@test.edu', v_d1, v_sec) RETURNING student_id INTO v_stu;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_stu, v_sem1, 'ACTIVE') RETURNING enrollment_id INTO v_enr;

    INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('T09C1', 'Test Course 09', 4) RETURNING subject_id INTO v_s1;
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d1, v_s1, 1) RETURNING department_subject_id INTO v_ds_ok;
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d2, v_s1, 1) RETURNING department_subject_id INTO v_ds_d2;
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d1, v_s1, 2) RETURNING department_subject_id INTO v_ds_s2;

    -- 1. Wrong department subject rejected (-20034)
    v_failed := FALSE;
    BEGIN
        INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_by) VALUES (v_enr, v_ds_d2, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20034 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20914, 'FAIL: Wrong department arrear subject was not rejected.'); END IF;

    -- 2. Wrong semester subject rejected (-20035)
    v_failed := FALSE;
    BEGIN
        INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_by) VALUES (v_enr, v_ds_s2, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20035 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20915, 'FAIL: Wrong semester arrear subject was not rejected.'); END IF;

    -- 3. Valid arrear + duplicate arrear rejected
    INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_date, reported_by)
    VALUES (v_enr, v_ds_ok, DATE '2026-10-01', v_u) RETURNING arrear_id INTO v_arr;

    v_failed := FALSE;
    BEGIN
        INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_by) VALUES (v_enr, v_ds_ok, v_u);
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN v_failed := TRUE;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20916, 'FAIL: Duplicate arrear was not rejected.'); END IF;

    -- 4. Clearance date before reported_date rejected (-2290)
    v_failed := FALSE;
    BEGIN
        UPDATE student_arrears SET arrear_status = 'CLEARED', cleared_date = DATE '2026-09-01', cleared_by = v_u WHERE arrear_id = v_arr;
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2290 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20917, 'FAIL: Clearance date before reported date was not rejected.'); END IF;

    -- 5. Valid clearance + repeated clearance rejected (-20032)
    UPDATE student_arrears SET arrear_status = 'CLEARED', cleared_date = DATE '2026-11-01', cleared_by = v_u WHERE arrear_id = v_arr;
    v_failed := FALSE;
    BEGIN
        UPDATE student_arrears SET arrear_status = 'CLEARED', cleared_date = DATE '2026-11-02', cleared_by = v_u WHERE arrear_id = v_arr;
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20032 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20918, 'FAIL: Re-clearing cleared arrear was not rejected.'); END IF;

    ROLLBACK TO sp_t09;
    DBMS_OUTPUT.PUT_LINE('[PASS] 09_arrear_tests: All 5 arrear lifecycle checks passed.');
END;
/
