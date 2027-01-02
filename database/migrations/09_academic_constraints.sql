-- =============================================================================
-- EduCore Migration 09: Academic Constraints, Indexes, Triggers & Verification
-- =============================================================================
-- PURPOSE:
--   Idempotently adds all relational constraints, performance indexes, and
--   concurrency-safe triggers for Migrations 07 and 08, then executes
--   post-migration integrity checks.
--   After running this script, execute:
--     - database/04_reports.sql
--     - database/05_promotion_procedure.sql
-- =============================================================================

WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE OFF
SET SERVEROUTPUT ON SIZE UNLIMITED
SET PAGESIZE 100 LINESIZE 160

PROMPT === MIGRATION 09: CONSTRAINTS, INDEXES & TRIGGERS ===
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

-- 1. Idempotent Foreign Key constraints on STUDENTS.section_id
DECLARE
    v_cnt NUMBER;
BEGIN
    SELECT COUNT(*) INTO v_cnt FROM user_constraints
    WHERE table_name = 'STUDENTS' AND constraint_name = 'FK_STUDENTS_SECTION';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            ALTER TABLE students ADD CONSTRAINT fk_students_section
            FOREIGN KEY (section_id) REFERENCES sections(section_id)';
        DBMS_OUTPUT.PUT_LINE('Added FK_STUDENTS_SECTION.');
    END IF;

    SELECT COUNT(*) INTO v_cnt FROM user_constraints
    WHERE table_name = 'STUDENTS' AND constraint_name = 'FK_STUDENTS_SECTION_DEPT';
    IF v_cnt = 0 THEN
        EXECUTE IMMEDIATE '
            ALTER TABLE students ADD CONSTRAINT fk_students_section_dept
            FOREIGN KEY (section_id, department_id) REFERENCES sections(section_id, department_id)';
        DBMS_OUTPUT.PUT_LINE('Added FK_STUDENTS_SECTION_DEPT.');
    END IF;
END;
/

-- 2. Idempotent performance indexes
DECLARE
    PROCEDURE ensure_index(p_name VARCHAR2, p_ddl VARCHAR2) IS
        v_cnt NUMBER;
    BEGIN
        SELECT COUNT(*) INTO v_cnt FROM user_indexes WHERE index_name = UPPER(p_name);
        IF v_cnt = 0 THEN
            EXECUTE IMMEDIATE p_ddl;
            DBMS_OUTPUT.PUT_LINE('Created index ' || UPPER(p_name) || '.');
        END IF;
    END;
BEGIN
    ensure_index('IDX_SECTIONS_DEPT_BATCH', 'CREATE INDEX idx_sections_dept_batch ON sections (department_id, batch_id)');
    ensure_index('IDX_SECTIONS_BATCH_ID', 'CREATE INDEX idx_sections_batch_id ON sections (batch_id)');
    ensure_index('IDX_STUDENTS_DEPARTMENT_ID', 'CREATE INDEX idx_students_department_id ON students (department_id)');
    ensure_index('IDX_STUDENTS_SECTION_ID', 'CREATE INDEX idx_students_section_id ON students (section_id)');
    ensure_index('IDX_STUDENTS_STATUS', 'CREATE INDEX idx_students_status ON students (status)');
    ensure_index('IDX_ENROLLMENTS_SEMESTER_STATUS', 'CREATE INDEX idx_enrollments_semester_status ON enrollments (semester_id, status)');
    ensure_index('IDX_AUDIT_LOG_TABLE_RECORD', 'CREATE INDEX idx_audit_log_table_record ON audit_log (table_name, record_id)');
    ensure_index('IDX_DEPT_SUBJ_DEPT_SEM', 'CREATE INDEX idx_dept_subj_dept_sem ON department_subjects (department_id, semester_number)');
    ensure_index('IDX_DEPT_SUBJ_SUBJECT', 'CREATE INDEX idx_dept_subj_subject ON department_subjects (subject_id)');
    ensure_index('IDX_ARREARS_ENR_STATUS', 'CREATE INDEX idx_arrears_enr_status ON student_arrears (enrollment_id, arrear_status)');
    ensure_index('IDX_ARREARS_DS_STATUS', 'CREATE INDEX idx_arrears_ds_status ON student_arrears (department_subject_id, arrear_status)');
END;
/

-- 3. Concurrency-safe triggers (CREATE OR REPLACE is naturally idempotent)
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

-- 4. Post-migration integrity checks
PROMPT === POST-MIGRATION INTEGRITY CHECKS (ALL VIOLATION COUNTS MUST BE 0) ===
SELECT
    (SELECT COUNT(*) FROM user_tables WHERE table_name IN (
        'DEPARTMENTS','BATCHES','SECTIONS','STUDENTS','SEMESTERS',
        'ENROLLMENTS','USERS','AUDIT_LOG','SUBJECTS','DEPARTMENT_SUBJECTS','STUDENT_ARREARS'
    )) AS core_tables_present,
    (SELECT COUNT(*) FROM user_objects WHERE status <> 'VALID') AS invalid_objects,
    (SELECT COUNT(*) FROM user_constraints WHERE status <> 'ENABLED' OR validated <> 'VALIDATED') AS disabled_or_unvalidated_cons,
    (SELECT COUNT(*) FROM students s JOIN sections sec ON sec.section_id = s.section_id
      WHERE s.department_id <> sec.department_id) AS dept_section_mismatches,
    (SELECT COUNT(*) FROM (
        SELECT sec.section_id
        FROM sections sec
        LEFT JOIN students s ON s.section_id = sec.section_id
        GROUP BY sec.section_id, sec.capacity
        HAVING COUNT(s.student_id) > sec.capacity
    )) AS over_capacity_sections
FROM dual;

PROMPT === REMINDER: Execute database/04_reports.sql and database/05_promotion_procedure.sql next ===
