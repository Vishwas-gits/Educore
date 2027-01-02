-- EduCore Reporting Views
-- Run after database/01_schema.sql (or migrations 07-09) in the target schema.
-- Preserves all existing views and adds academic management reporting views.

WHENEVER SQLERROR EXIT FAILURE

-- 1. Department-wise student count view (preserves zero-count departments)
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

-- 2. Current semester active student count view (preserves zero-count semesters)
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

-- 3. Batch-wise student count view (preserves zero-count batches)
CREATE OR REPLACE VIEW v_batch_student_counts AS
SELECT
    b.batch_id,
    b.admission_year,
    b.graduation_year,
    b.status,
    COUNT(s.student_id) AS student_count
FROM batches b
LEFT JOIN sections sec
    ON sec.batch_id = b.batch_id
LEFT JOIN students s
    ON s.section_id = sec.section_id
GROUP BY
    b.batch_id,
    b.admission_year,
    b.graduation_year,
    b.status;

-- 4. Section-wise capacity and seat availability view (preserves zero-count sections)
CREATE OR REPLACE VIEW v_section_capacity_report AS
SELECT
    sec.section_id,
    d.department_id,
    d.department_code,
    d.department_name,
    b.batch_id,
    b.admission_year,
    b.graduation_year,
    sec.section_name,
    sec.capacity,
    sec.status,
    COUNT(s.student_id) AS occupied_seats,
    sec.capacity - COUNT(s.student_id) AS available_seats
FROM sections sec
JOIN departments d ON d.department_id = sec.department_id
JOIN batches b ON b.batch_id = sec.batch_id
LEFT JOIN students s ON s.section_id = sec.section_id
GROUP BY
    sec.section_id,
    d.department_id,
    d.department_code,
    d.department_name,
    b.batch_id,
    b.admission_year,
    b.graduation_year,
    sec.section_name,
    sec.capacity,
    sec.status;

-- 5. Department-wise arrear summary (distinct students with pending arrears vs total pending subject arrears)
CREATE OR REPLACE VIEW v_department_arrear_counts AS
SELECT
    d.department_id,
    d.department_code,
    d.department_name,
    COUNT(DISTINCT CASE WHEN sa.arrear_status = 'PENDING' THEN e.student_id END) AS students_with_pending_arrears,
    COUNT(CASE WHEN sa.arrear_status = 'PENDING' THEN sa.arrear_id END) AS total_pending_arrears
FROM departments d
LEFT JOIN students s ON s.department_id = d.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id
LEFT JOIN student_arrears sa ON sa.enrollment_id = e.enrollment_id
GROUP BY
    d.department_id,
    d.department_code,
    d.department_name;

-- 6. Subject-wise pending arrear counts (preserves zero-arrear subjects)
CREATE OR REPLACE VIEW v_subject_arrear_counts AS
SELECT
    sub.subject_id,
    sub.subject_code,
    sub.subject_name,
    COUNT(CASE WHEN sa.arrear_status = 'PENDING' THEN sa.arrear_id END) AS pending_arrear_count,
    COUNT(CASE WHEN sa.arrear_status = 'CLEARED' THEN sa.arrear_id END) AS cleared_arrear_count
FROM subjects sub
LEFT JOIN department_subjects ds ON ds.subject_id = sub.subject_id
LEFT JOIN student_arrears sa ON sa.department_subject_id = ds.department_subject_id
GROUP BY
    sub.subject_id,
    sub.subject_code,
    sub.subject_name;
