-- EduCore Day 2: Synthetic Bulk Seed Script
-- Run ONCE after database/01_schema.sql and database/02_sample.sql in the EDUCORE schema.
-- Adds 99 fictional CSE students (CSE002..CSE100) so total students = 100 while ECE stays at 0.
-- Resolves all surrogate IDs via queries (no hardcoded identity PKs) and prevents duplicate seeding.

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET SERVEROUTPUT ON

DECLARE
    v_existing_seed NUMBER;
    v_cse_dept_id   departments.department_id%TYPE;
    v_student_id    students.student_id%TYPE;
    v_sem_id        semesters.semester_id%TYPE;
    v_prev_sem_id   semesters.semester_id%TYPE;
    v_sem_num       NUMBER;
    v_reg_no        VARCHAR2(24);
    v_name          VARCHAR2(100 CHAR);
    v_email         VARCHAR2(150);
    v_phone         VARCHAR2(16);
    v_dob           DATE;
    v_sem_exists    NUMBER;

    TYPE t_name_arr IS VARRAY(10) OF VARCHAR2(30);
    v_first_names t_name_arr := t_name_arr(
        'Aarav', 'Diya', 'Karthik', 'Meera', 'Pranav',
        'Ananya', 'Rohan', 'Kavya', 'Siddharth', 'Nethra'
    );
    v_last_names t_name_arr := t_name_arr(
        'Rajan', 'Menon', 'Subramanian', 'Nair', 'Krishnan',
        'Iyer', 'Sundaram', 'Vasan', 'Balaji', 'Selvam'
    );
BEGIN
    -- 1. Guard against accidental duplicate seeding
    SELECT COUNT(*) INTO v_existing_seed
    FROM students
    WHERE register_number = 'CSE002';

    IF v_existing_seed > 0 THEN
        RAISE_APPLICATION_ERROR(-20010, 'Seed data already loaded (CSE002 exists). Aborting duplicate seed.');
    END IF;

    -- 2. Resolve CSE department_id dynamically by department_code
    SELECT department_id INTO v_cse_dept_id
    FROM departments
    WHERE department_code = 'CSE';

    -- 3. Ensure all B.E. semesters 1..8 exist for 2026-2027 ODD (preserving Semester 3 from 02_sample.sql)
    FOR s IN 1..8 LOOP
        SELECT COUNT(*) INTO v_sem_exists
        FROM semesters
        WHERE semester_number = s
          AND academic_year = '2026-2027'
          AND term = 'ODD';

        IF v_sem_exists = 0 THEN
            INSERT INTO semesters (semester_number, academic_year, term)
            VALUES (s, '2026-2027', 'ODD');
        END IF;
    END LOOP;

    -- 4. Insert 99 fictional CSE students (CSE002..CSE100) + enrollments
    FOR i IN 2..100 LOOP
        v_reg_no := 'CSE' || LPAD(i, 3, '0');
        v_name   := v_first_names(MOD(i - 2, 10) + 1) || ' ' ||
                    v_last_names(MOD(TRUNC((i - 2) / 10), 10) + 1);
        v_email  := 'cse' || LPAD(i, 3, '0') || '@educore.example.org';
        v_phone  := '9000000' || LPAD(i, 3, '0');
        v_dob    := DATE '2004-01-01' + MOD(i * 19, 1000);

        INSERT INTO students (
            register_number,
            student_name,
            email,
            phone,
            date_of_birth,
            department_id,
            status
        ) VALUES (
            v_reg_no,
            v_name,
            v_email,
            v_phone,
            v_dob,
            v_cse_dept_id,
            'ACTIVE'
        )
        RETURNING student_id INTO v_student_id;

        -- Distribute current active semester cleanly across semesters 1..8
        v_sem_num := MOD(i - 2, 8) + 1;

        SELECT semester_id INTO v_sem_id
        FROM semesters
        WHERE semester_number = v_sem_num
          AND academic_year = '2026-2027'
          AND term = 'ODD';

        -- Add a prior COMPLETED enrollment for students in semesters 2..8 to reflect academic history
        IF v_sem_num > 1 THEN
            SELECT semester_id INTO v_prev_sem_id
            FROM semesters
            WHERE semester_number = v_sem_num - 1
              AND academic_year = '2026-2027'
              AND term = 'ODD';

            INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
            VALUES (v_student_id, v_prev_sem_id, SYSDATE - 180, 'COMPLETED');
        END IF;

        -- Add the single ACTIVE enrollment for the current semester
        INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
        VALUES (v_student_id, v_sem_id, SYSDATE, 'ACTIVE');
    END LOOP;

    COMMIT;
    DBMS_OUTPUT.PUT_LINE('Seed complete: 99 fictional CSE students added (total = 100, ECE = 0).');
END;
/

-- Quick verification summary
SELECT d.department_code, COUNT(s.student_id) AS student_count
FROM departments d
LEFT JOIN students s ON s.department_id = d.department_id
GROUP BY d.department_code
ORDER BY d.department_code;
