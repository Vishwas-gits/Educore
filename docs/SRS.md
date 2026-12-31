# EduCore | Requirements and team agreement v0.1

College staff need one reliable way to find student records, prevent duplicate registrations and retain semester history. The first release supports one admin using a Java Swing desktop app backed by Oracle over JDBC. No real student data. Fees, attendance and photos are outside scope.

## Day 1 | 31 December
- Vijay owns database/. Run scripts and draw the ER diagram. Department 1 to many students. Students and semesters relate through enrollments. One user has many audit entries. Explain why a student can have several completed enrollments but only one active one.
- Vishwajith owns pom.xml and StudentDao.java. Verify the JDBC lookup. Explain parameter binding and why the active filter belongs in the LEFT JOIN. Prepare login service with a password hashing library.
- Shanmuganathan owns Main.java and UI tests. Verify search states, sketch login and dashboard. Keep SQL out of Swing. Record each test with expected result, actual result and screenshot.
- Shared contract for first integration is StudentDao.lookup(String register). Input is trimmed and uppercase. UI calls it off the event thread. Agree changes before modifying this boundary.

## Release acceptance checks
1. Login rejects invalid credentials. Logout returns to login. Store password hashes only. Gate all record screens before release.
2. Create a student with register number, name, email and department. Normalize register number to uppercase and email to lowercase. Reject duplicate numbers, duplicate email, blank required fields and invalid departments. Verify edits after restarting.
3. Confirm deletion of an unlinked test student. Cancel leaves data unchanged. Protect students with academic history and allow deactivation.
4. Maintain department and semester records. Reject deletion of referenced records. Enforce B.E. semesters 1 to 8.
5. Search by register number or partial name. Combine department and current semester filters. Show a clear empty state.
6. Show counts by department including empty ones and by active semester. Check totals against SQL without double counting.
7. Handle Oracle failures without a crash. Do not expose credentials. Use prepared statements and close resources.
8. Demonstrate basic PL/SQL with semester promotion. A failed insertion must undo completion of the old enrollment. Java owns transaction commit and rollback. Add audit trigger only after application user identity is available to Oracle.

## Delivery
Jan 1 | Login, student CRUD, search and filters. Review working UI against Oracle.
Jan 2 | Academic maintenance, reports, PL/SQL and error tests. Freeze features.
Jan 3 | Run at least 20 tests, reproduce from a clean schema, assemble report, screenshots and slides. Rehearse all three roles.
Jan 4 | Submit tested release. Each member explains one query, one constraint and one failure case.
