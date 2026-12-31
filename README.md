# EduCore | Day 1
Student Management System • DBMS PBL • due 4 January 2027

This is a development-only lookup screen for synthetic records. It has no login yet. Keep it off production data.

## First run
1. Use JDK 17, Maven 3.9 and a fresh dedicated Oracle 19c or later project schema. Check java -version, javac -version and mvn -v in PowerShell. Maven needs internet on first build.
2. Vijay runs database/01_schema.sql then database/02_sample.sql once with SQL Developer Run Script (F5). Expect CSE 1 and ECE 0. Stop on errors. Oracle DDL commits independently so inspect existing tables before retrying.
3. Vishwajith opens PowerShell in the folder containing pom.xml. Replace the example host/service with the actual Oracle connection details. Use an account with SELECT access to the project tables in its schema. Never commit credentials.

~~~powershell
$env:EDU_URL = 'jdbc:oracle:thin:@//localhost:1521/FREEPDB1'
$env:EDU_USER = 'EDUCORE'
$env:EDU_PASSWORD = (Get-Credential -UserName $env:EDU_USER -Message 'Oracle project account').GetNetworkCredential().Password
mvn clean compile exec:java
Remove-Item Env:EDU_PASSWORD
~~~

4. Shanmuganathan checks CSE001, a missing number and an empty field. Expect “CSE001 | Nila Demo | CSE | Semester 3”, “No student found” and “Register number is required.” Capture actual outcomes. Change the demo name in Oracle, commit and search again to prove this is live.
5. If Oracle is unavailable, the form can still open after compilation. Missing settings are reported when you search. This does not count as a passed Oracle test.

## Collaboration
Only one person initializes the shared repository. Publish privately after checking the files. Others clone it. Branch from develop, review a teammate's changes, merge through pull requests and keep main for the tested release.
Read docs/SRS.md for assignments and acceptance criteria.
