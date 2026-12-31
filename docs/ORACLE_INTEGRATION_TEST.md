# EduCore — Phase 2 Live Oracle Integration Testing Guide

- **Target Environment:** Vijay's Oracle AI Database 26ai Free (`localhost:1521/FREEPDB1`)
- **Backend Branch:** `feature/backend` (verified offline at commit `a6ea197` + live integration prep)
- **Scope:** Phase 2 Authentication, Session Management, Transactional Admin Initialization, and Protected Student Search

> **IMPORTANT:** Do **not** drop or recreate an already populated `EDUCORE` schema. The steps below verify your existing database first and keep student records strictly read-only. If you prefer testing `AdminInitializer` on a throwaway schema first, run against `EDUCORE_VERIFY` before running against `EDUCORE`.

---

## 1. Prerequisites

Confirm the following are installed on the machine hosting Oracle 26ai Free:

- **JDK 17** (`java -version` shows `17.x`)
- **Apache Maven 3.9+** (`mvn -version` shows Maven 3.9.x using Java 17)
- **Git** (`git --version`)
- **Oracle AI Database 26ai Free** running with service `FREEPDB1` and schema `EDUCORE` (or `EDUCORE_VERIFY`)
- **Interactive Windows PowerShell or Command Prompt** (required so `System.console().readPassword()` hides password input; do not run interactive setup from non-interactive IDE consoles)

---

## 2. Safe Isolated Git Checkout (Without Disturbing `feature/database`)

Use either a **Git worktree** (recommended if you already have the repo cloned) or a **separate clone** so your existing `feature/database` working copy and local SQL scripts remain untouched.

### Option A — Isolated Git Worktree (Recommended)

From inside your existing EduCore repository folder:

```powershell
git fetch origin
git worktree add ..\Educore-phase2-test origin/feature/backend
cd ..\Educore-phase2-test
git status --short --branch
```

When you finish testing later, remove the temporary worktree cleanly from your main repo folder:

```powershell
cd ..\Educore
git worktree remove ..\Educore-phase2-test
```

### Option B — Separate Clone in a Temporary Folder

```powershell
git clone --branch feature/backend --single-branch https://github.com/Vishwas-gits/Educore.git C:\Temp\Educore-phase2-test
cd C:\Temp\Educore-phase2-test
```

---

## 3. Oracle Connection Configuration (No Hardcoded Credentials)

Open **Windows PowerShell** inside your isolated test directory (`Educore-phase2-test`) and set the Oracle JDBC environment variables for the current session only:

```powershell
$env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
$env:EDU_USER = "EDUCORE"
$env:EDU_PASSWORD = (Get-Credential -UserName $env:EDU_USER -Message "Oracle EDUCORE DB password").GetNetworkCredential().Password
```

- Replace `EDUCORE` with `EDUCORE_VERIFY` if you want to test on your verification schema first.
- By default, `Phase2LiveOracleRunner` verifies `CON_NAME = FREEPDB1`. If you are testing against a different Oracle PDB container, explicitly set `$env:EDU_EXPECTED_CONTAINER = "<YOUR_PDB_NAME>"`.
- Never save credentials to `.env`, `.properties`, SQL files, or Git commits.
- When finished testing, clear the password variable:

```powershell
Remove-Item Env:EDU_PASSWORD
```

---

## 4. Non-Destructive Schema & Sample-Data Verification

Before running Java setup or integration tests, verify your existing schema in SQL*Plus or SQL Developer with read-only queries (**do not re-run `01_schema.sql` or `02_sample.sql` on a live populated schema**):

```sql
-- 1. Confirm schema and PDB container
SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual;

-- 2. Confirm all 6 tables exist
SELECT table_name FROM user_tables ORDER BY table_name;

-- 3. Confirm CSE001 sample student and active Semester 3 enrollment
SELECT s.register_number, s.student_name, d.department_code, t.semester_number, s.status
FROM students s
JOIN departments d ON d.department_id = s.department_id
LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
LEFT JOIN semesters t ON t.semester_id = e.semester_id
WHERE s.register_number = 'CSE001';

-- 4. Check whether an ADMIN user already exists in USERS
SELECT user_id, username, user_role FROM users ORDER BY user_id;
```

