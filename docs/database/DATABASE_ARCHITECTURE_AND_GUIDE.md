# EduCore — Database Architecture, Setup & Developer Guide

## 1. Database Architecture & Connection Details (No Credentials)

- **RDBMS:** Oracle AI Database 26ai Free (Multitenant Architecture)
- **Container / PDB:** `FREEPDB1` (`OPEN MODE = READ WRITE`) — project objects are NEVER placed in `CDB$ROOT`.
- **Application Schema:** `EDUCORE` (dedicated least-privilege user — NEVER `SYS` or `SYSTEM`).
- **Host:** `localhost` *(local machine only — run Java integration tests locally unless exposed over LAN)*
- **Port:** `1521`
- **Service Name:** `FREEPDB1`
- **JDBC URL:** `jdbc:oracle:thin:@//localhost:1521/FREEPDB1`
- **Required Privileges for `EDUCORE`:**
  - `CREATE SESSION`, `CREATE TABLE`, `CREATE SEQUENCE` (required by `GENERATED ALWAYS AS IDENTITY`), `CREATE VIEW`, `CREATE PROCEDURE`, `CREATE TRIGGER`
  - `DEFAULT TABLESPACE USERS`, `QUOTA 100M ON USERS`

> **Security Rule:** Passwords are never stored in Git or project files. Supply `EDU_URL`, `EDU_USER`, and `EDU_PASSWORD` via runtime environment variables.

---

## 2. SQL Script Execution Order (Fresh Schema Setup)

Run each script **once** in exact order as the `EDUCORE` user inside `FREEPDB1`:

| Order | Script Path | Purpose | Expected Outcome |
|---|---|---|---|
| 1 | `database/01_schema.sql` | Creates all 6 tables, PK/FK/UNIQUE/CHECK constraints, and `ONE_ACTIVE_PER_STUDENT` unique index | 6 tables + 14 indexes created |
| 2 | `database/02_sample.sql` | Loads starter departments (`CSE`, `ECE`), 1 student (`CSE001` / `Nila Demo`), Semester 3, 1 active enrollment | `CSE = 1`, `ECE = 0` |
| 3 | `database/03_seed.sql` | Loads 99 synthetic CSE students (`CSE002`..`CSE100`), semesters 1–8, active & completed enrollments | `Total = 100`, `CSE = 100`, `ECE = 0` |
| 4 | `database/04_reports.sql` | Creates `v_department_student_counts` and `v_current_semester_counts` views | 2 valid views |
| 5 | `database/05_promotion_procedure.sql` | Creates `promote_student_semester` PL/SQL procedure | 1 valid procedure, 0 errors |

**Verification & Test Scripts (Safe / Non-Destructive):**
- `database/tests/01_verify_seed.sql` — Read-only verification of counts, uniqueness, and enrollment consistency.
- `database/tests/02_constraint_tests.sql` — 13 negative integrity tests using `SAVEPOINT` & `ROLLBACK TO`.
- `database/tests/03_report_and_search_tests.sql` — Read-only report totals and 5 search/filter verification queries.
- `database/tests/04_promotion_tests.sql` — 7 PL/SQL promotion & rollback tests (including T18).

---

## 3. Normalization up to 3NF

- **1NF (First Normal Form):** Every column stores atomic values (no comma-separated lists of semesters or emails), and every table has a surrogate primary key (`IDENTITY`).
- **2NF (Second Normal Form):** All tables use single-column surrogate primary keys (`department_id`, `student_id`, `semester_id`, `enrollment_id`, `user_id`, `log_id`), eliminating partial dependencies on composite keys.
- **3NF (Third Normal Form) — Why `department_name` Belongs in `DEPARTMENTS`:**
  - If `department_code` and `department_name` were stored directly inside `STUDENTS`, then `student_id -> department_code -> department_name` would create a **transitive dependency**.
  - Consequences if unnormalized:
    - **Update anomaly:** Renaming a department would require updating 100+ student rows.
    - **Insertion anomaly:** An empty department like `ECE` (0 students) could not be stored at all!
    - **Deletion anomaly:** Deleting the last student in a department would erase the department's name.
  - Separating `DEPARTMENTS` and referencing `department_id` via a Foreign Key achieves 3NF and enables zero-count department reporting (`ECE = 0`).

---

## 4. Key Constraints Explained

- **Primary Keys (`IDENTITY`):** System-generated surrogate keys prevent exposing business keys to foreign-key cascades.
- **Foreign Keys (No `ON DELETE CASCADE`):** Protects academic history — Oracle raises `ORA-02292` if anyone tries to delete a referenced department, semester, or student with enrollments.
- **Unique Constraints:** Prevent duplicate `register_number`, `email`, `department_code`, `department_name`, `username`, and duplicate `(student_id, semester_id)` pairs.
- **Check Constraints:** Enforce `TRIM(student_name) IS NOT NULL` (blocks blank/whitespace names), `semester_number IN (1..8)`, `students.status IN ('ACTIVE','INACTIVE')`, `enrollments.status IN ('ACTIVE','COMPLETED','WITHDRAWN')`, and `users.user_role IN ('ADMIN','STAFF')`.
- **Function-Based Unique Index (`ONE_ACTIVE_PER_STUDENT`):** Enforces at most one `ACTIVE` enrollment per student while permitting unlimited `COMPLETED` / `WITHDRAWN` rows.

