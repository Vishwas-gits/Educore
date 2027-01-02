# EduCore — Non-Destructive Academic Migration & Deployment Guide

> [!IMPORTANT]
> The original working `EDUCORE` schema (2 departments, 101 students, 14 semesters, 188 enrollments, 1 user, 1 audit_log) has **NOT** been modified automatically. Always take a fresh verified backup and rehearse restore before running migrations on `EDUCORE`.

## 1. Script Execution Order

### Path A: Fresh Installation (New Empty Schema)
1. `database/01_schema.sql` (11 tables, constraints, indexes, 3 triggers)
2. `database/04_reports.sql` (6 reporting views)
3. `database/05_promotion_procedure.sql` (`promote_student_semester` + `graduate_student`)
4. Optional seed (choose ONE):
   - Small baseline seed: `database/03_seed.sql`
   - Full 2,160-student college demo seed (disposable schema only): `database/06_demo_seed_2160.sql`
5. Initialize admin login account using `com.educore.setup.AdminInitializer`.

### Path B: Non-Destructive Migration of Existing `EDUCORE` (Post-Migration 06)
*Do NOT rerun Migration 06 (`06_academic_term_correction.sql`); it is already applied to `EDUCORE`.*

1. **Take a Fresh Verified Data Pump Backup (PowerShell, interactive password prompt — never pass passwords in CLI args):**
   ```powershell
   $ts = Get-Date -Format "yyyyMMdd_HHmmss"
   $dmp = "educore_pre_acad_$ts.dmp"
   $log = "educore_pre_acad_$ts.log"
   docker exec -it educore-oracle expdp "EDUCORE@//localhost:1521/FREEPDB1" `
     directory=DATA_PUMP_DIR schemas=EDUCORE dumpfile=$dmp logfile=$log
   docker exec educore-oracle sh -lc "ls -lh /opt/oracle/admin/FREE/dpdump/$dmp && tail -n 15 /opt/oracle/admin/FREE/dpdump/$log"
   ```
2. **Rehearse Restore & Migration on an Isolated Schema First** (e.g., `EDUCORE_MIG_REHEARSAL` via `impdp ... remap_schema=EDUCORE:EDUCORE_MIG_REHEARSAL`).
3. **Apply Migrations 07–09 + Views + Procedures** (all idempotent & safely resumable):
   - `database/migrations/07_academic_structure.sql`
   - `database/migrations/08_subject_arrear_management.sql`
   - `database/migrations/09_academic_constraints.sql`
   - `database/04_reports.sql`
   - `database/05_promotion_procedure.sql`
4. **Verify Post-Migration Integrity**:
   - Run `database/tests/14_migration_integrity_tests.sql` (must report `[PASS]` with 11 core tables, 0 invalid objects, 0 disabled/unvalidated constraints).
   - Confirm pre- and post-migration row counts match identically for `DEPARTMENTS`, `STUDENTS`, `SEMESTERS`, `ENROLLMENTS`, `USERS`, and `AUDIT_LOG`.

## 2. Legacy Student Section Mapping Policy
- `07_academic_structure.sql` adds `STUDENTS.section_id` as **nullable** and never invents admission batches or section names for existing students.
- It prints a read-only proposal grouping unassigned students by `(department_code, active_semester, active_academic_year)` with deterministic proposed batch years where calculable and `AMBIGUOUS_MANUAL_REVIEW` otherwise.
- Administrators can create batches/sections and review/assign legacy students explicitly; once assigned, `trg_students_section_policy` enforces permanent section immutability.

## 3. Rollback & Recovery Procedure
Because Oracle DDL issues implicit commits, migrations 07–09 are strictly additive (no existing columns or rows are dropped or altered destructively) and idempotent. If a full schema rollback to the pre-migration state is ever required, restore from the verified `$dmp` backup taken in Step 1 into a clean schema after stopping the Swing application.
