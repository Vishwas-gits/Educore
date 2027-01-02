-- EduCore Day 3: PL/SQL Promotion Procedure & Transaction Rollback Tests
-- Non-destructive: all test mutations are rolled back so baseline seed data remains untouched.
-- Strict assertions: any failed assertion raises ORA-20999 and exits SQL*Plus with failure status.

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

DECLARE
    v_cse_dept_id    departments.department_id%TYPE;
    v_cse001_id      students.student_id%TYPE;
    v_sem8_stu_id    students.student_id%TYPE;
    v_sem2_id        semesters.semester_id%TYPE;
    v_sem3_id        semesters.semester_id%TYPE;
    v_sem4_id        semesters.semester_id%TYPE;
    v_sem7_id        semesters.semester_id%TYPE;
    v_sem3_next_id   semesters.semester_id%TYPE;
    v_sem4_next_id   semesters.semester_id%TYPE;

    v_before_hist    NUMBER;
    v_after_hist     NUMBER;
    v_active_cnt     NUMBER;
    v_sem4_cnt       NUMBER;
    v_audit_before   NUMBER;
    v_audit_after    NUMBER;
    v_audit_match    NUMBER;
    v_old_status     enrollments.status%TYPE;
    v_new_status     enrollments.status%TYPE;
    v_new_enr_id     enrollments.enrollment_id%TYPE;
    v_restored_sem   semesters.semester_number%TYPE;
    v_restored_stat  enrollments.status%TYPE;

    v_temp_stu_id    students.student_id%TYPE;
    v_temp_user_id   users.user_id%TYPE;
    v_lock_err_code  NUMBER;

    v_pass_count     NUMBER := 0;
    v_fail_count     NUMBER := 0;

    -- Independent concurrent transaction probe to verify target semester FOR UPDATE lock
    FUNCTION probe_semester_lock_nowait(p_semester_id IN semesters.semester_id%TYPE) RETURN NUMBER IS
        PRAGMA AUTONOMOUS_TRANSACTION;
        v_id semesters.semester_id%TYPE;
    BEGIN
        SELECT semester_id
        INTO v_id
        FROM semesters
        WHERE semester_id = p_semester_id
        FOR UPDATE NOWAIT;
        ROLLBACK;
        RETURN 0;
    EXCEPTION
        WHEN OTHERS THEN
            ROLLBACK;
            RETURN SQLCODE;
    END;

    PROCEDURE assert_true(p_cond BOOLEAN, p_test_id VARCHAR2, p_detail VARCHAR2) IS
    BEGIN
        IF NVL(p_cond, FALSE) THEN
            v_pass_count := v_pass_count + 1;
            DBMS_OUTPUT.PUT_LINE('PASS | ' || RPAD(p_test_id, 14) || ' | ' || p_detail);
        ELSE
            v_fail_count := v_fail_count + 1;
            DBMS_OUTPUT.PUT_LINE('FAIL | ' || RPAD(p_test_id, 14) || ' | ' || p_detail);
        END IF;
    END;
