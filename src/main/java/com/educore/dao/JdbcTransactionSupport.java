package com.educore.dao;

import com.educore.DatabaseConnection;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/**
 * Shared single-connection JDBC transaction support for Phase 4 DAO classes.
 *
 * <p>Ownership contract: this helper opens and closes its own JDBC connection via a
 * {@link ConnectionSupplier}, refuses to commit if the supplied connection already has
 * {@code autoCommit == false} (protecting callers from committing unrelated transactions),
 * commits only after successful work, rolls back safely on failure, and aborts/invalidates
 * connections with failed rollbacks or uncertain commit outcomes without re-enabling autoCommit.
 */
public final class JdbcTransactionSupport {

    private JdbcTransactionSupport() {
    }

    @FunctionalInterface
    public interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    @FunctionalInterface
    public interface TransactionalWork<T> {
        T execute(Connection db) throws SQLException;
    }

    public static <T> T executeInNewTransaction(TransactionalWork<T> work) throws SQLException {
        return executeInNewTransaction(DatabaseConnection::getConnection, work);
    }

    public static <T> T executeInNewTransaction(
            ConnectionSupplier connectionSupplier, TransactionalWork<T> work) throws SQLException {
        Objects.requireNonNull(connectionSupplier, "ConnectionSupplier is required.");
        Objects.requireNonNull(work, "TransactionalWork is required.");

        try (Connection db = connectionSupplier.get()) {
            if (db == null) {
                throw new SQLException("ConnectionSupplier returned a null Connection.");
            }
            if (!db.getAutoCommit()) {
                throw new IllegalStateException(
                    "Refusing to manage transaction on a connection with an already-active transaction (autoCommit=false)."
                );
            }

            boolean commitAttempted = false;
            boolean transactionResolved = false;
            Throwable primaryFailure = null;

            db.setAutoCommit(false);

            try {
                T result = work.execute(db);
                commitAttempted = true;
                db.commit();
                transactionResolved = true;
                return result;
            } catch (SQLException | RuntimeException | Error ex) {
                primaryFailure = ex;
                boolean rollbackSucceeded = rollbackSafely(db, ex);
                if (rollbackSucceeded && !commitAttempted) {
                    transactionResolved = true;
                } else {
                    invalidateConnectionSafely(db, ex);
                }
                throw ex;
            } finally {
                if (transactionResolved) {
                    restoreAutoCommitSafely(db, primaryFailure);
                }
            }
        }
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

    private static void restoreAutoCommitSafely(Connection db, Throwable primaryFailure) {
        try {
            if (!db.getAutoCommit()) {
                db.setAutoCommit(true);
            }
        } catch (SQLException | RuntimeException restoreEx) {
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(restoreEx);
            }
        }
    }
}
