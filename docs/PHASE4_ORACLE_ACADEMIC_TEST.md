# EduCore — Phase 4 Live Oracle Academic & Rollback Integration Guide

- **Audience:** Vijay (Oracle Database Developer)
- **Target Schema:** Strictly disposable `EDUCORE_VERIFY` schema inside `FREEPDB1` (**never** regular `EDUCORE` or any other schema)
- **Runner Class:** `com.educore.integration.Phase4LiveOracleRunner`

---

## 1. Prerequisites

- Oracle AI Database 26ai Free running locally with PDB `FREEPDB1` open (`localhost:1521/FREEPDB1`).
- Java 17 (`java -version`) and Maven 3.9.x (`mvn -version`) installed.
- Dedicated disposable schema `EDUCORE_VERIFY` created inside `FREEPDB1` (never run write tests against `EDUCORE`).
- At least one existing `ADMIN` user created in `EDUCORE_VERIFY.USERS` (via `com.educore.setup.AdminInitializer`).
- Interactive PowerShell or Command Prompt terminal (required for `System.console().readPassword()` hidden password entry).

---

## 2. Disposable Schema Setup & Script Execution Order

Execute the database scripts in `EDUCORE_VERIFY` in this exact order (do not drop or modify `EDUCORE`):

1. `database/01_schema.sql` — creates the 6 tables (`DEPARTMENTS`, `STUDENTS`, `SEMESTERS`, `ENROLLMENTS`, `USERS`, `AUDIT_LOG`), constraints, and `one_active_per_student` partial unique index.
2. `database/03_seed.sql` — seeds baseline departments (`CSE`, `ECE`), semesters `1..8`, and 100 synthetic students (optional if already seeded in `EDUCORE_VERIFY`).
3. `database/04_reports.sql` — creates `V_DEPARTMENT_STUDENT_COUNTS` and `V_CURRENT_SEMESTER_COUNTS`.
4. `database/05_promotion_procedure.sql` — compiles `PROMOTE_STUDENT_SEMESTER(p_student_id, p_target_semester_id, p_app_user_id)`.

---

## 3. Procedure & View Validity Verification (Read-Only)

Run in SQL*Plus / SQL Developer connected as `EDUCORE_VERIFY` inside `FREEPDB1`:

```sql
SELECT USER AS current_user,
       SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AS current_schema,
       SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name
FROM dual;

SELECT table_name
FROM user_tables
ORDER BY table_name;

SELECT object_name, object_type, status
FROM user_objects
WHERE object_type IN ('VIEW', 'PROCEDURE')
ORDER BY object_type, object_name;

SELECT name, type, line, text
FROM user_errors;
```

Expected:
- `CURRENT_USER = EDUCORE_VERIFY`, `CURRENT_SCHEMA = EDUCORE_VERIFY`, `CONTAINER_NAME = FREEPDB1`
- 6 tables: `AUDIT_LOG`, `DEPARTMENTS`, `ENROLLMENTS`, `SEMESTERS`, `STUDENTS`, `USERS`
- `V_DEPARTMENT_STUDENT_COUNTS` (`VIEW`, `VALID`), `V_CURRENT_SEMESTER_COUNTS` (`VIEW`, `VALID`), `PROMOTE_STUDENT_SEMESTER` (`PROCEDURE`, `VALID`)
- `0` rows in `user_errors`

---

## 4. Environment Configuration (PowerShell)

Set environment variables for the current terminal session only (never commit credentials):

```powershell
$env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
$env:EDU_USER = "EDUCORE_VERIFY"
$env:EDU_PASSWORD = Read-Host "Enter EDUCORE_VERIFY Oracle password" -AsSecureString |
    ForEach-Object { [Runtime.InteropServices.Marshal]::PtrToStringAuto([Runtime.InteropServices.Marshal]::SecureStringToBSTR($_)) }
$env:EDU_EXPECTED_CONTAINER = "FREEPDB1"
```

---

## 5. Maven Compilation & Runtime Classpath

