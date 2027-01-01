# EduCore — Phase 3 Live Oracle CRUD Testing Guide (Disposable Schema)

- **Target Environment:** Vijay's Oracle AI Database 26ai Free (`localhost:1521/FREEPDB1`)
- **Required Target Schema:** **`EDUCORE_VERIFY`** (disposable verification schema ONLY)
- **Backend Branch:** `feature/backend`
- **Scope:** Phase 3 End-to-End Student CRUD Write Testing (`CREATE`, `FIND BY ID`, `SEARCH`, `UPDATE`, `DEACTIVATE`, `DELETE`, Enrollment Protection, Cleanup Verification)

---

## Phase 2 vs. Phase 3 Testing Scope

| Aspect | Phase 2 Guide (`docs/ORACLE_INTEGRATION_TEST.md`) | Phase 3 Guide (`docs/PHASE3_ORACLE_CRUD_TEST.md`) |
|---|---|---|
| **Runner Class** | `com.educore.integration.Phase2LiveOracleRunner` | `com.educore.integration.Phase3LiveOracleCrudRunner` |
| **Database Mode** | **Strictly Read-Only** (`SELECT` only after `AdminInitializer`) | **Controlled Database Writes** (`INSERT`, `UPDATE`, `DELETE` on synthetic fixtures) |
| **Allowed Schema** | `EDUCORE` or `EDUCORE_VERIFY` | **`EDUCORE_VERIFY` ONLY** (runner hard-refuses regular `EDUCORE`) |
| **Operator Confirmation** | Hidden credentials prompt | Hidden credentials prompt **plus** explicit `YES` confirmation before any writes |
| **Data Cleanup** | None needed (no rows modified) | Tracks every `(student_id, register_number)` and `(enrollment_id, student_id)` using a unique 12-char UUID run tag, verifies ownership before deleting, and confirms 0 current-run records remain |

---

## 1. Prerequisites

- **JDK 17** (`java -version` shows `17.x`)
- **Apache Maven 3.9+** (`mvn -version` using JDK 17)
- **Git** (`git --version`)
- **Oracle AI Database 26ai Free** with `FREEPDB1` open (`READ WRITE`)
- **Disposable schema `EDUCORE_VERIFY`** built cleanly from `01_schema.sql`, `02_sample.sql` (and optionally `03_seed.sql`), with at least:
  - `2` departments (`CSE`, `ECE`)
  - `1` semester row in `SEMESTERS`
  - `1` `ADMIN` user in `USERS` (created via `AdminInitializer` against `EDUCORE_VERIFY`)
  - *(Optional)* `1` `STAFF` user in `USERS` if you also want live `STAFF` write-rejection verified
- **Interactive Windows PowerShell or Command Prompt** (required for `System.console().readPassword()` and `YES` confirmation)

---

## 2. Safe Isolated Git Checkout

Never switch branches inside your active `feature/database` workspace. Use a temporary Git worktree or separate clone:

```powershell
# From your existing Educore repo
git fetch origin
git worktree add ..\Educore-phase3-test origin/feature/backend
cd ..\Educore-phase3-test
git status --short --branch
```

*(When finished, remove cleanly from your main repo folder: `git worktree remove ..\Educore-phase3-test`.)*

---

## 3. Environment Configuration (Disposable `EDUCORE_VERIFY` Only)

Set Oracle connection variables for this PowerShell session only (never commit credentials):

```powershell
$env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
$env:EDU_USER = "EDUCORE_VERIFY"
$env:EDU_PASSWORD = (Get-Credential -UserName $env:EDU_USER -Message "Oracle EDUCORE_VERIFY DB password").GetNetworkCredential().Password
```

- By default, `Phase3LiveOracleCrudRunner` requires `USER = EDUCORE_VERIFY` and `CON_NAME = FREEPDB1`, and **refuses** `EDUCORE`.
- If your disposable schema or PDB uses a different name, explicitly set `$env:EDU_VERIFY_SCHEMA = "<DISPOSABLE_SCHEMA>"` and/or `$env:EDU_EXPECTED_CONTAINER = "<PDB_NAME>"` (`EDUCORE` is still hard-refused).
- Always clear the password variable when finished:

```powershell
Remove-Item Env:EDU_PASSWORD
```

---

## 4. Pre-Run Read-Only Verification SQL (In `EDUCORE_VERIFY`)

Confirm your disposable schema baseline before running writes:

