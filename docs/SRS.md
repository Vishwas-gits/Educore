# EduCore — Software Requirements Specification (SRS)

## 1. Purpose & Scope
EduCore is a desktop Student & Academic Management System built for college DBMS Project Based Learning (PBL) using **Java 17**, **Java Swing**, **Maven**, **Oracle Database 19c+**, **JDBC (`ojdbc11`)**, **PL/SQL**, and **JUnit 5**.

## 2. Functional Requirements

### 2.1 Authentication & Authorization
- Application login backed by PBKDF2-HMAC-SHA256 password hashing (`USERS` table), separate from Oracle database credentials (`EDU_URL`, `EDU_USER`, `EDU_PASSWORD`).
- Role-based access control enforced at the service layer (`ADMIN` required for all mutations; `STAFF`/viewers read-only).
- Logout clears `UserSession`, cached tables, and removes administrator-only UI tabs.

### 2.2 College Academic Structure (Database-Driven)
- Supports 5 departments (`CSE`, `ECE`, `IT`, `AIDS` / AI & DS, `CYBER`) and dynamic future departments.
- **Admission Batches (`BATCHES`)**: 4-year cohorts (`graduation_year = admission_year + 4`, e.g., `2026-2030`).
- **Sections (`SECTIONS`)**: Scoped to one `(department_id, batch_id)`, capacity `1..60`, concurrency-safe seat allocation preventing the 61st student, permanent section assignment once allocated.

### 2.3 Semesters, Academic Terms & Enrollments
- Semesters 1–8 with strict parity (`1,3,5,7 = ODD`; `2,4,6,8 = EVEN`) and consecutive `YYYY-YYYY` academic years.
- `ODD -> EVEN` stays in the same academic year; `EVEN -> ODD` advances to the next consecutive academic year.
- At most one `ACTIVE` enrollment per student (`one_active_per_student` unique index); complete historical `COMPLETED` enrollments preserved.

### 2.4 Subject & Curriculum Management
- Reusable subject catalog (`SUBJECTS`) with uppercase unique codes and credits `1..10`.
- Department-semester curriculum mappings (`DEPARTMENT_SUBJECTS`) allowing common subjects across multiple departments without duplicating subject definitions.

### 2.5 Subject-Wise Arrear Management
- Independent arrear lifecycle (`PENDING` -> `CLEARED`) in `STUDENT_ARREARS`, referencing `enrollment_id` and `department_subject_id` (3NF: student & semester derived from enrollment).
- Validates department and semester curriculum match, prevents duplicates and future/invalid clearance dates, preserves cleared history immutably, and records `reported_by` / `cleared_by` administrators plus `AUDIT_LOG`.

### 2.6 Selective Semester Promotion & Graduation
- Administrator-controlled checkbox selection on eligible students; blocked students (pending arrears, inactive, graduated, missing target) cannot be selected.
- Executes in ONE atomic JDBC transaction calling `PROMOTE_STUDENT_SEMESTER` (which enforces pending-arrear blocking `-20011` inside PL/SQL); any failure rolls back the entire group.
- **Graduation (`GRADUATE_STUDENT`)**: Explicit administrator workflow for active Semester 8 students with zero pending arrears; marks Sem 8 `COMPLETED`, sets student status to `GRADUATED`, records audit entry, and blocks further promotion or duplicate graduation.

### 2.7 Dashboard & Reporting
- Live KPI dashboard separating distinct students with pending arrears from total pending subject arrears.
- 12 database-backed reports using `LEFT JOIN` to preserve zero-count departments, batches, and sections.

## 3. Non-Functional Requirements
- Responsive Swing UI from `980 x 650` to `1920 x 1080` with synchronized Light/Dark themes and `SwingWorker` background execution (no JDBC on EDT).
- Zero hardcoded credentials; parameterized `PreparedStatement` / `CallableStatement` throughout; non-destructive migrations preserving legacy data.
