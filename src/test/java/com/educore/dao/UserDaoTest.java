package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ValidationException;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class UserDaoTest {

    private static final String SAMPLE_HASH =
        "v1$PBKDF2WithHmacSHA256$100000$c2FsdHNhbHRzYWx0c2FsdA==$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g=";

    @Test
    void mapRowMapsAdminAndStaffAndRedactsPasswordHashInToString() throws SQLException {
        Map<String, Object> adminRow = new HashMap<>();
        adminRow.put("user_id", 1L);
        adminRow.put("username", "admin");
        adminRow.put("password_hash", SAMPLE_HASH);
        adminRow.put("user_role", "ADMIN");

        UserCredentials adminCreds = UserDao.mapRow(stubResultSet(adminRow));
        assertEquals(1L, adminCreds.getUser().userId());
        assertEquals("admin", adminCreds.getUser().username());
        assertEquals(UserRole.ADMIN, adminCreds.getUser().role());
        assertEquals(SAMPLE_HASH, adminCreds.getPasswordHash());
        assertFalse(adminCreds.toString().contains(SAMPLE_HASH));
        assertTrue(adminCreds.toString().contains("[REDACTED]"));
        assertFalse(adminCreds.getUser().toString().contains(SAMPLE_HASH));

        Map<String, Object> staffRow = new HashMap<>();
        staffRow.put("user_id", 2L);
        staffRow.put("username", "staff1");
        staffRow.put("password_hash", SAMPLE_HASH);
        staffRow.put("user_role", "STAFF");

        UserCredentials staffCreds = UserDao.mapRow(stubResultSet(staffRow));
        assertEquals(UserRole.STAFF, staffCreds.getUser().role());
    }

    @Test
    void userRoleRejectsUnsupportedRoleValues() {
        assertThrows(IllegalArgumentException.class, () -> UserRole.fromDatabaseValue("SUPERADMIN"));
        assertThrows(IllegalArgumentException.class, () -> UserRole.fromDatabaseValue(null));
        assertThrows(IllegalArgumentException.class, () -> UserRole.fromDatabaseValue("  "));
    }

    @Test
    void findByUsernameAndExistsByUsernameReturnEmptyOrFalseForBlankInput() throws SQLException {
        UserDao dao = new UserDao();
        assertTrue(dao.findByUsername(null).isEmpty());
        assertTrue(dao.findByUsername("   ").isEmpty());
        assertFalse(dao.existsByUsername(null));
        assertFalse(dao.existsByUsername("   "));
    }

    @Test
    void createInitialAdminSerializesInSingleTransactionAndCommits() throws SQLException {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.generatedUserId = 42L;

        User created = dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH);

        assertEquals(42L, created.userId());
        assertEquals("admin", created.username());
        assertEquals(UserRole.ADMIN, created.role());
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "INSERT", "commit", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertEquals(UserDao.LOCK_USERS_EXCLUSIVE_SQL, spy.executedLockSql);
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminRollsBackWithoutInsertWhenAdminAlreadyExists() throws SQLException {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.adminExists = true;

        assertThrows(
            IllegalStateException.class,
            () -> dao.createInitialAdmin(spy.asConnection(), "admin2", SAMPLE_HASH)
        );

        assertEquals(List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "rollback", "setAutoCommit(true)"), spy.events);
        assertTrue(spy.autoCommit);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
    }

    @Test
    void createInitialAdminRollsBackWhenUsernameExists() throws SQLException {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.usernameExists = true;

        assertThrows(
            ValidationException.class,
            () -> dao.createInitialAdmin(spy.asConnection(), "existing", SAMPLE_HASH)
        );

        assertEquals(List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "rollback", "setAutoCommit(true)"), spy.events);
        assertTrue(spy.autoCommit);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
    }

    @Test
    void createInitialAdminRollsBackWhenGeneratedKeyRetrievalFails() throws SQLException {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.generatedUserId = null;

        SQLException ex = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy.asConnection(), "admin", SAMPLE_HASH)
        );

        assertTrue(ex.getMessage().contains("generated user_id"));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "INSERT", "rollback", "setAutoCommit(true)"),
            spy.events
        );
        assertTrue(spy.autoCommit);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
    }

    @Test
    void createInitialAdminRollsBackWhenInsertFailsAndPreservesOriginalSqlException() throws SQLException {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        SQLException insertError = new SQLException("ORA-00001: unique constraint violated", "23000", 1);
        spy.insertFailure = insertError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertSame(insertError, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "INSERT", "rollback", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertTrue(spy.autoCommit);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminDoesNotRestoreAutoCommitAndAbortsConnectionWhenGeneratedKeyAndRollbackFail() {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.generatedUserId = null;
        SQLException rollbackError = new SQLException("ORA-03114: not connected to ORACLE", "08003", 3114);
        spy.rollbackFailure = rollbackError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertTrue(thrown.getMessage().contains("generated user_id"));
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(rollbackError, thrown.getSuppressed()[0]);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "INSERT", "rollback", "abort", "close"),
            spy.events
        );
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminDoesNotRestoreAutoCommitAndAbortsConnectionWhenCommitAndRollbackFail() {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.generatedUserId = 99L;
        SQLException commitError = new SQLException("ORA-03113: end-of-file on communication channel", "08006", 3113);
        SQLException rollbackError = new SQLException("ORA-03114: not connected to ORACLE", "08003", 3114);
        spy.commitFailure = commitError;
        spy.rollbackFailure = rollbackError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertSame(commitError, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(rollbackError, thrown.getSuppressed()[0]);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK", "EXISTS_ROLE", "EXISTS_USERNAME", "INSERT", "commit", "rollback", "abort", "close"),
            spy.events
        );
        assertEquals(1, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminAbortsUncertainConnectionAfterCommitFailureEvenIfRollbackDoesNotThrow() {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        spy.generatedUserId = 100L;
        SQLException commitError = new SQLException("Commit outcome unknown", "08006", 3113);
        spy.commitFailure = commitError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertSame(commitError, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(1, spy.rollbacks);
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminPreservesOriginalExceptionWhenRollbackAbortAndCloseAllFail() {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        SQLException insertError = new SQLException("ORA-01653: unable to extend table", "72000", 1653);
        SQLException rollbackError = new SQLException("Rollback failed", "08003", 3114);
        SQLException abortError = new SQLException("Abort failed", "08006", 17002);
        SQLException closeError = new SQLException("Close failed", "08006", 17008);
        spy.insertFailure = insertError;
        spy.rollbackFailure = rollbackError;
        spy.abortFailure = abortError;
        spy.closeFailure = closeError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertSame(insertError, thrown);
        Throwable[] suppressed = thrown.getSuppressed();
        assertEquals(3, suppressed.length);
        assertSame(rollbackError, suppressed[0]);
        assertSame(abortError, suppressed[1]);
        assertSame(closeError, suppressed[2]);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(1, spy.rollbacks);
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createInitialAdminPreservesOriginalExceptionWhenAutoCommitRestoreFailsAfterCleanRollback() {
        UserDao dao = new UserDao();
        TxSpy spy = new TxSpy();
        SQLException insertError = new SQLException("Insert failed", "72000", 1400);
        SQLException restoreError = new SQLException("Restore autoCommit failed", "08006", 17002);
        spy.insertFailure = insertError;
        spy.restoreAutoCommitFailure = restoreError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> dao.createInitialAdmin(spy::asConnection, "admin", SAMPLE_HASH)
        );

        assertSame(insertError, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(restoreError, thrown.getSuppressed()[0]);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    private static ResultSet stubResultSet(Map<String, Object> columns) {
        final boolean[] lastWasNull = {false};

        return (ResultSet) Proxy.newProxyInstance(
            ResultSet.class.getClassLoader(),
            new Class<?>[]{ResultSet.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if ("wasNull".equals(name)) {
                    return lastWasNull[0];
                }
                if ("getString".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? null : val.toString();
                }
                if ("getLong".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? 0L : ((Number) val).longValue();
                }
                if ("close".equals(name)) {
                    return null;
                }
                throw new UnsupportedOperationException("Unexpected ResultSet method: " + name);
            }
        );
    }

    private static final class TxSpy {
        final List<String> events = new ArrayList<>();
        boolean autoCommit = true;
        boolean adminExists;
        boolean usernameExists;
        Long generatedUserId;
        SQLException insertFailure;
        SQLException commitFailure;
        SQLException rollbackFailure;
        SQLException abortFailure;
        SQLException closeFailure;
        SQLException restoreAutoCommitFailure;
        String executedLockSql;
        int commits;
        int rollbacks;
        int aborts;
        int closes;

        Connection asConnection() {
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAutoCommit" -> autoCommit;
                    case "setAutoCommit" -> {
                        boolean target = (Boolean) args[0];
                        if (target && restoreAutoCommitFailure != null) {
                            events.add("setAutoCommit(true)");
                            throw restoreAutoCommitFailure;
                        }
                        autoCommit = target;
                        events.add("setAutoCommit(" + autoCommit + ")");
                        yield null;
                    }
                    case "createStatement" -> createLockStatement();
                    case "prepareStatement" -> createPreparedStatement((String) args[0]);
                    case "commit" -> {
                        commits++;
                        events.add("commit");
                        if (commitFailure != null) {
                            throw commitFailure;
                        }
                        yield null;
                    }
                    case "rollback" -> {
                        rollbacks++;
                        events.add("rollback");
                        if (rollbackFailure != null) {
                            throw rollbackFailure;
                        }
                        yield null;
                    }
                    case "abort" -> {
                        Executor executor = (Executor) args[0];
                        if (executor == null) {
                            throw new SQLException("Executor is required for abort.");
                        }
                        aborts++;
                        events.add("abort");
                        if (abortFailure != null) {
                            throw abortFailure;
                        }
                        yield null;
                    }
                    case "close" -> {
                        closes++;
                        events.add("close");
                        if (closeFailure != null) {
                            throw closeFailure;
                        }
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private Statement createLockStatement() {
            return (Statement) Proxy.newProxyInstance(
                Statement.class.getClassLoader(),
                new Class<?>[]{Statement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "execute" -> {
                        executedLockSql = (String) args[0];
                        events.add("LOCK");
                        yield false;
                    }
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected Statement method: " + method.getName());
                }
            );
        }

        private PreparedStatement createPreparedStatement(String sql) {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setString", "close" -> null;
                    case "executeQuery" -> {
                        if (sql.contains("user_role")) {
                            events.add("EXISTS_ROLE");
                            yield singleBooleanRowResultSet(adminExists);
                        }
                        events.add("EXISTS_USERNAME");
                        yield singleBooleanRowResultSet(usernameExists);
                    }
                    case "executeUpdate" -> {
                        events.add("INSERT");
                        if (insertFailure != null) {
                            throw insertFailure;
                        }
                        yield 1;
                    }
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedUserId);
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private static ResultSet singleBooleanRowResultSet(boolean hasRow) {
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> hasRow;
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }

        private static ResultSet generatedKeyResultSet(Long key) {
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> key != null;
                    case "getLong" -> {
                        lastNull[0] = (key == null);
                        yield key == null ? 0L : key;
                    }
                    case "wasNull" -> lastNull[0];
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }
}
