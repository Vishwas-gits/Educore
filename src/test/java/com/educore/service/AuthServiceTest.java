package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.StudentDao;
import com.educore.dao.UserDao;
import com.educore.exception.AuthenticationException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AuthServiceTest {

    private PasswordHasher hasher;
    private InMemoryUserDao userDao;
    private UserSession session;
    private AuthService authService;
    private String adminStoredHash;
    private String staffStoredHash;

    @BeforeEach
    void setUp() {
        hasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);
        userDao = new InMemoryUserDao();
        session = new UserSession();
        authService = new AuthService(userDao, hasher, session);

        adminStoredHash = hasher.hash("AdminPass#2026".toCharArray());
        staffStoredHash = hasher.hash("StaffPass#2026".toCharArray());

        userDao.seed(new UserCredentials(new User(1L, "admin", UserRole.ADMIN), adminStoredHash));
        userDao.seed(new UserCredentials(new User(2L, "staff_user", UserRole.STAFF), staffStoredHash));
    }

    @Test
    void loginSucceedsForAdminAndStaffAndPopulatesSafeSession() {
        User loggedIn = authService.login("  ADMIN  ", "AdminPass#2026".toCharArray());

        assertEquals(1L, loggedIn.userId());
        assertEquals("admin", loggedIn.username());
        assertEquals(UserRole.ADMIN, loggedIn.role());
        assertTrue(authService.isAuthenticated());
        assertEquals(Optional.of(loggedIn), authService.getCurrentUser());
        assertEquals(loggedIn, authService.requireAuthenticatedUser());

        // Ensure neither User nor UserSession exposes password or hash
        assertFalse(loggedIn.toString().contains("AdminPass#2026"));
        assertFalse(loggedIn.toString().contains(adminStoredHash));
        assertFalse(session.toString().contains("AdminPass#2026"));
        assertFalse(session.toString().contains(adminStoredHash));

        // Verify STAFF role also authenticates cleanly
        User staff = authService.login("staff_user", "StaffPass#2026".toCharArray());
        assertEquals(UserRole.STAFF, staff.role());
        assertEquals(2L, staff.userId());
    }

    @Test
    void loginRejectsNullEmptyAndWhitespaceInputsWithValidationException() {
        assertThrows(ValidationException.class, () -> authService.login(null, "AdminPass#2026".toCharArray()));
        assertThrows(ValidationException.class, () -> authService.login("", "AdminPass#2026".toCharArray()));
        assertThrows(ValidationException.class, () -> authService.login("   ", "AdminPass#2026".toCharArray()));
        assertThrows(ValidationException.class, () -> authService.login("a".repeat(61), "AdminPass#2026".toCharArray()));

        assertThrows(ValidationException.class, () -> authService.login("admin", null));
        assertThrows(ValidationException.class, () -> authService.login("admin", new char[0]));
        assertThrows(ValidationException.class, () -> authService.login("admin", "   ".toCharArray()));
        assertThrows(ValidationException.class, () -> authService.login("admin", "x".repeat(129).toCharArray()));

        assertFalse(authService.isAuthenticated());
    }

    @Test
    void invalidUsernameAndInvalidPasswordReturnSameGenericMessage() {
        AuthenticationException unknownUser = assertThrows(
            AuthenticationException.class,
            () -> authService.login("unknown_user", "AdminPass#2026".toCharArray())
        );

        AuthenticationException wrongPassword = assertThrows(
            AuthenticationException.class,
            () -> authService.login("admin", "WrongPassword!".toCharArray())
        );

        assertEquals("Invalid username or password.", unknownUser.getMessage());
        assertEquals(unknownUser.getMessage(), wrongPassword.getMessage());
        assertFalse(authService.isAuthenticated());
        assertTrue(authService.getCurrentUser().isEmpty());
    }

    @Test
    void databaseFailureIsDistinguishedFromInvalidLoginAndPreservesCause() {
        SQLException rootCause = new SQLException("ORA-12541: TNS:no listener", "08006", 12541);
        userDao.failWith(rootCause);

        DataAccessException ex = assertThrows(
            DataAccessException.class,
            () -> authService.login("admin", "AdminPass#2026".toCharArray())
        );

        assertSame(rootCause, ex.getCause());
        assertEquals(12541, ex.getVendorErrorCode());
        assertFalse(ex.getMessage().contains("SELECT"));
        assertFalse(ex.getMessage().contains("AdminPass#2026"));
        assertFalse(authService.isAuthenticated());
    }

    @Test
    void logoutClearsSessionAndBlocksProtectedOperations() {
        StubStudentDao studentDao = new StubStudentDao();
        StudentService studentService = new StudentService(studentDao, session);

        // Unauthenticated calls must be rejected before reaching StudentDao
        assertThrows(UnauthenticatedAccessException.class, () -> authService.requireAuthenticatedUser());
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.findByRegisterNumber("CSE001"));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search("Nila"));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search(null, 1L, 3));
        assertEquals(0, studentDao.callCount);

        // After login, protected StudentService operations succeed
        authService.login("admin", "AdminPass#2026".toCharArray());
        assertTrue(studentService.findByRegisterNumber("cse001").isPresent());
        assertEquals(1, studentService.search("Nila").size());
        assertEquals(1, studentService.search(null, 1L, 3).size());
        assertEquals(3, studentDao.callCount);

        // After logout, session is cleared and protected operations are rejected again
        authService.logout();
        assertFalse(authService.isAuthenticated());
        assertTrue(authService.getCurrentUser().isEmpty());
        assertThrows(UnauthenticatedAccessException.class, () -> authService.requireAuthenticatedUser());
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.findByRegisterNumber("CSE001"));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search("Nila"));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search(null, 1L, 3));
        assertEquals(3, studentDao.callCount);
    }

    @Test
    void userSessionMutationMethodsAreRestrictedFromPublicAccess() throws NoSuchMethodException {
        Method startMethod = UserSession.class.getDeclaredMethod("start", User.class);
        Method clearMethod = UserSession.class.getDeclaredMethod("clear");
        Method isAuthMethod = UserSession.class.getDeclaredMethod("isAuthenticated");
        Method currentUserMethod = UserSession.class.getDeclaredMethod("getCurrentUser");
        Method requireUserMethod = UserSession.class.getDeclaredMethod("requireAuthenticatedUser");

        assertFalse(Modifier.isPublic(startMethod.getModifiers()));
        assertFalse(Modifier.isPublic(clearMethod.getModifiers()));
        assertTrue(Modifier.isPublic(isAuthMethod.getModifiers()));
        assertTrue(Modifier.isPublic(currentUserMethod.getModifiers()));
        assertTrue(Modifier.isPublic(requireUserMethod.getModifiers()));
    }

    @Test
    void failedReloginClearsPreviouslyAuthenticatedSessionAndRevokesServiceAccess() {
        StubStudentDao studentDao = new StubStudentDao();
        StudentService studentService = new StudentService(studentDao, session);

        // Wrong password during re-login must revoke prior session
        authService.login("admin", "AdminPass#2026".toCharArray());
        assertTrue(authService.isAuthenticated());
        assertThrows(
            AuthenticationException.class,
            () -> authService.login("staff_user", "WrongPass!".toCharArray())
        );
        assertFalse(authService.isAuthenticated());
        assertTrue(authService.getCurrentUser().isEmpty());
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search("Nila"));

        // Invalid input during re-login must also clear prior session
        authService.login("admin", "AdminPass#2026".toCharArray());
        assertThrows(ValidationException.class, () -> authService.login("   ", "AdminPass#2026".toCharArray()));
        assertFalse(authService.isAuthenticated());

        // Database error during re-login must also clear prior session
        authService.login("admin", "AdminPass#2026".toCharArray());
        userDao.failWith(new SQLException("ORA-17002", "08006", 17002));
        assertThrows(DataAccessException.class, () -> authService.login("admin", "AdminPass#2026".toCharArray()));
        assertFalse(authService.isAuthenticated());
    }

    @Test
    void validReloginSwitchesUserCleanlyAndRepeatedLogoutIsIdempotent() {
        authService.login("admin", "AdminPass#2026".toCharArray());
        assertEquals("admin", authService.requireAuthenticatedUser().username());

        User switched = authService.login("staff_user", "StaffPass#2026".toCharArray());
        assertEquals("staff_user", switched.username());
        assertEquals(UserRole.STAFF, authService.requireAuthenticatedUser().role());

        authService.logout();
        authService.logout();
        authService.logout();
        assertFalse(authService.isAuthenticated());
        assertTrue(authService.getCurrentUser().isEmpty());
    }

    private static final class InMemoryUserDao extends UserDao {
        private final Map<String, UserCredentials> store = new HashMap<>();
        private SQLException failure;

        void seed(UserCredentials credentials) {
            store.put(credentials.getUser().username(), credentials);
        }

        void failWith(SQLException ex) {
            this.failure = ex;
        }

        @Override
        public Optional<UserCredentials> findByUsername(String username) throws SQLException {
            if (failure != null) {
                throw failure;
            }
            return Optional.ofNullable(store.get(username));
        }
    }

    private static final class StubStudentDao extends StudentDao {
        private static final Student SAMPLE = new Student(
            1L,
            "CSE001",
            "Nila Demo",
            "nila@example.org",
            null,
            null,
            1L,
            "CSE",
            "Computer Science and Engineering",
            "ACTIVE",
            3
        );

        int callCount;

        @Override
        public Optional<Student> findByRegisterNumber(String registerNumber) {
            callCount++;
            return "CSE001".equals(registerNumber) ? Optional.of(SAMPLE) : Optional.empty();
        }

        @Override
        public List<Student> search(String keyword, Long departmentId, Integer activeSemester) {
            callCount++;
            return List.of(SAMPLE);
        }
    }
}
