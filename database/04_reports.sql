-- EduCore Day 3: Reporting Views
-- Run after database/01_schema.sql in the EDUCORE schema.
-- Provides department-wise counts (including empty departments = 0) and
-- current active semester counts (excluding completed/withdrawn history).

WHENEVER SQLERROR EXIT FAILURE

-- 1. Department-wise student count view
-- Uses LEFT JOIN + COUNT(s.student_id) so empty departments (like ECE) return 0.
-- Note: COUNT(*) would mistakenly return 1 for an empty department because LEFT JOIN
-- emits one row with NULL student columns for each unmatched department.
CREATE OR REPLACE VIEW v_department_student_counts AS
SELECT
    d.department_id,
    d.department_code,
    d.department_name,
    COUNT(s.student_id) AS student_count
FROM departments d
LEFT JOIN students s
    ON s.department_id = d.department_id
GROUP BY
    d.department_id,
    d.department_code,
    d.department_name;

-- 2. Current semester active student count view
-- Filters e.status = 'ACTIVE' inside the LEFT JOIN ON clause so:
--   a) Only active enrollments are counted (no double counting of COMPLETED history).
--   b) Semesters with zero active students still appear with count 0.
CREATE OR REPLACE VIEW v_current_semester_counts AS
SELECT
    t.semester_id,
    t.semester_number,
    t.academic_year,
    t.term,
    COUNT(e.enrollment_id) AS active_student_count
FROM semesters t
LEFT JOIN enrollments e
    ON e.semester_id = t.semester_id
   AND e.status = 'ACTIVE'
GROUP BY
    t.semester_id,
    t.semester_number,
    t.academic_year,
    t.term;
