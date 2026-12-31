# EduCore — Database Test Report & Verification Evidence

**Database:** Oracle AI Database 26ai Free (`FREEPDB1`)  
**Primary Schema:** `EDUCORE`  
**Fresh Reproducibility Schema:** `EDUCORE_VERIFY`  
**Date Verified:** 31 Dec 2026

---

## 1. Day 1 — Schema, Sample Data & Live Java JDBC Lookup Evidence

| Test ID | Verification | Expected | Actual Result | Status |
|---|---|---|---|---|
| `D1-01` | `01_schema.sql` table & index creation | 6 tables + `ONE_ACTIVE_PER_STUDENT` | `AUDIT_LOG`, `DEPARTMENTS`, `ENROLLMENTS`, `SEMESTERS`, `STUDENTS`, `USERS` + `ONE_ACTIVE_PER_STUDENT` | **PASS** |
| `D1-02` | `02_sample.sql` department counts | `CSE = 1`, `ECE = 0` | `CSE = 1`, `ECE = 0` | **PASS** |
| `D1-03` | Live Java `StudentDao.lookup("CSE001")` | `CSE001 \| Nila Demo \| CSE \| Semester 3` | `CSE001 \| Nila Demo \| CSE \| Semester 3` | **PASS** |
| `D1-04` | Live Java `StudentDao.lookup("CSE999")` | `No student found` | `No student found` | **PASS** |
| `D1-05` | Temporary name update + `COMMIT` + live Java lookup | `CSE001 \| Nila Demo LiveTest \| CSE \| Semester 3` | `CSE001 \| Nila Demo LiveTest \| CSE \| Semester 3` | **PASS** |
| `D1-06` | Restore `Nila Demo` + `COMMIT` + live Java lookup | `CSE001 \| Nila Demo \| CSE \| Semester 3` | `CSE001 \| Nila Demo \| CSE \| Semester 3` | **PASS** |

---

## 2. Day 2 — Bulk Seed Verification (`database/03_seed.sql`)

| Metric | Expected | Actual (`EDUCORE`) | Actual (`EDUCORE_VERIFY`) | Status |
|---|---|---|---|---|
| Total students | `100` | `100` | `100` | **PASS** |
| Unique `register_number` | `100` | `100` | `100` | **PASS** |
| Unique `email` | `100` | `100` | `100` | **PASS** |
| `CSE` student count | `100` | `100` | `100` | **PASS** |
| `ECE` student count | `0` | `0` | `0` | **PASS** |
| `ACTIVE` enrollments | `100` | `100` | `100` | **PASS** |
| `COMPLETED` history enrollments | `86` | `86` | `86` | **PASS** |
| Students with > 1 `ACTIVE` enrollment | `0` | `0` | `0` | **PASS** |

---

## 3. Day 2 — Constraint & Integrity Negative Tests (`database/tests/02_constraint_tests.sql`)

All tests ran inside PL/SQL `SAVEPOINT` / `ROLLBACK TO` blocks. Valid data count remained `100` before and after.

