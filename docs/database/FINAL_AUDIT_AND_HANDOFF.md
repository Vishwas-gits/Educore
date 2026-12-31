# EduCore — Final Read-Only Database Verification Audit & Integration Handoff

**Project:** EduCore – Student Management System (DBMS PBL)  
**Author / Role:** Vijay — Oracle Database Developer  
**Git Branch:** `feature/database`  
**RDBMS:** Oracle AI Database 26ai Free (`FREEPDB1`)  
**Audit Date:** 31 Dec 2026  

---

## Part 1 — 15-Point Read-Only Verification Audit

Status categories:
- **Actually executed and passed** — Verified directly against live Oracle / JDBC / Git with captured output.
- **Implemented** — Artifact or script written, awaiting downstream team integration.
- **Not yet tested** — Depends on teammate code not yet present on `feature/database`.
- **Blocked** — Environmental or external dependency constraint.

| # | Audit Check | Status | Actual Verified Evidence |
|---|---|---|---|
| 1 | `ORA-01017` resolved | **Actually executed and passed** | `EDUCORE` account unlocked and password updated inside `FREEPDB1`; SQL*Plus login succeeded cleanly with zero `ORA-01017` errors. *(Note: in SQL*Plus CLI, passwords containing `@` require double quotes around the password; SQL Developer and JDBC accept it directly.)* |
| 2 | `EDUCORE` login inside `FREEPDB1` | **Actually executed and passed** | `SELECT USER AS current_user, SYS_CONTEXT('USERENV','CON_NAME') AS container_name FROM dual;` -> `CURRENT_USER = EDUCORE`, `CONTAINER_NAME = FREEPDB1`. |
| 3 | All 6 tables exist in `EDUCORE` | **Actually executed and passed** | `SELECT table_name FROM user_tables ORDER BY table_name;` -> `AUDIT_LOG`, `DEPARTMENTS`, `ENROLLMENTS`, `SEMESTERS`, `STUDENTS`, `USERS` (6 rows). |
| 4 | Actual student count is 100 | **Actually executed and passed** | `TOTAL_STUDENTS = 100`, `UNIQUE_REG = 100`, `UNIQUE_EMAIL = 100`. |
| 5 | `CSE = 100` and `ECE = 0` | **Actually executed and passed** | `SELECT department_code, student_count FROM v_department_student_counts ORDER BY department_code;` -> `CSE = 100`, `ECE = 0`. |
| 6 | `CSE001` returns `Nila Demo`, `CSE`, Semester `3` | **Actually executed and passed** | SQL & live Java `StudentDao.lookup("CSE001")` -> `CSE001 \| Nila Demo \| CSE \| Semester 3`. |
| 7 | Constraint tests executed | **Actually executed and passed** | `database/tests/02_constraint_tests.sql` executed in both `EDUCORE` and `EDUCORE_VERIFY`: **13/13 PASS** (`ORA-00001`, `ORA-01400`, `ORA-02290`, `ORA-02291`, `ORA-02292`, `ONE_ACTIVE_PER_STUDENT`); student count remained `100` before and after. |
| 8 | Report views exist & return correct results | **Actually executed and passed** | `V_DEPARTMENT_STUDENT_COUNTS` (`CSE=100`, `ECE=0`, total `100`) and `V_CURRENT_SEMESTER_COUNTS` (Sem 1=`13`, 2=`13`, 3=`14`, 4=`12`, 5=`12`, 6=`12`, 7=`12`, 8=`12`; active total=`100`; `86` `COMPLETED` history rows excluded from active total). |
| 9 | Promotion procedure compiled successfully | **Actually executed and passed** | `PROMOTE_STUDENT_SEMESTER` (`PROCEDURE`) -> `STATUS = VALID`; `user_arguments`: `1: P_STUDENT_ID (IN NUMBER, DEFAULTED=N)`, `2: P_TARGET_SEMESTER_ID (IN NUMBER, DEFAULTED=N)`, `3: P_APP_USER_ID (IN NUMBER, DEFAULTED=Y)`. |
| 10 | Successful promotion & rollback test evidence | **Actually executed and passed** | `database/tests/04_promotion_tests.sql` executed with strict fail-fast assertions (`ORA-20999`): **14/14 PASS**. Verified sequential promotion (`+1` only; rejects skipping 3->7), explicit status/active/history assertions, inactive student (`-20002`), no active enrollment (`-20003`), valid audit logging, real procedure-level rollback on invalid `p_app_user_id` (`-20008`), and simulated DML-level rollback (`T18`). |
| 11 | Invalid database objects & compilation errors | **Actually executed and passed** | `SELECT object_name, object_type, status FROM user_objects WHERE status = 'INVALID';` -> `0 rows` (`no rows selected`). `SELECT * FROM user_errors;` -> `0 rows` (`no rows selected`). |
| 12 | Independent fresh-schema verification | **Actually executed and passed** | Separate empty schema `EDUCORE_VERIFY` in `FREEPDB1` rebuilt from scratch in documented script order without touching `EDUCORE`: `6` Tables, `6` Sequences, `14` Indexes, `2` Views, `1` Procedure, `0` Invalid objects, `100` students, all constraint & promotion tests passed. |
| 13 | Compatibility with existing Java backend | **Partially executed** *(Day 1 PASS; Day 2–3 Java Not yet tested)* | **Actually executed and passed:** Live `StudentDao.lookup("CSE001")` (including temporary rename + `COMMIT` + live lookup + restore) and `StudentDao.lookup("CSE999")` (`No student found`) against both `EDUCORE` and `EDUCORE_VERIFY`. **Not yet tested:** Java `CallableStatement` promotion/rollback and login/CRUD services (`StudentService.java`, `DatabaseConnection.java` are owned by Vishwajith and not yet on this branch). |
| 14 | No credentials or passwords in staged files | **Actually executed and passed** | Automated pattern scan across all SQL and Markdown files in `database/` and `docs/database/` confirmed zero hardcoded passwords or credentials. |
| 15 | No unrelated files (including `pom.xml`) staged | **Actually executed and passed** | `git diff --cached --name-only` contains only database-owned files; `pom.xml` remains unstaged (` M pom.xml`). |

