-- =============================================================================
-- EduCore: Read-Only Verification Script for Migrated Existing Databases
-- =============================================================================
-- PURPOSE:
--   Verifies an existing database (e.g., 101-student local EDUCORE or isolated
--   EDUCORE_VERIFY clone containing ECE001) AFTER running
--   database/migrations/06_academic_term_correction.sql and
--   database/05_promotion_procedure.sql.
--
--   Unlike database/tests/01_verify_seed.sql (which verifies fresh-install
--   100 CSE / 0 ECE seed baselines), this script makes NO hardcoded student-count
--   assumptions and works for any number of students, departments, and batches.
-- =============================================================================

SET PAGESIZE 100 LINESIZE 160

PROMPT === 1. Schema Identity & Required Objects ===
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

SELECT constraint_name, status, validated
FROM user_constraints
WHERE table_name = 'SEMESTERS'
  AND constraint_name IN ('CHK_SEMESTERS_TERM_PARITY', 'CHK_SEMESTERS_ACADEMIC_YEAR')
ORDER BY constraint_name;

SELECT object_name, object_type, status
FROM user_objects
WHERE object_name IN ('PROMOTE_STUDENT_SEMESTER', 'V_DEPARTMENT_STUDENT_COUNTS', 'V_CURRENT_SEMESTER_COUNTS')
ORDER BY object_type, object_name;

PROMPT === 2. Invalid Semester Parity or Non-Consecutive Academic Year Rows (Must be 0) ===
SELECT COUNT(*) AS invalid_semester_rows
FROM semesters
WHERE NOT (
        (MOD(semester_number, 2) = 1 AND term = 'ODD')
     OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
      )
   OR NOT REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
   OR TO_NUMBER(SUBSTR(academic_year, 6, 4)) <> TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1;

PROMPT === 3. Chronological Enrollment Progression Violations (Must be 0) ===
WITH ordered_hist AS (
    SELECT
        e.student_id,
        e.status,
        s.semester_number,
        TO_NUMBER(SUBSTR(s.academic_year, 1, 4)) AS start_yr,
        LAG(s.semester_number) OVER (
            PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
        ) AS prev_sem,
        LAG(TO_NUMBER(SUBSTR(s.academic_year, 1, 4))) OVER (
            PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
        ) AS prev_yr,
        LAG(e.status) OVER (
            PARTITION BY e.student_id ORDER BY e.enrollment_date ASC, e.enrollment_id ASC
        ) AS prev_status
    FROM enrollments e
    JOIN semesters s ON s.semester_id = e.semester_id
    WHERE e.status IN ('COMPLETED', 'ACTIVE')
)
SELECT COUNT(*) AS invalid_chronological_transitions
FROM ordered_hist
WHERE prev_sem IS NOT NULL
  AND (
      semester_number <> prev_sem + 1
      OR prev_status = 'ACTIVE'
      OR (MOD(prev_sem, 2) = 1 AND start_yr <> prev_yr)
      OR (MOD(prev_sem, 2) = 0 AND start_yr <> prev_yr + 1)
  );

PROMPT === 4. Duplicate ACTIVE Enrollments Per Student (Must be 0 rows) ===
SELECT student_id, COUNT(*) AS active_count
FROM enrollments
WHERE status = 'ACTIVE'
GROUP BY student_id
HAVING COUNT(*) > 1;

PROMPT === 5. Missing Eligible Promotion Targets for Active Students < Sem 8 (Must be 0) ===
SELECT COUNT(*) AS missing_promotion_targets
FROM (
    SELECT DISTINCT s.semester_number, s.academic_year
    FROM enrollments e
    JOIN semesters s ON s.semester_id = e.semester_id
    WHERE e.status = 'ACTIVE'
      AND s.semester_number < 8
) req
WHERE NOT EXISTS (
    SELECT 1
    FROM semesters t
    WHERE t.semester_number = req.semester_number + 1
      AND t.term = CASE WHEN MOD(req.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
      AND t.academic_year = CASE
          WHEN MOD(req.semester_number, 2) = 1 THEN req.academic_year
          ELSE TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 1) || '-' ||
               TO_CHAR(TO_NUMBER(SUBSTR(req.academic_year, 1, 4)) + 2)
      END
);

PROMPT === 6. Report Cross-Checks (Schema-Count Agnostic: Works for 100, 101, or Any Dataset) ===
SELECT
    (SELECT SUM(student_count) FROM v_department_student_counts)             AS dept_report_total,
    (SELECT COUNT(*) FROM students)                                          AS students_table_total,
    NVL((SELECT SUM(active_student_count) FROM v_current_semester_counts),0) AS sem_report_active_total,
    (SELECT COUNT(*) FROM enrollments WHERE status = 'ACTIVE')               AS active_enrollments_total
FROM dual;

PROMPT === 7. ECE001 Progression Readiness Check (If Present in Existing Database) ===
SELECT
    s.register_number,
    t.semester_number,
    t.academic_year,
    t.term,
    e.status,
    e.enrollment_date
FROM students s
JOIN enrollments e ON e.student_id = s.student_id
JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.register_number = 'ECE001'
ORDER BY e.enrollment_date ASC, e.enrollment_id ASC;
