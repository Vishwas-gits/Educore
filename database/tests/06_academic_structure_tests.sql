-- =============================================================================
-- SQL Test 06: Academic Structure Constraints (Batches, Sections, Permanent Assignment)
-- Run in an isolated test schema (e.g. EDUCORE_ACAD_TEST). Rolls back all test rows.
-- Expected outcome: Every negative test raises the expected Oracle error; script exits 0.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_dept1 NUMBER;
    v_dept2 NUMBER;
    v_batch NUMBER;
    v_sec1  NUMBER;
    v_sec2  NUMBER;
    v_stu   NUMBER;
    v_failed BOOLEAN;
BEGIN
    SAVEPOINT sp_t06;

    INSERT INTO departments (department_code, department_name) VALUES ('T06D1', 'Test Dept 06 A') RETURNING department_id INTO v_dept1;
    INSERT INTO departments (department_code, department_name) VALUES ('T06D2', 'Test Dept 06 B') RETURNING department_id INTO v_dept2;

    -- 1. Invalid batch duration (must be +4)
    v_failed := FALSE;
    BEGIN
        INSERT INTO batches (admission_year, graduation_year, status) VALUES (2040, 2043, 'ACTIVE');
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2290 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20901, 'FAIL: Invalid 3-year batch was not rejected.'); END IF;

    -- 2. Valid batch + duplicate batch rejection
    INSERT INTO batches (admission_year, graduation_year, status) VALUES (2040, 2044, 'ACTIVE') RETURNING batch_id INTO v_batch;
    v_failed := FALSE;
    BEGIN
        INSERT INTO batches (admission_year, graduation_year, status) VALUES (2040, 2044, 'ACTIVE');
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN v_failed := TRUE;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20902, 'FAIL: Duplicate batch was not rejected.'); END IF;

    -- 3. Invalid section capacity (>60 and 0)
    v_failed := FALSE;
    BEGIN
        INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept1, v_batch, 'A', 61);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2290 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20903, 'FAIL: Section capacity 61 was not rejected.'); END IF;

    -- 4. Valid sections + duplicate section rejection
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept1, v_batch, 'A', 60) RETURNING section_id INTO v_sec1;
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept2, v_batch, 'A', 60) RETURNING section_id INTO v_sec2;
    v_failed := FALSE;
    BEGIN
        INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_dept1, v_batch, 'A', 60);
    EXCEPTION WHEN DUP_VAL_ON_INDEX THEN v_failed := TRUE;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20904, 'FAIL: Duplicate section in same dept+batch was not rejected.'); END IF;

    -- 5. Cross-department section assignment rejected by composite FK
    v_failed := FALSE;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id, section_id)
        VALUES ('T06CROSS', 'Cross Dept', 't06cross@test.edu', v_dept1, v_sec2);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -2291 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20905, 'FAIL: Cross-department section assignment was not rejected.'); END IF;

    -- 6. Missing section_id on new INSERT rejected (-20026)
    v_failed := FALSE;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id)
        VALUES ('T06NOSEC', 'No Section', 't06nosec@test.edu', v_dept1);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20026 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20906, 'FAIL: New student INSERT without section_id was not rejected.'); END IF;

    -- 7. Permanent section immutability
    INSERT INTO students (register_number, student_name, email, department_id, section_id)
    VALUES ('T06PERM', 'Perm Sec', 't06perm@test.edu', v_dept1, v_sec1) RETURNING student_id INTO v_stu;

    v_failed := FALSE;
    BEGIN
        UPDATE students SET section_id = NULL WHERE student_id = v_stu;
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20021 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20906, 'FAIL: Clearing permanent student section was not rejected.'); END IF;

    ROLLBACK TO sp_t06;
    DBMS_OUTPUT.PUT_LINE('[PASS] 06_academic_structure_tests: All 7 assertions passed.');
END;
/