From an isolated worktree or clone of `feature/backend`:

```powershell
mvn clean test-compile
mvn dependency:build-classpath -Dmdep.outputFile=target/runtime-cp.txt
$deps = Get-Content target/runtime-cp.txt -Raw
$runtimeCp = "target/test-classes;target/classes;$deps"
```

---

## 6. Manual Runner Execution

```powershell
java -cp "$runtimeCp" com.educore.integration.Phase4LiveOracleRunner
```

When prompted:
1. Review the verified `EDUCORE_VERIFY` / `FREEPDB1` identity banner.
2. Type `YES` to confirm write execution against `EDUCORE_VERIFY`.
3. Enter your existing `ADMIN` username and hidden password.

> **Safety Guard:** The runner is strictly restricted to `EDUCORE_VERIFY` (no alternative schema override). It refuses to start if `EDU_USER`, connected Oracle `USER`, or `CURRENT_SCHEMA` is anything other than `EDUCORE_VERIFY`, or if any required table, view, or `PROMOTE_STUDENT_SEMESTER` is missing or `INVALID`.

---

## 7. Expected Outcomes (22 Checks + Cleanup)

- All 22 numbered checks print `[PASS]`.
- Final cleanup verifies ownership across all 5 tables (`audit_log`, `enrollments`, `students`, `semesters`, `departments`) and reconciles zero remaining records on a **fresh independent connection**, printing:
  ```text
  [PASS] Cleanup verified on fresh connection: 0 tracked Phase 4 synthetic records remain.
  Phase 4 Live Oracle Academic Summary: PASSED=22, FAILED=0
  ```
- Process exits with code `0`. Any failed check, ownership mismatch, remaining synthetic fixture, unexpected-success residual record, or uncertain transaction outcome exits with code `1` (never silently claiming clean).

---

## 8. Read-Only Verification SQL

### A. Successful Promotion & Academic History Verification
*(Used during manual inspection or after running a promotion against a disposable student)*
```sql
SELECT e.enrollment_id, t.semester_number, t.academic_year, t.term, e.status, e.enrollment_date
FROM enrollments e
JOIN semesters t ON t.semester_id = e.semester_id
WHERE e.student_id = :student_id
ORDER BY e.enrollment_date DESC, e.enrollment_id DESC;
```
Expected: previous semester row is `COMPLETED`, new target semester row is `ACTIVE`, total `ACTIVE` rows for student = `1`.

### B. Audit Log Verification
```sql
SELECT log_id, user_id, action_type, table_name, record_id, action_time
FROM audit_log
WHERE action_type = 'PROMOTE'
  AND table_name = 'ENROLLMENTS'
  AND record_id = :new_enrollment_id;
```
Expected: `1` row matching the authenticated `ADMIN` user's `user_id`.

### C. Failed Promotion Rollback Verification (`ORA-20008` + Verified Transaction Marker)
It is important to distinguish the four verification layers:
- **Offline Automated Tests (`mvn clean test`):** Verify Java JDBC call/rollback/cleanup logic with proxies — they do **not** execute real Oracle SQL or PL/SQL.
- **Oracle Statement-Level Rollback:** When a single PL/SQL call raises an unhandled exception (`ORA-20008`), Oracle rolls back DML executed *inside* that procedure call automatically.
- **Java Transaction Rollback (Check 18B — Verified Transaction Marker):** Inside a single `JdbcTransactionSupport.executeInNewTransaction` transaction, the runner:
  1. Confirms the target synthetic student belongs to the current run.
  2. Updates `students.student_name` to `TX_MARKER_<runTag>` and verifies `executeUpdate() == 1`.
  3. Reads `student_name` back on the **same connection** and asserts `TX_MARKER_<runTag>` is present **before** invoking `PROMOTE_STUDENT_SEMESTER(..., absentUserId)`.
  4. Expects `ORA-20008`, allowing Java `Connection.rollback()` to execute.
  5. Verifies on a **fresh independent connection** that `student_name` was reverted to its original value AND that Sem 3 remains `ACTIVE` with `0` Sem 4 rows and `0` `audit_log` rows — proving Java rolled back the **entire transaction**, not merely Oracle's statement-level rollback.