```sql
-- 1. Confirm disposable schema and container
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

-- 2. Record baseline student and enrollment counts (must match after cleanup)
SELECT COUNT(*) AS baseline_students FROM students;
SELECT COUNT(*) AS baseline_enrollments FROM enrollments;

-- 3. Confirm departments, semesters, and ADMIN account exist
SELECT department_id, department_code FROM departments ORDER BY department_id;
SELECT COUNT(*) AS semester_count FROM semesters;
SELECT user_id, username, user_role FROM users ORDER BY user_id;
```

If `USERS` in `EDUCORE_VERIFY` has `0` `ADMIN` rows, run Step 5 first and initialize one `ADMIN` via `AdminInitializer` against `EDUCORE_VERIFY`.

---

## 5. Maven Compilation & Runtime Classpath

Run offline tests (confirming neither live runner executes during `mvn clean test`) and generate the runtime-only classpath (`ojdbc11`):

```powershell
mvn clean test
mvn -q dependency:build-classpath "-DincludeScope=runtime" "-Dmdep.outputFile=target/runtime.cp"
$runtimeCp = "target\classes;" + (Get-Content target\runtime.cp -Raw).Trim()
$testCp = "target\test-classes;target\classes;" + (Get-Content target\runtime.cp -Raw).Trim()
```

If `EDUCORE_VERIFY` does not yet have an `ADMIN` user, run `AdminInitializer` once now:

```powershell
java -cp $runtimeCp com.educore.setup.AdminInitializer
```

---

## 6. Run `Phase3LiveOracleCrudRunner`

```powershell
java -cp $testCp com.educore.integration.Phase3LiveOracleCrudRunner
```

1. Confirm Check 1 prints `USER=EDUCORE_VERIFY, CON_NAME=FREEPDB1`.
2. Type `YES` when prompted to authorize synthetic write tests against `EDUCORE_VERIFY`.
3. Enter your `EDUCORE_VERIFY` `ADMIN` username and password (hidden).
4. Optionally enter an existing `STAFF` username/password, or press Enter to skip the optional `STAFF` sub-check.

### Expected Output

```text
==================================================================
EduCore - Phase 3 Live Oracle CRUD Runner (Disposable Schema Only)
==================================================================
[PASS] 1. Database identity verification (disposable schema guard) -> Verified disposable schema USER=EDUCORE_VERIFY, CON_NAME=FREEPDB1

WARNING: This runner performs controlled INSERT, UPDATE, DEACTIVATE, and DELETE
operations using unique synthetic records ONLY inside EDUCORE_VERIFY (FREEPDB1).
Pre-existing records such as CSE001 will NOT be modified or deleted.
Type YES to confirm write execution against EDUCORE_VERIFY: YES
Existing ADMIN username in EDUCORE_VERIFY: admin
Existing ADMIN password:
Optional existing STAFF username (press Enter to skip STAFF role check):
Run ID (UUID tag): 9F3A1C2B4D5E
[PASS] 3. Unauthorized operation rejection (unauthenticated + optional STAFF) -> ...
[PASS] 2. Authentication (ADMIN login) -> Authenticated ADMIN username=admin, userId=1
[PASS] 4. Create synthetic student -> Created T3A... (studentId=...)
[PASS] 5. Verify generated student ID -> Verified generated studentId=..., status=ACTIVE
[PASS] 6. Find by ID -> Found studentId=... (T3A...)
[PASS] 7. Find by register number -> Found by registerNumber=T3A...
[PASS] 8. Search by partial name -> Matched 1 row(s) containing studentId=...
[PASS] 9. Duplicate register number rejection -> Rejected duplicate register number with ConflictException
[PASS] 10. Duplicate email rejection -> Rejected duplicate email with ConflictException
[PASS] 11. Invalid department rejection -> Rejected invalid departmentId with ValidationException
[PASS] 12. Update student details -> Updated studentId=... to deptId=...
[PASS] 13. Verify persisted changes through fresh lookup -> Verified persisted fields on fresh lookup
[PASS] 14. Verify unchanged register number -> Verified immutable registerNumber=T3A...
[PASS] 15. Clear optional fields (phone and dateOfBirth -> NULL) -> Verified phone=NULL and dateOfBirth=NULL persisted
[PASS] 16. Department filtering -> Department filter deptId=... matched ... row(s)
[PASS] 17. Deactivate synthetic student -> Deactivated studentId=... (status=INACTIVE)
[PASS] 18. Repeated deactivation -> Repeated deactivation succeeded idempotently
[PASS] 19. Delete an unlinked synthetic student -> Deleted unlinked synthetic studentId=...
[PASS] 20. Verify deleted student is absent -> Confirmed findById(...) returned Optional.empty()
[PASS] 21. Enrollment-history deletion protection (isolated synthetic fixture) -> Protected fixture studentId=... (enrollmentId=...)
[PASS] 22. Logout blocks protected operations -> Logout blocked all protected StudentService operations
------------------------------------------------------------------
Cleaning up tracked synthetic records created by this run...
[PASS] Cleanup verified: 0 remaining tracked enrollments (1 checked), 0 remaining tracked/run students (6 checked).
==================================================================
Phase 3 Live Oracle CRUD Summary: Total=22, Passed=22, Failed=0
==================================================================
```

