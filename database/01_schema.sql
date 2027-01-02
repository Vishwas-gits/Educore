-- EduCore Academic Management Schema (Fresh Installation)
-- Run once in a fresh Oracle 19c+ project schema using Run Script.
-- Defines all 11 core tables, relational constraints, indexes, and concurrency-safe triggers.

WHENEVER SQLERROR EXIT FAILURE ROLLBACK

-- 1. DEPARTMENTS
CREATE TABLE departments (
    department_id   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    department_code VARCHAR2(12) NOT NULL UNIQUE,
    department_name VARCHAR2(100) NOT NULL UNIQUE
);

-- 2. BATCHES (4-year admission cohorts, e.g., 2026-2030)
CREATE TABLE batches (
    batch_id        NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admission_year  NUMBER(4) NOT NULL,
    graduation_year NUMBER(4) NOT NULL,
    status          VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL,
    CONSTRAINT chk_batches_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT chk_batches_duration CHECK (
        admission_year BETWEEN 2000 AND 2100
        AND graduation_year = admission_year + 4
    ),
    CONSTRAINT uq_batches_years UNIQUE (admission_year, graduation_year)
);

-- 3. SECTIONS (department + admission batch scoped, max capacity 60)
CREATE TABLE sections (
    section_id    NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    department_id NUMBER NOT NULL REFERENCES departments(department_id),
    batch_id      NUMBER NOT NULL REFERENCES batches(batch_id),
    section_name  VARCHAR2(10) NOT NULL,
    capacity      NUMBER(3) DEFAULT 60 NOT NULL,
    status        VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL,
    CONSTRAINT chk_sections_name CHECK (
        TRIM(section_name) IS NOT NULL
        AND section_name = UPPER(TRIM(section_name))
    ),
    CONSTRAINT chk_sections_capacity CHECK (capacity BETWEEN 1 AND 60),
    CONSTRAINT chk_sections_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT uq_sections_dept_batch_name UNIQUE (department_id, batch_id, section_name),
    CONSTRAINT uq_sections_id_dept UNIQUE (section_id, department_id)
);

CREATE INDEX idx_sections_dept_batch ON sections (department_id, batch_id);
CREATE INDEX idx_sections_batch_id ON sections (batch_id);

-- 4. STUDENTS (permanent section allocation; batch derived via section)
CREATE TABLE students (
    student_id      NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    register_number VARCHAR2(24) NOT NULL UNIQUE,
    student_name    VARCHAR2(100 CHAR) NOT NULL CHECK (TRIM(student_name) IS NOT NULL),
    email           VARCHAR2(150) NOT NULL UNIQUE,
    phone           VARCHAR2(16),
    date_of_birth   DATE,
    department_id   NUMBER NOT NULL REFERENCES departments(department_id),
    section_id      NUMBER,
    status          VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL,
    CONSTRAINT chk_students_status CHECK (status IN ('ACTIVE', 'INACTIVE', 'GRADUATED')),
    CONSTRAINT fk_students_section FOREIGN KEY (section_id) REFERENCES sections(section_id),
    CONSTRAINT fk_students_section_dept FOREIGN KEY (section_id, department_id)
        REFERENCES sections(section_id, department_id)
);

CREATE INDEX idx_students_department_id ON students (department_id);
CREATE INDEX idx_students_section_id ON students (section_id);
CREATE INDEX idx_students_status ON students (status);

-- 5. SEMESTERS
CREATE TABLE semesters (
    semester_id     NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    semester_number NUMBER NOT NULL CHECK (semester_number IN (1, 2, 3, 4, 5, 6, 7, 8)),
    academic_year   VARCHAR2(9) NOT NULL,
    term            VARCHAR2(12) NOT NULL,
    CONSTRAINT chk_semesters_term_parity CHECK (
        (MOD(semester_number, 2) = 1 AND term = 'ODD')
        OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
    ),
    CONSTRAINT chk_semesters_academic_year CHECK (
        REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
        AND TO_NUMBER(SUBSTR(academic_year, 6, 4)) = TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1
    ),
    UNIQUE (semester_number, academic_year, term)
);