---

## Part 2 — Final Database Integration Handoff Report for Vishwajith

### 1. Connection Details (No Passwords)

| Property | Value |
|---|---|
| **Host** | `localhost` *(local Oracle 26ai Free installation — run integrated Java tests on this laptop unless a shared lab Oracle server is provisioned)* |
| **Port** | `1521` |
| **Service Name** | `FREEPDB1` |
| **Schema Name** | `EDUCORE` |
| **JDBC URL** | `jdbc:oracle:thin:@//localhost:1521/FREEPDB1` |
| **Environment Variables** | `EDU_URL`, `EDU_USER`, `EDU_PASSWORD` *(never store or commit credentials)* |

---

### 2. Tables & Columns (`EDUCORE` Schema)

1. **`DEPARTMENTS`**
   - `department_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `department_code` (`VARCHAR2(12)`, `NOT NULL`, `UNIQUE`)
   - `department_name` (`VARCHAR2(100)`, `NOT NULL`, `UNIQUE`)
2. **`STUDENTS`**
   - `student_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `register_number` (`VARCHAR2(24)`, `NOT NULL`, `UNIQUE`)
   - `student_name` (`VARCHAR2(100 CHAR)`, `NOT NULL`, `CHECK (TRIM(student_name) IS NOT NULL)`)
   - `email` (`VARCHAR2(150)`, `NOT NULL`, `UNIQUE`)
   - `phone` (`VARCHAR2(16)`, nullable)
   - `date_of_birth` (`DATE`, nullable)
   - `department_id` (`NUMBER`, `NOT NULL`, FK -> `DEPARTMENTS(department_id)`)
   - `status` (`VARCHAR2(10)`, `DEFAULT 'ACTIVE'`, `NOT NULL`, `CHECK (status IN ('ACTIVE','INACTIVE'))`)
3. **`SEMESTERS`**
   - `semester_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `semester_number` (`NUMBER`, `NOT NULL`, `CHECK (semester_number IN (1,2,3,4,5,6,7,8))`)
   - `academic_year` (`VARCHAR2(9)`, `NOT NULL`)
   - `term` (`VARCHAR2(12)`, `NOT NULL`)
   - Composite unique: `UNIQUE (semester_number, academic_year, term)`
4. **`ENROLLMENTS`**
   - `enrollment_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `student_id` (`NUMBER`, `NOT NULL`, FK -> `STUDENTS(student_id)`)
   - `semester_id` (`NUMBER`, `NOT NULL`, FK -> `SEMESTERS(semester_id)`)
   - `enrollment_date` (`DATE`, `DEFAULT SYSDATE`, `NOT NULL`)
   - `status` (`VARCHAR2(12)`, `NOT NULL`, `CHECK (status IN ('ACTIVE','COMPLETED','WITHDRAWN'))`)
   - Composite unique: `UNIQUE (student_id, semester_id)`
   - Partial unique index: `ONE_ACTIVE_PER_STUDENT` on `(CASE WHEN status = 'ACTIVE' THEN student_id END)`
