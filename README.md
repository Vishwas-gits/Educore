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
- **Fresh Installation**: `database/01_schema.sql` -> `database/04_reports.sql` -> `database/05_promotion_procedure.sql` -> (`database/03_seed.sql` OR `database/06_demo_seed_2160.sql` for a disposable 2,160-student demo schema).
- **Non-Destructive Migration (Existing Schema post-06)**: `database/migrations/07_academic_structure.sql` -> `08_subject_arrear_management.sql` -> `09_academic_constraints.sql` -> `database/04_reports.sql` -> `database/05_promotion_procedure.sql`. See [ACADEMIC_MIGRATION_GUIDE.md](docs/ACADEMIC_MIGRATION_GUIDE.md).

## Build, Test & Launch
```powershell
# Run full Maven build and 224 automated unit/UI tests
mvn clean verify

# Initialize an administrator login account (interactive, no hardcoded passwords)
mvn compile exec:java "-Dexec.mainClass=com.educore.setup.AdminInitializer"

# Launch the EduCore Java Swing desktop application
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
