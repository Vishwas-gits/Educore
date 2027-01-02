package com.educore.integration;

import com.educore.DatabaseConnection;
import com.educore.dao.JdbcTransactionSupport;
import com.educore.dao.PromotionDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.EnrollmentStatus;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.SemesterStudentCount;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import com.educore.service.AuthService;
import com.educore.service.DepartmentService;
import com.educore.service.EnrollmentService;
import com.educore.service.PromotionService;
import com.educore.service.ReportService;
import com.educore.service.SemesterService;
import com.educore.service.StudentService;
import com.educore.service.UserSession;
import java.io.Console;
import java.sql.CallableStatement;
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
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Manual Phase 4 live Oracle academic integration runner for Vijay's disposable EDUCORE_VERIFY schema.
 *
 * <p>Intentionally excluded from default Maven Surefire offline test execution
 * (class name does not match *Test / Test* / *Tests / *TestCase and contains no @Test methods).
 * Uses real production services, one shared UserSession, and real Oracle JDBC connections.
 *
 * <p>SAFETY GUARANTEES:
 * - Strictly restricted to the disposable EDUCORE_VERIFY schema; refuses EDUCORE and every other schema.
 * - Requires EDU_USER = EDUCORE_VERIFY, Oracle USER = EDUCORE_VERIFY, and CURRENT_SCHEMA = EDUCORE_VERIFY.
 * - Verifies all 6 tables, 2 reporting views, and PROMOTE_STUDENT_SEMESTER procedure are VALID before writes.
 * - Requires explicit interactive operator confirmation ("YES") and hidden password entry.
 * - Pre-registers expected current-run synthetic identifiers before writes and tracks every created
 *   fixture (including unexpected negative-test successes and test-owned audit logs before assertions).
 * - Verifies ownership across all 5 tables before deleting in FK dependency order
 *   (audit_log -> enrollments -> students -> semesters -> departments) and independently reconciles
 *   zero remaining records on a fresh connection.
 */
public final class Phase4LiveOracleRunner {

    private static final String ENV_USER = "EDU_USER";
    private static final String ENV_EXPECTED_CONTAINER = "EDU_EXPECTED_CONTAINER";

    static final String REQUIRED_DISPOSABLE_SCHEMA = "EDUCORE_VERIFY";
    private static final String DEFAULT_EXPECTED_CONTAINER = "FREEPDB1";

    private static final List<String> REQUIRED_TABLES = List.of(
        "AUDIT_LOG", "DEPARTMENTS", "ENROLLMENTS", "SEMESTERS", "STUDENTS", "USERS"
    );
    private static final List<String> REQUIRED_VIEWS = List.of(
        "V_DEPARTMENT_STUDENT_COUNTS", "V_CURRENT_SEMESTER_COUNTS"
    );
    private static final String REQUIRED_PROCEDURE = "PROMOTE_STUDENT_SEMESTER";

    private final Set<TrackedAuditLog> trackedAuditLogs = new LinkedHashSet<>();
    private final Set<TrackedEnrollment> trackedEnrollments = new LinkedHashSet<>();
    private final Map<Long, String> trackedStudents = new LinkedHashMap<>();
    private final Map<Long, TrackedSemester> trackedSemesters = new LinkedHashMap<>();
    private final Map<Long, String> trackedDepartments = new LinkedHashMap<>();

    // Current-run synthetic identifiers registered BEFORE write attempts for uncertain-write reconciliation
    private final Set<String> runDepartmentCodes = new LinkedHashSet<>();
    private final Set<TrackedSemester> runSemesterKeys = new LinkedHashSet<>();
    private final Set<String> runRegisterNumbers = new LinkedHashSet<>();

    private boolean uncertainWriteOccurred;
    private int passed;
    private int failed;

    Phase4LiveOracleRunner() {
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            System.err.println(
                "Interactive console unavailable. Run Phase4LiveOracleRunner directly in "
                    + "PowerShell or Command Prompt using java -cp so password input stays hidden."
            );
            System.exit(1);
            return;
        }

        char[] adminPassword = null;
        int exitCode = 1;

