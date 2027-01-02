# EduCore

EduCore is a Java Swing student management application for the DBMS PBL. It uses Oracle through JDBC for sign-in, student records, academic history, promotion and reports. Use synthetic data for demos.

## Prerequisites

- JDK 17, Maven 3.9+ and a running Oracle database (19c or later). The project uses the Maven dependency ojdbc11.
- An application schema with a tablespace quota and privileges to create sessions, tables, views, sequences and procedures. Use an ordinary schema account for the app.
- Run commands from the folder containing pom.xml. The first Maven build needs access to Maven Central.

## Choose one database path

### New empty schema

Connect to the intended schema in SQL Developer or SQL*Plus. Verify the user and container before running scripts. Run these files in order with Run Script (F5) or SQL*Plus. Stop on any error.

1. [01_schema.sql](database/01_schema.sql) creates six tables and the unique index for active enrollments.
2. [02_sample.sql](database/02_sample.sql) creates CSE, ECE and CSE001.
3. [03_seed.sql](database/03_seed.sql) adds 99 synthetic students and the semesters for their history and next promotions.
4. [04_reports.sql](database/04_reports.sql) creates both reporting views.
5. [05_promotion_procedure.sql](database/05_promotion_procedure.sql) creates the promotion procedure.

Run [01_verify_seed.sql](database/tests/01_verify_seed.sql). Expect 100 students in CSE, zero in ECE and one active enrollment per student. Create the first administrator using the instructions below.

### Existing database

If already migrated, use [05_verify_migrated_schema.sql](database/tests/05_verify_migrated_schema.sql) for read-only verification. Skip setup, seeding and administrator initialization.

For an older schema with incorrect semester terms, close the app, back up the schema and test a restore in isolation first. Review [migration 06](database/migrations/06_academic_term_correction.sql) before applying it. It commits data changes before adding constraints. Then rerun [the promotion procedure](database/05_promotion_procedure.sql) and verify the migrated schema. Never reseed an existing database.

## Build and sign in on Windows

Use PowerShell. Replace the local connection details if needed. Keep secrets out of source control.

~~~powershell
mvn test
mvn -q dependency:build-classpath "-DincludeScope=runtime" "-Dmdep.outputFile=target/runtime.cp"
$runtimeCp = "target\classes;" + (Get-Content target\runtime.cp -Raw).Trim()
$env:EDU_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1"
$env:EDU_USER = "EDUCORE"
$env:EDU_PASSWORD = (Get-Credential -UserName $env:EDU_USER -Message "Oracle schema password").GetNetworkCredential().Password
~~~

Only for a schema without an administrator, run the following in an interactive terminal. Choose an app username and a separate password of at least eight characters.

~~~powershell
java -cp $runtimeCp com.educore.setup.AdminInitializer
~~~

Start the app and sign in with the application account. The database password is used by JDBC.

~~~powershell
try {
    java -cp $runtimeCp com.educore.Main
} finally {
    Remove-Item Env:EDU_PASSWORD -ErrorAction SilentlyContinue
}
~~~

## Demo and verification

- In Management, search Students by register number or partial name. Combine department and semester filters. A semester selection matches the academic year shown. All semesters includes students without active enrollment.
- Select a student before opening Enrollment. Odd to even stays in the same academic year. Even to odd advances one year. Semester 8 is final.
- Compare the dashboard with [report queries](database/tests/03_report_and_search_tests.sql). The empty ECE expectation applies only to untouched seed data.
- Run offline JUnit tests with `mvn test`. The live runners require a separate Oracle connection. Use a disposable EDUCORE_VERIFY schema for write tests.

See the [requirements](docs/SRS.md), [ER diagram](docs/database/ER_DIAGRAM.md), [login tests](docs/ORACLE_INTEGRATION_TEST.md), [CRUD tests](docs/PHASE3_ORACLE_CRUD_TEST.md) and [academic tests](docs/PHASE4_ORACLE_ACADEMIC_TEST.md).
