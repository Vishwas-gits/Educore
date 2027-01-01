package com.educore.integration;

import com.educore.DatabaseConnection;
import com.educore.StudentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import com.educore.service.AuthService;
import com.educore.service.StudentService;
import com.educore.service.UserSession;
import java.io.Console;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Manual Phase 3 live Oracle CRUD integration runner for Vijay's disposable EDUCORE_VERIFY schema.
 *
 * <p>Intentionally excluded from default Maven Surefire offline test execution
 * (class name does not match *Test / Test* / *Tests / *TestCase and contains no @Test methods).
 * Uses real production services and a real Oracle JDBC connection with one shared UserSession.
 *
 * <p>SAFETY GUARANTEES:
 * - Refuses to run against the regular EDUCORE working schema.
 * - Requires EDU_USER to match EDUCORE_VERIFY (or explicitly configured disposable EDU_VERIFY_SCHEMA).
 * - Requires explicit interactive operator confirmation ("YES") before performing any writes.
 * - Uses unique UUID-tagged synthetic records only; never modifies or deletes CSE001 or pre-existing records.
 * - Tracks every created (student_id, register_number) and (enrollment_id, student_id), verifies
 *   fixture ownership before deleting, never disables constraints or runs unrestricted DELETEs,
 *   and verifies 0 current-run records remain before reporting cleanup success.
 */
public final class Phase3LiveOracleCrudRunner {

    private static final String ENV_USER = "EDU_USER";
    private static final String ENV_VERIFY_SCHEMA = "EDU_VERIFY_SCHEMA";
    private static final String ENV_EXPECTED_CONTAINER = "EDU_EXPECTED_CONTAINER";

    private static final String DEFAULT_DISPOSABLE_SCHEMA = "EDUCORE_VERIFY";
    private static final String FORBIDDEN_WORKING_SCHEMA = "EDUCORE";
    private static final String DEFAULT_EXPECTED_CONTAINER = "FREEPDB1";

    private final Map<Long, String> trackedStudents = new LinkedHashMap<>();
    private final Set<TrackedEnrollment> trackedEnrollments = new LinkedHashSet<>();
    private final Set<String> runRegisterNumbers = new LinkedHashSet<>();

    private boolean uncertainWriteOccurred;
    private int passed;
    private int failed;

    Phase3LiveOracleCrudRunner() {
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            System.err.println(
                "Interactive console unavailable. Run Phase3LiveOracleCrudRunner directly in "
                    + "PowerShell or Command Prompt using java -cp so password input stays hidden."
            );
            System.exit(1);
            return;
        }

        char[] adminPassword = null;
        char[] staffPassword = null;
        int exitCode = 1;

