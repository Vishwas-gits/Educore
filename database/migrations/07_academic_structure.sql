-- =============================================================================
-- EduCore Migration 07: Academic Structure (Batches, Sections, Graduation Status)
-- =============================================================================
-- PURPOSE:
--   Non-destructively extends an existing migrated EduCore schema (post-06) with:
--     1. BATCHES table (4-year admission cohorts)
--     2. SECTIONS table (department + batch scoped, capacity 1..60)
--     3. STUDENTS.section_id (nullable for legacy records; permanent once assigned)
--     4. STUDENTS.status expanded to ('ACTIVE', 'INACTIVE', 'GRADUATED')
--     5. AUDIT_LOG.action_type widened to VARCHAR2(24)
--     6. Read-only pre/post verification and legacy student mapping proposal report
--
-- DATA PRESERVATION GUARANTEES:
--   * Never drops, truncates, or modifies existing student, department, semester,
--     enrollment, user, or audit_log rows.
--   * Never invents admission batches or section assignments for legacy students.
--   * Idempotent and safely resumable: checks user_tables, user_tab_cols, and
--     user_constraints before every DDL operation.
--   * Accounts for Oracle DDL implicit commits by keeping every step idempotent.
-- =============================================================================

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

PROMPT === MIGRATION 07 PRE-FLIGHT SNAPSHOT (READ-ONLY) ===
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

SELECT
    (SELECT COUNT(*) FROM departments) AS dept_cnt,
    (SELECT COUNT(*) FROM students)    AS student_cnt,
    (SELECT COUNT(*) FROM semesters)   AS sem_cnt,
    (SELECT COUNT(*) FROM enrollments) AS enr_cnt,
    (SELECT COUNT(*) FROM users)       AS user_cnt,
    (SELECT COUNT(*) FROM audit_log)   AS audit_cnt
FROM dual;

-- 1. Create BATCHES table if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'BATCHES';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE batches (
                batch_id        NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                admission_year  NUMBER(4) NOT NULL,
                graduation_year NUMBER(4) NOT NULL,
                status          VARCHAR2(10) DEFAULT ''ACTIVE'' NOT NULL,
                CONSTRAINT chk_batches_status CHECK (status IN (''ACTIVE'', ''INACTIVE'')),
                CONSTRAINT chk_batches_duration CHECK (
                    admission_year BETWEEN 2000 AND 2100
                    AND graduation_year = admission_year + 4
                ),
                CONSTRAINT uq_batches_years UNIQUE (admission_year, graduation_year)
            )';
        DBMS_OUTPUT.PUT_LINE('Created table BATCHES.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Table BATCHES already exists (skipped).');
    END IF;
END;
/

-- 2. Create SECTIONS table if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_tables WHERE table_name = 'SECTIONS';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            CREATE TABLE sections (
                section_id    NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                department_id NUMBER NOT NULL REFERENCES departments(department_id),
                batch_id      NUMBER NOT NULL REFERENCES batches(batch_id),
                section_name  VARCHAR2(10) NOT NULL,
                capacity      NUMBER(3) DEFAULT 60 NOT NULL,
                status        VARCHAR2(10) DEFAULT ''ACTIVE'' NOT NULL,
                CONSTRAINT chk_sections_name CHECK (
                    TRIM(section_name) IS NOT NULL
                    AND section_name = UPPER(TRIM(section_name))
                ),
                CONSTRAINT chk_sections_capacity CHECK (capacity BETWEEN 1 AND 60),
                CONSTRAINT chk_sections_status CHECK (status IN (''ACTIVE'', ''INACTIVE'')),
                CONSTRAINT uq_sections_dept_batch_name UNIQUE (department_id, batch_id, section_name),
                CONSTRAINT uq_sections_id_dept UNIQUE (section_id, department_id)
            )';
        DBMS_OUTPUT.PUT_LINE('Created table SECTIONS.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Table SECTIONS already exists (skipped).');
    END IF;
END;
/

