-- EduCore PL/SQL Procedures: Semester Promotion (with Arrear Protection) & Graduation
-- Run after database/01_schema.sql (or migrations 07-09) in the target schema.
--
-- TRANSACTION BOUNDARY & LOCKING CONTRACT:
--   Both procedures intentionally contain NO COMMIT and NO ROLLBACK.
--   The Java backend (JDBC) owns transaction boundaries (autoCommit = false)
--   and decides whether to COMMIT or ROLLBACK.
--   Row lock order: students -> enrollments (active) -> semesters (target),
--   blocking concurrent FOR UPDATE/DML until commit or rollback.
--
-- APPLICATION ERROR CODES:
--   -20001 : Student not found
--   -20002 : Student is not ACTIVE
--   -20003 : Student has no ACTIVE enrollment
--   -20004 : Cannot promote beyond final semester (8)
--   -20005 : Target semester not found or invalid
--   -20006 : Invalid semester transition (target must be exactly current semester + 1)
--   -20007 : Duplicate enrollment for target semester
--   -20008 : Invalid application user ID supplied for audit logging
--   -20009 : Invalid target semester term (ODD for odd semesters, EVEN for even semesters)
--   -20010 : Invalid target academic year progression (same year ODD->EVEN, next year EVEN->ODD)
--   -20011 : Pending arrear(s) block promotion or graduation
--   -20012 : Student is already graduated
--   -20013 : Only students with an active Semester 8 enrollment can graduate

WHENEVER SQLERROR EXIT FAILURE

CREATE OR REPLACE PROCEDURE promote_student_semester (
    p_student_id         IN students.student_id%TYPE,
    p_target_semester_id IN semesters.semester_id%TYPE,
    p_app_user_id        IN users.user_id%TYPE DEFAULT NULL
) IS
    v_student_status     students.status%TYPE;
    v_active_enr_id      enrollments.enrollment_id%TYPE;
    v_curr_sem_id        semesters.semester_id%TYPE;
    v_curr_sem_num       semesters.semester_number%TYPE;
    v_curr_acad_year     semesters.academic_year%TYPE;
    v_curr_term          semesters.term%TYPE;
    v_target_sem_num     semesters.semester_number%TYPE;
    v_target_acad_year   semesters.academic_year%TYPE;
    v_target_term        semesters.term%TYPE;
    v_expected_sem_num   semesters.semester_number%TYPE;
    v_expected_term      semesters.term%TYPE;
    v_expected_acad_year semesters.academic_year%TYPE;
    v_curr_start_year    NUMBER;
    v_admission_year     batches.admission_year%TYPE;
    v_target_start_year  NUMBER;
    v_pending_arrears    NUMBER;
    v_dup_count          NUMBER;
    v_user_count         NUMBER;
    v_new_enr_id         enrollments.enrollment_id%TYPE;