-- 6. ENROLLMENTS
CREATE TABLE enrollments (
    enrollment_id   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    student_id      NUMBER NOT NULL REFERENCES students(student_id),
    semester_id     NUMBER NOT NULL REFERENCES semesters(semester_id),
    enrollment_date DATE DEFAULT SYSDATE NOT NULL,
    status          VARCHAR2(12) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED', 'WITHDRAWN')),
    UNIQUE (student_id, semester_id)
);

CREATE UNIQUE INDEX one_active_per_student ON enrollments
    (CASE WHEN status = 'ACTIVE' THEN student_id END);
CREATE INDEX idx_enrollments_semester_status ON enrollments (semester_id, status);

-- 7. USERS
CREATE TABLE users (
    user_id       NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username      VARCHAR2(60) NOT NULL UNIQUE,
    password_hash VARCHAR2(255) NOT NULL,
    user_role     VARCHAR2(10) NOT NULL CHECK (user_role IN ('ADMIN', 'STAFF'))
);

-- 8. AUDIT_LOG
CREATE TABLE audit_log (
    log_id      NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id     NUMBER NOT NULL REFERENCES users(user_id),
    action_type VARCHAR2(24) NOT NULL,
    table_name  VARCHAR2(60) NOT NULL,
    record_id   NUMBER NOT NULL,
    action_time TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL
);

CREATE INDEX idx_audit_log_table_record ON audit_log (table_name, record_id);

-- 9. SUBJECTS (reusable catalog across departments)
CREATE TABLE subjects (
    subject_id   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    subject_code VARCHAR2(20) NOT NULL UNIQUE,
    subject_name VARCHAR2(120 CHAR) NOT NULL,
    credits      NUMBER(2) DEFAULT 3 NOT NULL,
    status       VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL,
    CONSTRAINT chk_subjects_code CHECK (
        TRIM(subject_code) IS NOT NULL
        AND subject_code = UPPER(TRIM(subject_code))
    ),
    CONSTRAINT chk_subjects_name CHECK (TRIM(subject_name) IS NOT NULL),
    CONSTRAINT chk_subjects_credits CHECK (credits BETWEEN 1 AND 10),
    CONSTRAINT chk_subjects_status CHECK (status IN ('ACTIVE', 'INACTIVE'))
);

-- 10. DEPARTMENT_SUBJECTS (curriculum mapping per department and semester)
CREATE TABLE department_subjects (
    department_subject_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    department_id         NUMBER NOT NULL REFERENCES departments(department_id),
    subject_id            NUMBER NOT NULL REFERENCES subjects(subject_id),
    semester_number       NUMBER(1) NOT NULL CHECK (semester_number BETWEEN 1 AND 8),
    status                VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL,
    CONSTRAINT chk_dept_subj_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT uq_dept_subj_sem UNIQUE (department_id, subject_id, semester_number)
);

CREATE INDEX idx_dept_subj_dept_sem ON department_subjects (department_id, semester_number);
CREATE INDEX idx_dept_subj_subject ON department_subjects (subject_id);

-- 11. STUDENT_ARREARS (subject-wise arrear lifecycle derived from enrollment)
CREATE TABLE student_arrears (
    arrear_id             NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    enrollment_id         NUMBER NOT NULL REFERENCES enrollments(enrollment_id),
    department_subject_id NUMBER NOT NULL REFERENCES department_subjects(department_subject_id),
    arrear_status         VARCHAR2(10) DEFAULT 'PENDING' NOT NULL,
    reported_date         DATE DEFAULT TRUNC(SYSDATE) NOT NULL,
    cleared_date          DATE,
    reported_by           NUMBER NOT NULL REFERENCES users(user_id),
    cleared_by            NUMBER REFERENCES users(user_id),
    remarks               VARCHAR2(250 CHAR),
    CONSTRAINT chk_arrears_status CHECK (arrear_status IN ('PENDING', 'CLEARED')),
    CONSTRAINT chk_arrears_clearance CHECK (
        (arrear_status = 'PENDING' AND cleared_date IS NULL AND cleared_by IS NULL)
        OR (arrear_status = 'CLEARED' AND cleared_date IS NOT NULL AND cleared_by IS NOT NULL AND cleared_date >= reported_date)
    ),
    CONSTRAINT uq_student_arrears_enr_ds UNIQUE (enrollment_id, department_subject_id)
);

CREATE INDEX idx_arrears_enr_status ON student_arrears (enrollment_id, arrear_status);
CREATE INDEX idx_arrears_ds_status ON student_arrears (department_subject_id, arrear_status);

