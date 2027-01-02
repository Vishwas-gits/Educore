-- =============================================================================
-- SQL Test 11: Semester 8 Graduation Workflow Tests
-- Expected outcome: Early Sem <8 rejected (-20013), pending arrear rejected (-20011),
--                   Sem 8 without arrears graduates (COMPLETED + GRADUATED + audit),
--                   duplicate graduation (-20012) & post-grad promotion (-20002) rejected.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_dept    NUMBER;
    v_b       NUMBER;
    v_sec     NUMBER;
    v_u       NUMBER;
    v_sem7    NUMBER;
    v_sem8    NUMBER;
    v_stu7    NUMBER;
    v_stu8    NUMBER;
    v_enr8    NUMBER;
    v_subj    NUMBER;
    v_ds8     NUMBER;
    v_arr     NUMBER;
    v_status  VARCHAR2(20);
    v_act_cnt NUMBER;
    v_aud_cnt NUMBER;
    v_failed  BOOLEAN;
BEGIN
    SAVEPOINT sp_t11;

    INSERT INTO departments (department_code, department_name) VALUES ('T11D', 'Test Dept 11') RETURNING department_id INTO v_dept;
    INSERT INTO batches (admission_year, graduation_year) VALUES (2041, 2045) RETURNING batch_id INTO v_b;
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept, v_b, 'A', 60) RETURNING section_id INTO v_sec;
    INSERT INTO users (username, password_hash, user_role) VALUES ('t11_admin', 'hash', 'ADMIN') RETURNING user_id INTO v_u;
    INSERT INTO semesters (semester_number, academic_year, term) VALUES (7, '2044-2045', 'ODD') RETURNING semester_id INTO v_sem7;
    INSERT INTO semesters (semester_number, academic_year, term) VALUES (8, '2044-2045', 'EVEN') RETURNING semester_id INTO v_sem8;
    INSERT INTO students (register_number, student_name, email, department_id, section_id) VALUES ('T11S7', 'Sem7 Student', 't11s7@test.edu', v_dept, v_sec) RETURNING student_id INTO v_stu7;
    INSERT INTO students (register_number, student_name, email, department_id, section_id) VALUES ('T11S8', 'Sem8 Student', 't11s8@test.edu', v_dept, v_sec) RETURNING student_id INTO v_stu8;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_stu7, v_sem7, 'ACTIVE');
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_stu8, v_sem8, 'ACTIVE') RETURNING enrollment_id INTO v_enr8;
    INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('T11SUB8', 'Capstone 11', 4) RETURNING subject_id INTO v_subj;
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_dept, v_subj, 8) RETURNING department_subject_id INTO v_ds8;
    INSERT INTO student_arrears (enrollment_id, department_subject_id, reported_date, reported_by)
    VALUES (v_enr8, v_ds8, DATE '2026-10-01', v_u) RETURNING arrear_id INTO v_arr;

    -- 1. Early graduation (Sem 7) rejected (-20013)
    v_failed := FALSE;
    BEGIN
        graduate_student(v_stu7, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20013 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20923, 'FAIL: Early Sem 7 graduation was not rejected.'); END IF;

    -- 2. Sem 8 with pending arrear rejected (-20011)
    v_failed := FALSE;
    BEGIN
        graduate_student(v_stu8, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20011 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20924, 'FAIL: Sem 8 graduation with pending arrear was not rejected.'); END IF;

    -- 3. Clear arrear -> graduation succeeds
    UPDATE student_arrears SET arrear_status = 'CLEARED', cleared_date = DATE '2026-11-01', cleared_by = v_u WHERE arrear_id = v_arr;
    graduate_student(v_stu8, v_u);

    SELECT status INTO v_status FROM students WHERE student_id = v_stu8;
    SELECT COUNT(*) INTO v_act_cnt FROM enrollments WHERE student_id = v_stu8 AND status = 'ACTIVE';
    SELECT COUNT(*) INTO v_aud_cnt FROM audit_log WHERE action_type = 'GRADUATE' AND table_name = 'STUDENTS' AND record_id = v_stu8;
    IF v_status <> 'GRADUATED' OR v_act_cnt <> 0 OR v_aud_cnt <> 1 THEN
        RAISE_APPLICATION_ERROR(-20925, 'FAIL: Post-graduation state mismatch.');
    END IF;

    -- 4. Duplicate graduation rejected (-20012)
    v_failed := FALSE;
    BEGIN
        graduate_student(v_stu8, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20012 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20926, 'FAIL: Duplicate graduation was not rejected.'); END IF;

    -- 5. Post-graduation promotion rejected (-20002)
    v_failed := FALSE;
    BEGIN
        promote_student_semester(v_stu8, v_sem8, v_u);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20002 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20927, 'FAIL: Promoting graduated student was not rejected.'); END IF;

    ROLLBACK TO sp_t11;
    DBMS_OUTPUT.PUT_LINE('[PASS] 11_graduation_tests: All 5 graduation workflow checks passed.');
END;
/
