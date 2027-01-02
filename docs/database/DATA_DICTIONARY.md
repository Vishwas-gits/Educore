# EduCore — Database Data Dictionary (11 Core Tables)

## 1. DEPARTMENTS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `department_id` | `NUMBER` | PK, IDENTITY | Surrogate department identifier |
| `department_code` | `VARCHAR2(12)` | NOT NULL, UNIQUE | Short code (`CSE`, `ECE`, `IT`, `AIDS`, `CYBER`) |
| `department_name` | `VARCHAR2(100)` | NOT NULL, UNIQUE | Full department name |

## 2. BATCHES
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `batch_id` | `NUMBER` | PK, IDENTITY | Surrogate admission batch identifier |
| `admission_year` | `NUMBER(4)` | NOT NULL, CHECK 2000..2100 | 4-digit admission year |
| `graduation_year` | `NUMBER(4)` | NOT NULL, CHECK `= admission_year + 4` | 4-digit expected graduation year |
| `status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'ACTIVE'`, CHECK `('ACTIVE','INACTIVE')` | Batch lifecycle status |
| *Unique* | `(admission_year, graduation_year)` | `uq_batches_years` | Prevents duplicate admission cohorts |

## 3. SECTIONS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `section_id` | `NUMBER` | PK, IDENTITY | Surrogate section identifier |
| `department_id` | `NUMBER` | NOT NULL, FK -> `departments` | Owning department |
| `batch_id` | `NUMBER` | NOT NULL, FK -> `batches` | Owning admission batch |
| `section_name` | `VARCHAR2(10)` | NOT NULL, CHECK uppercase non-blank | Section label (`A`, `B`, `C`, `D`) |
| `capacity` | `NUMBER(3)` | NOT NULL, DEFAULT 60, CHECK 1..60 | Maximum seats (strictly <= 60) |
| `status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'ACTIVE'`, CHECK `('ACTIVE','INACTIVE')` | Active or inactive section |
| *Unique* | `(department_id, batch_id, section_name)` | `uq_sections_dept_batch_name` | Unique section per dept + batch |
| *Unique* | `(section_id, department_id)` | `uq_sections_id_dept` | Target for composite FK from `students` |

## 4. STUDENTS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `student_id` | `NUMBER` | PK, IDENTITY | Surrogate student identifier |
| `register_number` | `VARCHAR2(24)` | NOT NULL, UNIQUE | University registration number |
| `student_name` | `VARCHAR2(100 CHAR)` | NOT NULL, CHECK `TRIM(...) IS NOT NULL` | Full name |
| `email` | `VARCHAR2(150)` | NOT NULL, UNIQUE | Normalized lowercase email |
| `phone` | `VARCHAR2(16)` | Nullable | Contact number |
| `date_of_birth` | `DATE` | Nullable | Date of birth |
| `department_id` | `NUMBER` | NOT NULL, FK -> `departments` | Enrolled department |
| `section_id` | `NUMBER` | Nullable (for legacy), FK -> `sections`, Composite FK `(section_id, department_id)` -> `sections` | Permanent section allocation |
| `status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'ACTIVE'`, CHECK `('ACTIVE','INACTIVE','GRADUATED')` | Student status |

## 5. SEMESTERS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `semester_id` | `NUMBER` | PK, IDENTITY | Surrogate semester identifier |
| `semester_number` | `NUMBER` | NOT NULL, CHECK 1..8 | B.E. semester number |
| `academic_year` | `VARCHAR2(9)` | NOT NULL, CHECK `YYYY-YYYY` & `end=start+1` | Academic year |
| `term` | `VARCHAR2(12)` | NOT NULL, CHECK parity (odd=`ODD`, even=`EVEN`) | Academic term |

## 6. ENROLLMENTS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `enrollment_id` | `NUMBER` | PK, IDENTITY | Surrogate enrollment identifier |
| `student_id` | `NUMBER` | NOT NULL, FK -> `students` | Student reference |
| `semester_id` | `NUMBER` | NOT NULL, FK -> `semesters` | Semester reference |
| `enrollment_date` | `DATE` | NOT NULL, DEFAULT `SYSDATE` | Enrollment date |
| `status` | `VARCHAR2(12)` | NOT NULL, CHECK `('ACTIVE','COMPLETED','WITHDRAWN')` | Enrollment status |
| *Function-based Unique Index* | `one_active_per_student` | `CASE WHEN status='ACTIVE' THEN student_id END` | At most one ACTIVE enrollment per student |