-- =============================================================================
-- CONCURRENCY-SAFE DATABASE TRIGGERS (NO MUTATING-TABLE ERRORS)
-- =============================================================================

-- Compound trigger enforcing:
--   1. Permanent section assignment (once assigned, section_id cannot be changed or cleared).
--   2. Active section requirement when assigning a student to a section.
--   3. Concurrency-safe section capacity enforcement (row lock on sections in AFTER STATEMENT).
CREATE OR REPLACE TRIGGER trg_students_section_policy
FOR INSERT OR UPDATE OF section_id, department_id ON students
COMPOUND TRIGGER
    TYPE t_section_set IS TABLE OF BOOLEAN INDEX BY PLS_INTEGER;
    g_sections_to_check t_section_set;

    BEFORE EACH ROW IS
    BEGIN
        IF INSERTING AND :NEW.section_id IS NULL THEN
            RAISE_APPLICATION_ERROR(
                -20026,
                'New student registration requires a valid section assignment.'
            );
        END IF;

        IF UPDATING THEN
            IF :OLD.section_id IS NOT NULL
               AND (:NEW.section_id IS NULL OR :NEW.section_id <> :OLD.section_id) THEN
                RAISE_APPLICATION_ERROR(
                    -20021,
                    'Assigned student section is permanent and cannot be changed.'
                );
            END IF;
        END IF;

        IF :NEW.section_id IS NOT NULL AND (INSERTING OR :OLD.section_id IS NULL) THEN
            g_sections_to_check(:NEW.section_id) := TRUE;
        END IF;
    END BEFORE EACH ROW;

    AFTER STATEMENT IS
        v_sec_id   PLS_INTEGER;
        v_capacity sections.capacity%TYPE;
        v_status   sections.status%TYPE;
        v_occupied NUMBER;
    BEGIN
        v_sec_id := g_sections_to_check.FIRST;
        WHILE v_sec_id IS NOT NULL LOOP
            SELECT capacity, status
            INTO v_capacity, v_status
            FROM sections
            WHERE section_id = v_sec_id
            FOR UPDATE;

            IF v_status <> 'ACTIVE' THEN
                RAISE_APPLICATION_ERROR(
                    -20022,
                    'Cannot assign student to an INACTIVE section (section_id=' || v_sec_id || ').'
                );
            END IF;

            SELECT COUNT(*)
            INTO v_occupied
            FROM students
            WHERE section_id = v_sec_id;

            IF v_occupied > v_capacity THEN
                RAISE_APPLICATION_ERROR(
                    -20023,
                    'Section capacity exceeded (section_id=' || v_sec_id ||
                    ', capacity=' || v_capacity || ').'
                );
            END IF;

            v_sec_id := g_sections_to_check.NEXT(v_sec_id);
        END LOOP;
        g_sections_to_check.DELETE;
    END AFTER STATEMENT;
END trg_students_section_policy;
/

-- Trigger preventing reducing section capacity below occupied student count
-- or changing identity columns (department_id, batch_id) once referenced by students.
CREATE OR REPLACE TRIGGER trg_sections_update_policy
BEFORE UPDATE ON sections
FOR EACH ROW
DECLARE
    v_occupied NUMBER;
BEGIN
    SELECT COUNT(*)
    INTO v_occupied
    FROM students
    WHERE section_id = :OLD.section_id;

    IF :NEW.capacity < v_occupied THEN
        RAISE_APPLICATION_ERROR(
            -20024,
            'Cannot reduce section capacity (' || :NEW.capacity ||
            ') below occupied student count (' || v_occupied || ').'
        );
    END IF;

    IF v_occupied > 0 AND (:NEW.department_id <> :OLD.department_id OR :NEW.batch_id <> :OLD.batch_id) THEN
        RAISE_APPLICATION_ERROR(
            -20025,
            'Cannot change department or batch of a section that already has assigned students.'
        );
    END IF;
END trg_sections_update_policy;
/

-- Trigger validating subject-wise arrear curriculum match and immutable history
CREATE OR REPLACE TRIGGER trg_student_arrears_validate
BEFORE INSERT OR UPDATE ON student_arrears
FOR EACH ROW
DECLARE
    v_student_dept_id NUMBER;
    v_enr_sem_num     NUMBER;
    v_ds_dept_id      NUMBER;
    v_ds_sem_num      NUMBER;
    v_ds_status       VARCHAR2(10);
