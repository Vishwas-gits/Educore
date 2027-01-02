-- EduCore Day 3: Semester Promotion PL/SQL Procedure
-- Run after database/01_schema.sql in the EDUCORE schema.
--
-- TRANSACTION BOUNDARY & LOCKING CONTRACT:
--   This procedure intentionally contains NO COMMIT and NO ROLLBACK.
--   The Java backend (JDBC) owns transaction boundaries (autoCommit = false)
--   and decides whether to COMMIT or ROLLBACK.
--   Row lock order: students -> enrollments (active) -> semesters (target),
--   blocking concurrent FOR UPDATE/DML on the target semester until commit or rollback.
--
-- PARAMETER SIGNATURE (for Java CallableStatement):
--   1. p_student_id         IN NUMBER  (Required) - students.student_id
--   2. p_target_semester_id IN NUMBER  (Required) - semesters.semester_id
--   3. p_app_user_id        IN NUMBER  (Optional, DEFAULT NULL) - authenticated users.user_id
--
-- APPLICATION ERROR CODES:
--   -20001 : Student not found
--   -20002 : Student is not ACTIVE
--   -20003 : Student has no ACTIVE enrollment to promote
--   -20004 : Cannot promote beyond final semester (8)
--   -20005 : Target semester not found or invalid
--   -20006 : Invalid semester transition (target must be exactly current semester + 1)
--   -20007 : Duplicate enrollment for target semester
--   -20008 : Invalid application user ID supplied for audit logging

WHENEVER SQLERROR EXIT FAILURE

CREATE OR REPLACE PROCEDURE promote_student_semester (
    p_student_id         IN students.student_id%TYPE,
    p_target_semester_id IN semesters.semester_id%TYPE,
    p_app_user_id        IN users.user_id%TYPE DEFAULT NULL
) IS
    v_student_status students.status%TYPE;
    v_active_enr_id  enrollments.enrollment_id%TYPE;
    v_curr_sem_id    semesters.semester_id%TYPE;
    v_curr_sem_num   semesters.semester_number%TYPE;
    v_target_sem_num semesters.semester_number%TYPE;
    v_dup_count      NUMBER;
    v_user_count     NUMBER;
    v_new_enr_id     enrollments.enrollment_id%TYPE;
BEGIN
    -- 1. Validate required inputs
    IF p_student_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20001, 'Student ID is required.');
    END IF;

    IF p_target_semester_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20005, 'Target semester ID is required.');
    END IF;

    -- 2. Validate student exists and acquire row lock (FOR UPDATE) to prevent concurrent promotions
    BEGIN
        SELECT status
        INTO v_student_status
        FROM students
        WHERE student_id = p_student_id
        FOR UPDATE;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            RAISE_APPLICATION_ERROR(-20001, 'Student not found for student_id=' || p_student_id);
    END;

    IF v_student_status <> 'ACTIVE' THEN
        RAISE_APPLICATION_ERROR(-20002, 'Only ACTIVE students can be promoted (current status=' || v_student_status || ').');
    END IF;

    -- 3. Validate and lock existing ACTIVE enrollment
    BEGIN
        SELECT e.enrollment_id, e.semester_id, t.semester_number
        INTO v_active_enr_id, v_curr_sem_id, v_curr_sem_num
        FROM enrollments e
        JOIN semesters t ON t.semester_id = e.semester_id
        WHERE e.student_id = p_student_id
          AND e.status = 'ACTIVE'
        FOR UPDATE OF e.status;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            RAISE_APPLICATION_ERROR(-20003, 'No ACTIVE enrollment found for student_id=' || p_student_id);
    END;

    -- 4. Reject promotion beyond B.E. Semester 8
    IF v_curr_sem_num >= 8 THEN
        RAISE_APPLICATION_ERROR(-20004, 'Student is already in final semester (8) and cannot be promoted further.');
    END IF;

    -- 5. Validate target semester exists and lock row (FOR UPDATE) to prevent concurrent
    --    SemesterDao.update/deleteById races (preserves students -> enrollments -> semesters lock order)
    BEGIN
        SELECT semester_number
        INTO v_target_sem_num
        FROM semesters
        WHERE semester_id = p_target_semester_id
        FOR UPDATE;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            RAISE_APPLICATION_ERROR(-20005, 'Target semester not found for semester_id=' || p_target_semester_id);
    END;

    -- 6. Enforce sequential promotion (exactly current semester + 1, within 1..8)
    IF v_target_sem_num <> v_curr_sem_num + 1 OR v_target_sem_num > 8 THEN
        RAISE_APPLICATION_ERROR(
            -20006,
            'Invalid semester transition: must promote sequentially from semester ' ||
            v_curr_sem_num || ' to semester ' || (v_curr_sem_num + 1) ||
            ' (requested semester ' || v_target_sem_num || ').'
        );
    END IF;

    -- 7. Reject duplicate enrollment for (student_id, target_semester_id)
    SELECT COUNT(*)
    INTO v_dup_count
    FROM enrollments
    WHERE student_id = p_student_id
      AND semester_id = p_target_semester_id;

    IF v_dup_count > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20007,
            'Duplicate enrollment: student_id=' || p_student_id ||
            ' already has an enrollment for semester_id=' || p_target_semester_id
        );
    END IF;

    -- 8. Complete current active enrollment (preserves academic history)
    UPDATE enrollments
    SET status = 'COMPLETED'
    WHERE enrollment_id = v_active_enr_id;

    -- 9. Insert next active enrollment
    INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
    VALUES (p_student_id, p_target_semester_id, SYSDATE, 'ACTIVE')
    RETURNING enrollment_id INTO v_new_enr_id;

    -- 10. Conditional audit logging ONLY when authenticated application user identity is supplied
    IF p_app_user_id IS NOT NULL THEN
        SELECT COUNT(*)
        INTO v_user_count
        FROM users
        WHERE user_id = p_app_user_id;

        IF v_user_count = 0 THEN
            RAISE_APPLICATION_ERROR(-20008, 'Invalid application user_id=' || p_app_user_id || ' for audit log.');
        END IF;

        INSERT INTO audit_log (user_id, action_type, table_name, record_id)
        VALUES (p_app_user_id, 'PROMOTE', 'ENROLLMENTS', v_new_enr_id);
    END IF;
END promote_student_semester;
/

SHOW ERRORS PROCEDURE promote_student_semester;
