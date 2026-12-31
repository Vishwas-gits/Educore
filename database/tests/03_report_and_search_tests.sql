-- EduCore Day 3: Report & Student Search Verification Queries (Read-Only)

SET PAGESIZE 100 LINESIZE 150
COLUMN department_code FORMAT A15
COLUMN department_name FORMAT A45
COLUMN register_number FORMAT A15
COLUMN student_name    FORMAT A28
COLUMN academic_year   FORMAT A12
COLUMN term            FORMAT A8

PROMPT === REPORT A: Department-Wise Student Count View (ECE must show 0) ===
SELECT department_code, department_name, student_count
FROM v_department_student_counts
ORDER BY department_code;

PROMPT === REPORT A CROSS-CHECK: Sum of View vs Total Students ===
SELECT
    (SELECT SUM(student_count) FROM v_department_student_counts) AS view_total,
    (SELECT COUNT(*) FROM students)                              AS table_total
FROM dual;

PROMPT === REPORT B: Current Semester Active Student Count View ===
SELECT semester_number, academic_year, term, active_student_count
FROM v_current_semester_counts
ORDER BY semester_number;

PROMPT === REPORT B CROSS-CHECK: Sum of Active View vs Active Enrollments (No Double Count) ===
SELECT
    (SELECT SUM(active_student_count) FROM v_current_semester_counts) AS view_active_total,
    (SELECT COUNT(*) FROM enrollments WHERE status = 'ACTIVE')        AS active_enrollments_total,
    (SELECT COUNT(*) FROM enrollments WHERE status = 'COMPLETED')     AS completed_history_rows
FROM dual;

PROMPT === SEARCH 1: Exact Register Number Search (CSE001) ===
SELECT s.register_number, s.student_name, d.department_code, t.semester_number
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.register_number = UPPER(TRIM('cse001'));

PROMPT === SEARCH 2: Partial Name Search (case-insensitive '%AARAV%') ===
SELECT s.register_number, s.student_name, d.department_code, t.semester_number
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE UPPER(s.student_name) LIKE '%' || UPPER(TRIM('aarav')) || '%'
ORDER BY s.register_number
FETCH FIRST 5 ROWS ONLY;

PROMPT === SEARCH 3: Department Filter (ECE - must return 0 rows, no crash) ===
SELECT s.register_number, s.student_name, d.department_code
FROM students s
JOIN departments d ON d.department_id = s.department_id
WHERE d.department_code = 'ECE';

PROMPT === SEARCH 4: Current Semester Filter (Semester 3 Active Only) ===
SELECT COUNT(*) AS sem3_active_count
FROM students s
JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
JOIN semesters t ON t.semester_id = e.semester_id
WHERE t.semester_number = 3;

PROMPT === SEARCH 5: Combined Filters (Dept=CSE AND Semester=3 AND Name LIKE '%NILA%') ===
SELECT s.register_number, s.student_name, d.department_code, t.semester_number
FROM students s
JOIN departments d ON d.department_id = s.department_id
JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
JOIN semesters t ON t.semester_id = e.semester_id
WHERE d.department_code = 'CSE'
  AND t.semester_number = 3
  AND UPPER(s.student_name) LIKE '%NILA%';
