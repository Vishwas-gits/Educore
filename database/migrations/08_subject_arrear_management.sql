-- =============================================================================
-- EduCore Migration 08: Subject & Arrear Management Tables
-- =============================================================================
-- PURPOSE:
--   Non-destructively creates the curriculum and arrear management tables:
--     1. SUBJECTS
--     2. DEPARTMENT_SUBJECTS
--     3. STUDENT_ARREARS
--
-- DATA PRESERVATION GUARANTEES:
--   * Strictly additive DDL; does not modify any existing tables or rows.
--   * Idempotent and safely resumable.
-- =============================================================================

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

PROMPT === MIGRATION 08: SUBJECT & ARREAR TABLES ===
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

-- 1. Create SUBJECTS table if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'SUBJECTS';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE subjects (
                subject_id   NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                subject_code VARCHAR2(20) NOT NULL UNIQUE,
                subject_name VARCHAR2(120 CHAR) NOT NULL,
                credits      NUMBER(2) DEFAULT 3 NOT NULL,
                status       VARCHAR2(10) DEFAULT ''ACTIVE'' NOT NULL,
                CONSTRAINT chk_subjects_code CHECK (
                    TRIM(subject_code) IS NOT NULL
                    AND subject_code = UPPER(TRIM(subject_code))
                ),
                CONSTRAINT chk_subjects_name CHECK (TRIM(subject_name) IS NOT NULL),
                CONSTRAINT chk_subjects_credits CHECK (credits BETWEEN 1 AND 10),
                CONSTRAINT chk_subjects_status CHECK (status IN (''ACTIVE'', ''INACTIVE''))
            )';
        DBMS_OUTPUT.PUT_LINE('Created table SUBJECTS.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Table SUBJECTS already exists (skipped).');
    END IF;
END;
/

-- 2. Create DEPARTMENT_SUBJECTS table if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'DEPARTMENT_SUBJECTS';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE department_subjects (
                department_subject_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                department_id         NUMBER NOT NULL REFERENCES departments(department_id),
                subject_id            NUMBER NOT NULL REFERENCES subjects(subject_id),
                semester_number       NUMBER(1) NOT NULL CHECK (semester_number BETWEEN 1 AND 8),
                status                VARCHAR2(10) DEFAULT ''ACTIVE'' NOT NULL,
                CONSTRAINT chk_dept_subj_status CHECK (status IN (''ACTIVE'', ''INACTIVE'')),
                CONSTRAINT uq_dept_subj_sem UNIQUE (department_id, subject_id, semester_number)
            )';
        DBMS_OUTPUT.PUT_LINE('Created table DEPARTMENT_SUBJECTS.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Table DEPARTMENT_SUBJECTS already exists (skipped).');
    END IF;
END;
/

-- 3. Create STUDENT_ARREARS table if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'STUDENT_ARREARS';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE student_arrears (
                arrear_id             NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                enrollment_id         NUMBER NOT NULL REFERENCES enrollments(enrollment_id),
                department_subject_id NUMBER NOT NULL REFERENCES department_subjects(department_subject_id),
                arrear_status         VARCHAR2(10) DEFAULT ''PENDING'' NOT NULL,
                reported_date         DATE DEFAULT TRUNC(SYSDATE) NOT NULL,
                cleared_date          DATE,
                reported_by           NUMBER NOT NULL REFERENCES users(user_id),
                cleared_by            NUMBER REFERENCES users(user_id),
                remarks               VARCHAR2(250 CHAR),
                CONSTRAINT chk_arrears_status CHECK (arrear_status IN (''PENDING'', ''CLEARED'')),
                CONSTRAINT chk_arrears_clearance CHECK (
                    (arrear_status = ''PENDING'' AND cleared_date IS NULL AND cleared_by IS NULL)
                    OR (arrear_status = ''CLEARED'' AND cleared_date IS NOT NULL AND cleared_by IS NOT NULL AND cleared_date >= reported_date)
                ),
                CONSTRAINT uq_student_arrears_enr_ds UNIQUE (enrollment_id, department_subject_id)
            )';
        DBMS_OUTPUT.PUT_LINE('Created table STUDENT_ARREARS.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Table STUDENT_ARREARS already exists (skipped).');
    END IF;
END;
/

PROMPT === MIGRATION 08 COMPLETE ===