Expected baseline:
- `CURRENT_USER = EDUCORE` (or `EDUCORE_VERIFY`), `CONTAINER_NAME = FREEPDB1`
- 6 tables: `AUDIT_LOG`, `DEPARTMENTS`, `ENROLLMENTS`, `SEMESTERS`, `STUDENTS`, `USERS`
- `CSE001 | Nila Demo | CSE | 3 | ACTIVE`
- `USERS` has `0` rows with `user_role = 'ADMIN'` prior to Step 6.
- **If an `ADMIN` already exists:** still complete **Step 5** (offline build, classpath generation, and `$runtimeCp` initialization), skip first-time admin creation in **Step 6**, and continue directly to **Step 7** (duplicate admin rejection) and **Step 8** (live integration runner).

---

## 5. Run Offline Tests & Build Runtime Classpath

**Always complete this step** (even if an `ADMIN` user already exists in `USERS`) so the project is compiled, `target\runtime.cp` is built, and `$runtimeCp` is initialized for Steps 6–8:

```powershell
mvn clean test
mvn -q dependency:build-classpath "-DincludeScope=runtime" "-Dmdep.outputFile=target/runtime.cp"
$runtimeCp = "target\classes;" + (Get-Content target\runtime.cp -Raw).Trim()
```

Expected:
- `Tests run: 52, Failures: 0, Errors: 0, Skipped: 0`
- `BUILD SUCCESS`
- `target\runtime.cp` contains `ojdbc11-23.3.0.23.09.jar` (and `Phase2LiveOracleRunner` is compiled in `target\test-classes` without executing during `mvn test`).

---

## 6. Run `AdminInitializer` (One-Time Admin Setup)

> **Already have an `ADMIN` in `USERS`?** Skip this first-time creation step and continue directly to **Step 7** (duplicate rejection) and **Step 8** (live runner). `$runtimeCp` is already initialized from Step 5.

Launch `AdminInitializer` directly with `java -cp` so PowerShell provides a real `System.console()` for hidden password entry:

```powershell
java -cp $runtimeCp com.educore.setup.AdminInitializer
```

*(Alternative Maven override — works when your terminal attaches `System.console()` to Maven:)*

```powershell
mvn compile exec:java "-Dexec.mainClass=com.educore.setup.AdminInitializer"
```

Enter an application admin username (e.g., `admin`) and an 8+ character password twice (characters will not echo on screen).

### Expected Output (First Run)

```text
Initial EduCore admin username: admin
Initial EduCore admin password (min 8 chars):
Confirm password:
Created administrator account: username=admin, role=ADMIN, userId=1
```

### Verify Stored Hash Format in Oracle (Read-Only SQL, No Hash Exposed)

```sql
SELECT user_id,
       username,
       user_role,
       CASE
           WHEN password_hash LIKE 'v1$PBKDF2WithHmacSHA256$600000$%$%'
                AND LENGTH(password_hash) <= 255
           THEN 'VALID_FORMAT'
           ELSE 'INVALID_FORMAT'
       END AS hash_status
FROM users
ORDER BY user_id;
```

Expected:
- `username = admin`, `user_role = ADMIN`
- `hash_status = VALID_FORMAT` (confirms versioned PBKDF2 format without displaying any portion of the stored hash)

---

## 7. Verify Duplicate Admin Rejection

Immediately run `AdminInitializer` a second time with any username and 8+ character matching password:

```powershell
java -cp $runtimeCp com.educore.setup.AdminInitializer
```

### Expected Output (Second Run)

```text
Admin setup failed: An administrator account already exists. Duplicate admin setup is not allowed.
```

Confirm exit code (`$LASTEXITCODE`) is `1`, and confirm in SQL that `SELECT COUNT(*) FROM users WHERE user_role = 'ADMIN';` is still `1`.

---

## 8. Run the Live Oracle Integration Runner

Run `Phase2LiveOracleRunner` in the same interactive PowerShell window (with `EDU_URL`, `EDU_USER`, and `EDU_PASSWORD` still set):