---

## 5. Example JOIN Queries & Why `COUNT(student_id)` Beats `COUNT(*)`

### Department-Wise Student Count (`LEFT JOIN`)
```sql
SELECT d.department_code, d.department_name, COUNT(s.student_id) AS student_count
FROM departments d
LEFT JOIN students s ON s.department_id = d.department_id
GROUP BY d.department_code, d.department_name
ORDER BY d.department_code;
```
**Why `COUNT(*)` is misleading here:** For an empty department (`ECE`), `LEFT JOIN` still outputs **1 row** with `d.department_code = 'ECE'` and `s.student_id = NULL`.
- `COUNT(*)` counts rows, so it falsely reports **`ECE = 1`**!
- `COUNT(s.student_id)` ignores `NULL` values, so it accurately reports **`ECE = 0`**.

### Current Semester Active Count (No Double Counting)
```sql
SELECT t.semester_number, COUNT(e.enrollment_id) AS active_student_count
FROM semesters t
LEFT JOIN enrollments e
  ON e.semester_id = t.semester_id
 AND e.status = 'ACTIVE'
GROUP BY t.semester_number
ORDER BY t.semester_number;
```
Placing `e.status = 'ACTIVE'` inside the `ON` clause (not `WHERE`) keeps empty semesters visible with `0` while excluding `COMPLETED` history rows so students are never double-counted.

---

## 6. PL/SQL Promotion Procedure Contract (For Java Backend — Vishwajith)

**Procedure Name:** `EDUCORE.PROMOTE_STUDENT_SEMESTER`

| Position | Parameter Name | Mode | Oracle Type | JDBC Binding | Required | Description |
|---|---|---|---|---|---|---|
| 1 | `p_student_id` | `IN` | `NUMBER` | `setLong(1, studentId)` | Yes | Target student's `student_id` |
| 2 | `p_target_semester_id` | `IN` | `NUMBER` | `setLong(2, targetSemesterId)` | Yes | Next `semester_id` |
| 3 | `p_app_user_id` | `IN` | `NUMBER` | `setLong(3, userId)` or `setNull(3, Types.NUMERIC)` | Optional (`DEFAULT NULL`) | Authenticated `users.user_id` for `audit_log`; pass `NULL` if unavailable |

**Java `CallableStatement` Example:**
```java
conn.setAutoCommit(false);
try (CallableStatement cs = conn.prepareCall("{ call promote_student_semester(?, ?, ?) }")) {
    cs.setLong(1, studentId);
    cs.setLong(2, targetSemesterId);
    if (appUserId != null) cs.setLong(3, appUserId);
    else cs.setNull(3, java.sql.Types.NUMERIC);
    cs.execute();
    conn.commit();
} catch (SQLException ex) {
    conn.rollback();
    throw ex;
}
```

**Application Error Codes Propagated to Java (`SQLException.getErrorCode()`):**
- `20001`: Student not found
- `20002`: Student is not `ACTIVE`
- `20003`: Student has no `ACTIVE` enrollment
- `20004`: Student is already in Semester 8 (cannot promote beyond Semester 8)
- `20005`: Target semester not found
- `20006`: Invalid semester transition (must promote sequentially: target must equal current semester + 1, within 1..8)
- `20007`: Duplicate enrollment for target semester
- `20008`: Invalid `p_app_user_id` supplied for audit logging

---

## 7. Transaction & Rollback Design

`promote_student_semester` contains **no `COMMIT` and no `ROLLBACK`**:
1. It acquires a row lock (`SELECT ... FOR UPDATE`) on `students` and the active `enrollments` row to prevent concurrent double-promotions.
2. It marks the old enrollment `'COMPLETED'` and inserts the new `'ACTIVE'` enrollment in the **same caller transaction**.
3. If any failure occurs after the `UPDATE` (e.g., invalid target semester, constraint violation, or Java service exception), Java calls `conn.rollback()` — atomically restoring the original `'ACTIVE'` enrollment so the student is never left without an active semester.

---

## 8. Known Limitations

1. **Local Oracle Instance:** Oracle 26ai Free runs on `localhost:1521/FREEPDB1`. Teammates cannot connect to `localhost` from another laptop; integrated Java tests must run on the Oracle host machine (or via a shared college lab Oracle server).
2. **Unnamed Inline Constraints in Starter `01_schema.sql`:** Inline constraints in `01_schema.sql` receive Oracle system-generated names (`SYS_C...`), except `ONE_ACTIVE_PER_STUDENT`. `01_schema.sql` was preserved as provided by the starter contract.
3. **Audit Logging Dependency:** Audit rows in `audit_log` are only written when the Java backend supplies an authenticated `users.user_id` (`p_app_user_id`). Shared Oracle schema username (`EDUCORE`) is never recorded as an individual application user.
