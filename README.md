# EduCore — Student & Academic Management System

College DBMS Project Based Learning (PBL) desktop application built with **Java 17**, **Java Swing**, **Maven**, **Oracle Database 19c+**, **JDBC (`ojdbc11`)**, **PL/SQL**, and **JUnit 5**.

## Key Features
- **Authentication & Security**: PBKDF2-HMAC-SHA256 password hashing, session management, role-based service authorization, audit logging, and zero hardcoded credentials.
- **College Academic Structure**: Database-driven Departments, 4-year Admission Batches (`2026-2030`..`2023-2027` + future), and capacity-enforced Sections (max 60 seats/section with `FOR UPDATE` row locking and permanent section allocation).
- **Student Directory & Management**: Search and filter by register number, name, department, batch, section, semester, status (`ACTIVE`/`INACTIVE`/`GRADUATED`), and arrear status; synchronized Light & Dark themes; responsive 11-screen sidebar UI (`980 x 650` to `1920 x 1080`).
- **Subject & Curriculum Management**: Shared subject catalog mapped to departments and semesters 1–8 via `DEPARTMENT_SUBJECTS`.
- **Subject-Wise Arrear Lifecycle**: Record `PENDING` arrears against valid student enrollments and curriculum subjects, mark `CLEARED` with clearance date and admin attribution, and preserve immutable history.
- **Selective Semester Promotion & Graduation**: Checkbox-based administrator-controlled promotion in one atomic transaction, PL/SQL pending-arrear blocking (`-20011`), strict ODD/EVEN academic-year progression, and explicit Semester 8 graduation (`GRADUATED`).
- **Dashboard & 12 Academic Reports**: Real-time KPI summary cards (distinct arrear students vs total pending subject arrears) and zero-count-preserving `LEFT JOIN` reports.

## Environment Setup (Windows PowerShell)
```powershell
$env:EDU_URL      = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
$env:EDU_USER     = "<your_oracle_schema>"
$env:EDU_PASSWORD = "<your_oracle_password>"
```

## Database Scripts
- **Primary Database (`EDUCORE`) Migration & 2,160-Student Population (Non-Destructive & Idempotent)**:
  1. `database/migrations/07_academic_structure.sql`
  2. `database/migrations/08_subject_arrear_management.sql`
  3. `database/migrations/09_academic_constraints.sql`
  4. `database/04_reports.sql`
  5. `database/05_promotion_procedure.sql`
  6. `database/migrations/10_populate_college_2160.sql` *(preserves all existing students, enrollments, users, and audit logs; adds missing structure & students to reach exactly 5 departments, 4 batches, 36 sections at 60/60, and 2,160 students; safe to re-run)*
  See [ACADEMIC_MIGRATION_GUIDE.md](docs/ACADEMIC_MIGRATION_GUIDE.md) and [PRIMARY_DATABASE_VERIFICATION_REPORT.md](docs/PRIMARY_DATABASE_VERIFICATION_REPORT.md).
- **Fresh Installation (Empty Schema)**: `database/01_schema.sql` -> `database/04_reports.sql` -> `database/05_promotion_procedure.sql` -> (`database/03_seed.sql` OR `database/06_demo_seed_2160.sql`).

## Build, Test & Launch
```powershell
# Run full Maven build and 224 automated unit/UI tests
mvn clean verify

# Initialize an administrator login account (interactive, no hardcoded passwords)
mvn compile exec:java "-Dexec.mainClass=com.educore.setup.AdminInitializer"

# Launch the EduCore Java Swing desktop application against EDUCORE
.\scripts\launch-educore.ps1
# Or manually:
mvn compile exec:java "-Dexec.mainClass=com.educore.Main"
```

## Documentation
- [SRS](docs/SRS.md)
- [ER Diagram (11 Core Tables)](docs/database/ER_DIAGRAM.md)
- [Data Dictionary](docs/database/DATA_DICTIONARY.md)
- [Architecture & DBMS Concepts](docs/ACADEMIC_MANAGEMENT_ARCHITECTURE.md)
- [Migration & Deployment Guide](docs/ACADEMIC_MIGRATION_GUIDE.md)
- [Demo Guide (2,160 Students)](docs/ACADEMIC_DEMO_GUIDE.md)
- [Test Report](docs/ACADEMIC_TEST_REPORT.md)
- [Implementation Report](docs/ACADEMIC_IMPLEMENTATION_REPORT.md)
- [Correction & Audit Report](docs/ACADEMIC_CORRECTION_REPORT.md)
- [Primary EDUCORE 2,160-Student Verification Report](docs/PRIMARY_DATABASE_VERIFICATION_REPORT.md)
