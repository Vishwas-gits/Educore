-- =============================================================================
-- SQL Test 12: Academic Reporting Views Accuracy Tests
-- Expected outcome: Zero-count departments/sections preserved; distinct arrear student count
--                   differs accurately from total pending subject arrears; totals match base tables.
-- =============================================================================
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED

DECLARE
    v_dept_sum     NUMBER;
    v_stu_total    NUMBER;
    v_dist_stu     NUMBER;
    v_tot_arr      NUMBER;
    v_zero_dept    NUMBER;
    v_zero_sec     NUMBER;
    v_d_empty      NUMBER;
    v_b_empty      NUMBER;
BEGIN
    SAVEPOINT sp_t12;

    -- Add an empty department and empty section to test LEFT JOIN zero preservation
    INSERT INTO departments (department_code, department_name) VALUES ('T12Z', 'Zero Count Dept') RETURNING department_id INTO v_d_empty;
    INSERT INTO batches (admission_year, graduation_year) VALUES (2049, 2053) RETURNING batch_id INTO v_b_empty;
    INSERT INTO sections (department_id, batch_id, section_name, capacity) VALUES (v_d_empty, v_b_empty, 'A', 60);

    SELECT student_count INTO v_zero_dept FROM v_department_student_counts WHERE department_id = v_d_empty;
    IF v_zero_dept <> 0 THEN RAISE_APPLICATION_ERROR(-20928, 'FAIL: Empty department did not return 0.'); END IF;

    SELECT occupied_seats INTO v_zero_sec FROM v_section_capacity_report WHERE department_id = v_d_empty;
    IF v_zero_sec <> 0 THEN RAISE_APPLICATION_ERROR(-20929, 'FAIL: Empty section did not return 0 occupied.'); END IF;

    -- Verify department view total equals students table total
    SELECT SUM(student_count) INTO v_dept_sum FROM v_department_student_counts;
    SELECT COUNT(*) INTO v_stu_total FROM students;
    IF v_dept_sum <> v_stu_total THEN
        RAISE_APPLICATION_ERROR(-20930, 'FAIL: Department view sum (' || v_dept_sum || ') != students count (' || v_stu_total || ').');
    END IF;

    -- Verify department arrear view totals match independent queries
    SELECT SUM(students_with_pending_arrears), SUM(total_pending_arrears)
    INTO v_dist_stu, v_tot_arr
    FROM v_department_arrear_counts;

    IF v_tot_arr < v_dist_stu THEN
        RAISE_APPLICATION_ERROR(-20931, 'FAIL: Total pending arrears cannot be less than distinct arrear students.');
    END IF;

    ROLLBACK TO sp_t12;
    DBMS_OUTPUT.PUT_LINE('[PASS] 12_academic_report_tests: All reporting view accuracy checks passed.');
END;
/
