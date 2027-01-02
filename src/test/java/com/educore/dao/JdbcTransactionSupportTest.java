package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class JdbcTransactionSupportTest {

    @Test
    void executeInNewTransactionCommitsRestoresAutoCommitAndClosesConnection() throws SQLException {
        TxConnectionSpy spy = new TxConnectionSpy();

        String result = JdbcTransactionSupport.executeInNewTransaction(spy::asConnection, db -> {
            assertFalse(db.getAutoCommit());
            return "OK";
        });

        assertEquals("OK", result);
        assertEquals(List.of("setAutoCommit(false)", "commit", "setAutoCommit(true)", "close"), spy.events);
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void executeInNewTransactionRefusesConnectionWithAlreadyActiveTransaction() {
        TxConnectionSpy spy = new TxConnectionSpy();
        spy.autoCommit = false;

        IllegalStateException ex = assertThrows(
            IllegalStateException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(spy::asConnection, db -> "NEVER")
        );

        assertTrue(ex.getMessage().contains("already-active transaction"));
        assertEquals(0, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(1, spy.closes);
    }

    @Test
    void executeInNewTransactionRollsBackCleanlyAndRestoresAutoCommitOnWorkFailure() {
        TxConnectionSpy spy = new TxConnectionSpy();
        SQLException workFailure = new SQLException("Constraint failed", "23000", 1);

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(spy::asConnection, db -> {
                throw workFailure;
            })
        );

        assertSame(workFailure, thrown);
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(List.of("setAutoCommit(false)", "rollback", "setAutoCommit(true)", "close"), spy.events);
        assertTrue(spy.autoCommit);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void executeInNewTransactionSkipsAutoCommitRestoreAndAbortsOnFailedRollback() {
        TxConnectionSpy spy = new TxConnectionSpy();
        SQLException workFailure = new SQLException("Insert failed", "72000", 1400);
        SQLException rollbackFailure = new SQLException("ORA-03114: not connected", "08003", 3114);
        spy.rollbackFailure = rollbackFailure;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(spy::asConnection, db -> {
                throw workFailure;
            })
        );

        assertSame(workFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(rollbackFailure, thrown.getSuppressed()[0]);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(List.of("setAutoCommit(false)", "rollback", "abort", "close"), spy.events);
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void executeInNewTransactionTreatsCommitFailureAsUncertainAndPreservesAllSuppressedCleanupErrors() {
        TxConnectionSpy spy = new TxConnectionSpy();
        SQLException commitFailure = new SQLException("ORA-03113: end-of-file", "08006", 3113);
        SQLException rollbackFailure = new SQLException("Rollback failed", "08003", 3114);
        SQLException abortFailure = new SQLException("Abort failed", "08006", 17002);
        SQLException closeFailure = new SQLException("Close failed", "08006", 17008);
        spy.commitFailure = commitFailure;
        spy.rollbackFailure = rollbackFailure;
        spy.abortFailure = abortFailure;
        spy.closeFailure = closeFailure;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(spy::asConnection, db -> "DATA")
        );

        assertSame(commitFailure, thrown);
        assertEquals(3, thrown.getSuppressed().length);
        assertSame(rollbackFailure, thrown.getSuppressed()[0]);
        assertSame(abortFailure, thrown.getSuppressed()[1]);
        assertSame(closeFailure, thrown.getSuppressed()[2]);
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);

        // Even when rollback does not throw after commit failure, outcome is uncertain -> abort, no setAutoCommit(true)
        TxConnectionSpy uncertainSpy = new TxConnectionSpy();
        uncertainSpy.commitFailure = new SQLException("Uncertain commit", "08006", 3113);
        assertThrows(
            SQLException.class,
            () -> JdbcTransactionSupport.executeInNewTransaction(uncertainSpy::asConnection, db -> "DATA")
        );
        assertFalse(uncertainSpy.autoCommit);
        assertFalse(uncertainSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, uncertainSpy.rollbacks);
        assertEquals(1, uncertainSpy.aborts);
        assertEquals(1, uncertainSpy.closes);
    }

    private static final class TxConnectionSpy {
        final List<String> events = new ArrayList<>();
        boolean autoCommit = true;
        SQLException commitFailure;
        SQLException rollbackFailure;
        SQLException abortFailure;
        SQLException closeFailure;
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
                        autoCommit = (Boolean) args[0];
                        events.add("setAutoCommit(" + autoCommit + ")");
                        yield null;
                    }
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
                        Executor exec = (Executor) args[0];
                        if (exec == null) {
                            throw new SQLException("Executor required.");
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
    }
}
