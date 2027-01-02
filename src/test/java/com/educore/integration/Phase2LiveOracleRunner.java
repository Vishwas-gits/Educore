package com.educore.integration;

import com.educore.DatabaseConnection;
import com.educore.exception.AuthenticationException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.model.Student;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Manual Phase 2 live Oracle integration test runner for Vijay's Oracle environment.
 *
 * <p>Intentionally excluded from default Maven Surefire offline test execution
 * (class name does not match *Test / Test* / *Tests / *TestCase and contains no @Test methods).
 * Uses real production services and a real Oracle JDBC connection with one shared UserSession.
 * Strictly read-only against database tables: does not create, update, or delete any records.
 */
public final class Phase2LiveOracleRunner {

    private static final String ENV_USER = "EDU_USER";
    private static final String ENV_EXPECTED_CONTAINER = "EDU_EXPECTED_CONTAINER";
    private static final String DEFAULT_EXPECTED_CONTAINER = "FREEPDB1";

    private static final String EXPECTED_REG_NO = "CSE001";
    private static final String EXPECTED_NAME = "Nila Demo";
    private static final String EXPECTED_DEPT = "CSE";
    private static final int EXPECTED_SEMESTER = 3;
    private static final String UNKNOWN_REG_NO = "ZZZ999999";

    private int passed;
    private int failed;

    private Phase2LiveOracleRunner() {
    }

