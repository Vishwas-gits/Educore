-- EduCore Day 2: Non-Destructive Constraint & Integrity Negative Tests
-- Uses SAVEPOINT and ROLLBACK TO so valid sample/seed records are NEVER damaged.

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

DECLARE
    v_cse_dept_id  departments.department_id%TYPE;
    v_cse001_id    students.student_id%TYPE;
    v_sem3_id      semesters.semester_id%TYPE;
    v_sem4_id      semesters.semester_id%TYPE;
    v_before_cnt   NUMBER;
    v_after_cnt    NUMBER;
    v_pass_count   NUMBER := 0;
    v_fail_count   NUMBER := 0;

    PROCEDURE print_result(
        p_id       VARCHAR2,
        p_purpose  VARCHAR2,
        p_expected VARCHAR2,
        p_actual   VARCHAR2,
        p_status   VARCHAR2
    ) IS
    BEGIN
        IF p_status = 'PASS' THEN
            v_pass_count := v_pass_count + 1;
        ELSE
            v_fail_count := v_fail_count + 1;
        END IF;
        DBMS_OUTPUT.PUT_LINE(
            RPAD(p_id, 9) || ' | ' ||
            RPAD(p_purpose, 38) || ' | ' ||
            RPAD(p_expected, 16) || ' | ' ||
            p_status || ' | ' || p_actual
        );
    END;