```powershell
$testCp = "target\test-classes;target\classes;" + (Get-Content target\runtime.cp -Raw).Trim()
java -cp $testCp com.educore.integration.Phase2LiveOracleRunner
```

When prompted, enter the existing `ADMIN` username and password created in Step 6.

### Expected Output

```text
============================================================
EduCore - Phase 2 Live Oracle Integration Runner (Read-Only)
============================================================
Existing EduCore ADMIN username: admin
Existing EduCore ADMIN password:
[PASS] 1. Oracle database connectivity and identity validation -> Verified Oracle identity USER=EDUCORE, CON_NAME=FREEPDB1
[PASS] 2. Unauthenticated student search rejection -> Rejected findByRegisterNumber and search with UnauthenticatedAccessException
[PASS] 3. Invalid password rejection -> Rejected invalid password with generic message
[PASS] 4. Valid admin login -> Authenticated userId=1, username=admin, role=ADMIN
[PASS] 5. Authenticated student lookup (findByRegisterNumber) -> CSE001 | Nila Demo | CSE | Semester 3
[PASS] 6. Search CSE001 and verify Nila Demo -> Matched 1 row(s): CSE001 (Nila Demo)
[PASS] 7. Student name-based search -> Matched 1 row(s) containing CSE001 (Nila Demo)
[PASS] 8. Unknown register number handling -> Returned Optional.empty() and empty list cleanly
[PASS] 9. Failed re-login revokes previous session -> Prior session cleared and StudentService access revoked
[PASS] 10. Successful logout -> Re-authenticated admin and logged out cleanly
[PASS] 11. Student search rejection after logout -> Rejected protected lookups after logout
[PASS] 12. Repeated logout -> Repeated logout completed idempotently
============================================================
Live Oracle Integration Summary: Total=12, Passed=12, Failed=0
============================================================
```

Confirm `$LASTEXITCODE` is `0` and confirm student count in Oracle is unchanged (`100` in `EDUCORE` or `1` in sample-only schema).

---

## 9. Troubleshooting

| Symptom / Error | Likely Cause | Fix |
|---|---|---|
| `Interactive console unavailable.` | Executed inside a non-interactive IDE terminal or redirected stdin | Open a standard Windows PowerShell or Command Prompt window and run the direct `java -cp` command. |
| `Missing EDU_URL` / `EDU_USER` / `EDU_PASSWORD` | Environment variables not set in the current PowerShell session | Re-run Step 3 in the same shell window. |
| `ORA-01017` / `Database authentication failed` | Incorrect Oracle DB username or password in `EDU_USER`/`EDU_PASSWORD` | Re-enter the Oracle `EDUCORE` password via `Get-Credential` (note: do not confuse Oracle DB password with EduCore app `ADMIN` password). |
| `ORA-12514` / `ORA-12541` / `Unable to connect` | Oracle listener or `FREEPDB1` PDB is stopped | Start the Oracle listener/service and verify `FREEPDB1` is `READ WRITE`. |
| `ClassNotFoundException: oracle.jdbc.OracleDriver` or `No suitable driver` | `target/runtime.cp` missing or not included in `-cp` | Re-run `mvn -q dependency:build-classpath "-DincludeScope=runtime" "-Dmdep.outputFile=target/runtime.cp"` and verify `$runtimeCp` / `$testCp`. |
| Check 5/6/7 fails on `CSE001` / `Nila Demo` / `Semester 3` | Sample student was modified or promoted to another semester | Verify `CSE001` via Step 4 SQL query and restore expected baseline if a prior promotion test left it on Semester 4. |
| `ORA-00054` or hang during `AdminInitializer` | Another SQL*Plus/SQL Developer session holds an uncommitted lock on `USERS` | `COMMIT` or `ROLLBACK` open SQL Developer/SQL*Plus transactions on `USERS`, then retry. |

---

## 10. Frontend Integration Audit (`Main.java` & Swing UI Handoff)

> **Audit Note (for Shanmuganathan & Vishwajith):** `src/main/java/com/educore/Main.java` was intentionally kept untouched during Phases 1 and 2 to preserve Day 1 connectivity verification.