BEGIN
    SELECT department_id INTO v_cse_dept_id FROM departments WHERE department_code = 'CSE';
    SELECT student_id INTO v_cse001_id FROM students WHERE register_number = 'CSE001';
    SELECT semester_id INTO v_sem2_id FROM semesters WHERE semester_number = 2 AND academic_year = '2026-2027' AND term = 'EVEN';
    SELECT semester_id INTO v_sem3_id FROM semesters WHERE semester_number = 3 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem4_id FROM semesters WHERE semester_number = 4 AND academic_year = '2026-2027' AND term = 'EVEN';
    SELECT semester_id INTO v_sem7_id FROM semesters WHERE semester_number = 7 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem3_next_id FROM semesters WHERE semester_number = 3 AND academic_year = '2027-2028' AND term = 'ODD';

    SELECT e.student_id INTO v_sem8_stu_id
    FROM enrollments e
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE t.semester_number = 8 AND e.status = 'ACTIVE'
    FETCH FIRST 1 ROWS ONLY;

    SELECT COUNT(*) INTO v_before_hist FROM enrollments WHERE student_id = v_cse001_id;
    SELECT COUNT(*) INTO v_audit_before FROM audit_log;

    -- -------------------------------------------------------------------------
    -- PROMO-T01: Successful sequential promotion (CSE001: Sem 3 -> Sem 4)
    -- Explicitly asserts old=COMPLETED, new=ACTIVE, active_count=1, history preserved
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t01;
    promote_student_semester(v_cse001_id, v_sem4_id, NULL);

    SELECT status INTO v_old_status FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem3_id;
    SELECT status INTO v_new_status FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem4_id;
    SELECT COUNT(*) INTO v_active_cnt FROM enrollments WHERE student_id = v_cse001_id AND status = 'ACTIVE';
    SELECT COUNT(*) INTO v_after_hist FROM enrollments WHERE student_id = v_cse001_id;
    SELECT COUNT(*) INTO v_audit_after FROM audit_log;

    assert_true(
        v_old_status = 'COMPLETED'
        AND v_new_status = 'ACTIVE'
        AND v_active_cnt = 1
        AND v_after_hist = v_before_hist + 1
        AND v_audit_after = v_audit_before,
        'PROMO-T01',
        'Valid Sem 3->4: old=' || v_old_status || ', new=' || v_new_status ||
        ', active_cnt=' || v_active_cnt || ', history=' || v_before_hist || '->' || v_after_hist ||
        ', audit_delta=' || (v_audit_after - v_audit_before)
    );
    ROLLBACK TO sp_promo_t01;

    -- -------------------------------------------------------------------------
    -- PROMO-T02: Invalid Student ID (999999) -> ORA-20001
    -- -------------------------------------------------------------------------
    BEGIN
        promote_student_semester(999999, v_sem4_id, NULL);
        assert_true(FALSE, 'PROMO-T02', 'Expected ORA-20001 for invalid student_id=999999, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20001, 'PROMO-T02', 'Invalid student_id rejected: ' || SQLERRM);
    END;

    -- -------------------------------------------------------------------------
    -- PROMO-T03: Invalid Target Semester ID (999999) -> ORA-20005
    -- -------------------------------------------------------------------------
    BEGIN
        promote_student_semester(v_cse001_id, 999999, NULL);
        assert_true(FALSE, 'PROMO-T03', 'Expected ORA-20005 for invalid semester_id=999999, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20005, 'PROMO-T03', 'Invalid target semester_id rejected: ' || SQLERRM);
    END;

    -- -------------------------------------------------------------------------
    -- PROMO-T04: Reject Promotion Beyond Semester 8 -> ORA-20004
    -- -------------------------------------------------------------------------
    BEGIN
        promote_student_semester(v_sem8_stu_id, v_sem4_id, NULL);
        assert_true(FALSE, 'PROMO-T04', 'Expected ORA-20004 for Sem 8 student, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20004, 'PROMO-T04', 'Sem 8 promotion rejected: ' || SQLERRM);
    END;

    -- -------------------------------------------------------------------------
    -- PROMO-T05A: Reject Backward Transition (Sem 3 -> Sem 2) -> ORA-20006
    -- -------------------------------------------------------------------------
    BEGIN
        promote_student_semester(v_cse001_id, v_sem2_id, NULL);
        assert_true(FALSE, 'PROMO-T05A', 'Expected ORA-20006 for Sem 3->2, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20006, 'PROMO-T05A', 'Backward transition rejected: ' || SQLERRM);
    END;

    -- -------------------------------------------------------------------------
    -- PROMO-T05B: Reject Semester Skipping (Sem 3 -> Sem 7) -> ORA-20006
    -- -------------------------------------------------------------------------
    BEGIN
        promote_student_semester(v_cse001_id, v_sem7_id, NULL);
        assert_true(FALSE, 'PROMO-T05B', 'Expected ORA-20006 for Sem 3->7 skip, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20006, 'PROMO-T05B', 'Semester skipping (3->7) rejected: ' || SQLERRM);
    END;

    -- -------------------------------------------------------------------------
    -- PROMO-T06: Reject Duplicate Target Enrollment (Sem 4 already exists) -> ORA-20007
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t06;
    INSERT INTO enrollments (student_id, semester_id, status) VALUES (v_cse001_id, v_sem4_id, 'COMPLETED');
    BEGIN
        promote_student_semester(v_cse001_id, v_sem4_id, NULL);
        assert_true(FALSE, 'PROMO-T06', 'Expected ORA-20007 for duplicate Sem 4 enrollment, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20007, 'PROMO-T06', 'Duplicate target enrollment rejected: ' || SQLERRM);
    END;
    ROLLBACK TO sp_promo_t06;

    -- -------------------------------------------------------------------------
    -- PROMO-T07A (REAL PROCEDURE-LEVEL ROLLBACK + INVALID APP USER ID):
    -- Calls promote_student_semester(CSE001, Sem 4, 999999).
    -- Inside the actual procedure, Step 8 updates Sem 3 -> COMPLETED and Step 9
    -- inserts Sem 4 -> ACTIVE, then Step 10 raises ORA-20008 for invalid app user.
    -- Caller rolls back and verifies original Sem 3 ACTIVE row and zero unintended changes.
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t07a;
    BEGIN
        promote_student_semester(v_cse001_id, v_sem4_id, 999999);
        assert_true(FALSE, 'PROMO-T07A', 'Expected ORA-20008 for invalid p_app_user_id=999999, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20008, 'PROMO-T07A', 'Real procedure failure after enrollment DML caught: ' || SQLERRM);
            ROLLBACK TO sp_promo_t07a;
    END;

    SELECT t.semester_number, e.status
    INTO v_restored_sem, v_restored_stat
    FROM enrollments e
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE e.student_id = v_cse001_id AND e.status = 'ACTIVE';

    SELECT COUNT(*) INTO v_sem4_cnt FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem4_id;
    SELECT COUNT(*) INTO v_after_hist FROM enrollments WHERE student_id = v_cse001_id;
    SELECT COUNT(*) INTO v_audit_after FROM audit_log;

    assert_true(
        v_restored_sem = 3
        AND v_restored_stat = 'ACTIVE'
        AND v_sem4_cnt = 0
        AND v_after_hist = v_before_hist
        AND v_audit_after = v_audit_before,
        'PROMO-T07A-RB',
        'After procedure-level rollback: Sem ' || v_restored_sem || ' ' || v_restored_stat ||
        ', Sem 4 rows=' || v_sem4_cnt || ', history=' || v_after_hist || ', audit_delta=' || (v_audit_after - v_audit_before)
    );

    -- -------------------------------------------------------------------------
    -- PROMO-T07B (SIMULATED DML-LEVEL ROLLBACK - OUTSIDE PROCEDURE):
    -- Retains direct DML simulation modeling a mid-transaction failure after
    -- closing the old active row and before completing the new insert.
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t07b;
    BEGIN
        UPDATE enrollments SET status = 'COMPLETED'
        WHERE student_id = v_cse001_id AND status = 'ACTIVE';

        INSERT INTO enrollments (student_id, semester_id, status)
        VALUES (v_cse001_id, 999999, 'ACTIVE');
        assert_true(FALSE, 'PROMO-T07B', 'Expected ORA-02291 in simulated DML rollback test, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -2291, 'PROMO-T07B', 'Simulated mid-transaction FK failure caught: ' || SQLERRM);
            ROLLBACK TO sp_promo_t07b;
    END;

    SELECT t.semester_number INTO v_restored_sem
    FROM enrollments e
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE e.student_id = v_cse001_id AND e.status = 'ACTIVE';

    assert_true(
        v_restored_sem = 3,
        'PROMO-T07B-RB',
        'Simulated DML rollback restored CSE001 active semester to Semester ' || v_restored_sem
    );

    -- -------------------------------------------------------------------------
    -- PROMO-T08: Inactive Student Rejected -> ORA-20002
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t08;
    INSERT INTO students (register_number, student_name, email, department_id, status)
    VALUES ('CSE_INACT_T08', 'Inactive Test Student', 'inact_t08@educore.example.org', v_cse_dept_id, 'INACTIVE')
    RETURNING student_id INTO v_temp_stu_id;

    INSERT INTO enrollments (student_id, semester_id, status)
    VALUES (v_temp_stu_id, v_sem3_id, 'ACTIVE');

    BEGIN
        promote_student_semester(v_temp_stu_id, v_sem4_id, NULL);
        assert_true(FALSE, 'PROMO-T08', 'Expected ORA-20002 for INACTIVE student, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20002, 'PROMO-T08', 'Inactive student rejected: ' || SQLERRM);
    END;
    ROLLBACK TO sp_promo_t08;

    -- -------------------------------------------------------------------------
    -- PROMO-T09: Student Without Active Enrollment Rejected -> ORA-20003
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t09;
    INSERT INTO students (register_number, student_name, email, department_id, status)
    VALUES ('CSE_NOENR_T09', 'No Active Enrollment Student', 'noenr_t09@educore.example.org', v_cse_dept_id, 'ACTIVE')
    RETURNING student_id INTO v_temp_stu_id;

    BEGIN
        promote_student_semester(v_temp_stu_id, v_sem4_id, NULL);
        assert_true(FALSE, 'PROMO-T09', 'Expected ORA-20003 for student with no active enrollment, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20003, 'PROMO-T09', 'Student without active enrollment rejected: ' || SQLERRM);
    END;
    ROLLBACK TO sp_promo_t09;

    -- -------------------------------------------------------------------------
    -- PROMO-T10: Successful Promotion WITH Valid Authenticated App User (Audit Log Verified)
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t10;
    INSERT INTO users (username, password_hash, user_role)
    VALUES ('promo_test_admin', 'synthetic_bcrypt_hash_placeholder', 'ADMIN')
    RETURNING user_id INTO v_temp_user_id;

    promote_student_semester(v_cse001_id, v_sem4_id, v_temp_user_id);

    SELECT enrollment_id, status INTO v_new_enr_id, v_new_status
    FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem4_id;

    SELECT status INTO v_old_status
    FROM enrollments WHERE student_id = v_cse001_id AND semester_id = v_sem3_id;

    SELECT COUNT(*) INTO v_active_cnt
    FROM enrollments WHERE student_id = v_cse001_id AND status = 'ACTIVE';

    SELECT COUNT(*) INTO v_audit_match
    FROM audit_log
    WHERE user_id = v_temp_user_id
      AND action_type = 'PROMOTE'
      AND table_name = 'ENROLLMENTS'
      AND record_id = v_new_enr_id;

    assert_true(
        v_old_status = 'COMPLETED'
        AND v_new_status = 'ACTIVE'
        AND v_active_cnt = 1
        AND v_audit_match = 1,
        'PROMO-T10',
        'Valid app user audit log verified: old=' || v_old_status || ', new=' || v_new_status ||
        ', active_cnt=' || v_active_cnt || ', matching_audit_rows=' || v_audit_match
    );
    ROLLBACK TO sp_promo_t10;

    -- -------------------------------------------------------------------------
    -- PROMO-T11: Concurrent Target Semester Modification Protection (FOR UPDATE)
    -- While an uncommitted promotion holds row locks on students -> enrollments -> semesters,
    -- an independent concurrent transaction attempting FOR UPDATE NOWAIT on the target
    -- semester MUST receive ORA-00054 (resource busy). After ROLLBACK, lock is released.
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t11;
    promote_student_semester(v_cse001_id, v_sem4_id, NULL);
    v_lock_err_code := probe_semester_lock_nowait(v_sem4_id);
    assert_true(
        v_lock_err_code = -54,
        'PROMO-T11A',
        'Concurrent target semester FOR UPDATE NOWAIT blocked while promotion open: SQLCODE=' || v_lock_err_code || ' (expected -54 / ORA-00054)'
    );
    ROLLBACK;

    v_lock_err_code := probe_semester_lock_nowait(v_sem4_id);
    assert_true(
        v_lock_err_code = 0,
        'PROMO-T11B',
        'Target semester lock cleanly released after ROLLBACK: SQLCODE=' || v_lock_err_code || ' (expected 0)'
    );

    -- -------------------------------------------------------------------------
    -- PROMO-T12: Even -> Odd Next Academic Year Promotion (Sem 2 2026-2027 EVEN -> Sem 3 2027-2028 ODD)
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t12;
    INSERT INTO students (register_number, student_name, email, department_id, status)
    VALUES ('CSE_EVEN_T12', 'Even To Odd Student', 'even_t12@educore.example.org', v_cse_dept_id, 'ACTIVE')
    RETURNING student_id INTO v_temp_stu_id;

    INSERT INTO enrollments (student_id, semester_id, status)
    VALUES (v_temp_stu_id, v_sem2_id, 'ACTIVE');

    -- Reject same-year EVEN -> ODD (2 2026-2027 EVEN -> 3 2026-2027 ODD) with ORA-20010
    BEGIN
        promote_student_semester(v_temp_stu_id, v_sem3_id, NULL);
        assert_true(FALSE, 'PROMO-T12A', 'Expected ORA-20010 for same-year EVEN->ODD, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20010, 'PROMO-T12A', 'Same-year EVEN->ODD rejected: ' || SQLERRM);
    END;

    -- Accept next-year EVEN -> ODD (2 2026-2027 EVEN -> 3 2027-2028 ODD)
    promote_student_semester(v_temp_stu_id, v_sem3_next_id, NULL);
    SELECT status INTO v_old_status FROM enrollments WHERE student_id = v_temp_stu_id AND semester_id = v_sem2_id;
    SELECT status INTO v_new_status FROM enrollments WHERE student_id = v_temp_stu_id AND semester_id = v_sem3_next_id;
    assert_true(
        v_old_status = 'COMPLETED' AND v_new_status = 'ACTIVE',
        'PROMO-T12B',
        'EVEN->ODD next-year promotion succeeded: old=' || v_old_status || ', new=' || v_new_status
    );
    ROLLBACK TO sp_promo_t12;

    -- -------------------------------------------------------------------------
    -- PROMO-T13: Reject Wrong-Year ODD -> EVEN (Sem 3 2026-2027 ODD -> Sem 4 2027-2028 EVEN) -> ORA-20010
    -- -------------------------------------------------------------------------
    SAVEPOINT sp_promo_t13;
    INSERT INTO semesters (semester_number, academic_year, term)
    VALUES (4, '2027-2028', 'EVEN')
    RETURNING semester_id INTO v_sem4_next_id;

    BEGIN
        promote_student_semester(v_cse001_id, v_sem4_next_id, NULL);
        assert_true(FALSE, 'PROMO-T13', 'Expected ORA-20010 for next-year ODD->EVEN, but succeeded');
    EXCEPTION
        WHEN OTHERS THEN
            assert_true(SQLCODE = -20010, 'PROMO-T13', 'Wrong-year ODD->EVEN rejected: ' || SQLERRM);
    END;
    ROLLBACK TO sp_promo_t13;

    -- Final rollback to guarantee zero residual test state
    ROLLBACK;

    DBMS_OUTPUT.PUT_LINE(RPAD('-', 110, '-'));
    DBMS_OUTPUT.PUT_LINE('SUMMARY: PASSED=' || v_pass_count || ', FAILED=' || v_fail_count);

    IF v_fail_count > 0 THEN
        RAISE_APPLICATION_ERROR(-20999, v_fail_count || ' promotion test assertion(s) FAILED.');
    END IF;
END;
/
