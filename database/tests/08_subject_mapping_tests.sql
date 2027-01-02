-- =============================================================================
-- SQL Test 08: Subject & Curriculum Mapping Constraints
-- Expected outcome: Common subject shared across departments; duplicates & bad semesters rejected.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_d1     NUMBER;
    v_d2     NUMBER;
    v_subj   NUMBER;
    v_failed BOOLEAN;
BEGIN
    SAVEPOINT sp_t08;

    INSERT INTO departments (department_code, department_name) VALUES ('T08D1', 'Test Dept 08 A') RETURNING department_id INTO v_d1;
    INSERT INTO departments (department_code, department_name) VALUES ('T08D2', 'Test Dept 08 B') RETURNING department_id INTO v_d2;

    -- 1. Lowercase subject_code rejected
    v_failed := FALSE;
    BEGIN
        INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('cs9999', 'Lowercase Test', 3);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2290 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20910, 'FAIL: Lowercase subject_code was not rejected.'); END IF;

    -- 2. Valid subject + duplicate code rejected
    INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('T08SUB1', 'Common Test Subject', 4) RETURNING subject_id INTO v_subj;
    v_failed := FALSE;
    BEGIN
        INSERT INTO subjects (subject_code, subject_name, credits) VALUES ('T08SUB1', 'Duplicate Code', 3);
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN v_failed := TRUE;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20911, 'FAIL: Duplicate subject_code was not rejected.'); END IF;

    -- 3. Common subject mapped to two different departments succeeds
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d1, v_subj, 1);
    INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d2, v_subj, 1);

    -- 4. Duplicate mapping rejected
    v_failed := FALSE;
    BEGIN
        INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d1, v_subj, 1);
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN v_failed := TRUE;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20912, 'FAIL: Duplicate department_subject mapping was not rejected.'); END IF;

    -- 5. Invalid semester number 9 rejected
    v_failed := FALSE;
    BEGIN
        INSERT INTO department_subjects (department_id, subject_id, semester_number) VALUES (v_d1, v_subj, 9);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2290 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20913, 'FAIL: Semester number 9 was not rejected.'); END IF;

    ROLLBACK TO sp_t08;
    DBMS_OUTPUT.PUT_LINE('[PASS] 08_subject_mapping_tests: All 5 subject/curriculum checks passed.');
END;
/