Confirm `$LASTEXITCODE` is `0`.

---

## 7. Post-Run Cleanup Verification SQL (In `EDUCORE_VERIFY`)

Copy the `Run ID (UUID tag)` printed at the top of the runner output (e.g., `9F3A1C2B4D5E`) and replace `<RUN_TAG>` below to verify zero records from **this specific run** remain, and that baseline counts + `CSE001` are untouched:

```sql
-- 1. Confirm zero synthetic students from the current run remain
SELECT student_id, register_number, email
FROM students
WHERE register_number IN (
    'T3A<RUN_TAG>',
    'T3B<RUN_TAG>',
    'T3E<RUN_TAG>',
    'T3X<RUN_TAG>',
    'T3D<RUN_TAG>',
    'T3L<RUN_TAG>'
);

-- 2. Confirm baseline student and enrollment counts match pre-run totals
SELECT COUNT(*) AS post_run_students FROM students;
SELECT COUNT(*) AS post_run_enrollments FROM enrollments;

-- 3. Confirm CSE001 was never modified
SELECT s.register_number, s.student_name, d.department_code, s.status, t.semester_number
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.register_number = 'CSE001';
```

---

## 8. Troubleshooting

| Symptom / Error | Likely Cause | Fix |
|---|---|---|
| `REFUSED: Phase 3 write tests must NOT run against regular EDUCORE schema.` | `$env:EDU_USER` is set to `EDUCORE` | Switch `$env:EDU_USER = "EDUCORE_VERIFY"` and set `EDU_VERIFY`'s password. |
| `Interactive console unavailable.` | Executed inside a non-interactive IDE terminal | Run in standard Windows PowerShell or Command Prompt via `java -cp`. |
| `Aborted by operator.` | Did not enter exact uppercase `YES` | Re-run and type `YES` after verifying target schema. |
| `ORA-01017` | Wrong Oracle DB password for `EDUCORE_VERIFY` | Re-run `Get-Credential` for `EDUCORE_VERIFY`. |
| `Disposable schema must have at least one department and one semester` | `02_sample.sql` not run in `EDUCORE_VERIFY` | Seed `EDUCORE_VERIFY` with `01_schema.sql` and `02_sample.sql`. |
| Cleanup reports remaining tracked IDs | Network drop during cleanup | Delete only the printed `enrollment_id`s first, then the printed `student_id`s by primary key in `EDUCORE_VERIFY`. |

---

## 9. Live Verification Checklist (Vijay)

| # | Check | Status | Notes / Evidence |
|---|---|---|---|
| 1 | Offline `mvn clean test` passed (`106+` tests, both live runners excluded) | PENDING | |
| 2 | Runner refused `EDU_USER=EDUCORE` (disposable-schema guard verified) | PENDING | |
| 3 | Check 1: Verified `USER=EDUCORE_VERIFY` & `CON_NAME=FREEPDB1` | PENDING | |
| 4 | Explicit `YES` confirmation accepted before write tests | PENDING | |
| 5 | Checks 2–3: Unauthenticated rejection + ADMIN login (+ optional STAFF rejection) | PENDING | |
| 6 | Checks 4–8: Create, generated ID, `findById`, `findByRegisterNumber`, partial name search | PENDING | |
| 7 | Checks 9–11: Duplicate register, duplicate email, invalid department rejected | PENDING | |
| 8 | Checks 12–16: Update, fresh lookup, immutable register number, clear optionals, dept filter | PENDING | |
| 9 | Checks 17–18: Deactivate & repeated idempotent deactivation | PENDING | |
| 10 | Checks 19–20: Delete unlinked synthetic student & verify absence | PENDING | |
| 11 | Check 21: Enrollment-history deletion protection on isolated synthetic fixture | PENDING | |
| 12 | Check 22: Logout blocks all protected operations | PENDING | |
| 13 | Tracked ownership-verified cleanup passed (`0` remaining `<RUN_TAG>` records; baseline counts & `CSE001` unchanged) | PENDING | |
| 14 | Cleared `Env:EDU_PASSWORD` after testing | PENDING | |
