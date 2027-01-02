WHENEVER SQLERROR EXIT FAILURE ROLLBACK
INSERT INTO departments(department_code,department_name) VALUES ('CSE','Computer Science and Engineering');
INSERT INTO departments(department_code,department_name) VALUES ('ECE','Electronics and Communication Engineering');
INSERT INTO batches(admission_year,graduation_year,status) VALUES (2025,2029,'ACTIVE');
INSERT INTO sections(department_id,batch_id,section_name,capacity,status)
VALUES (
    (SELECT department_id FROM departments WHERE department_code='CSE'),
    (SELECT batch_id FROM batches WHERE admission_year=2025 AND graduation_year=2029),
    'A', 60, 'ACTIVE'
);
INSERT INTO students(register_number,student_name,email,department_id,section_id)
VALUES (
    'CSE001','Nila Demo','nila@example.org',
    (SELECT department_id FROM departments WHERE department_code='CSE'),
    (SELECT sec.section_id FROM sections sec
       JOIN departments d ON d.department_id=sec.department_id
       JOIN batches b ON b.batch_id=sec.batch_id
      WHERE d.department_code='CSE' AND b.admission_year=2025 AND sec.section_name='A')
);
INSERT INTO semesters(semester_number,academic_year,term) VALUES(3,'2026-2027','ODD');
INSERT INTO enrollments(student_id,semester_id,status)
VALUES ((SELECT student_id FROM students WHERE register_number='CSE001'),
(SELECT semester_id FROM semesters WHERE semester_number=3 AND academic_year='2026-2027' AND term='ODD'),'ACTIVE');
COMMIT;
SELECT d.department_code, COUNT(s.student_id) AS student_count
FROM departments d LEFT JOIN students s ON s.department_id=d.department_id
GROUP BY d.department_code ORDER BY d.department_code;
