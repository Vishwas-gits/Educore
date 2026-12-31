# EduCore — Viva Preparation & Professor Demo Guide (Database Developer)

## 1. Key Viva Questions & Answers

**Q1. Why do we use an `ENROLLMENTS` table instead of putting `semester_id` directly inside `STUDENTS`?**  
Because a student progresses through Semesters 1 to 8 over time. Putting `semester_id` directly inside `STUDENTS` would overwrite the previous semester whenever a student is promoted, destroying academic history. `ENROLLMENTS` resolves the Many-to-Many relationship between `STUDENTS` and `SEMESTERS`, preserving every `COMPLETED` semester while tracking the current `ACTIVE` one.

**Q2. How does Oracle allow multiple `COMPLETED` enrollments for a student, yet strictly allow only ONE `ACTIVE` enrollment?**  
We use a function-based unique index:
```sql
CREATE UNIQUE INDEX one_active_per_student ON enrollments
  (CASE WHEN status = 'ACTIVE' THEN student_id END);
```
When `status = 'ACTIVE'`, the expression returns `student_id`, so a second active row triggers `ORA-00001`. When `status = 'COMPLETED'` or `'WITHDRAWN'`, the expression returns `NULL`, and Oracle B-tree unique indexes do not index all-`NULL` entries — allowing unlimited historical rows.

**Q3. Why does `COUNT(*)` give a misleading result for an empty department in a `LEFT JOIN`?**  
A `LEFT JOIN` between `departments` and `students` always emits at least one row for an empty department (`ECE`), with `NULL` in all `students` columns. `COUNT(*)` counts rows, so it returns `1` for `ECE`. Using `COUNT(s.student_id)` ignores `NULL` values and accurately returns `0`.

**Q4. Why did we NOT put `COMMIT` or `ROLLBACK` inside `promote_student_semester`?**  
Transaction boundaries belong to the Java service layer (JDBC `autoCommit = false`). If the PL/SQL procedure committed internally, Java could not roll back the database change if a subsequent application step failed. Keeping commit/rollback in Java guarantees atomicity: if anything fails after closing the old enrollment, `ROLLBACK` restores the original `ACTIVE` row.

**Q5. Give a 3NF normalization example from EduCore.**  
`department_name` belongs in `DEPARTMENTS`, not `STUDENTS`. Storing `department_name` in `STUDENTS` creates a transitive dependency (`student_id -> department_id -> department_name`), causing update, insertion (cannot store empty `ECE` department), and deletion anomalies.

**Q6. Why did we create a dedicated `EDUCORE` user in `FREEPDB1` instead of using `SYS` or `CDB$ROOT`?**  
- `CDB$ROOT` is Oracle's root container for system metadata; local project schemas belong in a Pluggable Database (`FREEPDB1`).
- Using `SYS`/`SYSTEM` violates the Principle of Least Privilege. `EDUCORE` only gets `CREATE SESSION`, `CREATE TABLE`, `CREATE SEQUENCE`, `CREATE VIEW`, `CREATE PROCEDURE`, `CREATE TRIGGER`, and `100M` quota on `USERS`.

---

## 2. 2-Minute Professor Demonstration Script (Vijay's Part)

1. **Show Clean Schema & Counts:**
   ```sql
   SELECT COUNT(*) FROM students;
   SELECT object_name FROM user_objects WHERE status = 'INVALID';
   ```
   *(Point out: 100 synthetic students, 0 invalid objects.)*
2. **Show Zero-Count Department Report & Active Semester Report:**
   ```sql
   SELECT department_code, student_count FROM v_department_student_counts ORDER BY department_code;
   SELECT semester_number, active_student_count FROM v_current_semester_counts ORDER BY semester_number;
   ```
   *(Explain `LEFT JOIN` + `COUNT(s.student_id)` keeping `ECE = 0`, and `86` completed rows not double-counted.)*
3. **Demonstrate One Constraint Failure + Rollback Proof:**
   - Run `database/tests/02_constraint_tests.sql` (highlight `ONE_ACTIVE_PER_STUDENT` `ORA-00001` and `ORA-02292` on deleting `CSE`).
   - Run `database/tests/04_promotion_tests.sql` (highlight `PROMO-T07` / `T18`: simulated failure after closing old row → `ROLLBACK` → `CSE001` remains `ACTIVE` in Semester 3).
