package com.educore.setup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.UserDao;
import com.educore.exception.ValidationException;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AdminInitializerTest {

    @Test
    void createsInitialAdminWithHashedPasswordAndBlocksDuplicateAdminCreation() {
        PasswordHasher hasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);
        RecordingUserDao userDao = new RecordingUserDao();
        AdminInitializer initializer = new AdminInitializer(userDao, hasher);

        char[] password = "InitAdmin#2026".toCharArray();
        char[] confirm = "InitAdmin#2026".toCharArray();

        User created = initializer.createInitialAdmin("  EduAdmin  ", password, confirm);

        assertEquals(1L, created.userId());
        assertEquals("eduadmin", created.username());
        assertEquals(UserRole.ADMIN, created.role());
        assertNotEquals("InitAdmin#2026", userDao.lastStoredHash);
        assertTrue(hasher.verify("InitAdmin#2026".toCharArray(), userDao.lastStoredHash));
        assertFalse(created.toString().contains("InitAdmin#2026"));
        assertFalse(created.toString().contains(userDao.lastStoredHash));

        // Second attempt must fail atomically to prevent accidental duplicate admin creation
        assertThrows(
            IllegalStateException.class,
            () -> initializer.createInitialAdmin(
                "second_admin",
                "AnotherPass#2026".toCharArray(),
                "AnotherPass#2026".toCharArray()
            )
        );
    }

    @Test
    void rejectsWeakOrMismatchedPasswordsAndBlankUsernames() {
        PasswordHasher hasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);
        RecordingUserDao userDao = new RecordingUserDao();
        AdminInitializer initializer = new AdminInitializer(userDao, hasher);

        assertThrows(
            ValidationException.class,
            () -> initializer.createInitialAdmin("   ", "LongPass#2026".toCharArray(), "LongPass#2026".toCharArray())
        );
        assertThrows(
            ValidationException.class,
            () -> initializer.createInitialAdmin("admin", "short".toCharArray(), "short".toCharArray())
        );
        assertThrows(
            ValidationException.class,
            () -> initializer.createInitialAdmin("admin", "LongPass#2026".toCharArray(), "Different#2026".toCharArray())
        );
        assertThrows(
            ValidationException.class,
            () -> initializer.createInitialAdmin("admin", "LongPass#2026".toCharArray(), null)
        );
    }

    @Test
    void runSetupAlwaysClearsPasswordBuffersOnSuccessAndOnFailures() {
        PasswordHasher hasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);
        RecordingUserDao userDao = new RecordingUserDao();
        AdminInitializer initializer = new AdminInitializer(userDao, hasher);

        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBuf, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBuf, true, StandardCharsets.UTF_8);

        // Success path clears buffers before returning exit code 0
        char[] okPassword = "InitAdmin#2026".toCharArray();
        char[] okConfirm = "InitAdmin#2026".toCharArray();
        int okCode = AdminInitializer.runSetup(() -> "admin", () -> okPassword, () -> okConfirm, initializer, out, err);
        assertEquals(0, okCode);
        assertArrayEquals(new char[okPassword.length], okPassword);
        assertArrayEquals(new char[okConfirm.length], okConfirm);

        // Duplicate-admin failure path clears buffers before returning exit code 1
        char[] dupPassword = "SecondAdmin#26".toCharArray();
        char[] dupConfirm = "SecondAdmin#26".toCharArray();
        int dupCode = AdminInitializer.runSetup(() -> "admin2", () -> dupPassword, () -> dupConfirm, initializer, out, err);
        assertEquals(1, dupCode);
        assertArrayEquals(new char[dupPassword.length], dupPassword);
        assertArrayEquals(new char[dupConfirm.length], dupConfirm);
        assertTrue(errBuf.toString(StandardCharsets.UTF_8).contains("already exists"));

        // Database error path clears buffers before returning exit code 1
        userDao.failure = new SQLException("ORA-12541", "08006", 12541);
        char[] dbPassword = "ThirdAdmin#26".toCharArray();
        char[] dbConfirm = "ThirdAdmin#26".toCharArray();
        int dbCode = AdminInitializer.runSetup(() -> "admin3", () -> dbPassword, () -> dbConfirm, initializer, out, err);
        assertEquals(1, dbCode);
        assertArrayEquals(new char[dbPassword.length], dbPassword);
        assertArrayEquals(new char[dbConfirm.length], dbConfirm);
    }

    private static final class RecordingUserDao extends UserDao {
        private final Map<String, UserCredentials> store = new HashMap<>();
        private long nextId = 1L;
        String lastStoredHash;
        SQLException failure;

        @Override
        public User createInitialAdmin(String username, String passwordHash) throws SQLException {
            if (failure != null) {
                throw failure;
            }
            boolean hasAdmin = store.values().stream().anyMatch(c -> c.getUser().role() == UserRole.ADMIN);
            if (hasAdmin) {
                throw new IllegalStateException(
                    "An administrator account already exists. Duplicate admin setup is not allowed."
                );
            }
            if (store.containsKey(username)) {
                throw new ValidationException("Username already exists.");
            }
            lastStoredHash = passwordHash;
            User user = new User(nextId++, username, UserRole.ADMIN);
            store.put(username, new UserCredentials(user, passwordHash));
            return user;
        }
    }
}