BEGIN
    IF UPDATING THEN
        IF :NEW.enrollment_id <> :OLD.enrollment_id
           OR :NEW.department_subject_id <> :OLD.department_subject_id THEN
            RAISE_APPLICATION_ERROR(
                -20031,
                'Arrear enrollment and subject mapping cannot be altered once recorded.'
            );
        END IF;

        IF :OLD.arrear_status = 'CLEARED' THEN
            RAISE_APPLICATION_ERROR(
                -20032,
                'Cleared arrear records are immutable and cannot be cleared again or reverted.'
            );
        END IF;
    END IF;

    SELECT s.department_id, t.semester_number
    INTO v_student_dept_id, v_enr_sem_num
    FROM enrollments e
    JOIN students s ON s.student_id = e.student_id
    JOIN semesters t ON t.semester_id = e.semester_id
    WHERE e.enrollment_id = :NEW.enrollment_id;

    SELECT ds.department_id, ds.semester_number, ds.status
    INTO v_ds_dept_id, v_ds_sem_num, v_ds_status
    FROM department_subjects ds
    WHERE ds.department_subject_id = :NEW.department_subject_id;

    IF INSERTING AND v_ds_status <> 'ACTIVE' THEN
        RAISE_APPLICATION_ERROR(
            -20033,
            'Cannot record an arrear against an INACTIVE department subject mapping.'
        );
    END IF;

    IF v_student_dept_id <> v_ds_dept_id THEN
        RAISE_APPLICATION_ERROR(
            -20034,
            'Arrear subject does not belong to the student department curriculum.'
        );
    END IF;

    IF v_enr_sem_num <> v_ds_sem_num THEN
        RAISE_APPLICATION_ERROR(
            -20035,
            'Arrear subject semester (' || v_ds_sem_num ||
            ') does not match enrollment semester (' || v_enr_sem_num || ').'
        );
    END IF;
END trg_student_arrears_validate;
/

-- Trigger validating enrollment academic year against student admission batch
CREATE OR REPLACE TRIGGER trg_enrollments_batch_validate
BEFORE INSERT ON enrollments
FOR EACH ROW
DECLARE
    v_admission_year batches.admission_year%TYPE;
    v_sem_num        semesters.semester_number%TYPE;
    v_acad_year      semesters.academic_year%TYPE;
    v_sem_start_year NUMBER;
    v_expected_start NUMBER;
    v_prior_count    NUMBER;
BEGIN
    BEGIN
        SELECT b.admission_year
        INTO v_admission_year
        FROM students s
        JOIN sections sec ON sec.section_id = s.section_id
        JOIN batches b ON b.batch_id = sec.batch_id
        WHERE s.student_id = :NEW.student_id;
    EXCEPTION
        WHEN NO_DATA_FOUND THEN
            v_admission_year := NULL;
    END;

    IF v_admission_year IS NULL THEN
        RETURN;
    END IF;

    SELECT semester_number, academic_year
    INTO v_sem_num, v_acad_year
    FROM semesters
    WHERE semester_id = :NEW.semester_id;

    v_sem_start_year := TO_NUMBER(SUBSTR(v_acad_year, 1, 4));
    IF v_sem_start_year < v_admission_year THEN
        RAISE_APPLICATION_ERROR(
            -20041,
            'Enrollment academic year (' || v_acad_year ||
            ') cannot precede student admission batch year (' || v_admission_year || ').'
        );
    END IF;

    SELECT COUNT(*)
    INTO v_prior_count
    FROM enrollments
    WHERE student_id = :NEW.student_id;

    IF v_prior_count = 0 THEN
        v_expected_start := v_admission_year + FLOOR((v_sem_num - 1) / 2);
        IF v_sem_start_year <> v_expected_start THEN
            RAISE_APPLICATION_ERROR(
                -20042,
                'Initial enrollment for Semester ' || v_sem_num ||
                ' in batch ' || v_admission_year || '-' || (v_admission_year + 4) ||
                ' requires academic year ' || v_expected_start || '-' || (v_expected_start + 1) ||
                ' (got ' || v_acad_year || ').'
            );
        END IF;
    END IF;
END trg_enrollments_batch_validate;
/