        try {
            System.out.println("==================================================================");
            System.out.println("EduCore - Phase 4 Live Oracle Academic Runner (Disposable Schema)");
            System.out.println("==================================================================");

            Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();
            DatabaseIdentity identity = runner.verifyDisposableDatabaseIdentity();
            if (identity == null || !runner.verifyRequiredOracleObjects()) {
                runner.printSummary();
                exitCode = 1;
            } else {
                System.out.println();
                System.out.println("WARNING: This runner performs controlled Department, Semester, Student,");
                System.out.println("Enrollment, Report, Promotion, and Rollback tests using unique synthetic");
                System.out.println("fixtures ONLY inside " + identity.user() + " (" + identity.container() + ").");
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
                    if (adminUsername == null || adminUsername.isBlank()
                            || adminPassword == null || adminPassword.length == 0) {
                        System.err.println("ERROR: Valid ADMIN username and password are required.");
                        exitCode = 1;
                    } else {
                        exitCode = runner.runAcademicScenarios(adminUsername.strip(), adminPassword);
                    }
                }
            }
        } finally {
            PasswordHasher.clear(adminPassword);
        }

        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    static String generateRunTag() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase(Locale.ROOT);
    }

    void registerRunDepartmentCode(String departmentCode) {
        runDepartmentCodes.add(normalizeUpper(departmentCode));
    }

    void registerRunSemesterKey(int semesterNumber, String academicYear, String term) {
        runSemesterKeys.add(new TrackedSemester(semesterNumber, academicYear.strip(), normalizeUpper(term)));
    }

    void registerRunRegisterNumber(String registerNumber) {
        runRegisterNumbers.add(normalizeUpper(registerNumber));
    }

    void trackDepartment(long departmentId, String departmentCode) {
        String normalized = normalizeUpper(departmentCode);
        trackedDepartments.put(departmentId, normalized);
        runDepartmentCodes.add(normalized);
    }

    void trackSemester(long semesterId, int semesterNumber, String academicYear, String term) {
        TrackedSemester key = new TrackedSemester(semesterNumber, academicYear.strip(), normalizeUpper(term));
        trackedSemesters.put(semesterId, key);
        runSemesterKeys.add(key);
    }

    void trackStudent(long studentId, String registerNumber) {
        String normalized = normalizeUpper(registerNumber);
        trackedStudents.put(studentId, normalized);
        runRegisterNumbers.add(normalized);
    }

    void trackEnrollment(long enrollmentId, long studentId) {
        trackedEnrollments.add(new TrackedEnrollment(enrollmentId, studentId));
    }

    void trackAuditLog(long logId, long recordId, long userId) {
        trackedAuditLogs.add(new TrackedAuditLog(logId, recordId, userId));
    }

    void markUncertainWrite() {
        uncertainWriteOccurred = true;
    }

    Set<TrackedAuditLog> getTrackedAuditLogs() {
        return Set.copyOf(trackedAuditLogs);
    }

    Set<TrackedEnrollment> getTrackedEnrollments() {
        return Set.copyOf(trackedEnrollments);
    }

    Map<Long, String> getTrackedStudents() {
        return Map.copyOf(trackedStudents);
    }

    Map<Long, TrackedSemester> getTrackedSemesters() {
        return Map.copyOf(trackedSemesters);
    }

    Map<Long, String> getTrackedDepartments() {
        return Map.copyOf(trackedDepartments);
    }

    boolean isUncertainWriteOccurred() {
        return uncertainWriteOccurred;
    }

    private DatabaseIdentity verifyDisposableDatabaseIdentity() {
        final DatabaseIdentity[] holder = new DatabaseIdentity[1];
        boolean ok = runCheck("1. Database identity verification (strict EDUCORE_VERIFY guard)", () -> {
            DatabaseIdentity verified = verifyDisposableDatabaseIdentity(
                DatabaseConnection::getConnection,
                System.getenv(ENV_USER),
                System.getenv(ENV_EXPECTED_CONTAINER)
            );
            holder[0] = verified;
            return "Verified strict disposable schema USER=" + verified.user()
                + ", CURRENT_SCHEMA=" + verified.currentSchema()
                + ", CON_NAME=" + verified.container();
        });
        return ok ? holder[0] : null;
    }

    DatabaseIdentity verifyDisposableDatabaseIdentity(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            String configuredUser,
            String configuredContainer) throws SQLException {
        if (configuredUser == null || configuredUser.isBlank()) {
            throw new AssertionError("Configured EDU_USER environment variable is missing or blank.");
        }
        String expectedUser = configuredUser.strip().toUpperCase(Locale.ROOT);
        if (!REQUIRED_DISPOSABLE_SCHEMA.equals(expectedUser)) {
            throw new AssertionError(
                "REFUSED: Phase 4 write tests are strictly restricted to " + REQUIRED_DISPOSABLE_SCHEMA
                    + " (configured EDU_USER=" + expectedUser + ")."
            );
        }

        String expectedContainer = (configuredContainer == null || configuredContainer.isBlank())
            ? DEFAULT_EXPECTED_CONTAINER
            : configuredContainer.strip().toUpperCase(Locale.ROOT);

        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(
                 "SELECT USER AS current_user, "
                     + "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AS current_schema, "
                     + "SYS_CONTEXT('USERENV', 'CON_NAME') AS container_name FROM dual"
             );
             ResultSet rs = stmt.executeQuery()) {
            if (!rs.next()) {
                throw new AssertionError("DUAL query returned no rows.");
            }
            String rawUser = rs.getString("current_user");
            String rawCurrentSchema = rs.getString("current_schema");
            String rawContainer = rs.getString("container_name");
            if (rawUser == null || rawUser.isBlank()
                    || rawCurrentSchema == null || rawCurrentSchema.isBlank()
                    || rawContainer == null || rawContainer.isBlank()) {
                throw new AssertionError("Oracle USER, CURRENT_SCHEMA, or CON_NAME identity was blank.");
            }
            String actualUser = rawUser.strip().toUpperCase(Locale.ROOT);
            String actualCurrentSchema = rawCurrentSchema.strip().toUpperCase(Locale.ROOT);
            String actualContainer = rawContainer.strip().toUpperCase(Locale.ROOT);

            if (!REQUIRED_DISPOSABLE_SCHEMA.equals(actualUser)) {
                throw new AssertionError(
                    "REFUSED: Connected Oracle USER must be " + REQUIRED_DISPOSABLE_SCHEMA
                        + " (actual=" + actualUser + ")."
                );
            }
            if (!REQUIRED_DISPOSABLE_SCHEMA.equals(actualCurrentSchema)) {
                throw new AssertionError(
                    "REFUSED: Oracle CURRENT_SCHEMA must be " + REQUIRED_DISPOSABLE_SCHEMA
                        + " (actual=" + actualCurrentSchema + ")."
                );
            }
            assertEquals(expectedContainer, actualContainer, "Connected CON_NAME does not match expected PDB.");

            return new DatabaseIdentity(actualUser, actualCurrentSchema, actualContainer);
        }
    }

    private boolean verifyRequiredOracleObjects() {
        return runCheck("2. Required Oracle object availability (tables, views, procedure)", () -> {
            try (Connection db = DatabaseConnection.getConnection()) {
                Set<String> foundTables = new LinkedHashSet<>();
                try (PreparedStatement stmt = db.prepareStatement("SELECT table_name FROM user_tables");
                     ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        foundTables.add(rs.getString("table_name").toUpperCase(Locale.ROOT));
                    }
                }
                for (String required : REQUIRED_TABLES) {
                    assertTrue(foundTables.contains(required), "Missing required table: " + required);
                }

                Map<String, String> objectStatuses = new LinkedHashMap<>();
                try (PreparedStatement stmt = db.prepareStatement(
                        "SELECT object_name, object_type, status FROM user_objects "
                            + "WHERE object_type IN ('VIEW', 'PROCEDURE')");
                     ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        String key = rs.getString("object_type").toUpperCase(Locale.ROOT)
                            + ":" + rs.getString("object_name").toUpperCase(Locale.ROOT);
                        objectStatuses.put(key, rs.getString("status").toUpperCase(Locale.ROOT));
                    }
                }
                for (String view : REQUIRED_VIEWS) {
                    assertEquals("VALID", objectStatuses.get("VIEW:" + view),
                        "Required reporting view is missing or INVALID: " + view);
                }
                assertEquals("VALID", objectStatuses.get("PROCEDURE:" + REQUIRED_PROCEDURE),
                    "Required stored procedure is missing or INVALID: " + REQUIRED_PROCEDURE);

                return "Verified 6 tables, 2 VALID views, and VALID " + REQUIRED_PROCEDURE;
            }
        });
    }

    private int runAcademicScenarios(String adminUsername, char[] adminPassword) {
        UserSession sharedSession = new UserSession();
        AuthService authService = new AuthService(sharedSession);
        DepartmentService departmentService = new DepartmentService(sharedSession);
        SemesterService semesterService = new SemesterService(sharedSession);
        StudentService studentService = new StudentService(sharedSession);
        EnrollmentService enrollmentService = new EnrollmentService(sharedSession);
        ReportService reportService = new ReportService(sharedSession);
        PromotionService promotionService = new PromotionService(sharedSession);

        String runTag = generateRunTag();
        String runLower = runTag.toLowerCase(Locale.ROOT);
        System.out.println("Run ID (UUID tag): " + runTag);

        String deptCodeA = "T4" + runTag;      // 10 chars <= 12 bytes
        String deptCodeEmpty = "E4" + runTag;  // 10 chars <= 12 bytes
        int syntheticStartYear = 3000 + (Math.abs(runTag.hashCode()) % 5990);
        String semYear = syntheticStartYear + "-" + (syntheticStartYear + 1); // isolated valid consecutive year
        String regA = "T4A" + runTag;          // 11 chars <= 24 bytes
        String emailA = "t4a." + runLower + "@verify.invalid";
        String regB = "T4B" + runTag;
        String emailB = "t4b." + runLower + "@verify.invalid";

        // Pre-register all expected current-run synthetic identifiers BEFORE write attempts
        registerRunDepartmentCode(deptCodeA);
        registerRunDepartmentCode(deptCodeEmpty);
        registerRunSemesterKey(3, semYear, "ODD");
        registerRunSemesterKey(4, semYear, "EVEN");
        registerRunSemesterKey(8, semYear, "EVEN");
        registerRunRegisterNumber(regA);
        registerRunRegisterNumber(regB);

        Throwable primaryFailure = null;
        try {
            // 3. Valid ADMIN authentication
            final User[] adminHolder = new User[1];
            boolean loggedIn = runCheck("3. Valid ADMIN authentication", () -> {
                User admin = authService.login(adminUsername, adminPassword);
                assertEquals(UserRole.ADMIN, admin.role(), "Expected ADMIN role.");
                assertTrue(sharedSession.isAuthenticated(), "Shared session must be authenticated.");
                adminHolder[0] = admin;
                return "Authenticated ADMIN username=" + admin.username() + ", userId=" + admin.userId();
            });
            if (!loggedIn) {
                printSummary();
                return 1;
            }
            User adminUser = adminHolder[0];

            // 4. Department creation and retrieval (primary + empty synthetic department)
            final Department[] deptAHolder = new Department[1];
            final Department[] deptEmptyHolder = new Department[1];
            runCheck("4. Department creation and retrieval", () -> {
                Department createdA = runTrackedWrite(() -> departmentService.createDepartment(
                    new DepartmentRequest(deptCodeA.toLowerCase(Locale.ROOT), "Phase4 Dept " + runTag)
                ));
                trackDepartment(createdA.departmentId(), createdA.departmentCode());
                deptAHolder[0] = createdA;

                Department createdEmpty = runTrackedWrite(() -> departmentService.createDepartment(
                    new DepartmentRequest(deptCodeEmpty, "Phase4 Empty Dept " + runTag)
                ));
                trackDepartment(createdEmpty.departmentId(), createdEmpty.departmentCode());
                deptEmptyHolder[0] = createdEmpty;

                Department fetched = departmentService.findById(createdA.departmentId())
                    .orElseThrow(() -> new AssertionError("Created department not found by ID."));
                assertEquals(deptCodeA, fetched.departmentCode(), "Department code normalization mismatch.");
                return "Created deptId=" + createdA.departmentId() + " (" + deptCodeA + ") and empty deptId="
                    + createdEmpty.departmentId();
            });
            if (deptAHolder[0] == null || deptEmptyHolder[0] == null) {
                printSummary();
                return 1;
            }

            // 5. Department update
            runCheck("5. Department update", () -> {
                Department updated = runTrackedWrite(() -> departmentService.updateDepartment(
                    deptAHolder[0].departmentId(),
                    new DepartmentRequest(deptCodeA, "Phase4 Updated Dept " + runTag)
                ));
                assertEquals("Phase4 Updated Dept " + runTag, updated.departmentName(), "Updated department name mismatch.");
                return "Updated departmentId=" + updated.departmentId();
            });

            // 6. Semester creation and retrieval (synthetic Sem 3, Sem 4, Sem 8)
            final Semester[] sem3Holder = new Semester[1];
            final Semester[] sem4Holder = new Semester[1];
            final Semester[] sem8Holder = new Semester[1];
            runCheck("6. Semester creation and retrieval (Sem 3 ODD, Sem 4 EVEN, Sem 8 EVEN)", () -> {
                Semester sem3 = runTrackedWrite(() -> semesterService.createSemester(
                    new SemesterRequest(3, semYear, "odd")
                ));
                trackSemester(sem3.semesterId(), sem3.semesterNumber(), sem3.academicYear(), sem3.term());
                sem3Holder[0] = sem3;

                Semester sem4 = runTrackedWrite(() -> semesterService.createSemester(
                    new SemesterRequest(4, semYear, "EVEN")
                ));
                trackSemester(sem4.semesterId(), sem4.semesterNumber(), sem4.academicYear(), sem4.term());
                sem4Holder[0] = sem4;

                Semester sem8 = runTrackedWrite(() -> semesterService.createSemester(
                    new SemesterRequest(8, semYear, "EVEN")
                ));
                trackSemester(sem8.semesterId(), sem8.semesterNumber(), sem8.academicYear(), sem8.term());
                sem8Holder[0] = sem8;

                Semester fetched = semesterService.findById(sem3.semesterId())
                    .orElseThrow(() -> new AssertionError("Created semester 3 not found."));
                assertEquals("ODD", fetched.term(), "Term normalization mismatch.");
                return "Created synthetic semesters (" + semYear + "): sem3=" + sem3.semesterId()
                    + ", sem4=" + sem4.semesterId() + ", sem8=" + sem8.semesterId();
            });
            if (sem3Holder[0] == null || sem4Holder[0] == null || sem8Holder[0] == null) {
                printSummary();
                return 1;
            }

            // 7. Duplicate semester rejection (tracks if unexpectedly created)
            runCheck("7. Duplicate semester rejection", () -> {
                expectSemesterCreationRejected(
                    ConflictException.class,
                    () -> semesterService.createSemester(new SemesterRequest(3, semYear, "ODD")),
                    "Duplicate semester composite key must throw ConflictException."
                );
                return "Rejected duplicate (3, " + semYear + ", ODD) with ConflictException";
            });

            // 8. Synthetic student creation (Student A for Sem 3->4, Student B for Sem 8)
            final Student[] studentAHolder = new Student[1];
            final Student[] studentBHolder = new Student[1];
            runCheck("8. Synthetic student creation", () -> {
                Student stuA = runTrackedWrite(() -> studentService.createStudent(new StudentCreateRequest(
                    regA, "Phase4 StudentA " + runTag, emailA, null, LocalDate.of(2005, 3, 10), deptAHolder[0].departmentId()
                )));
                trackStudent(stuA.studentId(), stuA.registerNumber());
                studentAHolder[0] = stuA;

                Student stuB = runTrackedWrite(() -> studentService.createStudent(new StudentCreateRequest(
                    regB, "Phase4 StudentB " + runTag, emailB, null, LocalDate.of(2003, 7, 20), deptAHolder[0].departmentId()
                )));
                trackStudent(stuB.studentId(), stuB.registerNumber());
                studentBHolder[0] = stuB;

                return "Created studentA=" + stuA.studentId() + ", studentB=" + stuB.studentId();
            });
            if (studentAHolder[0] == null || studentBHolder[0] == null) {
                printSummary();
                return 1;
            }
            long studentAId = studentAHolder[0].studentId();
            long studentBId = studentBHolder[0].studentId();
            long sem3Id = sem3Holder[0].semesterId();
            long sem4Id = sem4Holder[0].semesterId();
            long sem8Id = sem8Holder[0].semesterId();

            // 9. Initial semester enrollment
            final Enrollment[] enrAHolder = new Enrollment[1];
            runCheck("9. Initial semester enrollment (Sem 3 and Sem 8)", () -> {
                Enrollment enrA = runTrackedWrite(() -> enrollmentService.createActiveEnrollment(
                    new EnrollmentCreateRequest(studentAId, sem3Id)
                ));
                trackEnrollment(enrA.enrollmentId(), studentAId);
                enrAHolder[0] = enrA;

                Enrollment enrB = runTrackedWrite(() -> enrollmentService.createActiveEnrollment(
                    new EnrollmentCreateRequest(studentBId, sem8Id)
                ));
                trackEnrollment(enrB.enrollmentId(), studentBId);

                return "Enrolled studentA in Sem 3 (enrollmentId=" + enrA.enrollmentId()
                    + ") and studentB in Sem 8 (enrollmentId=" + enrB.enrollmentId() + ")";
            });
            if (enrAHolder[0] == null) {
                printSummary();
                return 1;
            }

            // 10. Active enrollment lookup
            runCheck("10. Active enrollment lookup", () -> {
                Enrollment active = enrollmentService.findActiveEnrollmentByStudentId(studentAId)
                    .orElseThrow(() -> new AssertionError("Expected active Sem 3 enrollment for studentA."));
                assertEquals(sem3Id, active.semesterId(), "Active semester mismatch.");
                assertEquals(EnrollmentStatus.ACTIVE, active.status(), "Status mismatch.");
                return "Found active enrollmentId=" + active.enrollmentId() + " (Semester 3)";
            });

            // 11. Duplicate enrollment rejection (tracks if unexpectedly created)
            runCheck("11. Duplicate enrollment rejection", () -> {
                expectEnrollmentCreationRejected(
                    ConflictException.class,
                    () -> enrollmentService.createActiveEnrollment(new EnrollmentCreateRequest(studentAId, sem3Id)),
                    "Duplicate active enrollment must throw ConflictException."
                );
                return "Rejected duplicate enrollment with ConflictException";
            });

            // 12. Enrollment history retrieval
            runCheck("12. Enrollment history retrieval", () -> {
                List<Enrollment> history = enrollmentService.listEnrollmentHistoryByStudentId(studentAId);
                assertEquals(1, history.size(), "Expected 1 baseline enrollment row.");
                assertEquals(enrAHolder[0].enrollmentId(), history.get(0).enrollmentId(), "Baseline enrollmentId mismatch.");
                return "Verified baseline history size=1";
            });

            // 13. Referenced department deletion rejection
            runCheck("13. Referenced department deletion rejection", () -> {
                expectThrows(
                    ConflictException.class,
                    () -> departmentService.deleteDepartment(deptAHolder[0].departmentId()),
                    "Referenced department deletion must throw ConflictException."
                );
                return "Protected referenced departmentId=" + deptAHolder[0].departmentId();
            });

            // 14. Referenced semester deletion rejection
            runCheck("14. Referenced semester deletion rejection", () -> {
                expectThrows(
                    ConflictException.class,
                    () -> semesterService.deleteSemester(sem3Id),
                    "Referenced semester deletion must throw ConflictException."
                );
                return "Protected referenced semesterId=" + sem3Id;
            });

            // 15. Department-wise report verification
            runCheck("15. Department-wise report verification", () -> {
                List<DepartmentStudentCount> counts = reportService.getDepartmentStudentCounts();
                long deptACount = counts.stream()
                    .filter(d -> d.departmentId().equals(deptAHolder[0].departmentId()))
                    .findFirst().orElseThrow().studentCount();
                long deptEmptyCount = counts.stream()
                    .filter(d -> d.departmentId().equals(deptEmptyHolder[0].departmentId()))
                    .findFirst().orElseThrow().studentCount();
                assertEquals(2L, deptACount, "Synthetic dept should have 2 students.");
                assertEquals(0L, deptEmptyCount, "Empty synthetic dept must appear with count 0.");

                long reportSum = counts.stream().mapToLong(DepartmentStudentCount::studentCount).sum();
                long tableTotal = querySingleLong("SELECT COUNT(*) FROM students");
                assertEquals(tableTotal, reportSum, "Department report sum must match total STUDENTS count.");
                return "Verified synthetic dept=2, empty dept=0, total=" + reportSum;
            });

            // 16. Semester-wise report verification
            runCheck("16. Semester-wise report verification", () -> {
                List<SemesterStudentCount> counts = reportService.getCurrentSemesterStudentCounts();
                long sem3Count = counts.stream().filter(s -> s.semesterId().equals(sem3Id)).findFirst().orElseThrow().activeStudentCount();
                long sem4Count = counts.stream().filter(s -> s.semesterId().equals(sem4Id)).findFirst().orElseThrow().activeStudentCount();
                long sem8Count = counts.stream().filter(s -> s.semesterId().equals(sem8Id)).findFirst().orElseThrow().activeStudentCount();
                assertEquals(1L, sem3Count, "Synthetic Sem 3 should have 1 active student.");
                assertEquals(0L, sem4Count, "Synthetic Sem 4 should have 0 active students.");
                assertEquals(1L, sem8Count, "Synthetic Sem 8 should have 1 active student.");

                long reportSum = counts.stream().mapToLong(SemesterStudentCount::activeStudentCount).sum();
                long activeTableTotal = querySingleLong("SELECT COUNT(*) FROM enrollments WHERE status = 'ACTIVE'");
                assertEquals(activeTableTotal, reportSum, "Semester report sum must match total ACTIVE enrollments.");
                return "Verified Sem3=1, Sem4=0, Sem8=1, activeTotal=" + reportSum;
            });

            // 18 (Executed before 17 while studentA is in Sem 3): Failed promotion rollback verification (PROMO-T07A + tx marker)
            runCheck("18. Failed promotion rollback verification (ORA-20008 + verified tx-marker)", () -> {
                long absentUserId = findConfirmedAbsentUserId();

                // 18A: Real procedure failure via PromotionDao (ORA-20008 after enrollment DML)
                PromotionDao rawPromotionDao = new PromotionDao();
                SQLException procEx = expectThrows(
                    SQLException.class,
                    () -> rawPromotionDao.promoteStudent(studentAId, sem4Id, absentUserId),
                    "Expected ORA-20008 from PROMOTE_STUDENT_SEMESTER with absent audit user ID."
                );
                assertEquals(20008, procEx.getErrorCode(), "Expected ORA-20008 error code.");

                // Verify on fresh independent connection
                verifyStudentAUnchangedAfterRollback(
                    DatabaseConnection::getConnection,
                    studentAId, sem3Id, sem4Id, absentUserId, "Phase4 StudentA " + runTag
                );

                // 18B: Strengthened transaction-marker test verifying UPDATE=1 row and same-connection read-back
                runTransactionMarkerRollbackCheck(
                    DatabaseConnection::getConnection,
                    studentAId,
                    regA,
                    "Phase4 StudentA " + runTag,
                    "TX_MARKER_" + runTag,
                    sem3Id,
                    sem4Id,
                    absentUserId
                );

                return "Confirmed ORA-20008 rollback (absentUserId=" + absentUserId
                    + "): Sem 3 still ACTIVE, 0 Sem 4 rows, 0 audit rows, and verified tx-marker reverted";
            });

            // 17. Successful sequential promotion (Sem 3 -> Sem 4)
            final Enrollment[] promotedHolder = new Enrollment[1];
            runCheck("17. Successful sequential promotion (Sem 3 -> Sem 4)", () -> {
                Enrollment promoted = runTrackedWrite(() -> promotionService.promoteStudent(studentAId, sem4Id));
                trackEnrollment(promoted.enrollmentId(), studentAId);
                promotedHolder[0] = promoted;

                assertEquals(studentAId, promoted.studentId(), "Promoted studentId mismatch.");
                assertEquals(sem4Id, promoted.semesterId(), "Promoted semesterId mismatch.");
                assertEquals(EnrollmentStatus.ACTIVE, promoted.status(), "Promoted status must be ACTIVE.");
                assertEquals(4, promoted.semesterNumber(), "Promoted semesterNumber must be 4.");
                return "Promoted studentA to Sem 4 (new enrollmentId=" + promoted.enrollmentId() + ")";
            });

            // 19. Final semester rejection (Student B in Sem 8; tracks if unexpectedly promoted)
            runCheck("19. Final semester rejection (Semester 8)", () -> {
                expectPromotionRejected(
                    ConflictException.class,
                    () -> promotionService.promoteStudent(studentBId, sem4Id),
                    "Promoting Semester 8 student must throw ConflictException (ORA-20004)."
                );
                return "Rejected Semester 8 promotion with ConflictException";
            });

            // 20. Audit log verification (tracks all test-owned audit logs BEFORE count assertion)
            runCheck("20. Audit log verification", () -> {
                assertTrue(promotedHolder[0] != null, "Successful promotion required for audit check.");
                long newEnrId = promotedHolder[0].enrollmentId();
                List<Long> logIds = trackAndVerifyPromotionAuditLogs(
                    DatabaseConnection::getConnection, adminUser.userId(), newEnrId
                );
                return "Verified & tracked audit_log entry logId=" + logIds.get(0) + " for userId=" + adminUser.userId();
            });

            // 21. Academic history preservation
            runCheck("21. Academic history preservation", () -> {
                List<Enrollment> history = enrollmentService.listEnrollmentHistoryByStudentId(studentAId);
                assertEquals(2, history.size(), "Expected 2 history rows after promotion.");
                boolean sem3Completed = history.stream()
                    .anyMatch(e -> e.semesterId().equals(sem3Id) && e.status() == EnrollmentStatus.COMPLETED);
                boolean sem4Active = history.stream()
                    .anyMatch(e -> e.semesterId().equals(sem4Id) && e.status() == EnrollmentStatus.ACTIVE);
                assertTrue(sem3Completed, "Previous Sem 3 enrollment must be COMPLETED.");
                assertTrue(sem4Active, "New Sem 4 enrollment must be ACTIVE.");
                return "Verified history preserved: Sem 3=COMPLETED, Sem 4=ACTIVE";
            });

            // 22. Logout and protected access rejection (tracks if any write unexpectedly succeeds)
            runCheck("22. Logout and protected access rejection", () -> {
                authService.logout();
                assertTrue(!sharedSession.isAuthenticated(), "Session must be cleared after logout.");
                expectThrows(UnauthenticatedAccessException.class, departmentService::listDepartments,
                    "listDepartments must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, semesterService::listSemesters,
                    "listSemesters must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, () -> enrollmentService.findActiveEnrollmentByStudentId(studentAId),
                    "findActiveEnrollmentByStudentId must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, reportService::getDepartmentStudentCounts,
                    "getDepartmentStudentCounts must fail after logout.");
                expectThrows(UnauthenticatedAccessException.class, reportService::getCurrentSemesterStudentCounts,
                    "getCurrentSemesterStudentCounts must fail after logout.");
                expectPromotionRejected(UnauthenticatedAccessException.class,
                    () -> promotionService.promoteStudent(studentAId, sem4Id),
                    "promoteStudent must fail after logout.");
                return "Logout blocked all protected Phase 4 services";
            });
        } catch (Throwable ex) {
            primaryFailure = ex;
            failed++;
            System.err.println("[FAIL] Unexpected runner error: " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
        } finally {
            boolean cleanupOk = cleanupAndVerifyTrackedFixtures(DatabaseConnection::getConnection, primaryFailure);
            if (!cleanupOk) {
                failed++;
            }
        }

        printSummary();
        return failed == 0 ? 0 : 1;
    }

    /**
     * Identifies and tracks all test-owned PROMOTE audit_log rows for the given enrollment BEFORE
     * asserting the expected count (1), so cleanup can safely remove unexpected duplicates without
     * ever touching unrelated or mismatched-user audit logs.
     */
    List<Long> trackAndVerifyPromotionAuditLogs(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            long expectedUserId,
            long expectedEnrollmentId) throws SQLException {
        List<Long> ownedLogIds = new ArrayList<>();
        List<String> foreignEntries = new ArrayList<>();

        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(
                 "SELECT log_id, user_id, action_type, table_name, record_id FROM audit_log "
                     + "WHERE record_id = ? AND action_type = 'PROMOTE' AND table_name = 'ENROLLMENTS'"
             )) {
            stmt.setLong(1, expectedEnrollmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    long logId = rs.getLong("log_id");
                    long actualUserId = rs.getLong("user_id");
                    String actionType = normalizeUpper(rs.getString("action_type"));
                    String tableName = normalizeUpper(rs.getString("table_name"));
                    long actualRecordId = rs.getLong("record_id");

                    if (actualUserId == expectedUserId
                            && actualRecordId == expectedEnrollmentId
                            && "PROMOTE".equals(actionType)
                            && "ENROLLMENTS".equals(tableName)) {
                        // Track BEFORE asserting count == 1 so cleanup still works if >1 rows were written
                        trackAuditLog(logId, expectedEnrollmentId, expectedUserId);
                        ownedLogIds.add(logId);
                    } else {
                        foreignEntries.add(
                            "logId=" + logId + " (userId=" + actualUserId + ", action=" + actionType
                                + ", table=" + tableName + ", recordId=" + actualRecordId + ")"
                        );
                    }
                }
            }
        }

        if (!foreignEntries.isEmpty()) {
            throw new AssertionError(
                "Audit ownership mismatch for enrollmentId=" + expectedEnrollmentId
                    + " (refusing automatic tracking): " + foreignEntries
            );
        }
        assertEquals(
            1,
            ownedLogIds.size(),
            "Expected exactly 1 PROMOTE audit_log entry for enrollmentId=" + expectedEnrollmentId
                + ", found " + ownedLogIds.size() + " (all test-owned entries tracked for cleanup)."
        );
        return List.copyOf(ownedLogIds);
    }

    /**
     * Executes the strengthened Java transaction-marker rollback test:
     * 1. Verifies target student belongs to the current synthetic run.
     * 2. Updates student_name to markerName and requires exactly 1 affected row.
     * 3. Reads student_name back on the SAME connection and confirms markerName is present
     *    BEFORE invoking the failing stored procedure.
     * 4. Invokes PROMOTE_STUDENT_SEMESTER with absentUserId expecting ORA-20008.
     * 5. Verifies on a fresh independent connection that student_name and enrollment state were reverted.
     */
    void runTransactionMarkerRollbackCheck(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            long studentId,
            String expectedRegisterNumber,
            String originalStudentName,
            String markerName,
            long sem3Id,
            long sem4Id,
            long absentUserId) throws SQLException {
        String normalizedExpectedReg = normalizeUpper(expectedRegisterNumber);
        String trackedReg = trackedStudents.get(studentId);
        if (trackedReg == null || !trackedReg.equals(normalizedExpectedReg)) {
            throw new AssertionError(
                "Refusing transaction-marker update: studentId=" + studentId
                    + " does not belong to current synthetic run."
            );
        }

        SQLException txMarkerEx = expectThrows(
            SQLException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
                try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE students SET student_name = ? WHERE student_id = ? AND UPPER(register_number) = ?"
                )) {
                    upd.setString(1, markerName);
                    upd.setLong(2, studentId);
                    upd.setString(3, normalizedExpectedReg);
                    int updatedRows = upd.executeUpdate();
                    if (updatedRows != 1) {
                        throw new AssertionError(
                            "Transaction-marker UPDATE expected exactly 1 affected row, got " + updatedRows
                        );
                    }
                }

                try (PreparedStatement readBack = conn.prepareStatement(
                    "SELECT student_name FROM students WHERE student_id = ?"
                )) {
                    readBack.setLong(1, studentId);
                    try (ResultSet rs = readBack.executeQuery()) {
                        if (!rs.next()) {
                            throw new AssertionError("Transaction-marker read-back returned no row.");
                        }
                        String actualMarker = rs.getString("student_name");
                        assertEquals(
                            markerName,
                            actualMarker,
                            "Transaction-marker value was not visible on the same connection before procedure call."
                        );
                    }
                }

                try (CallableStatement call = conn.prepareCall("{ call PROMOTE_STUDENT_SEMESTER(?, ?, ?) }")) {
                    call.setLong(1, studentId);
                    call.setLong(2, sem4Id);
                    call.setLong(3, absentUserId);
                    call.execute();
                }
                return null;
            }),
            "Expected ORA-20008 inside transaction-marker rollback test."
        );
        assertEquals(20008, txMarkerEx.getErrorCode(), "Expected ORA-20008 inside transaction-marker rollback test.");

        verifyStudentAUnchangedAfterRollback(
            connectionSupplier, studentId, sem3Id, sem4Id, absentUserId, originalStudentName
        );
    }

    private <T> T runTrackedWrite(Supplier<T> writeAction) {
        try {
            return writeAction.get();
        } catch (DataAccessException ex) {
            markUncertainWrite();
            throw ex;
        }
    }

    void expectDepartmentCreationRejected(
            Class<? extends Throwable> expectedType, Supplier<Department> action, String failureMessage) {
        Department unexpected = null;
        try {
            unexpected = action.get();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return;
            }
            if (ex instanceof DataAccessException) {
                markUncertainWrite();
            }
            throw new AssertionError(
                failureMessage + " Expected " + expectedType.getSimpleName()
                    + " but got " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                ex
            );
        }
        if (unexpected != null && unexpected.departmentId() != null) {
            trackDepartment(unexpected.departmentId(), unexpected.departmentCode());
        }
        throw new AssertionError(
            failureMessage + " Operation unexpectedly succeeded (tracked for cleanup: " + unexpected + ")."
        );
    }

    void expectSemesterCreationRejected(
            Class<? extends Throwable> expectedType, Supplier<Semester> action, String failureMessage) {
        Semester unexpected = null;
        try {
            unexpected = action.get();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return;
            }
            if (ex instanceof DataAccessException) {
                markUncertainWrite();
            }
            throw new AssertionError(
                failureMessage + " Expected " + expectedType.getSimpleName()
                    + " but got " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                ex
            );
        }
        if (unexpected != null && unexpected.semesterId() != null) {
            trackSemester(unexpected.semesterId(), unexpected.semesterNumber(), unexpected.academicYear(), unexpected.term());
        }
        throw new AssertionError(
            failureMessage + " Operation unexpectedly succeeded (tracked for cleanup: " + unexpected + ")."
        );
    }

    void expectStudentCreationRejected(
            Class<? extends Throwable> expectedType, Supplier<Student> action, String failureMessage) {
        Student unexpected = null;
        try {
            unexpected = action.get();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return;
            }
            if (ex instanceof DataAccessException) {
                markUncertainWrite();
            }
            throw new AssertionError(
                failureMessage + " Expected " + expectedType.getSimpleName()
                    + " but got " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                ex
            );
        }
        if (unexpected != null && unexpected.studentId() != null) {
            trackStudent(unexpected.studentId(), unexpected.registerNumber());
        }
        throw new AssertionError(
            failureMessage + " Operation unexpectedly succeeded (tracked for cleanup: " + unexpected + ")."
        );
    }

    void expectEnrollmentCreationRejected(
            Class<? extends Throwable> expectedType, Supplier<Enrollment> action, String failureMessage) {
        Enrollment unexpected = null;
        try {
            unexpected = action.get();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return;
            }
            if (ex instanceof DataAccessException) {
                markUncertainWrite();
            }
            throw new AssertionError(
                failureMessage + " Expected " + expectedType.getSimpleName()
                    + " but got " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                ex
            );
        }
        if (unexpected != null && unexpected.enrollmentId() != null && unexpected.studentId() != null) {
            trackEnrollment(unexpected.enrollmentId(), unexpected.studentId());
        }
        throw new AssertionError(
            failureMessage + " Operation unexpectedly succeeded (tracked for cleanup: " + unexpected + ")."
        );
    }

    void expectPromotionRejected(
            Class<? extends Throwable> expectedType, Supplier<Enrollment> action, String failureMessage) {
        expectEnrollmentCreationRejected(expectedType, action, failureMessage);
    }

    private long findConfirmedAbsentUserId() throws SQLException {
        try (Connection db = DatabaseConnection.getConnection()) {
            long candidate;
            try (PreparedStatement stmt = db.prepareStatement("SELECT NVL(MAX(user_id), 0) + 100000 FROM users");
                 ResultSet rs = stmt.executeQuery()) {
                rs.next();
                candidate = rs.getLong(1);
            }
            try (PreparedStatement verify = db.prepareStatement("SELECT COUNT(*) FROM users WHERE user_id = ?")) {
                verify.setLong(1, candidate);
                try (ResultSet rs = verify.executeQuery()) {
                    rs.next();
                    assertEquals(0L, rs.getLong(1), "Candidate absent user_id unexpectedly exists in USERS.");
                }
            }
            return candidate;
        }
    }

    void verifyStudentAUnchangedAfterRollback(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            long studentAId, long sem3Id, long sem4Id, long absentUserId, String expectedStudentName)
            throws SQLException {
        try (Connection fresh = connectionSupplier.get()) {
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT student_name FROM students WHERE student_id = ?"
            )) {
                stmt.setLong(1, studentAId);
                try (ResultSet rs = stmt.executeQuery()) {
                    assertTrue(rs.next(), "StudentA missing after rollback.");
                    assertEquals(expectedStudentName, rs.getString("student_name"),
                        "Student name was not reverted by Java transaction rollback.");
                }
            }
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT status FROM enrollments WHERE student_id = ? AND semester_id = ?"
            )) {
                stmt.setLong(1, studentAId);
                stmt.setLong(2, sem3Id);
                try (ResultSet rs = stmt.executeQuery()) {
                    assertTrue(rs.next(), "Original Sem 3 enrollment missing after rollback.");
                    assertEquals("ACTIVE", rs.getString("status"), "Sem 3 enrollment must remain ACTIVE after rollback.");
                }
            }
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT COUNT(*) FROM enrollments WHERE student_id = ? AND semester_id = ?"
            )) {
                stmt.setLong(1, studentAId);
                stmt.setLong(2, sem4Id);
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    assertEquals(0L, rs.getLong(1), "Target Sem 4 enrollment must not exist after rollback.");
                }
            }
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT COUNT(*) FROM enrollments WHERE student_id = ? AND status = 'ACTIVE'"
            )) {
                stmt.setLong(1, studentAId);
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    assertEquals(1L, rs.getLong(1), "Exactly 1 ACTIVE enrollment must exist after rollback.");
                }
            }
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT COUNT(*) FROM enrollments WHERE student_id = ?"
            )) {
                stmt.setLong(1, studentAId);
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    assertEquals(1L, rs.getLong(1), "Baseline enrollment history count must remain 1 after rollback.");
                }
            }
            try (PreparedStatement stmt = fresh.prepareStatement(
                "SELECT COUNT(*) FROM audit_log WHERE user_id = ?"
            )) {
                stmt.setLong(1, absentUserId);
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    assertEquals(0L, rs.getLong(1), "Zero audit_log entries must exist for absent user after rollback.");
                }
            }
        }
    }

    private long querySingleLong(String sql) throws SQLException {
        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    boolean cleanupAndVerifyTrackedFixtures(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Throwable primaryFailure) {
        System.out.println("------------------------------------------------------------------");
        System.out.println("Cleaning up tracked Phase 4 synthetic records in FK dependency order...");

        List<String> ownershipMismatches = new ArrayList<>();
        List<String> remaining = new ArrayList<>();

        try {
            // Phase A: Transactional deletion with ownership verification across all 5 tables
            try (Connection db = connectionSupplier.get()) {
                boolean originalAutoCommit = db.getAutoCommit();
                boolean commitAttempted = false;
                boolean transactionResolved = false;
                Throwable cleanupErr = null;

                if (originalAutoCommit) {
                    db.setAutoCommit(false);
                }

                try {
                    // 1. Verify ownership of tracked PROMOTE audit_log rows BEFORE deleting
                    try (PreparedStatement checkAudit = db.prepareStatement(
                            "SELECT user_id, action_type, table_name, record_id FROM audit_log WHERE log_id = ?");
                         PreparedStatement delAudit = db.prepareStatement(
                            "DELETE FROM audit_log WHERE log_id = ? AND record_id = ? AND user_id = ? "
                                + "AND action_type = 'PROMOTE' AND table_name = 'ENROLLMENTS'")) {
                        for (TrackedAuditLog log : trackedAuditLogs) {
                            checkAudit.setLong(1, log.logId());
                            try (ResultSet rs = checkAudit.executeQuery()) {
                                if (!rs.next()) {
                                    continue;
                                }
                                long actualUserId = rs.getLong("user_id");
                                String actualAction = normalizeUpper(rs.getString("action_type"));
                                String actualTable = normalizeUpper(rs.getString("table_name"));
                                long actualRecordId = rs.getLong("record_id");
                                if (actualUserId != log.userId()
                                        || actualRecordId != log.recordId()
                                        || !"PROMOTE".equals(actualAction)
                                        || !"ENROLLMENTS".equals(actualTable)) {
                                    ownershipMismatches.add("audit_log:" + log.logId()
                                        + " (expected userId=" + log.userId() + ", recordId=" + log.recordId()
                                        + "; actual userId=" + actualUserId + ", action=" + actualAction
                                        + ", table=" + actualTable + ", recordId=" + actualRecordId + ")");
                                    continue;
                                }
                            }
                            delAudit.setLong(1, log.logId());
                            delAudit.setLong(2, log.recordId());
                            delAudit.setLong(3, log.userId());
                            delAudit.executeUpdate();
                        }
                    }

                    // 2. Delete tracked enrollments matching BOTH enrollment_id AND student_id
                    try (PreparedStatement delEnr = db.prepareStatement(
                        "DELETE FROM enrollments WHERE enrollment_id = ? AND student_id = ?"
                    )) {
                        for (TrackedEnrollment enr : trackedEnrollments) {
                            delEnr.setLong(1, enr.enrollmentId());
                            delEnr.setLong(2, enr.studentId());
                            delEnr.executeUpdate();
                        }
                    }

                    // 3. Verify student ownership before deleting by (student_id, register_number)
                    try (PreparedStatement checkStu = db.prepareStatement(
                            "SELECT register_number FROM students WHERE student_id = ?");
                         PreparedStatement delStu = db.prepareStatement(
                            "DELETE FROM students WHERE student_id = ? AND UPPER(register_number) = ?")) {
                        for (Map.Entry<Long, String> entry : trackedStudents.entrySet()) {
                            long studentId = entry.getKey();
                            String expectedReg = entry.getValue();
                            checkStu.setLong(1, studentId);
                            try (ResultSet rs = checkStu.executeQuery()) {
                                if (!rs.next()) {
                                    continue;
                                }
                                String actual = normalizeUpper(rs.getString("register_number"));
                                if (!expectedReg.equals(actual)) {
                                    ownershipMismatches.add("studentId=" + studentId + " (expected=" + expectedReg + ", actual=" + actual + ")");
                                    continue;
                                }
                            }
                            delStu.setLong(1, studentId);
                            delStu.setString(2, expectedReg);
                            delStu.executeUpdate();
                        }
                    }

                    // 4. Verify semester ownership before deleting by (semester_id, semester_number, academic_year, term)
                    try (PreparedStatement checkSem = db.prepareStatement(
                            "SELECT semester_number, academic_year, term FROM semesters WHERE semester_id = ?");
                         PreparedStatement delSem = db.prepareStatement(
                            "DELETE FROM semesters WHERE semester_id = ? AND semester_number = ? "
                                + "AND academic_year = ? AND UPPER(term) = ?")) {
                        for (Map.Entry<Long, TrackedSemester> entry : trackedSemesters.entrySet()) {
                            long semId = entry.getKey();
                            TrackedSemester expected = entry.getValue();
                            checkSem.setLong(1, semId);
                            try (ResultSet rs = checkSem.executeQuery()) {
                                if (!rs.next()) {
                                    continue;
                                }
                                int actualNum = rs.getInt("semester_number");
                                String actualYear = rs.getString("academic_year") == null ? "" : rs.getString("academic_year").strip();
                                String actualTerm = normalizeUpper(rs.getString("term"));
                                if (actualNum != expected.semesterNumber()
                                        || !expected.academicYear().equals(actualYear)
                                        || !expected.term().equals(actualTerm)) {
                                    ownershipMismatches.add("semesterId=" + semId + " (expected=" + expected
                                        + ", actual=" + actualNum + "/" + actualYear + "/" + actualTerm + ")");
                                    continue;
                                }
                            }
                            delSem.setLong(1, semId);
                            delSem.setInt(2, expected.semesterNumber());
                            delSem.setString(3, expected.academicYear());
                            delSem.setString(4, expected.term());
                            delSem.executeUpdate();
                        }
                    }

                    // 5. Verify department ownership before deleting by (department_id, department_code)
                    try (PreparedStatement checkDept = db.prepareStatement(
                            "SELECT department_code FROM departments WHERE department_id = ?");
                         PreparedStatement delDept = db.prepareStatement(
                            "DELETE FROM departments WHERE department_id = ? AND UPPER(department_code) = ?")) {
                        for (Map.Entry<Long, String> entry : trackedDepartments.entrySet()) {
                            long deptId = entry.getKey();
                            String expectedCode = entry.getValue();
                            checkDept.setLong(1, deptId);
                            try (ResultSet rs = checkDept.executeQuery()) {
                                if (!rs.next()) {
                                    continue;
                                }
                                String actualCode = normalizeUpper(rs.getString("department_code"));
                                if (!expectedCode.equals(actualCode)) {
                                    ownershipMismatches.add("departmentId=" + deptId + " (expected=" + expectedCode + ", actual=" + actualCode + ")");
                                    continue;
                                }
                            }
                            delDept.setLong(1, deptId);
                            delDept.setString(2, expectedCode);
                            delDept.executeUpdate();
                        }
                    }

                    commitAttempted = true;
                    db.commit();
                    transactionResolved = true;
                } catch (SQLException | RuntimeException | Error ex) {
                    cleanupErr = ex;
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
                        restoreAutoCommitSafely(db, originalAutoCommit, cleanupErr);
                    }
                }
            }

            // Phase B: Fresh independent connection for post-cleanup verification & uncertain-write reconciliation
            try (Connection verifyConn = connectionSupplier.get()) {
                verifyNoneRemain(verifyConn, "SELECT log_id FROM audit_log WHERE log_id = ?",
                    trackedAuditLogs.stream().map(TrackedAuditLog::logId).toList(), "audit_log", remaining);
                verifyNoneRemain(verifyConn, "SELECT enrollment_id FROM enrollments WHERE enrollment_id = ?",
                    trackedEnrollments.stream().map(TrackedEnrollment::enrollmentId).toList(), "enrollments", remaining);
                verifyNoneRemain(verifyConn, "SELECT student_id FROM students WHERE student_id = ?",
                    List.copyOf(trackedStudents.keySet()), "students", remaining);
                verifyNoneRemain(verifyConn, "SELECT semester_id FROM semesters WHERE semester_id = ?",
                    List.copyOf(trackedSemesters.keySet()), "semesters", remaining);
                verifyNoneRemain(verifyConn, "SELECT department_id FROM departments WHERE department_id = ?",
                    List.copyOf(trackedDepartments.keySet()), "departments", remaining);

                // Reconcile current-run synthetic identifiers in case an uncertain write persisted without returning an ID
                reconcileRunStudents(verifyConn, remaining);
                reconcileRunSemesters(verifyConn, remaining);
                reconcileRunDepartments(verifyConn, remaining);
            }
        } catch (SQLException | RuntimeException cleanupEx) {
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(cleanupEx);
            }
            System.err.println("[FAIL] Cleanup error: " + cleanupEx.getMessage());
            System.err.println("Manual inspection required for current-run synthetic keys:");
            System.err.println("  Students: " + runRegisterNumbers + ", Semesters: " + runSemesterKeys + ", Departments: " + runDepartmentCodes);
            return false;
        }

        boolean clean = true;
        if (!ownershipMismatches.isEmpty()) {
            clean = false;
            System.err.println("[FAIL] Cleanup refused due to ownership mismatch (no unrelated rows deleted):");
            System.err.println("  Mismatches: " + ownershipMismatches);
        }
        if (!remaining.isEmpty()) {
            clean = false;
            System.err.println("[FAIL] Cleanup verification found remaining synthetic records:");
            System.err.println("  Remaining: " + remaining);
        }
        if (uncertainWriteOccurred) {
            clean = false;
            System.err.println("[FAIL] Uncertain transaction outcome occurred during run; manual inspection required.");
        }
        if (clean) {
            System.out.println("[PASS] Cleanup verified on fresh connection: 0 tracked Phase 4 synthetic records remain.");
        }
        return clean;
    }

    private void reconcileRunStudents(Connection db, List<String> remaining) throws SQLException {
        if (runRegisterNumbers.isEmpty()) {
            return;
        }
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT student_id, register_number FROM students WHERE UPPER(register_number) = ?"
        )) {
            for (String reg : runRegisterNumbers) {
                stmt.setString(1, reg);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        String desc = "students_by_reg:" + reg + "(id=" + rs.getLong("student_id") + ")";
                        if (!remaining.contains(desc)) {
                            remaining.add(desc);
                        }
                    }
                }
            }
        }
    }

    private void reconcileRunSemesters(Connection db, List<String> remaining) throws SQLException {
        if (runSemesterKeys.isEmpty()) {
            return;
        }
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT semester_id FROM semesters WHERE semester_number = ? AND academic_year = ? AND UPPER(term) = ?"
        )) {
            for (TrackedSemester key : runSemesterKeys) {
                stmt.setInt(1, key.semesterNumber());
                stmt.setString(2, key.academicYear());
                stmt.setString(3, key.term());
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        String desc = "semesters_by_key:" + key + "(id=" + rs.getLong("semester_id") + ")";
                        if (!remaining.contains(desc)) {
                            remaining.add(desc);
                        }
                    }
                }
            }
        }
    }

    private void reconcileRunDepartments(Connection db, List<String> remaining) throws SQLException {
        if (runDepartmentCodes.isEmpty()) {
            return;
        }
        try (PreparedStatement stmt = db.prepareStatement(
            "SELECT department_id FROM departments WHERE UPPER(department_code) = ?"
        )) {
            for (String code : runDepartmentCodes) {
                stmt.setString(1, code);
                try (ResultSet rs = stmt.executeQuery()) {
                    while (rs.next()) {
                        String desc = "departments_by_code:" + code + "(id=" + rs.getLong("department_id") + ")";
                        if (!remaining.contains(desc)) {
                            remaining.add(desc);
                        }
                    }
                }
            }
        }
    }

    private static void verifyNoneRemain(
            Connection db, String sql, List<Long> ids, String tableLabel, List<String> remaining)
            throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            for (Long id : ids) {
                stmt.setLong(1, id);
                try (ResultSet rs = stmt.executeQuery()) {
                    if (rs.next()) {
                        remaining.add(tableLabel + ":" + id);
                    }
                }
            }
        }
    }

    private boolean runCheck(String name, CheckAction action) {
        try {
            String detail = action.run();
            passed++;
            System.out.println("[PASS] " + name + " -> " + detail);
            return true;
        } catch (Throwable ex) {
            failed++;
            System.err.println("[FAIL] " + name + " -> " + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return false;
        }
    }

    private void printSummary() {
        System.out.println("==================================================================");
        System.out.println("Phase 4 Live Oracle Academic Summary: PASSED=" + passed + ", FAILED=" + failed);
        System.out.println("==================================================================");
    }

    private static String normalizeUpper(String val) {
        return val == null ? "" : val.strip().toUpperCase(Locale.ROOT);
    }

    private static <T extends Throwable> T expectThrows(
            Class<T> expectedType, ThrowingRunnable action, String failureMessage) {
        try {
            action.run();
        } catch (Throwable ex) {
            if (expectedType.isInstance(ex)) {
                return expectedType.cast(ex);
            }
            throw new AssertionError(
                failureMessage + " Expected " + expectedType.getSimpleName()
                    + " but got " + ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                ex
            );
        }
        throw new AssertionError(failureMessage + " Expected " + expectedType.getSimpleName() + " but nothing was thrown.");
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

    private static boolean rollbackSafely(Connection db, Throwable primary) {
        try {
            db.rollback();
            return true;
        } catch (SQLException | RuntimeException rbEx) {
            primary.addSuppressed(rbEx);
            return false;
        }
    }

    private static void invalidateConnectionSafely(Connection db, Throwable primary) {
        try {
            db.abort(Runnable::run);
        } catch (SQLException | RuntimeException abortEx) {
            primary.addSuppressed(abortEx);
        }
    }

    private static void restoreAutoCommitSafely(Connection db, boolean originalAutoCommit, Throwable primary) {
        try {
            if (db.getAutoCommit() != originalAutoCommit) {
                db.setAutoCommit(originalAutoCommit);
            }
        } catch (SQLException | RuntimeException restoreEx) {
            if (primary != null) {
                primary.addSuppressed(restoreEx);
            }
        }
    }

    @FunctionalInterface
    private interface CheckAction {
        String run() throws Exception;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    record DatabaseIdentity(String user, String currentSchema, String container) {
    }

    record TrackedEnrollment(long enrollmentId, long studentId) {
    }

    record TrackedAuditLog(long logId, long recordId, long userId) {
    }

    record TrackedSemester(int semesterNumber, String academicYear, String term) {
    }
}