| Test ID | Purpose | Expected Error | Actual Oracle Error (`EDUCORE`) | Cleanup | Status |
|---|---|---|---|---|---|
| `DB-T01` | Duplicate `register_number` (`CSE001`) | `ORA-00001` | `ORA-00001: unique constraint (EDUCORE.SYS_C008667) violated on table EDUCORE.STUDENTS columns (REGISTER_NUMBER)` | `ROLLBACK TO sp_t01` | **PASS** |
| `DB-T02` | Duplicate `email` (`nila@example.org`) | `ORA-00001` | `ORA-00001: unique constraint (EDUCORE.SYS_C008668) violated on table EDUCORE.STUDENTS columns (EMAIL)` | `ROLLBACK TO sp_t02` | **PASS** |
| `DB-T03` | Invalid `department_id` (`999999`) | `ORA-02291` | `ORA-02291: integrity constraint (EDUCORE.SYS_C008669) violated - parent key not found` | `ROLLBACK TO sp_t03` | **PASS** |
| `DB-T04A` | `NULL` mandatory `student_name` | `ORA-01400` | `ORA-01400: cannot insert NULL into ("EDUCORE"."STUDENTS"."STUDENT_NAME")` | `ROLLBACK TO sp_t04a` | **PASS** |
| `DB-T04B` | Whitespace-only `student_name` (`'     '`) | `ORA-02290` | `ORA-02290: check constraint (EDUCORE.SYS_C008664) violated` | `ROLLBACK TO sp_t04b` | **PASS** |
| `DB-T05` | Invalid `semester_number` (`9`) | `ORA-02290` | `ORA-02290: check constraint (EDUCORE.SYS_C008674) violated` | `ROLLBACK TO sp_t05` | **PASS** |
| `DB-T06` | Second `ACTIVE` enrollment for `CSE001` | `ORA-00001` | `ORA-00001: unique constraint (EDUCORE.ONE_ACTIVE_PER_STUDENT) violated on table EDUCORE.ENROLLMENTS` | `ROLLBACK TO sp_t06` | **PASS** |
| `DB-T07A` | Invalid `students.status` (`SUSPENDED`) | `ORA-02290` | `ORA-02290: check constraint (EDUCORE.SYS_C008665) violated` | `ROLLBACK TO sp_t07a` | **PASS** |
| `DB-T07B` | Invalid `enrollments.status` (`DROPPED`) | `ORA-02290` | `ORA-02290: check constraint (EDUCORE.SYS_C008682) violated` | `ROLLBACK TO sp_t07b` | **PASS** |
| `DB-T08` | Invalid `student_id` FK in `enrollments` | `ORA-02291` | `ORA-02291: integrity constraint (EDUCORE.SYS_C008685) violated - parent key not found` | `ROLLBACK TO sp_t08` | **PASS** |
| `DB-T09A` | Delete referenced department (`CSE`) | `ORA-02292` | `ORA-02292: integrity constraint (EDUCORE.SYS_C008669) violated - child record found` | `ROLLBACK TO sp_t09a` | **PASS** |
| `DB-T09B` | Delete referenced semester (Sem 3) | `ORA-02292` | `ORA-02292: integrity constraint (EDUCORE.SYS_C008686) violated - child record found` | `ROLLBACK TO sp_t09b` | **PASS** |
| `DB-T09C` | Delete student with enrollments (`CSE001`) | `ORA-02292` | `ORA-02292: integrity constraint (EDUCORE.SYS_C008685) violated - child record found` | `ROLLBACK TO sp_t09c` | **PASS** |

---

## 4. Day 3 — Report Totals, Search Queries & PL/SQL Promotion Tests

### Report Reference Totals (For UI Comparison — Acceptance Test T19)
- **`v_department_student_counts`:** `CSE = 100`, `ECE = 0` (Sum = `100` == `COUNT(*) FROM students`)
- **`v_current_semester_counts`:**
  - Semester 1: `13` | Semester 2: `13` | Semester 3: `14` | Semester 4: `12`
  - Semester 5: `12` | Semester 6: `12` | Semester 7: `12` | Semester 8: `12`
  - Sum of active counts = `100` (exact match to active enrollments; `86` `COMPLETED` history rows excluded from active total).

### PL/SQL Promotion & Rollback Tests (`database/tests/04_promotion_tests.sql`)

Strict assertions enabled (`WHENEVER SQLERROR EXIT FAILURE ROLLBACK`; any failed assertion raises `ORA-20999`).