    public static void main(String[] args) {
        Console console = System.console();
        if (console == null) {
            System.err.println(
                "Interactive console unavailable. Run Phase2LiveOracleRunner directly in "
                    + "PowerShell or Command Prompt using java -cp so password input stays hidden."
            );
            System.exit(1);
            return;
        }

        String adminUsername = null;
        char[] adminPassword = null;
        char[] wrongPassword = null;
        int exitCode = 1;

        try {
            System.out.println("============================================================");
            System.out.println("EduCore - Phase 2 Live Oracle Integration Runner (Read-Only)");
            System.out.println("============================================================");

            adminUsername = console.readLine("Existing EduCore ADMIN username: ");
            adminPassword = console.readPassword("Existing EduCore ADMIN password: ");

            if (adminUsername == null || adminUsername.isBlank()) {
                System.err.println("ERROR: Admin username is required.");
                exitCode = 1;
            } else if (adminPassword == null || adminPassword.length == 0) {
                System.err.println("ERROR: Admin password is required.");
                exitCode = 1;
            } else {
                wrongPassword = buildWrongPassword(adminPassword);
                Phase2LiveOracleRunner runner = new Phase2LiveOracleRunner();
                exitCode = runner.runAllChecks(adminUsername.strip(), adminPassword, wrongPassword);
            }
        } finally {
            PasswordHasher.clear(adminPassword);
            PasswordHasher.clear(wrongPassword);
        }

        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private int runAllChecks(String adminUsername, char[] adminPassword, char[] wrongPassword) {
        UserSession sharedSession = new UserSession();
        AuthService authService = new AuthService(sharedSession);
        StudentService studentService = new StudentService(sharedSession);
        String expectedNormalizedUser = adminUsername.toLowerCase(Locale.ROOT);

        // 1. Oracle database connectivity and identity validation (read-only DUAL query)
        boolean dbConnected = runCheck("1. Oracle database connectivity and identity validation", () -> {
            String configuredUser = System.getenv(ENV_USER);
            if (configuredUser == null || configuredUser.isBlank()) {
                throw new AssertionError("Configured EDU_USER environment variable is missing or blank.");
            }
            String expectedUser = configuredUser.strip().toUpperCase(Locale.ROOT);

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
                if (rawUser == null || rawUser.isBlank()) {
                    throw new AssertionError("Oracle USER identity was blank.");
                }
                if (rawContainer == null || rawContainer.isBlank()) {
                    throw new AssertionError("Oracle CON_NAME identity was blank.");
                }

                String actualUser = rawUser.strip().toUpperCase(Locale.ROOT);
                String actualContainer = rawContainer.strip().toUpperCase(Locale.ROOT);
                assertEquals(expectedUser, actualUser, "Connected Oracle USER does not match EDU_USER.");
                assertEquals(
                    expectedContainer,
                    actualContainer,
                    "Connected Oracle CON_NAME does not match expected container."
                );

                return "Verified Oracle identity USER=" + actualUser + ", CON_NAME=" + actualContainer;
            }
        });

        if (!dbConnected) {
            System.err.println();
            System.err.println("Aborting remaining checks because Oracle connectivity or identity validation failed.");
            printSummary();
            return 1;
        }

        // 2. Unauthenticated student search rejection
        runCheck("2. Unauthenticated student search rejection", () -> {
            assertTrue(!sharedSession.isAuthenticated(), "Session should start unauthenticated.");
            expectThrows(
                UnauthenticatedAccessException.class,
                () -> studentService.findByRegisterNumber(EXPECTED_REG_NO),
                "findByRegisterNumber should reject unauthenticated access."
            );
            expectThrows(
                UnauthenticatedAccessException.class,
                () -> studentService.search(EXPECTED_REG_NO),
                "search should reject unauthenticated access."
            );
            return "Rejected findByRegisterNumber and search with UnauthenticatedAccessException";
        });

        // 3. Invalid password rejection
        runCheck("3. Invalid password rejection", () -> {
            AuthenticationException ex = expectThrows(
                AuthenticationException.class,
                () -> authService.login(adminUsername, wrongPassword),
                "Invalid password must throw AuthenticationException."
            );
            assertEquals("Invalid username or password.", ex.getMessage(), "Generic auth message required.");
            assertTrue(!sharedSession.isAuthenticated(), "Session must remain unauthenticated after failed login.");
            return "Rejected invalid password with generic message";
        });

        // 4. Valid admin login
        runCheck("4. Valid admin login", () -> {
            User user = authService.login(adminUsername, adminPassword);
            assertTrue(user.userId() != null && user.userId() > 0, "Expected positive userId.");
            assertEquals(expectedNormalizedUser, user.username(), "Unexpected normalized username.");
            assertEquals(UserRole.ADMIN, user.role(), "Expected ADMIN role.");
            assertTrue(sharedSession.isAuthenticated(), "Shared session must be authenticated.");
            assertTrue(authService.getCurrentUser().isPresent(), "Current user must be present.");
            return "Authenticated userId=" + user.userId() + ", username=" + user.username() + ", role=" + user.role();
        });

        // 5. Successful authenticated student lookup (findByRegisterNumber)
        runCheck("5. Authenticated student lookup (findByRegisterNumber)", () -> {
            Optional<Student> found = studentService.findByRegisterNumber("  " + EXPECTED_REG_NO.toLowerCase(Locale.ROOT) + "  ");
            assertTrue(found.isPresent(), "Expected student " + EXPECTED_REG_NO + " to exist.");
            Student student = found.get();
            assertEquals(EXPECTED_REG_NO, student.registerNumber(), "Register number mismatch.");
            assertEquals(EXPECTED_NAME, student.studentName(), "Student name mismatch.");
            assertEquals(EXPECTED_DEPT, student.departmentCode(), "Department code mismatch.");
            assertEquals(EXPECTED_SEMESTER, student.currentSemesterNumber(), "Active semester mismatch.");
            return student.registerNumber() + " | " + student.studentName() + " | "
                + student.departmentCode() + " | " + student.currentSemesterLabel();
        });

        // 6. Search CSE001 and verify Nila Demo
        runCheck("6. Search CSE001 and verify Nila Demo", () -> {
            List<Student> matches = studentService.search(EXPECTED_REG_NO);
            assertTrue(!matches.isEmpty(), "Expected at least one match for " + EXPECTED_REG_NO + ".");
            Student student = matches.stream()
                .filter(s -> EXPECTED_REG_NO.equals(s.registerNumber()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Search results did not include " + EXPECTED_REG_NO + "."));
            assertEquals(EXPECTED_NAME, student.studentName(), "Expected student name " + EXPECTED_NAME + ".");
            assertEquals(EXPECTED_DEPT, student.departmentCode(), "Expected department " + EXPECTED_DEPT + ".");
            assertEquals(EXPECTED_SEMESTER, student.currentSemesterNumber(), "Expected semester " + EXPECTED_SEMESTER + ".");
            return "Matched " + matches.size() + " row(s): " + student.registerNumber() + " (" + student.studentName() + ")";
        });

        // 7. Student name-based search
        runCheck("7. Student name-based search", () -> {
            List<Student> matches = studentService.search("nila");
            assertTrue(!matches.isEmpty(), "Expected at least one match for partial name 'nila'.");
            boolean containsNila = matches.stream()
                .anyMatch(s -> EXPECTED_REG_NO.equals(s.registerNumber()) && EXPECTED_NAME.equals(s.studentName()));
            assertTrue(containsNila, "Name search for 'nila' did not include CSE001 / Nila Demo.");
            return "Matched " + matches.size() + " row(s) containing " + EXPECTED_REG_NO + " (" + EXPECTED_NAME + ")";
        });

        // 8. Unknown register number handling
        runCheck("8. Unknown register number handling", () -> {
            Optional<Student> lookupResult = studentService.findByRegisterNumber(UNKNOWN_REG_NO);
            assertTrue(lookupResult.isEmpty(), "Unknown register number should return Optional.empty().");
            List<Student> searchResult = studentService.search(UNKNOWN_REG_NO);
            assertTrue(searchResult.isEmpty(), "Unknown search keyword should return an empty list.");
            return "Returned Optional.empty() and empty list cleanly";
        });

        // 9. Failed re-login revokes previous session
        runCheck("9. Failed re-login revokes previous session", () -> {
            assertTrue(sharedSession.isAuthenticated(), "Precondition: session must be authenticated before re-login.");
            AuthenticationException ex = expectThrows(
                AuthenticationException.class,
                () -> authService.login(adminUsername, wrongPassword),
                "Failed re-login must throw AuthenticationException."
            );
            assertEquals("Invalid username or password.", ex.getMessage(), "Generic auth message required.");
            assertTrue(!sharedSession.isAuthenticated(), "Failed re-login must clear previous session.");
            expectThrows(
                UnauthenticatedAccessException.class,
                () -> studentService.search(EXPECTED_REG_NO),
                "StudentService must reject search immediately after failed re-login."
            );
            return "Prior session cleared and StudentService access revoked";
        });

        // 10. Successful logout
        runCheck("10. Successful logout", () -> {
            User reauthenticated = authService.login(adminUsername, adminPassword);
            assertTrue(sharedSession.isAuthenticated(), "Expected authenticated session before logout.");
            authService.logout();
            assertTrue(!sharedSession.isAuthenticated(), "Session must be unauthenticated after logout.");
            assertTrue(authService.getCurrentUser().isEmpty(), "Current user must be empty after logout.");
            return "Re-authenticated " + reauthenticated.username() + " and logged out cleanly";
        });

        // 11. Student search rejection after logout
        runCheck("11. Student search rejection after logout", () -> {
            expectThrows(
                UnauthenticatedAccessException.class,
                () -> studentService.findByRegisterNumber(EXPECTED_REG_NO),
                "findByRegisterNumber must fail after logout."
            );
            expectThrows(
                UnauthenticatedAccessException.class,
                () -> studentService.search(EXPECTED_REG_NO),
                "search must fail after logout."
            );
            return "Rejected protected lookups after logout";
        });

        // 12. Repeated logout
        runCheck("12. Repeated logout", () -> {
            authService.logout();
            assertTrue(!sharedSession.isAuthenticated(), "Session must remain unauthenticated on repeated logout.");
            assertTrue(authService.getCurrentUser().isEmpty(), "Current user must remain empty on repeated logout.");
            return "Repeated logout completed idempotently";
        });

        printSummary();
        return failed == 0 ? 0 : 1;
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
        System.out.println("============================================================");
        System.out.println(
            "Live Oracle Integration Summary: Total=" + total
                + ", Passed=" + passed
                + ", Failed=" + failed
        );
        System.out.println("============================================================");
    }

    private static char[] buildWrongPassword(char[] validPassword) {
        if (validPassword.length < AuthService.MAX_PASSWORD_LENGTH) {
            char[] wrong = Arrays.copyOf(validPassword, validPassword.length + 1);
            wrong[validPassword.length] = '!';
            return wrong;
        }
        char[] wrong = Arrays.copyOf(validPassword, validPassword.length);
        wrong[wrong.length - 1] = wrong[wrong.length - 1] == '!' ? '?' : '!';
        return wrong;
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

    @FunctionalInterface
    private interface CheckAction {
        String execute() throws Exception;
    }
}
