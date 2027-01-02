# EduCore — Academic Management Architecture & DBMS Concepts Guide

## 1. Layered Desktop Architecture
EduCore preserves its clean 3-tier Java 17 + Oracle architecture:
- **Presentation Layer (`com.educore.ui`)**: Java Swing with synchronized Light/Dark themes (`ManagementStyle`), responsive left sidebar navigation across 11 screens (`EduCoreManagementPanel`), modular sub-panels (`ManagementDashboard`, `AcademicStructurePanels`, `ArrearManagementPanel`, `SelectivePromotionPanel`, `AcademicReportsPanel`), and `SwingWorker` background execution (zero SQL on the EDT).
- **Service Layer (`com.educore.service`)**: Enforces server-side authentication (`UserSession`), administrator authorization (`UserRole.ADMIN`), input normalization, `AcademicTermPolicy` validation, and friendly Oracle error translation.
- **Data Access Layer (`com.educore.dao` & `StudentDao`)**: Parameterized `PreparedStatement` and `CallableStatement` JDBC queries wrapped in `JdbcTransactionSupport` with explicit `COMMIT`/`ROLLBACK`.
- **Database Layer (`database/`)**: Oracle 19c+ relational schema (11 core tables), 6 reporting views, 3 triggers (including a compound trigger), and 2 PL/SQL stored procedures.

## 2. Seat Occupancy Policy (Inactive & Graduated Students)
Each section belongs to one `(department_id, batch_id)` cohort (e.g., `CSE-A 2026-2030`) with maximum capacity 60. All students permanently assigned to a section (`COUNT(s.student_id)`) count toward its cohort occupancy so historical admissions are never overwritten and a 61st student can never be admitted into a cohort section even if a student later becomes `INACTIVE` or `GRADUATED`.

## 3. Core DBMS Concepts Demonstrated in EduCore (Viva Reference)
| Concept | Actual EduCore Implementation |
|---|---|
| **Primary Key (PK)** | `GENERATED ALWAYS AS IDENTITY` surrogate keys on all 11 tables (e.g., `student_id`, `section_id`, `arrear_id`). |
| **Foreign Key (FK) & Referential Integrity** | `students.department_id -> departments`, `student_arrears.enrollment_id -> enrollments`, plus composite FK `(section_id, department_id) -> sections(section_id, department_id)`. |
| **Composite Unique Constraints** | `uq_sections_dept_batch_name (department_id, batch_id, section_name)`, `uq_dept_subj_sem (department_id, subject_id, semester_number)`, `uq_student_arrears_enr_ds (enrollment_id, department_subject_id)`. |
| **INNER JOIN** | `ArrearDao` joins `student_arrears -> enrollments -> students -> semesters -> department_subjects -> subjects` to verify curriculum alignment. |
| **LEFT JOIN** | `v_department_student_counts`, `v_section_capacity_report`, and `v_department_arrear_counts` use `LEFT JOIN` so zero-count departments and empty sections still appear with `0`. |
| **GROUP BY & Aggregate Functions** | `COUNT(s.student_id)`, `COUNT(DISTINCT CASE WHEN sa.arrear_status='PENDING' THEN e.student_id END)` distinguishes distinct students with arrears from total pending subject arrears. |
| **HAVING** | `database/tests/13_demo_data_verification.sql` uses `GROUP BY student_id HAVING COUNT(*) > 1` to detect any duplicate active enrollment violation. |
| **Subqueries** | `StudentDao.BASE_SELECT` uses a pre-aggregated inline view for `pending_arrear_count` to avoid N+1 queries and row multiplication; `ReportDao.DASHBOARD_SUMMARY_SQL` uses correlated `EXISTS`/`NOT EXISTS` subqueries for promotion eligibility. |
| **Views** | 6 Oracle views in `database/04_reports.sql` encapsulate reporting logic cleanly. |
| **Indexes** | Function-based unique index `one_active_per_student` plus composite B-tree indexes (`idx_sections_dept_batch`, `idx_arrears_enr_status`, `idx_dept_subj_dept_sem`). |
| **PL/SQL Procedures** | `promote_student_semester` and `graduate_student` enforce business rules centrally so direct DB calls cannot bypass arrear blocking. |
| **Transactions (COMMIT / ROLLBACK)** | `JdbcTransactionSupport.executeInNewTransaction` runs selective promotion for N students in ONE transaction; if student #k fails, `ROLLBACK` restores all N students and commits 0 audit rows. |
| **Concurrency Control** | Consistent `FOR UPDATE` row locking: `SectionDao.lockSection` serializes concurrent final-seat registrations (verified with 2 competing threads -> 1 win, 1 conflict); `students` row lock order prevents deadlocks across promotion, graduation, and arrear updates; compound trigger `trg_students_section_policy` avoids `ORA-04091` mutating-table errors. |
| **JDBC PreparedStatement** | 100% of queries bind `?` parameters (`setLong`, `setString`, `setDate`), preventing SQL injection. |