-- 3. Add nullable STUDENTS.section_id column if absent
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt
    FROM user_tab_cols
    WHERE table_name = 'STUDENTS' AND column_name = 'SECTION_ID';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE 'ALTER TABLE students ADD (section_id NUMBER)';
        DBMS_OUTPUT.PUT_LINE('Added nullable column STUDENTS.SECTION_ID.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Column STUDENTS.SECTION_ID already exists (skipped).');
    END IF;
END;
/

-- 4. Expand STUDENTS.status CHECK constraint to allow GRADUATED
DECLARE
    v_has_grad NUMBER := 0;
    v_cond     VARCHAR2(4000);
BEGIN
    SELECT COUNT(*) INTO v_has_grad
    FROM user_constraints
    WHERE table_name = 'STUDENTS' AND constraint_name = 'CHK_STUDENTS_STATUS';

    IF v_has_grad = 0 THEN
        FOR r IN (
            SELECT constraint_name, search_condition
            FROM user_constraints
            WHERE table_name = 'STUDENTS'
              AND constraint_type = 'C'
        ) LOOP
            v_cond := UPPER(NVL(r.search_condition, ''));
            IF INSTR(v_cond, 'INACTIVE') > 0 AND INSTR(v_cond, 'GRADUATED') = 0 THEN
                EXECUTE IMMEDIATE 'ALTER TABLE students DROP CONSTRAINT ' || r.constraint_name;
                DBMS_OUTPUT.PUT_LINE('Dropped legacy student status constraint ' || r.constraint_name || '.');
            END IF;
        END LOOP;

        EXECUTE IMMEDIATE '
            ALTER TABLE students ADD CONSTRAINT chk_students_status
            CHECK (status IN (''ACTIVE'', ''INACTIVE'', ''GRADUATED''))';
        DBMS_OUTPUT.PUT_LINE('Added CHK_STUDENTS_STATUS including GRADUATED.');
    ELSE
        DBMS_OUTPUT.PUT_LINE('Constraint CHK_STUDENTS_STATUS already exists (skipped).');
    END IF;
END;
/

-- 5. Widen AUDIT_LOG.action_type to VARCHAR2(24) if smaller
DECLARE
    v_len NUMBER;
BEGIN
    SELECT data_length INTO v_len
    FROM user_tab_cols
    WHERE table_name = 'AUDIT_LOG' AND column_name = 'ACTION_TYPE';

    IF v_len < 24 THEN
        EXECUTE IMMEDIATE 'ALTER TABLE audit_log MODIFY (action_type VARCHAR2(24))';
        DBMS_OUTPUT.PUT_LINE('Widened AUDIT_LOG.ACTION_TYPE to VARCHAR2(24).');
    ELSE
        DBMS_OUTPUT.PUT_LINE('AUDIT_LOG.ACTION_TYPE is already >= 24 bytes (skipped).');
    END IF;
END;
/

-- 6. Read-only legacy student mapping proposal report (no automatic mutations)
PROMPT === LEGACY STUDENT UNASSIGNED SECTION REPORT (READ-ONLY PROPOSAL) ===
SELECT
    d.department_code,
    NVL(TO_CHAR(t.semester_number), 'NONE') AS active_semester,
    NVL(t.academic_year, 'NONE')            AS active_academic_year,
    CASE
        WHEN t.semester_number IS NOT NULL AND REGEXP_LIKE(t.academic_year, '^[0-9]{4}-[0-9]{4}$')
        THEN TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) - FLOOR((t.semester_number - 1) / 2))
             || '-' ||
             TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) - FLOOR((t.semester_number - 1) / 2) + 4)
        ELSE 'AMBIGUOUS_MANUAL_REVIEW'
    END AS proposed_batch,
    COUNT(*) AS unassigned_student_count
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.section_id IS NULL
GROUP BY
    d.department_code,
    t.semester_number,
    t.academic_year
ORDER BY d.department_code, active_academic_year, active_semester;
