-- EduCore Day 2: Read-Only Seed Verification Queries
-- Run after database/03_seed.sql to verify counts, uniqueness, and enrollment consistency.

SET PAGESIZE 100 LINESIZE 140

PROMPT === 1. Total Students, Unique Register Numbers, Unique Emails ===
SELECT
    COUNT(*)                        AS total_students,
    COUNT(DISTINCT register_number) AS unique_register_numbers,
    COUNT(DISTINCT email)           AS unique_emails
FROM students;

PROMPT === 2. Department-Wise Student Counts (ECE must be 0) ===
SELECT
    d.department_code,
    d.department_name,
    COUNT(s.student_id) AS student_count
FROM departments d
LEFT JOIN students s ON s.department_id = d.department_id
GROUP BY d.department_code, d.department_name
ORDER BY d.department_code;

PROMPT === 3. Starter Student CSE001 Preserved Check ===
SELECT
    s.register_number,
    s.student_name,
    s.email,
    d.department_code,
    t.semester_number AS active_semester
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.register_number = 'CSE001';

PROMPT === 4. Enrollment Status Breakdown ===
SELECT status, COUNT(*) AS enrollment_rows
FROM enrollments
GROUP BY status
ORDER BY status;

PROMPT === 5. Consistency Check: Students with More Than 1 ACTIVE Enrollment (Must be 0 rows) ===
SELECT student_id, COUNT(*) AS active_count
FROM enrollments
WHERE status = 'ACTIVE'
GROUP BY student_id
HAVING COUNT(*) > 1;

PROMPT === 6. Active Enrollments by Semester ===
SELECT
    t.semester_number,
    t.academic_year,
    t.term,
    COUNT(e.enrollment_id) AS active_students
FROM semesters t
LEFT JOIN enrollments e
  ON e.semester_id = t.semester_id
 AND e.status = 'ACTIVE'
GROUP BY t.semester_number, t.academic_year, t.term
ORDER BY t.academic_year DESC, t.semester_number ASC;

PROMPT === 7. Academic Term Parity & Consecutive Year Integrity (Must be 0 rows) ===
SELECT semester_id, semester_number, academic_year, term
FROM semesters
WHERE NOT (
        (MOD(semester_number, 2) = 1 AND term = 'ODD')
     OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
      )
   OR NOT REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
   OR TO_NUMBER(SUBSTR(academic_year, 6, 4)) <> TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1;
