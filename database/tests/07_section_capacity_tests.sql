-- =============================================================================
-- SQL Test 07: Section Capacity Enforcement (60th allowed, 61st rejected, inactive rejected)
-- Expected outcome: 60th student succeeds; 61st fails with -20023; inactive fails with -20022.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_dept  NUMBER;
    v_batch NUMBER;
    v_sec   NUMBER;
    v_inact NUMBER;
    v_failed BOOLEAN;
BEGIN
    SAVEPOINT sp_t07;

    INSERT INTO departments (department_code, department_name) VALUES ('T07D', 'Test Dept 07') RETURNING department_id INTO v_dept;
    INSERT INTO batches (admission_year, graduation_year) VALUES (2041, 2045) RETURNING batch_id INTO v_batch;
    INSERT INTO sections (department_id, batch_id, section_name, capacity, status)
    VALUES (v_dept, v_batch, 'A', 60, 'ACTIVE') RETURNING section_id INTO v_sec;
    INSERT INTO sections (department_id, batch_id, section_name, capacity, status)
    VALUES (v_dept, v_batch, 'B', 60, 'INACTIVE') RETURNING section_id INTO v_inact;

    -- Fill exactly 60 seats
    FOR i IN 1 .. 60 LOOP
        INSERT INTO students (register_number, student_name, email, department_id, section_id)
        VALUES ('T07S' || LPAD(i, 3, '0'), 'Cap Student ' || i, 't07s' || i || '@test.edu', v_dept, v_sec);
    END LOOP;

    -- 61st student must be rejected (-20023)
    v_failed := FALSE;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id, section_id)
        VALUES ('T07S061', 'Overflow Student', 't07s061@test.edu', v_dept, v_sec);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20023 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20907, 'FAIL: 61st student in capacity-60 section was not rejected.'); END IF;

    -- Assigning to INACTIVE section must be rejected (-20022)
    v_failed := FALSE;
    BEGIN
        INSERT INTO students (register_number, student_name, email, department_id, section_id)
        VALUES ('T07INACT', 'Inactive Sec Student', 't07inact@test.edu', v_dept, v_inact);
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20022 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20908, 'FAIL: Inactive section assignment was not rejected.'); END IF;

    -- Reducing capacity below occupied (59 < 60) must be rejected (-20024)
    v_failed := FALSE;
    BEGIN
        UPDATE sections SET capacity = 59 WHERE section_id = v_sec;
    EXCEPTION WHEN OTHERS THEN
        IF SQLCODE = -20024 THEN v_failed := TRUE; ELSE RAISE; END IF;
    END;
    IF NOT v_failed THEN RAISE_APPLICATION_ERROR(-20909, 'FAIL: Capacity reduction below occupied count was not rejected.'); END IF;

    ROLLBACK TO sp_t07;
    DBMS_OUTPUT.PUT_LINE('[PASS] 07_section_capacity_tests: All capacity & inactive-section checks passed.');
END;
/