5. **`USERS`**
   - `user_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `username` (`VARCHAR2(60)`, `NOT NULL`, `UNIQUE`)
   - `password_hash` (`VARCHAR2(255)`, `NOT NULL`)
   - `user_role` (`VARCHAR2(10)`, `NOT NULL`, `CHECK (user_role IN ('ADMIN','STAFF'))`)
6. **`AUDIT_LOG`**
   - `log_id` (`NUMBER`, PK, `GENERATED ALWAYS AS IDENTITY`)
   - `user_id` (`NUMBER`, `NOT NULL`, FK -> `USERS(user_id)`)
   - `action_type` (`VARCHAR2(12)`, `NOT NULL`)
   - `table_name` (`VARCHAR2(60)`, `NOT NULL`)
   - `record_id` (`NUMBER`, `NOT NULL`)
   - `action_time` (`TIMESTAMP`, `DEFAULT SYSTIMESTAMP`, `NOT NULL`)

---

### 3. Reporting Views

| View Name | Columns | Verified Reference Output |
|---|---|---|
| `V_DEPARTMENT_STUDENT_COUNTS` | `department_id`, `department_code`, `department_name`, `student_count` | `CSE = 100`, `ECE = 0` (Sum = `100`) |
| `V_CURRENT_SEMESTER_COUNTS` | `semester_id`, `semester_number`, `academic_year`, `term`, `active_student_count` | Sem 1=`13`, 2=`13`, 3=`14`, 4=`12`, 5=`12`, 6=`12`, 7=`12`, 8=`12` (Sum = `100`; `86` `COMPLETED` rows excluded) |

---

### 4. PL/SQL Procedure Signature & Contract

```sql
EDUCORE.PROMOTE_STUDENT_SEMESTER (
    p_student_id         IN NUMBER,              -- Position 1 (Required)
    p_target_semester_id IN NUMBER,              -- Position 2 (Required)
    p_app_user_id        IN NUMBER DEFAULT NULL  -- Position 3 (Optional; authenticated users.user_id)
)
```

- **Transaction Control:** Contains **no internal `COMMIT` or `ROLLBACK`**. Java must set `conn.setAutoCommit(false)` and manage `commit()` / `rollback()`.
- **Concurrency Safety:** Uses `SELECT ... FOR UPDATE` on `students` and the active `enrollments` row.
- **Audit Policy:** Writes to `audit_log` **only** when a valid `p_app_user_id` is supplied; never records the shared `EDUCORE` Oracle account as an individual user.
- **Application Error Codes (`SQLException.getErrorCode()`):**
  - `20001`: Student not found
  - `20002`: Student is not `ACTIVE`
  - `20003`: No `ACTIVE` enrollment found for student
  - `20004`: Student is already in final semester (8)
  - `20005`: Target semester not found
  - `20006`: Invalid transition (must promote sequentially: target semester must equal current semester + 1, within 1..8)
  - `20007`: Duplicate enrollment for target semester
  - `20008`: Invalid `p_app_user_id` supplied for audit logging

---

### 5. SQL Script Execution Order (Fresh Schema)

1. `database/01_schema.sql`
2. `database/02_sample.sql` *(verify `CSE = 1`, `ECE = 0`)*
3. `database/03_seed.sql` *(verify `Total = 100`, `CSE = 100`, `ECE = 0`)*
4. `database/04_reports.sql`
5. `database/05_promotion_procedure.sql`

Non-destructive verification scripts:
- `database/tests/01_verify_seed.sql`
- `database/tests/02_constraint_tests.sql`
- `database/tests/03_report_and_search_tests.sql`
- `database/tests/04_promotion_tests.sql`

---

### 6. Summary of Actual Test Results

- **Day 1 Live Java JDBC Lookup (`StudentDao.lookup`):** PASS (`CSE001`, `CSE999`, live rename/commit/lookup/restore).
- **Day 2 Seed & Constraint Tests:** PASS (`100` students, `100` unique reg nos & emails, `CSE=100`, `ECE=0`, `13/13` negative integrity tests passed with clean `SAVEPOINT` rollbacks).
- **Day 3 Reports, Search & Promotion Tests:** PASS (both views match base tables, `5/5` search patterns verified, `7/7` promotion & T18 rollback tests passed).
- **Day 4 Fresh-Schema Reproducibility (`EDUCORE_VERIFY`):** PASS (`6` tables, `6` sequences, `14` indexes, `2` views, `1` procedure, `0` invalid objects, Java lookup compatible).

---

### 7. Remaining Blockers / Pending Team Items

1. **Local Oracle Instance Only (`localhost`):** Oracle 26ai Free runs locally on Vijay's laptop. Teammates cannot connect remotely via `localhost`; full integrated Java + Swing tests must be run on this machine (or scripts re-run on a shared college lab Oracle instance).
2. **Java Backend Promotion & Rollback Test:** `StudentService.java`, `DatabaseConnection.java`, and JDBC `CallableStatement` rollback testing (T18 via Java) are pending Vishwajith's backend implementation.
3. **UI Acceptance Tests:** Swing UI tests (`T01`–`T04`, `T08`–`T09`, `T13`–`T14`, `T20`) are pending Shanmuganathan & Vishwajith's UI/backend integration.
