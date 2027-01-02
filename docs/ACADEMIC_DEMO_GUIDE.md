# EduCore — Academic Management Demonstration Guide (2,160-Student Dataset)

## 1. Setting Up an Isolated Demo Schema (Oracle Docker: `educore-oracle`)
Never run the 2,160-student demo seed on the working `EDUCORE` schema (a built-in safety guard blocks it).

1. Create a fresh demo user (e.g., `EDUCORE_DEMO`) in `FREEPDB1`.
2. Execute in order:
   - `database/01_schema.sql`
   - `database/04_reports.sql`
   - `database/05_promotion_procedure.sql`
   - `database/06_demo_seed_2160.sql`
3. Initialize an application administrator account (no hardcoded passwords):
   ```powershell
   $env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
   $env:EDU_USER = "EDUCORE_DEMO"
   $env:EDU_PASSWORD = "<your-demo-schema-password>"
   mvn compile exec:java "-Dexec.mainClass=com.educore.setup.AdminInitializer"
   ```
4. Launch the Java Swing desktop application:
   ```powershell
   mvn compile exec:java "-Dexec.mainClass=com.educore.Main"
   ```

## 2. Synthetic College Snapshot Included in `06_demo_seed_2160.sql`
- **Academic Year**: `2026-2027` (`EVEN` term)
- **5 Departments**: `CSE` (960: A–D), `ECE` (480: A–B), `IT` (240: A), `AIDS` / AI & DS (240: A), `CYBER` (240: A)
- **4 Admission Batches**: `2026-2030` (Sem 2), `2025-2029` (Sem 4), `2024-2028` (Sem 6), `2023-2027` (Sem 8)
- **36 Sections**: 60/60 seats filled per section, deterministic register numbers (`26CSEA001`..`23CYBERA060`)
- **35 Synthetic Demonstration Subjects**: Common Sem 1–2 + department-specific Sem 3–8
- **Arrears**: 117 synthetic pending arrears across 108 distinct students (9 Sem-2 students carry 2 pending arrears to demonstrate distinct student vs subject counts) + 108 cleared historical Sem-1 arrears

## 3. Recommended Live Viva Walkthrough
1. **Dashboard**: Highlight all 10 live KPI cards — point out `Students w/ arrears (108)` vs `Pending arrears (117)`.
2. **Students**: Filter by Dept (`CSE`), Batch (`2026-2030`), Section (`CSE-A`), Arrears (`HAS_ARREARS`); show permanent section & eligibility column.
3. **Sections**: Show `60/60 (0 available)` capacity enforcement.
4. **Subjects**: Show common subject `CS1201 - Programming in C` shared across all 5 departments via `DEPARTMENT_SUBJECTS`.
5. **Arrears**: Filter `PENDING`, select a student, click **Mark arrear cleared** -> show clearance date & audit tracking.
6. **Promotion**: Filter `CSE`, `2026-2030`, `Sem 2`. Show disabled checkboxes on arrear-blocked students vs selectable checkboxes on eligible students. Select 2 students, click **Promote selected students (2)**, confirm the summary dialog, and show only those 2 promoted to `Sem 3 (2027-2028 ODD)`.
7. **Graduation**: Filter `Sem 8`, select an eligible final-year student, click **Graduate selected Sem 8 (1)** -> confirm status becomes `GRADUATED` and enrollment becomes `COMPLETED`.
8. **Reports**: Switch through all 10 interactive reports in the Reports screen and toggle Light/Dark theme from the Student Directory.