| Test ID | Purpose | Expected | Actual Result | Status |
|---|---|---|---|---|
| `PROMO-T01` | Valid sequential promotion (`CSE001`: Sem 3 -> Sem 4) | Explicit assertions: Sem 3 `COMPLETED`, Sem 4 `ACTIVE`, active_cnt=`1`, history `1->2`, audit_delta=`0` | `old=COMPLETED, new=ACTIVE, active_cnt=1, history=1->2, audit_delta=0` | **PASS** |
| `PROMO-T02` | Invalid student (`999999`) | `ORA-20001` | `ORA-20001: Student not found for student_id=999999` | **PASS** |
| `PROMO-T03` | Invalid target semester (`999999`) | `ORA-20005` | `ORA-20005: Target semester not found for semester_id=999999` | **PASS** |
| `PROMO-T04` | Promote Semester 8 student | `ORA-20004` | `ORA-20004: Student is already in final semester (8) and cannot be promoted further.` | **PASS** |
| `PROMO-T05A` | Backward transition (Sem 3 -> Sem 2) | `ORA-20006` | `ORA-20006: Invalid semester transition: must promote sequentially from semester 3 to semester 4 (requested semester 2).` | **PASS** |
| `PROMO-T05B` | Semester skipping (Sem 3 -> Sem 7) | `ORA-20006` | `ORA-20006: Invalid semester transition: must promote sequentially from semester 3 to semester 4 (requested semester 7).` | **PASS** |
| `PROMO-T06` | Duplicate target enrollment (Sem 4 already exists) | `ORA-20007` | `ORA-20007: Duplicate enrollment: student_id=1 already has an enrollment for semester_id=23` | **PASS** |
| `PROMO-T07A` & `PROMO-T07A-RB` | **Real procedure-level rollback** + invalid `p_app_user_id` (`999999`) | `ORA-20008` after enrollment DML -> `ROLLBACK` restores Sem 3 `ACTIVE`, 0 Sem 4 rows, 0 audit rows | `ORA-20008` caught -> `Sem 3 ACTIVE, Sem 4 rows=0, history=1, audit_delta=0` | **PASS** |
| `PROMO-T07B` & `PROMO-T07B-RB` | **Simulated DML-level rollback** (outside procedure, T18 model) | `ORA-02291` after closing old row -> `ROLLBACK` restores Sem 3 `ACTIVE` | `ORA-02291` caught -> restored `CSE001` active semester to `3` | **PASS** |
| `PROMO-T08` | Inactive student rejected | `ORA-20002` | `ORA-20002: Only ACTIVE students can be promoted (current status=INACTIVE).` | **PASS** |
| `PROMO-T09` | Student without active enrollment rejected | `ORA-20003` | `ORA-20003: No ACTIVE enrollment found for student_id=...` | **PASS** |
| `PROMO-T10` | Valid authenticated app user (`audit_log` verified) | Sem 3 `COMPLETED`, Sem 4 `ACTIVE`, active_cnt=`1`, `audit_log` match=`1` | `old=COMPLETED, new=ACTIVE, active_cnt=1, matching_audit_rows=1` | **PASS** |

---

## 5. Day 4 — Fresh-Schema Reproducibility Check (`EDUCORE_VERIFY`)

- Ran scripts `01_schema.sql` -> `02_sample.sql` -> `03_seed.sql` -> `04_reports.sql` -> `05_promotion_procedure.sql` in a brand-new empty schema `EDUCORE_VERIFY` without touching `EDUCORE`.
- **Objects Verified:** `6` Tables, `6` Sequences, `14` Indexes, `2` Views, `1` Procedure.
- **`SELECT object_name FROM user_objects WHERE status = 'INVALID'`:** `0 rows` (`no rows selected`).
- **Java Compatibility:** `StudentDao.lookup("CSE001")` and `StudentDao.lookup("CSE100")` succeeded against `EDUCORE_VERIFY`.

---

## 6. Mapping to Shared 20 Acceptance Tests (Database Evidence)

| Acceptance Test | DB Evidence | Status |
|---|---|---|
| `T05` Repeat register number | `DB-T01` (`ORA-00001`) | **DB Verified** |
| `T06` Existing email | `DB-T02` (`ORA-00001`) | **DB Verified** |
| `T07` Whitespace-only name | `DB-T04B` (`ORA-02290`) | **DB Verified** |
| `T10` Search number & partial name | `03_report_and_search_tests.sql` Search 1 & 2 | **DB Verified** |
| `T11` Unknown search | `D1-04` (`CSE999` -> `No student found`) | **DB Verified** |
| `T12` Filter by department + semester | `03_report_and_search_tests.sql` Search 4 & 5 | **DB Verified** |
| `T15` Delete referenced department | `DB-T09A` (`ORA-02292`) | **DB Verified** |
| `T16` Try semester 9 | `DB-T05` (`ORA-02290`) & `PROMO-T04` (`ORA-20004`) | **DB Verified** |
| `T17` Second active enrollment | `DB-T06` (`ORA-00001` `ONE_ACTIVE_PER_STUDENT`) | **DB Verified** |
| `T18` Fail promotion after closing old row | `PROMO-T07` + new-connection check | **DB Verified** |
| `T19` Compare UI reports with SQL | `v_department_student_counts` (`ECE = 0`) & `v_current_semester_counts` (sum `100`) | **DB Verified** |