## 7. USERS & 8. AUDIT_LOG
- `USERS`: `user_id` PK, `username` UNIQUE, `password_hash` (PBKDF2WithHmacSHA256), `user_role` (`ADMIN`, `STAFF`).
- `AUDIT_LOG`: `log_id` PK, `user_id` FK -> `users`, `action_type` (`VARCHAR2(24)`: `PROMOTE`, `GRADUATE`, `ARREAR_CREATE`, `ARREAR_CLEAR`), `table_name`, `record_id`, `action_time`.

## 9. SUBJECTS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `subject_id` | `NUMBER` | PK, IDENTITY | Surrogate subject identifier |
| `subject_code` | `VARCHAR2(20)` | NOT NULL, UNIQUE, CHECK uppercase | Subject code (e.g., `CS2401`) |
| `subject_name` | `VARCHAR2(120 CHAR)` | NOT NULL, CHECK non-blank | Subject title |
| `credits` | `NUMBER(2)` | NOT NULL, DEFAULT 3, CHECK 1..10 | Credit weight |
| `status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'ACTIVE'`, CHECK `('ACTIVE','INACTIVE')` | Subject catalog status |

## 10. DEPARTMENT_SUBJECTS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `department_subject_id` | `NUMBER` | PK, IDENTITY | Curriculum mapping identifier |
| `department_id` | `NUMBER` | NOT NULL, FK -> `departments` | Department |
| `subject_id` | `NUMBER` | NOT NULL, FK -> `subjects` | Subject |
| `semester_number` | `NUMBER(1)` | NOT NULL, CHECK 1..8 | Semester in curriculum |
| `status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'ACTIVE'`, CHECK `('ACTIVE','INACTIVE')` | Mapping status |
| *Unique* | `(department_id, subject_id, semester_number)` | `uq_dept_subj_sem` | Prevents duplicate mappings |

## 11. STUDENT_ARREARS
| Column | Type | Constraints | Purpose |
|---|---|---|---|
| `arrear_id` | `NUMBER` | PK, IDENTITY | Arrear identifier |
| `enrollment_id` | `NUMBER` | NOT NULL, FK -> `enrollments` | Enrollment (derives student & semester) |
| `department_subject_id` | `NUMBER` | NOT NULL, FK -> `department_subjects` | Mapped subject |
| `arrear_status` | `VARCHAR2(10)` | NOT NULL, DEFAULT `'PENDING'`, CHECK `('PENDING','CLEARED')` | Lifecycle state |
| `reported_date` | `DATE` | NOT NULL, DEFAULT `TRUNC(SYSDATE)` | Date reported |
| `cleared_date` | `DATE` | Nullable, CHECK `>= reported_date` when `CLEARED` | Date cleared |
| `reported_by` | `NUMBER` | NOT NULL, FK -> `users` | Admin who recorded arrear |
| `cleared_by` | `NUMBER` | Nullable, FK -> `users` | Admin who cleared arrear |
| `remarks` | `VARCHAR2(250 CHAR)` | Nullable | Audit remarks |
| *Unique* | `(enrollment_id, department_subject_id)` | `uq_student_arrears_enr_ds` | One arrear per enrollment + subject |

## Triggers, Views & PL/SQL Procedures
- **Triggers**: `trg_students_section_policy` (compound trigger: permanent section + concurrency-safe capacity <= 60 without mutating-table errors), `trg_sections_update_policy` (blocks reducing capacity below occupied seats or altering referenced dept/batch), `trg_student_arrears_validate` (enforces dept/semester curriculum match and cleared-arrear immutability).
- **Views**: `v_department_student_counts`, `v_current_semester_counts`, `v_batch_student_counts`, `v_section_capacity_report`, `v_department_arrear_counts`, `v_subject_arrear_counts`.
- **PL/SQL Procedures**: `promote_student_semester(p_student_id, p_target_semester_id, p_app_user_id)` (blocks pending arrears `-20011`, enforces sequential ODD/EVEN & academic year progression, Java-owned transaction), `graduate_student(p_student_id, p_app_user_id)` (requires active Sem 8 + zero pending arrears, marks enrollment `COMPLETED` and student `GRADUATED`).