- **Live Procedure Failure (`PROMO-T07A` pattern, Check 18A):** Calls `PromotionDao.promoteStudent(studentAId, sem4Id, absentUserId)` where `absentUserId` is confirmed absent from `USERS` immediately beforehand, verifying `ORA-20008` and unchanged state on a fresh connection.

### D. Pending Database Concurrency Coordination Note
In `origin/feature/database:database/05_promotion_procedure.sql` (commit `13fbd71`), Step 5 (`SELECT semester_number INTO v_target_sem_num FROM semesters WHERE semester_id = p_target_semester_id`) currently executes **without `FOR UPDATE`**. Under Oracle MVCC, a concurrent `SemesterDao.update` on a brand-new unreferenced target semester could race with a promotion into it. Recommended coordination with Vijay: add `FOR UPDATE` to Step 5 (preserving `students -> semesters` lock order).

### E. Post-Run Cleanup Verification (Use Exact Run ID Printed by Runner)
Replace `<RUN_TAG>` with the 8-character hex `Run ID (UUID tag)` printed at the start of the run:

```sql
SELECT COUNT(*) AS remaining_students
FROM students
WHERE register_number IN ('T4A<RUN_TAG>', 'T4B<RUN_TAG>');

SELECT COUNT(*) AS remaining_semesters
FROM semesters
WHERE academic_year = '2098-2099' AND term = 'T4<RUN_TAG>';

SELECT COUNT(*) AS remaining_departments
FROM departments
WHERE department_code IN ('T4<RUN_TAG>', 'E4<RUN_TAG>');
```
Expected: `0`, `0`, `0` — and `SELECT COUNT(*) FROM students` equals the pre-run baseline (`100` on seeded `EDUCORE_VERIFY`).

---

## 9. Troubleshooting

| Symptom | Cause / Resolution |
|---|---|
| `Interactive console unavailable` | Run via `java -cp` directly in PowerShell/CMD, not through Maven `exec:java` or redirected stdin. |
| `REFUSED: ... regular EDUCORE schema` | Set `$env:EDU_USER = "EDUCORE_VERIFY"` and connect to the disposable schema. |
| `Required stored procedure is missing or INVALID` | Run `database/05_promotion_procedure.sql` in `EDUCORE_VERIFY` and check `SELECT * FROM user_errors`. |
| `Required reporting view is missing or INVALID` | Run `database/04_reports.sql` in `EDUCORE_VERIFY`. |
| `ORA-01017` | Re-enter `$env:EDU_PASSWORD` for `EDUCORE_VERIFY` (do not use quotes inside PowerShell `Read-Host`). |

---

## 10. Live Verification Checklist

| # | Verification Item | Status |
|---|---|---|
| 1 | `EDUCORE_VERIFY` identity & `FREEPDB1` container verified | PENDING |
| 2 | 6 tables, 2 `VALID` views, and `VALID` `PROMOTE_STUDENT_SEMESTER` verified | PENDING |
| 3 | Department CRUD & referenced-department deletion protection | PENDING |
| 4 | Semester CRUD, duplicate rejection & referenced-semester deletion protection | PENDING |
| 5 | Student registration, initial enrollment, active lookup & history | PENDING |
| 6 | Department & active semester reports match Oracle SQL totals | PENDING |
| 7 | `ORA-20008` rollback + transaction-marker rollback verified on fresh connection | PENDING |
| 8 | Sequential Sem 3 -> Sem 4 promotion + `audit_log` + history preservation | PENDING |
| 9 | Final Semester 8 rejection (`ORA-20004`) | PENDING |
| 10 | Logout blocks all protected Phase 4 services | PENDING |
| 11 | Post-run cleanup verified (`0` synthetic records remaining, baseline intact) | PENDING |