BEGIN
    SELECT COUNT(*) INTO v_before_cnt FROM students;
    SELECT department_id INTO v_cse_dept_id FROM departments WHERE department_code = 'CSE';
    SELECT student_id INTO v_cse001_id FROM students WHERE register_number = 'CSE001';
    SELECT semester_id INTO v_sem3_id FROM semesters WHERE semester_number = 3 AND academic_year = '2026-2027' AND term = 'ODD';
    SELECT semester_id INTO v_sem4_id FROM semesters WHERE semester_number = 4 AND academic_year = '2026-2027' AND term = 'EVEN';

    DBMS_OUTPUT.PUT_LINE('TEST_ID   | PURPOSE                                | EXPECTED         | RESULT | ACTUAL ORACLE ERROR');
    DBMS_OUTPUT.PUT_LINE(RPAD('-', 135, '-'));

    -- DB-T01: Duplicate register_number
    SAVEPOINT sp_t01;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('CSE001', 'Duplicate Reg Test', 'dup_reg@educore.example.org', v_cse_dept_id);
        print_result('DB-T01', 'Duplicate register_number (CSE001)', 'ORA-00001', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T01', 'Duplicate register_number (CSE001)', 'ORA-00001', SQLERRM, CASE WHEN SQLCODE = -1 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t01;

    -- DB-T02: Duplicate email
    SAVEPOINT sp_t02;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('CSE901', 'Duplicate Email Test', 'nila@example.org', v_cse_dept_id);
        print_result('DB-T02', 'Duplicate email (nila@example.org)', 'ORA-00001', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T02', 'Duplicate email (nila@example.org)', 'ORA-00001', SQLERRM, CASE WHEN SQLCODE = -1 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t02;

    -- DB-T03: Invalid department_id foreign key
    SAVEPOINT sp_t03;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('CSE902', 'Invalid Dept Test', 'inv_dept@educore.example.org', 999999);
        print_result('DB-T03', 'Invalid department_id FK (999999)', 'ORA-02291', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T03', 'Invalid department_id FK (999999)', 'ORA-02291', SQLERRM, CASE WHEN SQLCODE = -2291 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t03;

    -- DB-T04A: Missing mandatory field (NULL student_name)
    SAVEPOINT sp_t04a;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('CSE903', NULL, 'null_name@educore.example.org', v_cse_dept_id);
        print_result('DB-T04A', 'NULL mandatory student_name', 'ORA-01400', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T04A', 'NULL mandatory student_name', 'ORA-01400', SQLERRM, CASE WHEN SQLCODE = -1400 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t04a;

    -- DB-T04B: Whitespace-only student_name
    SAVEPOINT sp_t04b;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('CSE904', '     ', 'blank_name@educore.example.org', v_cse_dept_id);
        print_result('DB-T04B', 'Whitespace-only student_name', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T04B', 'Whitespace-only student_name', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t04b;

    -- DB-T05: Invalid semester_number (9)
    SAVEPOINT sp_t05;
    BEGIN
        INSERT INTO semesters (semester_number, academic_year, term)
        VALUES (9, '2026-2027', 'ODD');
        print_result('DB-T05', 'Invalid semester_number (9)', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T05', 'Invalid semester_number (9)', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t05;

    -- DB-T05B: Invalid term parity (Semester 2 with ODD)
    SAVEPOINT sp_t05b;
    BEGIN
        INSERT INTO semesters (semester_number, academic_year, term)
        VALUES (2, '2028-2029', 'ODD');
        print_result('DB-T05B', 'Invalid term parity (Sem 2 ODD)', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T05B', 'Invalid term parity (Sem 2 ODD)', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t05b;

    -- DB-T05C: Non-consecutive academic_year (2026-2029)
    SAVEPOINT sp_t05c;
    BEGIN
        INSERT INTO semesters (semester_number, academic_year, term)
        VALUES (1, '2026-2029', 'ODD');
        print_result('DB-T05C', 'Non-consecutive year (2026-2029)', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T05C', 'Non-consecutive year (2026-2029)', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t05c;

    -- DB-T06: Second ACTIVE enrollment for same student (CSE001)
    SAVEPOINT sp_t06;
    BEGIN
        INSERT INTO enrollments (student_id, semester_id, status)
        VALUES (v_cse001_id, v_sem4_id, 'ACTIVE');
        print_result('DB-T06', 'Second ACTIVE enrollment for CSE001', 'ORA-00001', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T06', 'Second ACTIVE enrollment for CSE001', 'ORA-00001', SQLERRM, CASE WHEN SQLCODE = -1 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t06;

    -- DB-T07A: Invalid student status value
    SAVEPOINT sp_t07a;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id, status)
        VALUES ('CSE905', 'Invalid Status Test', 'inv_stat@educore.example.org', v_cse_dept_id, 'SUSPENDED');
        print_result('DB-T07A', 'Invalid students.status (SUSPENDED)', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T07A', 'Invalid students.status (SUSPENDED)', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t07a;

    -- DB-T07B: Invalid enrollment status value
    SAVEPOINT sp_t07b;
    BEGIN
        INSERT INTO enrollments (student_id, semester_id, status)
        VALUES (v_cse001_id, v_sem4_id, 'DROPPED');
        print_result('DB-T07B', 'Invalid enrollments.status (DROPPED)', 'ORA-02290', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T07B', 'Invalid enrollments.status (DROPPED)', 'ORA-02290', SQLERRM, CASE WHEN SQLCODE = -2290 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t07b;

    -- DB-T08: Referential integrity (enrollment with invalid student_id)
    SAVEPOINT sp_t08;
    BEGIN
        INSERT INTO enrollments (student_id, semester_id, status)
        VALUES (999999, v_sem3_id, 'ACTIVE');
        print_result('DB-T08', 'Invalid student_id FK in enrollments', 'ORA-02291', 'INSERT SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T08', 'Invalid student_id FK in enrollments', 'ORA-02291', SQLERRM, CASE WHEN SQLCODE = -2291 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t08;

    -- DB-T09A: Delete referenced department (CSE)
    SAVEPOINT sp_t09a;
    BEGIN
        DELETE FROM departments WHERE department_id = v_cse_dept_id;
        print_result('DB-T09A', 'Delete referenced department (CSE)', 'ORA-02292', 'DELETE SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T09A', 'Delete referenced department (CSE)', 'ORA-02292', SQLERRM, CASE WHEN SQLCODE = -2292 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t09a;

    -- DB-T09B: Delete referenced semester (Semester 3)
    SAVEPOINT sp_t09b;
    BEGIN
        DELETE FROM semesters WHERE semester_id = v_sem3_id;
        print_result('DB-T09B', 'Delete referenced semester (Sem 3)', 'ORA-02292', 'DELETE SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T09B', 'Delete referenced semester (Sem 3)', 'ORA-02292', SQLERRM, CASE WHEN SQLCODE = -2292 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t09b;

    -- DB-T09C: Delete student with academic enrollment history (CSE001)
    SAVEPOINT sp_t09c;
    BEGIN
        DELETE FROM students WHERE student_id = v_cse001_id;
        print_result('DB-T09C', 'Delete student with enrollments', 'ORA-02292', 'DELETE SUCCEEDED (UNEXPECTED)', 'FAIL');
    EXCEPTION
        WHEN OTHERS THEN
            print_result('DB-T09C', 'Delete student with enrollments', 'ORA-02292', SQLERRM, CASE WHEN SQLCODE = -2292 THEN 'PASS' ELSE 'FAIL' END);
    END;
    ROLLBACK TO sp_t09c;

    ROLLBACK;
    SELECT COUNT(*) INTO v_after_cnt FROM students;
    DBMS_OUTPUT.PUT_LINE(RPAD('-', 135, '-'));
    DBMS_OUTPUT.PUT_LINE('Integrity Check: students before = ' || v_before_cnt || ', after = ' || v_after_cnt || ' (No valid data modified)');
    DBMS_OUTPUT.PUT_LINE('SUMMARY: PASSED=' || v_pass_count || ', FAILED=' || v_fail_count);

    IF v_before_cnt <> v_after_cnt OR v_fail_count > 0 THEN
        RAISE_APPLICATION_ERROR(-20999, 'Constraint test suite FAILED (failed_tests=' || v_fail_count || ').');
    END IF;
END;
/
