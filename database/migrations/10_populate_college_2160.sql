-- =============================================================================
-- EduCore Migration 10: Idempotent Primary Database College Population (2,160 Students)
-- =============================================================================
-- PURPOSE:
--   Safely populates the primary EDUCORE database (post-migrations 07-09) to the
--   complete 5-department, 4-batch, 36-section, 2,160-student college dataset
--   while 100% preserving all existing students, enrollment histories, users,
--   and audit_log records.
--
-- DATA PRESERVATION & IDEMPOTENCY GUARANTEES:
--   * Never deletes or overwrites any existing student, enrollment, user, or audit row.
--   * Audits every unassigned legacy student before assigning permanent sections;
--     aborts cleanly if any incompatible legacy record is found.
--   * Reuses all existing students inside the 2,160 total and fills only the exact
--     remaining seats per section up to capacity (60).
--   * Safe to re-run multiple times: creates no duplicate departments, batches,
--     sections, semesters, subjects, mappings, students, enrollments, or arrears.
--   * Never hardcodes passwords or creates unauthorized login accounts.
-- =============================================================================

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

DECLARE
    v_incompat_cnt NUMBER;
    v_reporter_uid NUMBER;

    v_dept_cse   NUMBER;
    v_dept_ece   NUMBER;
    v_dept_it    NUMBER;
    v_dept_aids  NUMBER;
    v_dept_cyber NUMBER;

    TYPE t_str_arr IS TABLE OF VARCHAR2(60) INDEX BY PLS_INTEGER;
    v_first_names t_str_arr;
    v_last_names  t_str_arr;

    TYPE t_id_map IS TABLE OF NUMBER INDEX BY VARCHAR2(60);
    v_sem_map   t_id_map;
    v_subj_map  t_id_map;
    v_ds_map    t_id_map;

    v_assigned_legacy NUMBER := 0;
    v_added_students  NUMBER := 0;
    v_added_arrears   NUMBER := 0;

    FUNCTION ensure_dept(p_code VARCHAR2, p_name VARCHAR2) RETURN NUMBER IS
        v_id NUMBER;
    BEGIN
        BEGIN
            SELECT department_id INTO v_id FROM departments WHERE UPPER(department_code) = UPPER(p_code);
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO departments (department_code, department_name)
            VALUES (UPPER(p_code), p_name)
            RETURNING department_id INTO v_id;
        END;
        RETURN v_id;
    END;

    PROCEDURE ensure_batch(p_adm NUMBER, p_grad NUMBER) IS
        v_cnt NUMBER;
    BEGIN
        SELECT COUNT(*) INTO v_cnt FROM batches WHERE admission_year = p_adm AND graduation_year = p_grad;
        IF v_cnt = 0 THEN
            INSERT INTO batches (admission_year, graduation_year, status)
            VALUES (p_adm, p_grad, 'ACTIVE');
        END IF;
    END;

    PROCEDURE ensure_section(p_dept_id NUMBER, p_batch_id NUMBER, p_name VARCHAR2) IS
        v_cnt NUMBER;
    BEGIN
        SELECT COUNT(*) INTO v_cnt
        FROM sections
        WHERE department_id = p_dept_id AND batch_id = p_batch_id AND section_name = UPPER(p_name);
        IF v_cnt = 0 THEN
            INSERT INTO sections (department_id, batch_id, section_name, capacity, status)
            VALUES (p_dept_id, p_batch_id, UPPER(p_name), 60, 'ACTIVE');
        END IF;
    END;

    PROCEDURE ensure_sem(p_num NUMBER, p_yr VARCHAR2, p_term VARCHAR2) IS
        v_id  NUMBER;
        v_key VARCHAR2(60) := p_num || '|' || p_yr || '|' || p_term;
    BEGIN
        BEGIN
            SELECT semester_id INTO v_id
            FROM semesters
            WHERE semester_number = p_num AND academic_year = p_yr AND term = p_term;
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO semesters (semester_number, academic_year, term)
            VALUES (p_num, p_yr, p_term)
            RETURNING semester_id INTO v_id;
        END;
        v_sem_map(v_key) := v_id;
    END;

    PROCEDURE ensure_subj(p_code VARCHAR2, p_name VARCHAR2, p_credits NUMBER) IS
        v_id NUMBER;
    BEGIN
        BEGIN
            SELECT subject_id INTO v_id FROM subjects WHERE UPPER(subject_code) = UPPER(p_code);
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO subjects (subject_code, subject_name, credits, status)
            VALUES (UPPER(p_code), p_name, p_credits, 'ACTIVE')
            RETURNING subject_id INTO v_id;
        END;
        v_subj_map(UPPER(p_code)) := v_id;
    END;

    PROCEDURE ensure_map(p_dept_id NUMBER, p_dept_code VARCHAR2, p_subj_code VARCHAR2, p_sem NUMBER) IS
        v_id NUMBER;
        v_subj_id NUMBER := v_subj_map(UPPER(p_subj_code));
    BEGIN
        BEGIN
            SELECT department_subject_id INTO v_id
            FROM department_subjects
            WHERE department_id = p_dept_id AND subject_id = v_subj_id AND semester_number = p_sem;
        EXCEPTION WHEN NO_DATA_FOUND THEN
            INSERT INTO department_subjects (department_id, subject_id, semester_number, status)
            VALUES (p_dept_id, v_subj_id, p_sem, 'ACTIVE')
            RETURNING department_subject_id INTO v_id;
        END;
        v_ds_map(p_dept_code || '|' || p_sem || '|' || UPPER(p_subj_code)) := v_id;
    END;

    PROCEDURE map_common_all(p_subj_code VARCHAR2, p_sem NUMBER) IS
    BEGIN
        ensure_map(v_dept_cse,   'CSE',   p_subj_code, p_sem);
        ensure_map(v_dept_ece,   'ECE',   p_subj_code, p_sem);
        ensure_map(v_dept_it,    'IT',    p_subj_code, p_sem);
        ensure_map(v_dept_aids,  'AIDS',  p_subj_code, p_sem);
        ensure_map(v_dept_cyber, 'CYBER', p_subj_code, p_sem);
    END;

    PROCEDURE ensure_arrear(
        p_enr_id NUMBER, p_ds_id NUMBER, p_status VARCHAR2,
        p_rep DATE, p_clr DATE, p_remarks VARCHAR2
    ) IS
        v_cnt NUMBER;
    BEGIN
        SELECT COUNT(*) INTO v_cnt
        FROM student_arrears
        WHERE enrollment_id = p_enr_id AND department_subject_id = p_ds_id;
        IF v_cnt = 0 THEN
            INSERT INTO student_arrears (
                enrollment_id, department_subject_id, arrear_status,
                reported_date, cleared_date, reported_by, cleared_by, remarks
            )
            VALUES (
                p_enr_id, p_ds_id, p_status,
                p_rep, p_clr, v_reporter_uid,
                CASE WHEN p_status = 'CLEARED' THEN v_reporter_uid ELSE NULL END,
                p_remarks
            );
            v_added_arrears := v_added_arrears + 1;
        END IF;
    END;
