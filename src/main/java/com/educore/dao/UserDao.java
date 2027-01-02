package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ValidationException;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class UserDao {

    static final String LOCK_USERS_EXCLUSIVE_SQL = "LOCK TABLE users IN EXCLUSIVE MODE";

    private static final String FIND_BY_USERNAME_SQL = """
            SELECT user_id, username, password_hash, user_role
            FROM users
            WHERE LOWER(username) = ?
            """;

    private static final String EXISTS_BY_USERNAME_SQL = """
            SELECT 1
            FROM users
            WHERE LOWER(username) = ?
            """;

    private static final String EXISTS_BY_ROLE_SQL = """
            SELECT 1
            FROM users
            WHERE user_role = ?
            FETCH FIRST 1 ROWS ONLY
            """;

    private static final String INSERT_USER_SQL = """
            INSERT INTO users (username, password_hash, user_role)
            VALUES (?, ?, ?)
            """;

    public UserDao() {
    }

    public Optional<UserCredentials> findByUsername(String username) throws SQLException {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        String normalized = username.strip().toLowerCase(Locale.ROOT);

        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(FIND_BY_USERNAME_SQL)) {
            stmt.setString(1, normalized);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public boolean existsByUsername(String username) throws SQLException {
        if (username == null || username.isBlank()) {
            return false;
        }
        String normalized = username.strip().toLowerCase(Locale.ROOT);

        try (Connection db = DatabaseConnection.getConnection()) {
            return existsByUsername(db, normalized);
        }
    }

    public boolean existsByRole(UserRole role) throws SQLException {
        Objects.requireNonNull(role, "User role is required.");

        try (Connection db = DatabaseConnection.getConnection()) {
            return existsByRole(db, role);
        }
    }

    public User createUser(String username, String passwordHash, UserRole role) throws SQLException {
        String normalized = requireValidCreateInputs(username, passwordHash, role);

        try (Connection db = DatabaseConnection.getConnection()) {
            return insertUser(db, normalized, passwordHash, role);
        }
    }

    /**
     * Atomically creates the first ADMIN account inside a single serialized Oracle transaction.
     * Uses LOCK TABLE users IN EXCLUSIVE MODE to prevent phantom duplicate-admin inserts
     * under Oracle READ COMMITTED isolation without modifying the schema.
     */
    public User createInitialAdmin(String username, String passwordHash) throws SQLException {
        String normalized = requireValidCreateInputs(username, passwordHash, UserRole.ADMIN);
        return createInitialAdmin(DatabaseConnection::getConnection, normalized, passwordHash);
    }

    User createInitialAdmin(
            ConnectionSupplier connectionSupplier, String normalizedUsername, String passwordHash)
            throws SQLException {
        try (Connection db = connectionSupplier.get()) {
            return createInitialAdmin(db, normalizedUsername, passwordHash);
        }
    }

    User createInitialAdmin(Connection db, String normalizedUsername, String passwordHash) throws SQLException {
        boolean originalAutoCommit = db.getAutoCommit();
        boolean commitAttempted = false;
        boolean transactionResolved = false;
        Throwable primaryFailure = null;

        if (originalAutoCommit) {
            db.setAutoCommit(false);
        }

        try {
            try (Statement lockStmt = db.createStatement()) {
                lockStmt.execute(LOCK_USERS_EXCLUSIVE_SQL);
            }

            if (existsByRole(db, UserRole.ADMIN)) {
                throw new IllegalStateException(
                    "An administrator account already exists. Duplicate admin setup is not allowed."
                );
            }

            if (existsByUsername(db, normalizedUsername)) {
                throw new ValidationException("Username already exists.");
            }

            User created = insertUser(db, normalizedUsername, passwordHash, UserRole.ADMIN);
            commitAttempted = true;
            db.commit();
            transactionResolved = true;
            return created;
        } catch (SQLException | RuntimeException | Error ex) {
            primaryFailure = ex;
            boolean rollbackSucceeded = rollbackSafely(db, ex);
            if (rollbackSucceeded && !commitAttempted) {
                transactionResolved = true;
            } else {
                // Transaction outcome is unresolved or uncertain (rollback failed or commit failed):
                // never re-enable autoCommit; abort/invalidate the connection instead.
                invalidateConnectionSafely(db, ex);
            }
            throw ex;
        } finally {
            if (transactionResolved) {
                restoreAutoCommitSafely(db, originalAutoCommit, primaryFailure);
            }
        }
    }

    private static boolean existsByUsername(Connection db, String normalizedUsername) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_BY_USERNAME_SQL)) {
            stmt.setString(1, normalizedUsername);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean existsByRole(Connection db, UserRole role) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_BY_ROLE_SQL)) {
            stmt.setString(1, role.name());
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static User insertUser(Connection db, String normalizedUsername, String passwordHash, UserRole role)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_USER_SQL, new String[]{"user_id"})) {
            stmt.setString(1, normalizedUsername);
            stmt.setString(2, passwordHash);
            stmt.setString(3, role.name());

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted user row, but got " + insertedRows + ".");
            }

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated user_id.");
                }
                long userId = keys.getLong(1);
                if (keys.wasNull() || userId <= 0) {
                    throw new SQLException("Generated user_id is missing or invalid.");
                }
                return new User(userId, normalizedUsername, role);
            }
        }
    }

    private static String requireValidCreateInputs(String username, String passwordHash, UserRole role) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username is required.");
        }
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Password hash is required.");
        }
        Objects.requireNonNull(role, "User role is required.");
        return username.strip().toLowerCase(Locale.ROOT);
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

    @FunctionalInterface
    interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    static UserCredentials mapRow(ResultSet row) throws SQLException {
        long rawUserId = row.getLong("user_id");
        if (row.wasNull()) {
            throw new SQLException("Encountered null user_id in users table.");
        }
        String username = row.getString("username");
        String passwordHash = row.getString("password_hash");
        UserRole role = UserRole.fromDatabaseValue(row.getString("user_role"));
        return new UserCredentials(new User(rawUserId, username, role), passwordHash);
    }
}
