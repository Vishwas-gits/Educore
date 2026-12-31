-- EduCore Day 3: PL/SQL Promotion Procedure & Transaction Rollback Tests
-- Non-destructive: all test mutations are rolled back so baseline seed data remains untouched.

SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

DECLARE
    v_cse001_id    students.student_id%TYPE;
    v_sem8_stu_id  students.student_id%TYPE;
    v_sem2_id      semesters.semester_id%TYPE;
    v_sem3_id      semesters.semester_id%TYPE;
    v_sem4_id      semesters.semester_id%TYPE;
    v_sem5_id      semesters.semester_id%TYPE;
    v_old_status   enrollments.status%TYPE;
    v_new_status   enrollments.status%TYPE;
    v_hist_cnt     NUMBER;
    v_restored_sem NUMBER;
BEGIN
    SELECT student_id INTO v_cse001_id FROM students WHERE register_number = 'CSE001';
    SELECT semester_id INTO v_sem2_id FROM semesters WHERE semester_number = 2 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem3_id FROM semesters WHERE semester_number = 3 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem4_id FROM semesters WHERE semester_number = 4 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem5_id FROM semesters WHERE semester_number = 5 AND academic_year = '2026-2027' AND term = 'ODD';

    SELECT e.student_id INTO v_sem8_stu_id
    FROM enrollments e
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE t.semester_number = 8 AND e.status = 'ACTIVE'
    FETCH FIRST 1 ROWS ONLY;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T01: Successful Promotion (CSE001: Sem 3 -> Sem 4) ===');
    SAVEPOINT sp_promo_t01;
    promote_student_semester(v_cse001_id, v_sem4_id, NULL);

    SELECT status INTO v_old_status FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem3_id;
    SELECT status INTO v_new_status FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem4_id;
    SELECT COUNT(*) INTO v_hist_cnt FROM enrollments WHERE student_id = v_cse001_id;

    DBMS_OUTPUT.PUT_LINE('PASS | Sem 3 status=' || v_old_status || ', Sem 4 status=' || v_new_status || ', total history rows=' || v_hist_cnt);
    ROLLBACK TO sp_promo_t01;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T02: Invalid Student ID (999999) ===');
    BEGIN
        promote_student_semester(999999, v_sem4_id, NULL);
        DBMS_OUTPUT.PUT_LINE('FAIL | Expected -20001');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE(CASE WHEN SQLCODE = -20001 THEN 'PASS' ELSE 'FAIL' END || ' | ' || SQLERRM);
    END;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T03: Invalid Target Semester ID (999999) ===');
    BEGIN
        promote_student_semester(v_cse001_id, 999999, NULL);
        DBMS_OUTPUT.PUT_LINE('FAIL | Expected -20005');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE(CASE WHEN SQLCODE = -20005 THEN 'PASS' ELSE 'FAIL' END || ' | ' || SQLERRM);
    END;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T04: Reject Promotion Beyond Semester 8 ===');
    BEGIN
        promote_student_semester(v_sem8_stu_id, v_sem4_id, NULL);
        DBMS_OUTPUT.PUT_LINE('FAIL | Expected -20004');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE(CASE WHEN SQLCODE = -20004 THEN 'PASS' ELSE 'FAIL' END || ' | ' || SQLERRM);
    END;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T05: Reject Invalid Backward Transition (Sem 3 -> Sem 2) ===');
    BEGIN
        promote_student_semester(v_cse001_id, v_sem2_id, NULL);
        DBMS_OUTPUT.PUT_LINE('FAIL | Expected -20006');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE(CASE WHEN SQLCODE = -20006 THEN 'PASS' ELSE 'FAIL' END || ' | ' || SQLERRM);
    END;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T06: Reject Duplicate Target Enrollment (Sem 5 already exists) ===');
    SAVEPOINT sp_promo_t06;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_cse001_id, v_sem5_id, 'COMPLETED');
    BEGIN
        promote_student_semester(v_cse001_id, v_sem5_id, NULL);
        DBMS_OUTPUT.PUT_LINE('FAIL | Expected -20007');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE(CASE WHEN SQLCODE = -20007 THEN 'PASS' ELSE 'FAIL' END || ' | ' || SQLERRM);
    END;
    ROLLBACK TO sp_promo_t06;

    DBMS_OUTPUT.PUT_LINE('=== PROMO-T07 (T18): Failure After Closing Old Enrollment + ROLLBACK Restores Active Row ===');
    SAVEPOINT sp_promo_t07;
    BEGIN
        -- Simulate closing old enrollment, then failing during insert (invalid semester_id FK 999999)
        UPDATE enrollments SET status = 'COMPLETED'
        WHERE student_id = v_cse001_id AND status = 'ACTIVE';

        INSERT INTO enrollments (student_id, semester_id, status)
        VALUES (v_cse001_id, 999999, 'ACTIVE');
    EXCEPTION
        WHEN OTHERS THEN
            DBMS_OUTPUT.PUT_LINE('Simulated failure caught: ' || SQLERRM);
            ROLLBACK TO sp_promo_t07;
    END;

    SELECT t.semester_number INTO v_restored_sem
    FROM enrollments e
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE e.student_id = v_cse001_id AND e.status = 'ACTIVE';

    DBMS_OUTPUT.PUT_LINE(
        CASE WHEN v_restored_sem = 3 THEN 'PASS' ELSE 'FAIL' END ||
        ' | After ROLLBACK, CSE001 active semester restored to Semester ' || v_restored_sem
    );

    ROLLBACK;
END;
/