BEGIN
    -- 1. Validate required inputs
    IF p_student_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20001, 'Student ID is required.');
    END IF;

    IF p_target_semester_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20005, 'Target semester ID is required.');
    END IF;

    -- 2. Validate student exists and acquire row lock (FOR UPDATE) to prevent concurrent
    --    promotion / graduation / arrear races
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

    -- 3. Validate and lock existing ACTIVE enrollment and read current semester details
    BEGIN
        SELECT e.enrollment_id, e.semester_id, t.semester_number, t.academic_year, t.term
        INTO v_active_enr_id, v_curr_sem_id, v_curr_sem_num, v_curr_acad_year, v_curr_term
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

    -- 5. Enforce pending arrear protection (blocks promotion if ANY pending arrear exists)
    SELECT COUNT(*)
    INTO v_pending_arrears
    FROM student_arrears sa
    JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
    WHERE e.student_id = p_student_id
      AND sa.arrear_status = 'PENDING';

    IF v_pending_arrears > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20011,
            'Promotion blocked: student_id=' || p_student_id ||
            ' has ' || v_pending_arrears || ' pending arrear(s).'
        );
    END IF;

    -- Validate current semester academic year format before computing progression
    IF NOT REGEXP_LIKE(v_curr_acad_year, '^[0-9]{4}-[0-9]{4}$')
       OR TO_NUMBER(SUBSTR(v_curr_acad_year, 6, 4)) <> TO_NUMBER(SUBSTR(v_curr_acad_year, 1, 4)) + 1 THEN
        RAISE_APPLICATION_ERROR(
            -20010,
            'Current enrollment has invalid academic_year format (' || v_curr_acad_year || ').'
        );
    END IF;

    -- 6. Validate target semester exists and lock row (FOR UPDATE)
    BEGIN
        SELECT semester_number, academic_year, term
        INTO v_target_sem_num, v_target_acad_year, v_target_term
        FROM semesters
        WHERE semester_id = p_target_semester_id
        FOR UPDATE;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            RAISE_APPLICATION_ERROR(-20005, 'Target semester not found for semester_id=' || p_target_semester_id);
    END;

    -- 7. Enforce sequential semester number, term parity, and academic year progression
    v_expected_sem_num := v_curr_sem_num + 1;
    v_expected_term    := CASE WHEN MOD(v_expected_sem_num, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
    v_curr_start_year  := TO_NUMBER(SUBSTR(v_curr_acad_year, 1, 4));

    IF MOD(v_curr_sem_num, 2) = 1 THEN
        v_expected_acad_year := v_curr_acad_year;
    ELSE
        v_expected_acad_year := TO_CHAR(v_curr_start_year + 1) || '-' || TO_CHAR(v_curr_start_year + 2);
    END IF;

    IF v_target_sem_num <> v_expected_sem_num OR v_target_sem_num > 8 THEN
        RAISE_APPLICATION_ERROR(
            -20006,
            'Invalid semester transition: must promote sequentially from semester ' ||
            v_curr_sem_num || ' to semester ' || v_expected_sem_num ||
            ' (requested semester ' || v_target_sem_num || ').'
        );
    END IF;

    IF UPPER(TRIM(v_target_term)) <> v_expected_term THEN
        RAISE_APPLICATION_ERROR(
            -20009,
            'Invalid target semester term: semester ' || v_expected_sem_num ||
            ' requires term ' || v_expected_term || ' (got ' || v_target_term || ').'
        );
    END IF;

    IF TRIM(v_target_acad_year) <> v_expected_acad_year THEN
        RAISE_APPLICATION_ERROR(
            -20010,
            'Invalid target academic year: promoting from semester ' || v_curr_sem_num ||
            ' (' || v_curr_acad_year || ') requires academic year ' || v_expected_acad_year ||
            ' (requested ' || v_target_acad_year || ').'
        );
    END IF;

    -- Validate target academic year never precedes student admission batch year (when section assigned)
    BEGIN
        SELECT b.admission_year
        INTO v_admission_year
        FROM students s
        JOIN sections sec ON sec.section_id = s.section_id
        JOIN batches b ON b.batch_id = sec.batch_id
        WHERE s.student_id = p_student_id;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            v_admission_year := NULL;
    END;

    IF v_admission_year IS NOT NULL THEN
        v_target_start_year := TO_NUMBER(SUBSTR(v_target_acad_year, 1, 4));
        IF v_target_start_year < v_admission_year THEN
            RAISE_APPLICATION_ERROR(
                -20041,
                'Target academic year (' || v_target_acad_year ||
                ') cannot precede student admission batch year (' || v_admission_year || ').'
            );
        END IF;
    END IF;

    -- 8. Reject duplicate enrollment for (student_id, target_semester_id)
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

    -- 9. Complete current active enrollment (preserves academic history)
    UPDATE enrollments
    SET status = 'COMPLETED'
    WHERE enrollment_id = v_active_enr_id;

    -- 10. Insert next active enrollment
    INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
    VALUES (p_student_id, p_target_semester_id, SYSDATE, 'ACTIVE')
    RETURNING enrollment_id INTO v_new_enr_id;

    -- 11. Conditional audit logging ONLY when authenticated application user identity is supplied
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

-- =============================================================================
-- GRADUATE_STUDENT: Explicit administrator-controlled Semester 8 graduation
-- =============================================================================
CREATE OR REPLACE PROCEDURE graduate_student (
    p_student_id  IN students.student_id%TYPE,
    p_app_user_id IN users.user_id%TYPE DEFAULT NULL
) IS
    v_student_status  students.status%TYPE;
    v_active_enr_id   enrollments.enrollment_id%TYPE;
    v_curr_sem_num    semesters.semester_number%TYPE;
    v_pending_arrears NUMBER;
    v_user_count      NUMBER;
BEGIN
    IF p_student_id IS NULL THEN
        RAISE_APPLICATION_ERROR(-20001, 'Student ID is required.');
    END IF;

    -- 1. Lock student row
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

    IF v_student_status = 'GRADUATED' THEN
        RAISE_APPLICATION_ERROR(-20012, 'Student is already graduated (student_id=' || p_student_id || ').');
    END IF;

    IF v_student_status <> 'ACTIVE' THEN
        RAISE_APPLICATION_ERROR(-20002, 'Only ACTIVE students can graduate (current status=' || v_student_status || ').');
    END IF;

    -- 2. Lock active enrollment and verify Semester 8
    BEGIN
        SELECT e.enrollment_id, t.semester_number
        INTO v_active_enr_id, v_curr_sem_num
        FROM enrollments e
        JOIN semesters t ON t.semester_id = e.semester_id
        WHERE e.student_id = p_student_id
          AND e.status = 'ACTIVE'
        FOR UPDATE OF e.status;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            RAISE_APPLICATION_ERROR(-20003, 'No ACTIVE enrollment found for student_id=' || p_student_id);
    END;

    IF v_curr_sem_num <> 8 THEN
        RAISE_APPLICATION_ERROR(
            -20013,
            'Only students with an active Semester 8 enrollment can graduate (current semester=' || v_curr_sem_num || ').'
        );
    END IF;

    -- 3. Reject graduation if any pending arrear exists
    SELECT COUNT(*)
    INTO v_pending_arrears
    FROM student_arrears sa
    JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
    WHERE e.student_id = p_student_id
      AND sa.arrear_status = 'PENDING';

    IF v_pending_arrears > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20011,
            'Graduation blocked: student_id=' || p_student_id ||
            ' has ' || v_pending_arrears || ' pending arrear(s).'
        );
    END IF;

    -- 4. Complete Semester 8 enrollment and mark student GRADUATED
    UPDATE enrollments
    SET status = 'COMPLETED'
    WHERE enrollment_id = v_active_enr_id;

    UPDATE students
    SET status = 'GRADUATED'
    WHERE student_id = p_student_id;

    -- 5. Audit log
    IF p_app_user_id IS NOT NULL THEN
        SELECT COUNT(*)
        INTO v_user_count
        FROM users
        WHERE user_id = p_app_user_id;

        IF v_user_count = 0 THEN
            RAISE_APPLICATION_ERROR(-20008, 'Invalid application user_id=' || p_app_user_id || ' for audit log.');
        END IF;

        INSERT INTO audit_log (user_id, action_type, table_name, record_id)
        VALUES (p_app_user_id, 'GRADUATE', 'STUDENTS', p_student_id);
    END IF;
END graduate_student;
/

SHOW ERRORS PROCEDURE graduate_student;