### Current Security Gap in `Main.java`

- `Main.java` calls static `StudentDao.lookup(key)` directly from its `SwingWorker`, **completely bypassing `AuthService`, `UserSession`, and `StudentService`**.
- Because `StudentDao.lookup(String)` has no authentication check, launching `com.educore.Main` allows unauthenticated student lookups.

### Required Changes During Frontend Integration

1. **Replace the unauthenticated entry flow:** Launch a Login screen first instead of opening the Day 1 direct-lookup `JFrame`. Do not call `StudentDao.lookup(...)` from production UI screens.
2. **Create one shared `UserSession`:** Instantiate a single `UserSession` and pass it into both `new AuthService(sharedSession)` and `new StudentService(sharedSession)`.
3. **Run login off the Swing EDT:** Execute `authService.login(username, passwordChars)` inside a `SwingWorker.doInBackground()`, clear the `char[]` buffer from `JPasswordField.getPassword()` in `finally`, and open the dashboard on the EDT only after login succeeds.
4. **Add a named package & type adapter for `EduCoreFrontend.java`:**
   - Place `EduCoreFrontend.java` in a named package (e.g., `package com.educore.ui;`).
   - Do **not** pass `studentService::search` directly (`com.educore.model.Student` and `EduCoreFrontend.Student` are different record types).
   - Map each `com.educore.model.Student s` to:
     `new EduCoreFrontend.Student(s.registerNumber(), s.studentName(), s.departmentCode(), s.currentSemesterLabel(), null, null, s.status())` (passing `null` for `cgpa` and `attendance` so no fake values are invented).
5. **Enforce logout & session cleanup:** On logout, call `authService.logout()`, call `directoryPanel.setStudentSource(null)` on the EDT to wipe cached rows/bookmarks/recents, and return to the login screen.

---

## 11. Live Oracle Verification Checklist (Vijay)

Mark each item **PASS**, **FAIL**, or **PENDING** with actual observed output:

| # | Check | Status | Notes / Evidence |
|---|---|---|---|
| 1 | Isolated `feature/backend` checkout created without touching `feature/database` | PENDING | |
| 2 | `mvn clean test` passed (`52/52` offline tests, `BUILD SUCCESS`) | PENDING | |
| 3 | Schema verification confirmed 6 tables and `CSE001` (`Nila Demo`, `CSE`, Sem `3`) | PENDING | |
| 4 | `AdminInitializer` created initial `ADMIN` via hidden prompt; PBKDF2 hash verified in `USERS` | PENDING | |
| 5 | Second `AdminInitializer` run rejected duplicate admin (`exit code 1`, count unchanged) | PENDING | |
| 6 | Live Runner #1: Oracle connectivity & identity match (`USER = EDU_USER`, `CON_NAME = FREEPDB1` or `EDU_EXPECTED_CONTAINER`) | PENDING | |
| 7 | Live Runner #2: Unauthenticated student search rejected (`UnauthenticatedAccessException`) | PENDING | |
| 8 | Live Runner #3: Invalid password rejected with generic message | PENDING | |
| 9 | Live Runner #4: Valid admin login succeeded (`ADMIN` role, active `UserSession`) | PENDING | |
| 10 | Live Runner #5: Authenticated `findByRegisterNumber("cse001")` returned `Nila Demo` | PENDING | |
| 11 | Live Runner #6: `search("CSE001")` returned `Nila Demo` (`CSE`, Semester `3`) | PENDING | |
| 12 | Live Runner #7: Partial name search `search("nila")` matched `CSE001` / `Nila Demo` | PENDING | |
| 13 | Live Runner #8: Unknown register number returned empty `Optional` / empty `List` | PENDING | |
| 14 | Live Runner #9: Failed re-login revoked previous session & blocked `StudentService` | PENDING | |
| 15 | Live Runner #10: Successful logout cleared session | PENDING | |
| 16 | Live Runner #11: Student search rejected after logout | PENDING | |
| 17 | Live Runner #12: Repeated logout succeeded idempotently | PENDING | |
| 18 | Student row count unchanged & `Env:EDU_PASSWORD` cleared after testing | PENDING | |