BEGIN
    -- 0. Verify an existing application user is present for arrear attribution (never hardcodes passwords)
    BEGIN
        SELECT MIN(user_id) INTO v_reporter_uid FROM users;
    EXCEPTION WHEN NO_DATA_FOUND THEN
        v_reporter_uid := NULL;
    END;
    IF v_reporter_uid IS NULL THEN
        RAISE_APPLICATION_ERROR(-20091, 'No user found in USERS table. Initialize an admin account before running population.');
    END IF;

    -- 1. Pre-check legacy unassigned students for compatibility before any mutation
    SELECT COUNT(*) INTO v_incompat_cnt
    FROM students s
    LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
    LEFT JOIN semesters t ON t.semester_id = e.semester_id
    WHERE s.section_id IS NULL
      AND (
          e.enrollment_id IS NULL
          OR NOT REGEXP_LIKE(t.academic_year, '^[0-9]{4}-[0-9]{4}$')
          OR (TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) - FLOOR((t.semester_number - 1) / 2)) NOT IN (2023, 2024, 2025, 2026)
      );

    IF v_incompat_cnt > 0 THEN
        RAISE_APPLICATION_ERROR(
            -20092,
            'Aborted: found ' || v_incompat_cnt ||
            ' unassigned legacy student(s) with missing active enrollment or batch outside 2023-2026. Manual review required.'
        );
    END IF;

    -- 2. Phase 3: Ensure 5 Departments
    v_dept_cse   := ensure_dept('CSE',   'Computer Science and Engineering');
    v_dept_ece   := ensure_dept('ECE',   'Electronics and Communication Engineering');
    v_dept_it    := ensure_dept('IT',    'Information Technology');
    v_dept_aids  := ensure_dept('AIDS',  'Artificial Intelligence and Data Science');
    v_dept_cyber := ensure_dept('CYBER', 'Cyber Security');

    -- 3. Ensure 4 Admission Batches (2026-2030, 2025-2029, 2024-2028, 2023-2027)
    ensure_batch(2026, 2030);
    ensure_batch(2025, 2029);
    ensure_batch(2024, 2028);
    ensure_batch(2023, 2027);

    -- 4. Ensure 36 Sections (9 per batch: CSE A-D, ECE A-B, IT A, AIDS A, CYBER A)
    FOR b IN (SELECT batch_id FROM batches WHERE admission_year IN (2023, 2024, 2025, 2026) ORDER BY admission_year DESC) LOOP
        ensure_section(v_dept_cse,   b.batch_id, 'A');
        ensure_section(v_dept_cse,   b.batch_id, 'B');
        ensure_section(v_dept_cse,   b.batch_id, 'C');
        ensure_section(v_dept_cse,   b.batch_id, 'D');
        ensure_section(v_dept_ece,   b.batch_id, 'A');
        ensure_section(v_dept_ece,   b.batch_id, 'B');
        ensure_section(v_dept_it,    b.batch_id, 'A');
        ensure_section(v_dept_aids,  b.batch_id, 'A');
        ensure_section(v_dept_cyber, b.batch_id, 'A');
    END LOOP;

    -- 5. Ensure all historical & target Semesters (2023-2024 through 2027-2028 ODD)
    ensure_sem(1, '2023-2024', 'ODD');  ensure_sem(2, '2023-2024', 'EVEN');
    ensure_sem(3, '2024-2025', 'ODD');  ensure_sem(4, '2024-2025', 'EVEN');
    ensure_sem(5, '2025-2026', 'ODD');  ensure_sem(6, '2025-2026', 'EVEN');
    ensure_sem(7, '2026-2027', 'ODD');  ensure_sem(8, '2026-2027', 'EVEN');
    ensure_sem(1, '2024-2025', 'ODD');  ensure_sem(2, '2024-2025', 'EVEN');
    ensure_sem(3, '2025-2026', 'ODD');  ensure_sem(4, '2025-2026', 'EVEN');
    ensure_sem(5, '2026-2027', 'ODD');  ensure_sem(6, '2026-2027', 'EVEN');
    ensure_sem(1, '2025-2026', 'ODD');  ensure_sem(2, '2025-2026', 'EVEN');
    ensure_sem(3, '2026-2027', 'ODD');  ensure_sem(4, '2026-2027', 'EVEN');
    ensure_sem(1, '2026-2027', 'ODD');  ensure_sem(2, '2026-2027', 'EVEN');
    ensure_sem(3, '2027-2028', 'ODD');
    ensure_sem(5, '2027-2028', 'ODD');
    ensure_sem(7, '2027-2028', 'ODD');

    -- 6. Ensure 35 Synthetic Demonstration Subjects & 55 Department-Semester Mappings
    ensure_subj('MA1101', 'Engineering Mathematics I', 4);
    ensure_subj('PH1101', 'Engineering Physics', 3);
    ensure_subj('HS1101', 'Communication Skills', 3);
    ensure_subj('CY1201', 'Engineering Chemistry', 3);
    ensure_subj('CS1201', 'Programming in C', 4);
    -- CSE
    ensure_subj('CS2301', 'Data Structures', 4);
    ensure_subj('CS2401', 'Database Management Systems', 4);
    ensure_subj('CS3501', 'Operating Systems', 4);
    ensure_subj('CS3601', 'Computer Networks', 4);
    ensure_subj('CS4701', 'Distributed Systems', 3);
    ensure_subj('CS4801', 'Cloud Computing Capstone', 4);
    -- ECE
    ensure_subj('EC2301', 'Electronic Devices', 4);
    ensure_subj('EC2401', 'Digital Electronics', 4);
    ensure_subj('EC3501', 'Signals and Systems', 4);
    ensure_subj('EC3601', 'Communication Engineering', 4);
    ensure_subj('EC4701', 'VLSI Design', 3);
    ensure_subj('EC4801', 'Embedded Systems Capstone', 4);
    -- IT
    ensure_subj('IT2301', 'Web Technologies', 4);
    ensure_subj('IT2401', 'Information Systems', 4);
    ensure_subj('IT3501', 'Software Engineering', 4);
    ensure_subj('IT3601', 'Enterprise Architecture', 4);
    ensure_subj('IT4701', 'DevOps and Automation', 3);
    ensure_subj('IT4801', 'IT Capstone Project', 4);
    -- AIDS
    ensure_subj('AD2301', 'Python Programming', 4);
    ensure_subj('AD2401', 'Data Science Foundations', 4);
    ensure_subj('AD3501', 'Artificial Intelligence', 4);
    ensure_subj('AD3601', 'Machine Learning', 4);
    ensure_subj('AD4701', 'Deep Learning Systems', 3);
    ensure_subj('AD4801', 'AI & DS Capstone Project', 4);
    -- CYBER
    ensure_subj('CB2301', 'Network Fundamentals', 4);
    ensure_subj('CB2401', 'Information Security', 4);
    ensure_subj('CB3501', 'Secure Software Development', 4);
    ensure_subj('CB3601', 'Digital Forensics', 4);
    ensure_subj('CB4701', 'Ethical Hacking and Defense', 3);
    ensure_subj('CB4801', 'Cyber Security Capstone', 4);

    map_common_all('MA1101', 1);
    map_common_all('PH1101', 1);
    map_common_all('HS1101', 1);
    map_common_all('CY1201', 2);
    map_common_all('CS1201', 2);

    ensure_map(v_dept_cse,   'CSE',   'CS2301', 3); ensure_map(v_dept_cse,   'CSE',   'CS2401', 4);
    ensure_map(v_dept_cse,   'CSE',   'CS3501', 5); ensure_map(v_dept_cse,   'CSE',   'CS3601', 6);
    ensure_map(v_dept_cse,   'CSE',   'CS4701', 7); ensure_map(v_dept_cse,   'CSE',   'CS4801', 8);

    ensure_map(v_dept_ece,   'ECE',   'EC2301', 3); ensure_map(v_dept_ece,   'ECE',   'EC2401', 4);
    ensure_map(v_dept_ece,   'ECE',   'EC3501', 5); ensure_map(v_dept_ece,   'ECE',   'EC3601', 6);
    ensure_map(v_dept_ece,   'ECE',   'EC4701', 7); ensure_map(v_dept_ece,   'ECE',   'EC4801', 8);

    ensure_map(v_dept_it,    'IT',    'IT2301', 3); ensure_map(v_dept_it,    'IT',    'IT2401', 4);
    ensure_map(v_dept_it,    'IT',    'IT3501', 5); ensure_map(v_dept_it,    'IT',    'IT3601', 6);
    ensure_map(v_dept_it,    'IT',    'IT4701', 7); ensure_map(v_dept_it,    'IT',    'IT4801', 8);

    ensure_map(v_dept_aids,  'AIDS',  'AD2301', 3); ensure_map(v_dept_aids,  'AIDS',  'AD2401', 4);
    ensure_map(v_dept_aids,  'AIDS',  'AD3501', 5); ensure_map(v_dept_aids,  'AIDS',  'AD3601', 6);
    ensure_map(v_dept_aids,  'AIDS',  'AD4701', 7); ensure_map(v_dept_aids,  'AIDS',  'AD4801', 8);

    ensure_map(v_dept_cyber, 'CYBER', 'CB2301', 3); ensure_map(v_dept_cyber, 'CYBER', 'CB2401', 4);
    ensure_map(v_dept_cyber, 'CYBER', 'CB3501', 5); ensure_map(v_dept_cyber, 'CYBER', 'CB3601', 6);
    ensure_map(v_dept_cyber, 'CYBER', 'CB4701', 7); ensure_map(v_dept_cyber, 'CYBER', 'CB4801', 8);

    -- 7. Phase 4a: One-time permanent section allocation for existing unassigned legacy students
    --    Preserves ALL existing student columns and ALL existing enrollment records untouched.
    FOR leg IN (
        SELECT
            s.student_id,
            s.department_id,
            TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) - FLOOR((t.semester_number - 1) / 2) AS derived_adm_year
        FROM students s
        JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
        JOIN semesters t ON t.semester_id = e.semester_id
        WHERE s.section_id IS NULL
        ORDER BY s.student_id ASC
    ) LOOP
        DECLARE
            v_target_sec_id NUMBER;
        BEGIN
            SELECT sec.section_id
            INTO v_target_sec_id
            FROM sections sec
            JOIN batches b ON b.batch_id = sec.batch_id
            WHERE sec.department_id = leg.department_id
              AND b.admission_year = leg.derived_adm_year
              AND sec.status = 'ACTIVE'
              AND (SELECT COUNT(*) FROM students st WHERE st.section_id = sec.section_id) < sec.capacity
            ORDER BY sec.section_name ASC
            FETCH FIRST 1 ROWS ONLY;

            UPDATE students
            SET section_id = v_target_sec_id
            WHERE student_id = leg.student_id
              AND section_id IS NULL;

            v_assigned_legacy := v_assigned_legacy + 1;
        END;
    END LOOP;

    -- 8. Phase 4b & 5: Fill remaining seats in each of the 36 sections up to exact capacity (60)
    --    and create realistic sequential enrollments + synthetic arrears for newly generated students.
    v_first_names(1)  := 'Aarav';     v_first_names(2)  := 'Ananya';   v_first_names(3)  := 'Karthik';
    v_first_names(4)  := 'Divya';     v_first_names(5)  := 'Rohan';    v_first_names(6)  := 'Priya';
    v_first_names(7)  := 'Vikram';    v_first_names(8)  := 'Meera';    v_first_names(9)  := 'Siddharth';
    v_first_names(10) := 'Nila';      v_first_names(11) := 'Arjun';    v_first_names(12) := 'Kavya';
    v_first_names(13) := 'Pranav';    v_first_names(14) := 'Shruti';   v_first_names(15) := 'Harish';
    v_first_names(16) := 'Deepika';   v_first_names(17) := 'Naveen';   v_first_names(18) := 'Swathi';
    v_first_names(19) := 'Gokul';     v_first_names(20) := 'Keerthana';

    v_last_names(1)  := 'Kumar';      v_last_names(2)  := 'Subramanian'; v_last_names(3)  := 'Nair';
    v_last_names(4)  := 'Reddy';      v_last_names(5)  := 'Sharma';      v_last_names(6)  := 'Iyer';
    v_last_names(7)  := 'Patel';      v_last_names(8)  := 'Menon';       v_last_names(9)  := 'Rao';
    v_last_names(10) := 'Verma';      v_last_names(11) := 'Krishnan';    v_last_names(12) := 'Sundaram';
    v_last_names(13) := 'Natarajan';  v_last_names(14) := 'Balaji';      v_last_names(15) := 'Venkatesh';

    FOR sec IN (
        SELECT sec.section_id, sec.department_id, d.department_code, sec.section_name, sec.capacity, b.admission_year
        FROM sections sec
        JOIN departments d ON d.department_id = sec.department_id
        JOIN batches b ON b.batch_id = sec.batch_id
        WHERE b.admission_year IN (2023, 2024, 2025, 2026)
        ORDER BY b.admission_year DESC, d.department_code ASC, sec.section_name ASC
    ) LOOP
        DECLARE
            v_occupied    NUMBER;
            v_needed      NUMBER;
            v_seq         NUMBER := 1;
            v_created     NUMBER := 0;
            v_exists      NUMBER;
            v_target_sem  NUMBER := CASE sec.admission_year
                                        WHEN 2026 THEN 2
                                        WHEN 2025 THEN 4
                                        WHEN 2024 THEN 6
                                        ELSE 8
                                    END;
            v_yr_prefix   VARCHAR2(2) := SUBSTR(TO_CHAR(sec.admission_year), 3, 2);
            v_reg_no      VARCHAR2(24);
            v_name        VARCHAR2(100);
            v_email       VARCHAR2(150);
            v_stu_id      NUMBER;
            v_enr_id      NUMBER;
            v_sem1_enr_id NUMBER;
            v_active_enr  NUMBER;
            v_sem_yr      VARCHAR2(9);
            v_sem_term    VARCHAR2(12);
            v_sem_id      NUMBER;
            v_subj_code   VARCHAR2(20);
        BEGIN
            SELECT COUNT(*) INTO v_occupied FROM students WHERE section_id = sec.section_id;
            v_needed := sec.capacity - v_occupied;

            WHILE v_created < v_needed LOOP
                v_reg_no := v_yr_prefix || sec.department_code || sec.section_name || LPAD(v_seq, 3, '0');
                v_email  := LOWER(v_reg_no) || '@educore.edu';

                SELECT COUNT(*) INTO v_exists
                FROM students
                WHERE UPPER(register_number) = UPPER(v_reg_no) OR LOWER(email) = LOWER(v_email);

                IF v_exists = 0 THEN
                    v_name := v_first_names(MOD(v_seq + sec.section_id * 3, 20) + 1) || ' ' ||
                              v_last_names(MOD(v_seq * 5 + sec.department_id * 2, 15) + 1);

                    INSERT INTO students (
                        register_number, student_name, email, phone, date_of_birth,
                        department_id, section_id, status
                    )
                    VALUES (
                        v_reg_no, v_name, v_email,
                        '97' || LPAD(MOD(sec.section_id * 1000 + v_seq * 7, 100000000), 8, '0'),
                        DATE '2004-02-10' + MOD(v_seq * 23 + sec.section_id * 11, 1200),
                        sec.department_id, sec.section_id, 'ACTIVE'
                    )
                    RETURNING student_id INTO v_stu_id;

                    v_sem1_enr_id := NULL;
                    v_active_enr  := NULL;

                    FOR sem_n IN 1 .. v_target_sem LOOP
                        v_sem_yr   := TO_CHAR(sec.admission_year + FLOOR((sem_n - 1) / 2)) || '-' ||
                                      TO_CHAR(sec.admission_year + FLOOR((sem_n - 1) / 2) + 1);
                        v_sem_term := CASE WHEN MOD(sem_n, 2) = 1 THEN 'ODD' ELSE 'EVEN' END;
                        v_sem_id   := v_sem_map(sem_n || '|' || v_sem_yr || '|' || v_sem_term);

                        INSERT INTO enrollments (student_id, semester_id, enrollment_date, status)
                        VALUES (
                            v_stu_id,
                            v_sem_id,
                            ADD_MONTHS(TO_DATE(sec.admission_year || '-07-15', 'YYYY-MM-DD'), (sem_n - 1) * 6),
                            CASE WHEN sem_n = v_target_sem THEN 'ACTIVE' ELSE 'COMPLETED' END
                        )
                        RETURNING enrollment_id INTO v_enr_id;

                        IF sem_n = 1 THEN v_sem1_enr_id := v_enr_id; END IF;
                        IF sem_n = v_target_sem THEN v_active_enr := v_enr_id; END IF;
                    END LOOP;

                    -- Realistic synthetic CLEARED historical arrear on Sem 1 (for seq 10, 25, 40)
                    IF v_seq IN (10, 25, 40) AND v_sem1_enr_id IS NOT NULL THEN
                        ensure_arrear(
                            v_sem1_enr_id,
                            v_ds_map(sec.department_code || '|1|MA1101'),
                            'CLEARED',
                            TO_DATE(sec.admission_year || '-12-10', 'YYYY-MM-DD'),
                            TO_DATE((sec.admission_year + 1) || '-01-12', 'YYYY-MM-DD'),
                            'Cleared in supplementary examination'
                        );
                    END IF;

                    -- Realistic synthetic PENDING arrear on CURRENT ACTIVE semester (for seq 5, 30, 55)
                    IF v_seq IN (5, 30, 55) AND v_active_enr IS NOT NULL THEN
                        v_subj_code := CASE
                            WHEN v_target_sem = 2 THEN 'CS1201'
                            WHEN v_target_sem = 4 THEN CASE sec.department_code WHEN 'CSE' THEN 'CS2401' WHEN 'ECE' THEN 'EC2401' WHEN 'IT' THEN 'IT2401' WHEN 'AIDS' THEN 'AD2401' ELSE 'CB2401' END
                            WHEN v_target_sem = 6 THEN CASE sec.department_code WHEN 'CSE' THEN 'CS3601' WHEN 'ECE' THEN 'EC3601' WHEN 'IT' THEN 'IT3601' WHEN 'AIDS' THEN 'AD3601' ELSE 'CB3601' END
                            ELSE CASE sec.department_code WHEN 'CSE' THEN 'CS4801' WHEN 'ECE' THEN 'EC4801' WHEN 'IT' THEN 'IT4801' WHEN 'AIDS' THEN 'AD4801' ELSE 'CB4801' END
                        END;
                        ensure_arrear(
                            v_active_enr,
                            v_ds_map(sec.department_code || '|' || v_target_sem || '|' || v_subj_code),
                            'PENDING',
                            TRUNC(SYSDATE) - 5,
                            NULL,
                            'Pending arrear blocking promotion'
                        );
                        IF v_seq = 5 AND v_target_sem = 2 THEN
                            ensure_arrear(
                                v_active_enr,
                                v_ds_map(sec.department_code || '|2|CY1201'),
                                'PENDING',
                                TRUNC(SYSDATE) - 4,
                                NULL,
                                'Second pending subject arrear'
                            );
                        END IF;
                    END IF;

                    v_created := v_created + 1;
                    v_added_students := v_added_students + 1;
                END IF;
                v_seq := v_seq + 1;
            END LOOP;
        END;
    END LOOP;

    -- Fail before commit if an unexpected legacy dataset prevents the exact intake.
    SELECT COUNT(*) INTO v_incompat_cnt FROM (
        SELECT sec.section_id
        FROM sections sec LEFT JOIN students s ON s.section_id = sec.section_id
        GROUP BY sec.section_id
        HAVING COUNT(s.student_id) = 60
    );
    IF v_incompat_cnt <> 36 THEN
        RAISE_APPLICATION_ERROR(-20093, 'Expected 36 full sections. Rolling back population.');
    END IF;
    SELECT (SELECT COUNT(*) FROM students WHERE section_id IS NULL)
         + ABS((SELECT COUNT(*) FROM students) - 2160)
         + ABS((SELECT COUNT(*) FROM sections) - 36)
         + ABS((SELECT COUNT(*) FROM batches) - 4)
         + ABS((SELECT COUNT(*) FROM departments) - 5)
    INTO v_incompat_cnt FROM dual;
    IF v_incompat_cnt <> 0 THEN
        RAISE_APPLICATION_ERROR(-20094, 'Unexpected college totals. Rolling back population.');
    END IF;
    COMMIT;
    DBMS_OUTPUT.PUT_LINE(
        'Population complete: legacy_sections_assigned=' || v_assigned_legacy ||
        ', new_students_added=' || v_added_students ||
        ', synthetic_arrears_added=' || v_added_arrears
    );
END;
/

PROMPT === PRIMARY DATABASE SUMMARY VERIFICATION ===
SELECT department_code, student_count FROM v_department_student_counts ORDER BY department_code;
SELECT admission_year || '-' || graduation_year AS batch, student_count FROM v_batch_student_counts ORDER BY admission_year DESC;
SELECT
    (SELECT COUNT(*) FROM departments) AS depts,
    (SELECT COUNT(*) FROM batches) AS batches,
    (SELECT COUNT(*) FROM sections) AS sections,
    (SELECT COUNT(*) FROM students) AS students,
    (SELECT COUNT(*) FROM subjects) AS subjects,
    (SELECT COUNT(*) FROM department_subjects) AS mappings,
    (SELECT COUNT(*) FROM student_arrears WHERE arrear_status = 'PENDING') AS pending_arrears,
    (SELECT COUNT(*) FROM student_arrears WHERE arrear_status = 'CLEARED') AS cleared_arrears
FROM dual;
