-- Run once in a fresh Oracle 19c+ project schema using Run Script.
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
CREATE TABLE departments (
 department_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 department_code VARCHAR2(12) NOT NULL UNIQUE,
 department_name VARCHAR2(100) NOT NULL UNIQUE
);
CREATE TABLE students (
 student_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 register_number VARCHAR2(24) NOT NULL UNIQUE,
 student_name VARCHAR2(100 CHAR) NOT NULL CHECK (TRIM(student_name) IS NOT NULL),
 email VARCHAR2(150) NOT NULL UNIQUE,
 phone VARCHAR2(16),
 date_of_birth DATE,
 department_id NUMBER NOT NULL REFERENCES departments(department_id),
 status VARCHAR2(10) DEFAULT 'ACTIVE' NOT NULL CHECK (status IN ('ACTIVE','INACTIVE'))
);
CREATE TABLE semesters (
 semester_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 semester_number NUMBER NOT NULL CHECK (semester_number IN (1,2,3,4,5,6,7,8)),
 academic_year VARCHAR2(9) NOT NULL,
 term VARCHAR2(12) NOT NULL,
 CONSTRAINT chk_semesters_term_parity CHECK (
  (MOD(semester_number, 2) = 1 AND term = 'ODD')
  OR (MOD(semester_number, 2) = 0 AND term = 'EVEN')
 ),
 CONSTRAINT chk_semesters_academic_year CHECK (
  REGEXP_LIKE(academic_year, '^[0-9]{4}-[0-9]{4}$')
  AND TO_NUMBER(SUBSTR(academic_year, 6, 4)) = TO_NUMBER(SUBSTR(academic_year, 1, 4)) + 1
 ),
 UNIQUE (semester_number,academic_year,term)
);
CREATE TABLE enrollments (
 enrollment_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 student_id NUMBER NOT NULL REFERENCES students(student_id),
 semester_id NUMBER NOT NULL REFERENCES semesters(semester_id),
 enrollment_date DATE DEFAULT SYSDATE NOT NULL,
 status VARCHAR2(12) NOT NULL CHECK (status IN ('ACTIVE','COMPLETED','WITHDRAWN')),
 UNIQUE(student_id,semester_id)
);
CREATE UNIQUE INDEX one_active_per_student ON enrollments
 (CASE WHEN status='ACTIVE' THEN student_id END);
CREATE TABLE users (
 user_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 username VARCHAR2(60) NOT NULL UNIQUE,
 password_hash VARCHAR2(255) NOT NULL,
 user_role VARCHAR2(10) NOT NULL CHECK (user_role IN ('ADMIN','STAFF'))
);
CREATE TABLE audit_log (
 log_id NUMBER GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
 user_id NUMBER NOT NULL REFERENCES users(user_id),
 action_type VARCHAR2(12) NOT NULL,
 table_name VARCHAR2(60) NOT NULL,
 record_id NUMBER NOT NULL,
 action_time TIMESTAMP DEFAULT SYSTIMESTAMP NOT NULL
);