        try {
            System.out.println("==================================================================");
            System.out.println("EduCore - Phase 3 Live Oracle CRUD Runner (Disposable Schema Only)");
            System.out.println("==================================================================");

            Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
            DatabaseIdentity identity = runner.verifyDisposableDatabaseIdentity();
            if (identity == null) {
                runner.printSummary();
                exitCode = 1;
            } else {
                System.out.println();
                System.out.println("WARNING: This runner performs controlled INSERT, UPDATE, DEACTIVATE, and DELETE");
                System.out.println("operations using unique synthetic records ONLY inside " + identity.user()
                    + " (" + identity.container() + ").");
                System.out.println("Pre-existing records such as CSE001 will NOT be modified or deleted.");
                String confirmation = console.readLine(
                    "Type YES to confirm write execution against " + identity.user() + ": "
                );
                if (!"YES".equals(confirmation == null ? "" : confirmation.strip())) {
                    System.err.println("Aborted by operator. No database write tests were executed.");
                    exitCode = 1;
                } else {
                    String adminUsername = console.readLine("Existing ADMIN username in " + identity.user() + ": ");
                    adminPassword = console.readPassword("Existing ADMIN password: ");
                    String staffUsername = console.readLine(
                        "Optional existing STAFF username (press Enter to skip STAFF role check): "
                    );
                    if (staffUsername != null && !staffUsername.isBlank()) {
                        staffPassword = console.readPassword("Existing STAFF password: ");
                    }

                    if (adminUsername == null || adminUsername.isBlank()
                            || adminPassword == null || adminPassword.length == 0) {
                        System.err.println("ERROR: Valid ADMIN username and password are required.");
                        exitCode = 1;
                    } else {
                        exitCode = runner.runWriteScenarios(
                            adminUsername.strip(),
                            adminPassword,
                            (staffUsername == null || staffUsername.isBlank()) ? null : staffUsername.strip(),
                            staffPassword
                        );
                    }
                }
            }
        } finally {
            PasswordHasher.clear(adminPassword);
            PasswordHasher.clear(staffPassword);
        }

        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static String generateRunTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    }

    void trackStudent(Student student) {
        if (student != null && student.studentId() != null && student.studentId() > 0) {
            String normalizedReg = student.registerNumber() == null
                ? ""
                : student.registerNumber().strip().toUpperCase(Locale.ROOT);
            trackedStudents.put(student.studentId(), normalizedReg);
            if (!normalizedReg.isEmpty()) {
                runRegisterNumbers.add(normalizedReg);
            }
        }
    }

    void trackStudent(long studentId, String registerNumber) {
        String normalizedReg = registerNumber.strip().toUpperCase(Locale.ROOT);
        trackedStudents.put(studentId, normalizedReg);
        runRegisterNumbers.add(normalizedReg);
    }

    void registerRunRegisterNumber(String registerNumber) {
        runRegisterNumbers.add(registerNumber.strip().toUpperCase(Locale.ROOT));
    }

    Map<Long, String> getTrackedStudents() {
        return Map.copyOf(trackedStudents);
    }

    Set<TrackedEnrollment> getTrackedEnrollments() {
        return Set.copyOf(trackedEnrollments);
    }

    boolean isUncertainWriteOccurred() {
        return uncertainWriteOccurred;
    }

    private DatabaseIdentity verifyDisposableDatabaseIdentity() {
        final DatabaseIdentity[] holder = new DatabaseIdentity[1];
        boolean ok = runCheck("1. Database identity verification (disposable schema guard)", () -> {
            String configuredUser = System.getenv(ENV_USER);
            if (configuredUser == null || configuredUser.isBlank()) {
                throw new AssertionError("Configured EDU_USER environment variable is missing or blank.");
            }
            String expectedUser = configuredUser.strip().toUpperCase(Locale.ROOT);

            String configuredVerifySchema = System.getenv(ENV_VERIFY_SCHEMA);
            String requiredDisposableSchema = (configuredVerifySchema == null || configuredVerifySchema.isBlank())
                ? DEFAULT_DISPOSABLE_SCHEMA
                : configuredVerifySchema.strip().toUpperCase(Locale.ROOT);

            if (FORBIDDEN_WORKING_SCHEMA.equals(expectedUser)
                    || FORBIDDEN_WORKING_SCHEMA.equals(requiredDisposableSchema)) {
                throw new AssertionError(
                    "REFUSED: Phase 3 write tests must NOT run against regular EDUCORE schema. Use EDUCORE_VERIFY."
                );
            }
            assertEquals(
                requiredDisposableSchema,
                expectedUser,
                "EDU_USER must match disposable verification schema (" + requiredDisposableSchema + ")."
            );

            String configuredContainer = System.getenv(ENV_EXPECTED_CONTAINER);
            String expectedContainer = (configuredContainer == null || configuredContainer.isBlank())
                ? DEFAULT_EXPECTED_CONTAINER
                : configuredContainer.strip().toUpperCase(Locale.ROOT);

            try (Connection db = DatabaseConnection.getConnection();
                 PreparedStatement stmt = db.prepareStatement(
                     "SELECT USER AS current_user, SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual"
                 );
                 ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new AssertionError("DUAL query returned no rows.");
                }
                String rawUser = rs.getString("current_user");
                String rawContainer = rs.getString("container_name");
                if (rawUser == null || rawUser.isBlank() || rawContainer == null || rawContainer.isBlank()) {
                    throw new AssertionError("Oracle USER or CON_NAME identity was blank.");
                }
                String actualUser = rawUser.strip().toUpperCase(Locale.ROOT);
                String actualContainer = rawContainer.strip().toUpperCase(Locale.ROOT);

                if (FORBIDDEN_WORKING_SCHEMA.equals(actualUser)) {
                    throw new AssertionError("REFUSED: Connected Oracle USER is regular EDUCORE schema.");
                }
                assertEquals(expectedUser, actualUser, "Connected Oracle USER does not match EDU_USER.");
                assertEquals(expectedContainer, actualContainer, "Connected CON_NAME does not match expected PDB.");

                holder[0] = new DatabaseIdentity(actualUser, actualContainer);
                return "Verified disposable schema USER=" + actualUser + ", CON_NAME=" + actualContainer;
            }
        });
        return ok ? holder[0] : null;
    }

    private int runWriteScenarios(
            String adminUsername, char[] adminPassword, String staffUsername, char[] staffPassword) {
        UserSession sharedSession = new UserSession();
        AuthService authService = new AuthService(sharedSession);
        StudentService studentService = new StudentService(sharedSession);

        String runTag = generateRunTag();
        String runTagLower = runTag.toLowerCase(Locale.ROOT);
        System.out.println("Run ID (UUID tag): " + runTag);

        String regA = "T3A" + runTag;
        String emailA = "t3a." + runTagLower + "@verify.invalid";
        String emailAUpdated = "t3a.upd." + runTagLower + "@verify.invalid";
        String regB = "T3B" + runTag;
        String emailB = "t3b." + runTagLower + "@verify.invalid";
        String regEnrolled = "T3E" + runTag;
        String emailEnrolled = "t3e." + runTagLower + "@verify.invalid";
        String regDupEmail = "T3X" + runTag;
        String regInvalidDept = "T3D" + runTag;
        String emailInvalidDept = "t3d." + runTagLower + "@verify.invalid";
        String regAfterLogout = "T3L" + runTag;
        String emailAfterLogout = "t3l." + runTagLower + "@verify.invalid";

        for (String reg : List.of(regA, regB, regEnrolled, regDupEmail, regInvalidDept, regAfterLogout)) {
            registerRunRegisterNumber(reg);
        }

        List<Long> departmentIds;
        Long semesterId;
        try {
            departmentIds = loadAvailableDepartmentIds();
            semesterId = loadAnySemesterId();
        } catch (Exception ex) {
            System.err.println("Failed to inspect baseline departments/semesters: " + ex.getMessage());
            printSummary();
            return 1;
        }

        if (departmentIds.isEmpty() || semesterId == null) {
            System.err.println("Disposable schema must have at least one department and one semester before running.");
            printSummary();
            return 1;
        }

        Long primaryDeptId = departmentIds.get(0);
        Long secondaryDeptId = departmentIds.size() > 1 ? departmentIds.get(1) : primaryDeptId;

        Throwable primaryFailure = null;
        try {
            // 3 (Pre-login portion): Unauthenticated + optional STAFF rejection
            runCheck("3. Unauthorized operation rejection (unauthenticated + optional STAFF)", () -> {
                expectStudentCreationRejected(
                    UnauthenticatedAccessException.class,
                    () -> studentService.createStudent(
                        new StudentCreateRequest(regA, "Blocked", emailA, null, null, primaryDeptId)
                    ),
                    "Unauthenticated createStudent must be rejected."
                );
                expectThrows(
                    UnauthenticatedAccessException.class,
                    () -> studentService.findById(1L),
                    "Unauthenticated findById must be rejected."
                );
                if (staffUsername != null && staffPassword != null && staffPassword.length > 0) {
                    User staff = authService.login(staffUsername, staffPassword);
                    assertEquals(UserRole.STAFF, staff.role(), "Provided staff account must have STAFF role.");
                    expectStudentCreationRejected(
                        UnauthorizedAccessException.class,
                        () -> studentService.createStudent(
                            new StudentCreateRequest(regA, "Blocked", emailA, null, null, primaryDeptId)
                        ),
                        "STAFF createStudent must throw UnauthorizedAccessException."
                    );
                    authService.logout();
                    return "Rejected unauthenticated access and verified STAFF write rejection";
                }
                return "Rejected unauthenticated access (STAFF check skipped: no STAFF user provided)";
            });

            // 2. Authentication (ADMIN login)
            boolean adminLoggedIn = runCheck("2. Authentication (ADMIN login)", () -> {
                User admin = authService.login(adminUsername, adminPassword);
                assertEquals(UserRole.ADMIN, admin.role(), "Expected ADMIN role.");
                assertTrue(sharedSession.isAuthenticated(), "Shared session must be authenticated.");
                return "Authenticated ADMIN username=" + admin.username() + ", userId=" + admin.userId();
            });
            if (!adminLoggedIn) {
                printSummary();
                return 1;
            }

            // 4 & 5. Create synthetic student A & verify generated student ID
            final Student[] studentAHolder = new Student[1];
            runCheck("4. Create synthetic student", () -> {
                Student created = studentService.createStudent(
                    new StudentCreateRequest(
                        "  " + regA.toLowerCase(Locale.ROOT) + "  ",
                        "  Phase3 Synthetic " + runTag + "  ",
                        "  " + emailA.toUpperCase(Locale.ROOT) + "  ",
                        "  +91-9876543210  ",
                        LocalDate.of(2005, 4, 15),
                        primaryDeptId
                    )
                );
                trackStudent(created);
                studentAHolder[0] = created;
                return "Created " + created.registerNumber() + " (studentId=" + created.studentId() + ")";
            });

            runCheck("5. Verify generated student ID", () -> {
                Student created = studentAHolder[0];
                assertTrue(created != null && created.studentId() != null && created.studentId() > 0,
                    "Expected positive Oracle-generated student_id.");
                assertEquals(regA, created.registerNumber(), "Expected uppercase normalized register number.");
                assertEquals(emailA, created.email(), "Expected lowercase normalized email.");
                assertEquals("ACTIVE", created.status(), "Expected default ACTIVE status.");
                return "Verified generated studentId=" + created.studentId() + ", status=ACTIVE";
            });

            Long studentAId = studentAHolder[0] == null ? null : studentAHolder[0].studentId();
            if (studentAId == null) {
                printSummary();
                return 1;
            }

            // 6. Find by ID
            runCheck("6. Find by ID", () -> {
                Student found = studentService.findById(studentAId)
                    .orElseThrow(() -> new AssertionError("Expected studentA by ID."));
                assertEquals(studentAId, found.studentId(), "studentId mismatch.");
                assertEquals(regA, found.registerNumber(), "registerNumber mismatch.");
                return "Found studentId=" + found.studentId() + " (" + found.registerNumber() + ")";
            });

            // 7. Find by register number
            runCheck("7. Find by register number", () -> {
                Student found = studentService.findByRegisterNumber(regA.toLowerCase(Locale.ROOT))
                    .orElseThrow(() -> new AssertionError("Expected studentA by register number."));
                assertEquals(studentAId, found.studentId(), "studentId mismatch.");
                return "Found by registerNumber=" + found.registerNumber();
            });

            // 8. Search by partial name
            runCheck("8. Search by partial name", () -> {
                List<Student> matches = studentService.search("Synthetic " + runTag);
                assertTrue(matches.stream().anyMatch(s -> studentAId.equals(s.studentId())),
                    "Partial name search did not return synthetic student A.");
                return "Matched " + matches.size() + " row(s) containing studentId=" + studentAId;
            });

            // 9. Duplicate register number rejection
            runCheck("9. Duplicate register number rejection", () -> {
                expectStudentCreationRejected(
                    ConflictException.class,
                    () -> studentService.createStudent(
                        new StudentCreateRequest(regA, "Duplicate Reg", "other." + emailA, null, null, primaryDeptId)
                    ),
                    "Duplicate register number must throw ConflictException."
                );
                return "Rejected duplicate register number with ConflictException";
            });

            // 10. Duplicate email rejection
            runCheck("10. Duplicate email rejection", () -> {
                expectStudentCreationRejected(
                    ConflictException.class,
                    () -> studentService.createStudent(
                        new StudentCreateRequest(regDupEmail, "Duplicate Email", emailA, null, null, primaryDeptId)
                    ),
                    "Duplicate email must throw ConflictException."
                );
                return "Rejected duplicate email with ConflictException";
            });

            // 11. Invalid department rejection
            runCheck("11. Invalid department rejection", () -> {
                expectStudentCreationRejected(
                    ValidationException.class,
                    () -> studentService.createStudent(
                        new StudentCreateRequest(regInvalidDept, "Invalid Dept", emailInvalidDept, null, null, 99999999L)
                    ),
                    "Nonexistent department must throw ValidationException."
                );
                return "Rejected invalid departmentId with ValidationException";
            });

            // 12, 13, 14. Update student details, verify fresh lookup, verify unchanged register number
            String updatedName = "Phase3 Updated " + runTag;
            runCheck("12. Update student details", () -> {
                Student updated = studentService.updateStudent(
                    studentAId,
                    new StudentUpdateRequest(
                        "  " + updatedName + "  ",
                        "  " + emailAUpdated.toUpperCase(Locale.ROOT) + "  ",
                        "98765 00001",
                        LocalDate.of(2004, 12, 1),
                        secondaryDeptId
                    )
                );
                assertEquals(updatedName, updated.studentName(), "Updated name mismatch.");
                assertEquals(emailAUpdated, updated.email(), "Updated email mismatch.");
                assertEquals(secondaryDeptId, updated.departmentId(), "Updated departmentId mismatch.");
                return "Updated studentId=" + updated.studentId() + " to deptId=" + updated.departmentId();
            });

            final Student[] reloadedAHolder = new Student[1];
            runCheck("13. Verify persisted changes through fresh lookup", () -> {
                Student reloaded = studentService.findById(studentAId)
                    .orElseThrow(() -> new AssertionError("Updated student missing on fresh lookup."));
                assertEquals(updatedName, reloaded.studentName(), "Fresh lookup name mismatch.");
                assertEquals(emailAUpdated, reloaded.email(), "Fresh lookup email mismatch.");
                assertEquals("98765 00001", reloaded.phone(), "Fresh lookup phone mismatch.");
                assertEquals(LocalDate.of(2004, 12, 1), reloaded.dateOfBirth(), "Fresh lookup DOB mismatch.");
                assertEquals(secondaryDeptId, reloaded.departmentId(), "Fresh lookup dept mismatch.");
                reloadedAHolder[0] = reloaded;
                return "Verified persisted fields on fresh lookup";
            });

            runCheck("14. Verify unchanged register number", () -> {
                assertTrue(reloadedAHolder[0] != null, "Fresh lookup record required.");
                assertEquals(regA, reloadedAHolder[0].registerNumber(), "Register number must remain immutable.");
                return "Verified immutable registerNumber=" + reloadedAHolder[0].registerNumber();
            });

            // 15. Clear optional fields
            runCheck("15. Clear optional fields (phone and dateOfBirth -> NULL)", () -> {
                Student cleared = studentService.updateStudent(
                    studentAId,
                    new StudentUpdateRequest(updatedName, emailAUpdated, null, null, secondaryDeptId)
                );
                assertTrue(cleared.phone() == null, "Expected cleared phone to be null.");
                assertTrue(cleared.dateOfBirth() == null, "Expected cleared dateOfBirth to be null.");
                Student fresh = studentService.findById(studentAId).orElseThrow();
                assertTrue(fresh.phone() == null && fresh.dateOfBirth() == null,
                    "Cleared optional fields did not persist as NULL.");
                return "Verified phone=NULL and dateOfBirth=NULL persisted";
            });

            // 16. Department filtering
            runCheck("16. Department filtering", () -> {
                List<Student> filtered = studentService.search(null, secondaryDeptId, null);
                assertTrue(filtered.stream().anyMatch(s -> studentAId.equals(s.studentId())),
                    "Department filter did not include updated student A.");
                return "Department filter deptId=" + secondaryDeptId + " matched " + filtered.size() + " row(s)";
            });

            // 17. Deactivate synthetic student
            runCheck("17. Deactivate synthetic student", () -> {
                Student inactive = studentService.deactivateStudent(studentAId);
                assertEquals(studentAId, inactive.studentId(), "studentId mismatch after deactivate.");
                assertEquals("INACTIVE", inactive.status(), "Expected INACTIVE status.");
                assertEquals(regA, inactive.registerNumber(), "Register number must be preserved.");
                assertEquals(updatedName, inactive.studentName(), "Profile name must be preserved.");
                return "Deactivated studentId=" + inactive.studentId() + " (status=INACTIVE)";
            });

            // 18. Repeated deactivation (idempotent)
            runCheck("18. Repeated deactivation", () -> {
                Student repeated = studentService.deactivateStudent(studentAId);
                assertEquals("INACTIVE", repeated.status(), "Expected INACTIVE status on repeated deactivation.");
                assertEquals(studentAId, repeated.studentId(), "studentId mismatch on repeat.");
                return "Repeated deactivation succeeded idempotently";
            });

            // 19 & 20. Delete an unlinked synthetic student & verify absence
            final Long[] studentBIdHolder = new Long[1];
            runCheck("19. Delete an unlinked synthetic student", () -> {
                Student unlinked = studentService.createStudent(
                    new StudentCreateRequest(regB, "Unlinked Delete " + runTag, emailB, null, null, primaryDeptId)
                );
                trackStudent(unlinked);
                studentBIdHolder[0] = unlinked.studentId();

                studentService.deleteStudent(unlinked.studentId());
                return "Deleted unlinked synthetic studentId=" + unlinked.studentId();
            });

            runCheck("20. Verify deleted student is absent", () -> {
                Long deletedId = studentBIdHolder[0];
                assertTrue(deletedId != null, "Expected deleted student ID.");
                Optional<Student> absent = studentService.findById(deletedId);
                assertTrue(absent.isEmpty(), "Deleted student must not exist on fresh lookup.");
                return "Confirmed findById(" + deletedId + ") returned Optional.empty()";
            });

            // 21. Verify enrollment-history deletion protection using isolated synthetic fixture
            runCheck("21. Enrollment-history deletion protection (isolated synthetic fixture)", () -> {
                Student enrolledFixture = studentService.createStudent(
                    new StudentCreateRequest(regEnrolled, "Enrolled Fixture " + runTag, emailEnrolled, null, null, primaryDeptId)
                );
                Long fixtureId = enrolledFixture.studentId();
                trackStudent(enrolledFixture);

                Long enrollmentId = insertDisposableEnrollment(DatabaseConnection::getConnection, fixtureId, semesterId);

                ConflictException conflict = expectThrows(
                    ConflictException.class,
                    () -> studentService.deleteStudent(fixtureId),
                    "Student with enrollment history must not be permanently deleted."
                );
                assertEquals(
                    StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE,
                    conflict.getMessage(),
                    "Unexpected conflict message."
                );

                Student stillActive = studentService.findById(fixtureId)
                    .orElseThrow(() -> new AssertionError("Enrolled fixture should still exist."));
                assertEquals("ACTIVE", stillActive.status(), "Rejected delete must not auto-deactivate student.");
                return "Protected fixture studentId=" + fixtureId + " (enrollmentId=" + enrollmentId + ")";
            });

            // 22. Verify logout blocks protected operations
            runCheck("22. Logout blocks protected operations", () -> {
                authService.logout();
                assertTrue(!sharedSession.isAuthenticated(), "Session must be cleared after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> studentService.findById(studentAId),
                    "findById must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> studentService.search(regA),
                    "search must fail after logout.");
                expectStudentCreationRejected(UnauthenticatedAccessException.class, () -> studentService.createStudent(
                    new StudentCreateRequest(regAfterLogout, "After Logout", emailAfterLogout, null, null, primaryDeptId)
                ), "createStudent must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> studentService.updateStudent(
                    studentAId, new StudentUpdateRequest("After Logout", emailAUpdated, null, null, primaryDeptId)
                ), "updateStudent must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> studentService.deactivateStudent(studentAId),
                    "deactivateStudent must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> studentService.deleteStudent(studentAId),
                    "deleteStudent must fail after logout.");
                return "Logout blocked all protected StudentService operations";
            });
        } catch (Throwable ex) {
            primaryFailure = ex;
            failed++;
            System.err.println("[FAIL] Unexpected runner error: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
        } finally {
            boolean cleanupVerified = cleanupAndVerifyTrackedFixtures(DatabaseConnection::getConnection, primaryFailure);
            if (!cleanupVerified) {
                failed++;
            }
        }

        printSummary();
        return failed == 0 ? 0 : 1;
    }

    Long insertDisposableEnrollment(ConnectionSupplier connectionSupplier, long studentId, long semesterId)
            throws SQLException {
        try (Connection db = connectionSupplier.get()) {
            boolean originalAutoCommit = db.getAutoCommit();
            boolean commitAttempted = false;
            boolean transactionResolved = false;
            Throwable primaryFailure = null;

            if (originalAutoCommit) {
                db.setAutoCommit(false);
            }

            try {
                long enrollmentId;
                try (PreparedStatement stmt = db.prepareStatement(
                    "INSERT INTO enrollments (student_id, semester_id, status) VALUES (?, ?, 'ACTIVE')",
                    new String[]{"enrollment_id"}
                )) {
                    stmt.setLong(1, studentId);
                    stmt.setLong(2, semesterId);
                    int inserted = stmt.executeUpdate();
                    if (inserted != 1) {
                        throw new SQLException("Expected 1 disposable enrollment row, got " + inserted);
                    }
                    try (ResultSet keys = stmt.getGeneratedKeys()) {
                        if (keys == null || !keys.next()) {
                            throw new SQLException("Failed to retrieve generated enrollment_id.");
                        }
                        enrollmentId = keys.getLong(1);
                        if (keys.wasNull() || enrollmentId <= 0) {
                            throw new SQLException("Generated enrollment_id was missing or invalid.");
                        }
                    }
                }

                // Track fixture BEFORE commit so uncertain commit outcomes are still tracked for cleanup.
                trackedEnrollments.add(new TrackedEnrollment(enrollmentId, studentId));

                commitAttempted = true;
                db.commit();
                transactionResolved = true;
                return enrollmentId;
            } catch (SQLException | RuntimeException | Error ex) {
                primaryFailure = ex;
                boolean rollbackSucceeded = rollbackSafely(db, ex);
                if (rollbackSucceeded && !commitAttempted) {
                    transactionResolved = true;
                } else {
                    uncertainWriteOccurred = true;
                    invalidateConnectionSafely(db, ex);
                }
                throw ex;
            } finally {
                if (transactionResolved) {
                    restoreAutoCommitSafely(db, originalAutoCommit, primaryFailure);
                }
            }
        }
    }

    boolean cleanupAndVerifyTrackedFixtures(ConnectionSupplier connectionSupplier, Throwable primaryFailure) {
        System.out.println("------------------------------------------------------------------");
        System.out.println("Cleaning up tracked synthetic records created by this run...");
        List<String> ownershipMismatches = new ArrayList<>();
        List<TrackedEnrollment> remainingEnrollments = new ArrayList<>();
        List<String> remainingStudents = new ArrayList<>();

        try (Connection db = connectionSupplier.get()) {
            boolean originalAutoCommit = db.getAutoCommit();
            boolean commitAttempted = false;
            boolean transactionResolved = false;
            Throwable cleanupError = null;

            if (originalAutoCommit) {
                db.setAutoCommit(false);
            }

            try {
                // 1. Delete ONLY tracked enrollments matching BOTH enrollment_id AND student_id
                try (PreparedStatement delEnrollment = db.prepareStatement(
                    "DELETE FROM enrollments WHERE enrollment_id = ? AND student_id = ?"
                )) {
                    for (TrackedEnrollment enrollment : trackedEnrollments) {
                        delEnrollment.setLong(1, enrollment.enrollmentId());
                        delEnrollment.setLong(2, enrollment.studentId());
                        delEnrollment.executeUpdate();
                    }
                }

                // 2. Verify ownership of each tracked student BEFORE deleting by (student_id, register_number)
                try (PreparedStatement checkOwner = db.prepareStatement(
                        "SELECT register_number FROM students WHERE student_id = ?");
                     PreparedStatement delStudent = db.prepareStatement(
                        "DELETE FROM students WHERE student_id = ? AND UPPER(register_number) = ?")) {
                    for (Map.Entry<Long, String> entry : trackedStudents.entrySet()) {
                        long studentId = entry.getKey();
                        String expectedReg = entry.getValue();

                        checkOwner.setLong(1, studentId);
                        try (ResultSet rs = checkOwner.executeQuery()) {
                            if (!rs.next()) {
                                continue; // Already deleted cleanly (e.g., Scenario 19)
                            }
                            String actualReg = rs.getString("register_number");
                            String normalizedActual = actualReg == null
                                ? ""
                                : actualReg.strip().toUpperCase(Locale.ROOT);
                            if (expectedReg.isEmpty() || !expectedReg.equals(normalizedActual)) {
                                ownershipMismatches.add(
                                    "studentId=" + studentId + " (expected=" + expectedReg
                                        + ", actual=" + normalizedActual + ")"
                                );
                                continue; // Never delete an unrelated or pre-existing record
                            }
                        }

                        delStudent.setLong(1, studentId);
                        delStudent.setString(2, expectedReg);
                        delStudent.executeUpdate();
                    }
                }

                commitAttempted = true;
                db.commit();
                transactionResolved = true;
            } catch (SQLException | RuntimeException | Error ex) {
                cleanupError = ex;
                boolean rollbackSucceeded = rollbackSafely(db, ex);
                if (rollbackSucceeded && !commitAttempted) {
                    transactionResolved = true;
                } else {
                    uncertainWriteOccurred = true;
                    invalidateConnectionSafely(db, ex);
                }
                throw ex;
            } finally {
                if (transactionResolved) {
                    restoreAutoCommitSafely(db, originalAutoCommit, cleanupError);
                }
            }

            // 3. Independently verify zero tracked enrollments remain
            try (PreparedStatement checkEnrollment = db.prepareStatement(
                "SELECT enrollment_id FROM enrollments WHERE enrollment_id = ? AND student_id = ?"
            )) {
                for (TrackedEnrollment enrollment : trackedEnrollments) {
                    checkEnrollment.setLong(1, enrollment.enrollmentId());
                    checkEnrollment.setLong(2, enrollment.studentId());
                    try (ResultSet rs = checkEnrollment.executeQuery()) {
                        if (rs.next()) {
                            remainingEnrollments.add(enrollment);
                        }
                    }
                }
            }

            // 4. Independently verify zero tracked students or current-run register numbers remain
            try (PreparedStatement checkStudentById = db.prepareStatement(
                "SELECT student_id, register_number FROM students WHERE student_id = ?"
            )) {
                for (Map.Entry<Long, String> entry : trackedStudents.entrySet()) {
                    long studentId = entry.getKey();
                    String expectedReg = entry.getValue();
                    checkStudentById.setLong(1, studentId);
                    try (ResultSet rs = checkStudentById.executeQuery()) {
                        if (rs.next()) {
                            String actualReg = rs.getString("register_number");
                            String normalizedActual = actualReg == null
                                ? ""
                                : actualReg.strip().toUpperCase(Locale.ROOT);
                            if (expectedReg.equals(normalizedActual)) {
                                remainingStudents.add("studentId=" + studentId + " (" + normalizedActual + ")");
                            }
                        }
                    }
                }
            }

            try (PreparedStatement checkByRunReg = db.prepareStatement(
                "SELECT student_id, register_number FROM students WHERE UPPER(register_number) = ?"
            )) {
                for (String runReg : runRegisterNumbers) {
                    checkByRunReg.setString(1, runReg);
                    try (ResultSet rs = checkByRunReg.executeQuery()) {
                        while (rs.next()) {
                            long id = rs.getLong("student_id");
                            String reg = rs.getString("register_number");
                            String desc = "studentId=" + id + " (" + reg + ")";
                            if (!remainingStudents.contains(desc)) {
                                remainingStudents.add(desc);
                            }
                        }
                    }
                }
            }
        } catch (SQLException | RuntimeException cleanupEx) {
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(cleanupEx);
            }
            System.err.println("[FAIL] Cleanup error: " + cleanupEx.getMessage());
            System.err.println("Manual inspection required for tracked enrollments: " + trackedEnrollments);
            System.err.println("Manual inspection required for tracked students: " + trackedStudents);
            System.err.println("Manual inspection required for run register numbers: " + runRegisterNumbers);
            return false;
        }

        boolean clean = true;
        if (!ownershipMismatches.isEmpty()) {
            clean = false;
            System.err.println("[FAIL] Cleanup refused due to ownership mismatch (no unrelated rows deleted):");
            System.err.println("  Mismatches: " + ownershipMismatches);
        }
        if (!remainingEnrollments.isEmpty() || !remainingStudents.isEmpty()) {
            clean = false;
            System.err.println("[FAIL] Cleanup verification found remaining synthetic records:");
            if (!remainingEnrollments.isEmpty()) {
                System.err.println("  Remaining enrollments: " + remainingEnrollments);
            }
            if (!remainingStudents.isEmpty()) {
                System.err.println("  Remaining students: " + remainingStudents);
            }
        }
        if (uncertainWriteOccurred) {
            clean = false;
            System.err.println(
                "[FAIL] An uncertain transaction outcome occurred during this run; manual inspection of "
                    + "tracked IDs and run register numbers (" + runRegisterNumbers + ") is required."
            );
        }

        if (clean) {
            System.out.println(
                "[PASS] Cleanup verified: 0 remaining tracked enrollments (" + trackedEnrollments.size()
                    + " checked), 0 remaining tracked/run students (" + runRegisterNumbers.size() + " checked)."
            );
        }
        return clean;
    }

    <T extends Throwable> T expectStudentCreationRejected(
            Class<T> expectedType, Supplier<Student> createAction, String message) {
        Student unexpectedlyCreated;
        try {
            unexpectedlyCreated = createAction.get();
        } catch (Throwable thrown) {
            if (expectedType.isInstance(thrown)) {
                return expectedType.cast(thrown);
            }
            throw new AssertionError(
                message + " (expected " + expectedType.getSimpleName()
                    + ", got " + thrown.getClass().getSimpleName() + ": " + thrown.getMessage() + ")",
                thrown
            );
        }
        if (unexpectedlyCreated != null) {
            trackStudent(unexpectedlyCreated);
        }
        throw new AssertionError(
            message + " (unexpectedly created studentId="
                + (unexpectedlyCreated == null ? "null" : unexpectedlyCreated.studentId()) + ")"
        );
    }

    private List<Long> loadAvailableDepartmentIds() throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(
                 "SELECT department_id FROM departments ORDER BY department_id ASC"
             );
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    private Long loadAnySemesterId() throws SQLException {
        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(
                 "SELECT semester_id FROM semesters ORDER BY semester_number ASC FETCH FIRST 1 ROWS ONLY"
             );
             ResultSet rs = stmt.executeQuery()) {
            return rs.next() ? rs.getLong(1) : null;
        }
    }

    private boolean runCheck(String label, CheckAction action) {
        try {
            String detail = action.execute();
            passed++;
            System.out.println("[PASS] " + label + " -> " + detail);
            return true;
        } catch (Throwable ex) {
            failed++;
            System.err.println(
                "[FAIL] " + label + " -> " + ex.getClass().getSimpleName() + ": " + ex.getMessage()
            );
            return false;
        }
    }

    private void printSummary() {
        int total = passed + failed;
        System.out.println("==================================================================");
        System.out.println(
            "Phase 3 Live Oracle CRUD Summary: Total=" + total
                + ", Passed=" + passed
                + ", Failed=" + failed
        );
        System.out.println("==================================================================");
    }

    private static boolean rollbackSafely(Connection db, Throwable primaryFailure) {
        try {
            db.rollback();
            return true;
        } catch (SQLException | RuntimeException rollbackEx) {
            primaryFailure.addSuppressed(rollbackEx);
            return false;
        }
    }

    private static void invalidateConnectionSafely(Connection db, Throwable primaryFailure) {
        try {
            db.abort(Runnable::run);
        } catch (SQLException | RuntimeException abortEx) {
            primaryFailure.addSuppressed(abortEx);
        }
    }

    private static void restoreAutoCommitSafely(
            Connection db, boolean originalAutoCommit, Throwable primaryFailure) {
        try {
            if (db.getAutoCommit() != originalAutoCommit) {
                db.setAutoCommit(originalAutoCommit);
            }
        } catch (SQLException | RuntimeException restoreEx) {
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(restoreEx);
            }
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static <T extends Throwable> T expectThrows(Class<T> expectedType, Runnable action, String message) {
        try {
            action.run();
        } catch (Throwable thrown) {
            if (expectedType.isInstance(thrown)) {
                return expectedType.cast(thrown);
            }
            throw new AssertionError(
                message + " (expected " + expectedType.getSimpleName()
                    + ", got " + thrown.getClass().getSimpleName() + ": " + thrown.getMessage() + ")",
                thrown
            );
        }
        throw new AssertionError(message + " (no exception thrown)");
    }

    record TrackedEnrollment(long enrollmentId, long studentId) {
    }

    private record DatabaseIdentity(String user, String container) {
    }

    @FunctionalInterface
    interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    @FunctionalInterface
    private interface CheckAction {
        String execute() throws Exception;
    }
}
