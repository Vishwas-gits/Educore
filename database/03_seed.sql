-- EduCore Day 2: Synthetic Bulk Seed Script (Updated for Valid ODD/EVEN Terms & Academic Year Progression)
-- Run ONCE after database/01_schema.sql and database/02_sample.sql in the EDUCORE schema.
-- Adds 99 fictional CSE students (CSE002..CSE100) so total students = 100 while ECE stays at 0.
-- Resolves all surrogate IDs via queries (no hardcoded identity PKs) and prevents duplicate seeding.

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET SERVEROUTPUT ON

DECLARE
    v_existing_seed NUMBER;
    v_cse_dept_id   departments.department_id%TYPE;
    v_adm_year      NUMBER(4);
    v_batch_id      batches.batch_id%TYPE;
    v_section_id    sections.section_id%TYPE;
    v_student_id    students.student_id%TYPE;
    v_sem_id        semesters.semester_id%TYPE;
    v_prev_sem_id   semesters.semester_id%TYPE;
    v_sem_num       NUMBER;
    v_term          VARCHAR2(12);
    v_prev_term     VARCHAR2(12);
    v_prev_year     VARCHAR2(9);
    v_reg_no        VARCHAR2(24);
    v_name          VARCHAR2(100 CHAR);
    v_email         VARCHAR2(150);
    v_phone         VARCHAR2(16);
    v_dob           DATE;

    TYPE t_name_arr IS VARRAY(10) OF VARCHAR2(30);
    v_first_names t_name_arr := t_name_arr(
        'Aarav', 'Diya', 'Karthik', 'Meera', 'Pranav',
        'Ananya', 'Rohan', 'Kavya', 'Siddharth', 'Nethra'
    );
    v_last_names t_name_arr := t_name_arr(
        'Rajan', 'Menon', 'Subramanian', 'Nair', 'Krishnan',
        'Iyer', 'Sundaram', 'Vasan', 'Balaji', 'Selvam'
    );

    PROCEDURE ensure_semester(p_num IN NUMBER, p_year IN VARCHAR2) IS
        v_expected_term VARCHAR2(12) := CASE WHEN MOD(p_num, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
        v_exists        NUMBER;
    BEGIN
        SELECT COUNT(*) INTO v_exists
        FROM semesters
        WHERE semester_number = p_num
          AND academic_year = p_year
          AND term = v_expected_term;

        IF v_exists = 0 THEN
            INSERT INTO semesters (semester_number, academic_year, term)
            VALUES (p_num, p_year, v_expected_term);
        END IF;
    END;
BEGIN
    -- 1. Guard against accidental duplicate seeding
    SELECT COUNT(*) INTO v_existing_seed
    FROM students
    WHERE register_number = 'CSE002';

    IF v_existing_seed > 0 THEN
        RAISE_APPLICATION_ERROR(-20011, 'Seed data already loaded (CSE002 exists). Aborting duplicate seed.');
    END IF;

    -- 2. Resolve CSE department_id dynamically by department_code
    SELECT department_id INTO v_cse_dept_id
    FROM departments
    WHERE department_code = 'CSE';

    -- 3. Ensure valid semesters exist across multiple academic years (supports multiple batches & promotion targets):
    --    * 2025-2026 EVEN (2, 4, 6) for prior COMPLETED history of students currently in 2026-2027 ODD (3, 5, 7)
    --    * 2026-2027 ODD (1, 3, 5, 7) and EVEN (2, 4, 6, 8) for active students
    --    * 2027-2028 ODD (3, 5, 7) for valid next-year promotion targets of students currently in 2026-2027 EVEN (2, 4, 6)
    FOR s IN 1..8 LOOP
        ensure_semester(s, '2026-2027');
    END LOOP;
    ensure_semester(2, '2025-2026');
    ensure_semester(4, '2025-2026');
    ensure_semester(6, '2025-2026');
    ensure_semester(3, '2027-2028');
    ensure_semester(5, '2027-2028');
    ensure_semester(7, '2027-2028');

    -- 4. Insert 99 fictional CSE students (CSE002..CSE100) + historically accurate enrollments
    FOR i IN 2..100 LOOP
        v_reg_no := 'CSE' || LPAD(i, 3, '0');
        v_name   := v_first_names(MOD(i - 2, 10) + 1) || ' ' ||
                    v_last_names(MOD(TRUNC((i - 2) / 10), 10) + 1);
        v_email  := 'cse' || LPAD(i, 3, '0') || '@educore.example.org';
        v_phone  := '9000000' || LPAD(i, 3, '0');
        v_dob    := DATE '2004-01-01' + MOD(i * 19, 1000);

        -- Distribute current active semester cleanly across semesters 1..8 in 2026-2027
        v_sem_num  := MOD(i - 2, 8) + 1;
        v_term     := CASE WHEN MOD(v_sem_num, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
        v_adm_year := 2026 - FLOOR((v_sem_num - 1) / 2);

        BEGIN
            SELECT batch_id INTO v_batch_id
            FROM batches WHERE admission_year = v_adm_year AND graduation_year = v_adm_year + 4;
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO batches (admission_year, graduation_year, status)
            VALUES (v_adm_year, v_adm_year + 4, 'ACTIVE')
            RETURNING batch_id INTO v_batch_id;
        END;

        BEGIN
            SELECT section_id INTO v_section_id
            FROM sections
            WHERE department_id = v_cse_dept_id AND batch_id = v_batch_id AND section_name = 'A';
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO sections (department_id, batch_id, section_name, capacity, status)
            VALUES (v_cse_dept_id, v_batch_id, 'A', 60, 'ACTIVE')
            RETURNING section_id INTO v_section_id;
        END;

        INSERT INTO students (
            register_number,
            student_name,
            email,
            phone,
            date_of_birth,
            department_id,
            section_id,
            status
        ) VALUES (
            v_reg_no,
            v_name,
            v_email,
            v_phone,
            v_dob,
            v_cse_dept_id,
            v_section_id,
            'ACTIVE'
        )
        RETURNING student_id INTO v_student_id;

        SELECT semester_id INTO v_sem_id
        FROM semesters
        WHERE semester_number = v_sem_num
          AND academic_year = '2026-2027'
          AND term = v_term;

        -- Add a prior COMPLETED enrollment with accurate academic year progression:
        --   EVEN active (2,4,6,8) in 2026-2027 -> prior ODD (1,3,5,7) in SAME year 2026-2027
        --   ODD  active (3,5,7)   in 2026-2027 -> prior EVEN (2,4,6)  in PREVIOUS year 2025-2026
        IF v_sem_num > 1 THEN
            v_prev_term := CASE WHEN MOD(v_sem_num - 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
            v_prev_year := CASE WHEN MOD(v_sem_num, 2) = 0 THEN '2026-2027' ELSE '2025-2026' END;

            SELECT semester_id INTO v_prev_sem_id
            FROM semesters
            WHERE semester_number = v_sem_num - 1
              AND academic_year = v_prev_year
              AND term = v_prev_term;

            INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
            VALUES (v_student_id, v_prev_sem_id, SYSDATE - 180, 'COMPLETED');
        END IF;

        -- Add the single ACTIVE enrollment for the current semester
        INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
        VALUES (v_student_id, v_sem_id, SYSDATE, 'ACTIVE');
    END LOOP;

    COMMIT;
    DBMS_OUTPUT.PUT_LINE('Seed complete: 99 fictional CSE students added (total = 100, ECE = 0) with valid ODD/EVEN terms.');
END;
/

-- Quick verification summary
SELECT d.department_code, COUNT(s.student_id) AS student_count
FROM departments d
LEFT JOIN students s ON s.department_id = d.department_id
GROUP BY d.department_code
ORDER BY d.department_code;
