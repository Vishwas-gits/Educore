package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class PromotionDaoTest {

    private static final LocalDateTime PROMO_TIME = LocalDateTime.of(2027, 1, 1, 18, 0, 0);

    @Test
    void promoteStudentCallsProcedureWithNumericParametersVerifiesOnSameConnectionAndCommits() throws SQLException {
        PromotionDao dao = new PromotionDao();
        long studentId = 10_000_000_001L;
        long targetSemesterId = 10_000_000_004L;
        long appUserId = 10_000_000_099L;
        long generatedEnrollmentId = 10_000_000_500L;

        PromotionTxSpy spy = new PromotionTxSpy();
        spy.activeRows = List.of(
            new Enrollment(
                generatedEnrollmentId, studentId, targetSemesterId, PROMO_TIME,
                EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD"
            )
        );

        Enrollment promoted = dao.promoteStudent(spy::asConnection, studentId, targetSemesterId, appUserId);

        assertEquals(generatedEnrollmentId, promoted.enrollmentId());
        assertEquals(studentId, promoted.studentId());
        assertEquals(targetSemesterId, promoted.semesterId());
        assertEquals(EnrollmentStatus.ACTIVE, promoted.status());
        assertEquals(4, promoted.semesterNumber());

        assertEquals("{ call PROMOTE_STUDENT_SEMESTER(?, ?, ?) }", spy.callableSql);
        assertEquals(studentId, spy.boundCallLongs.get(1));
        assertEquals(targetSemesterId, spy.boundCallLongs.get(2));
        assertEquals(appUserId, spy.boundCallLongs.get(3));
        assertEquals(3, spy.boundCallLongs.size());

        // Single connection, no duplicate Java-side DML/audit inserts, verified before commit
        assertEquals(1, spy.connectionsOpened);
        assertEquals(1, spy.callExecutes);
        assertEquals(0, spy.executeUpdates);
        assertEquals(1, spy.callableCloses);
        assertEquals(1, spy.preparedCloses);
        assertEquals(1, spy.resultSetCloses);
        assertEquals(1, spy.connectionCloses);
        assertEquals(
            List.of("setAutoCommit(false)", "CALL_PROCEDURE", "FIND_ACTIVE", "commit", "setAutoCommit(true)", "close"),
            spy.events
        );
    }

    @Test
    void promoteStudentRejectsInvalidIdsBeforeOpeningConnection() {
        PromotionDao dao = new PromotionDao();
        PromotionTxSpy spy = new PromotionTxSpy();

        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, null, 4L, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 0L, 4L, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, -1L, 4L, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, null, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, 0L, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, -2L, 1L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, 4L, null));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, 4L, 0L));
        assertThrows(ValidationException.class, () -> dao.promoteStudent(spy::asConnection, 1L, 4L, -3L));

        assertEquals(0, spy.connectionsOpened);
    }

    @Test
    void promoteStudentRollsBackWhenProcedureThrowsSqlException() {
        PromotionDao dao = new PromotionDao();
        PromotionTxSpy spy = new PromotionTxSpy();
        SQLException procFailure = new SQLException("ORA-20008: Invalid application user_id", "72000", 20008);
        spy.callFailure = procFailure;

        SQLException thrown = assertThrows(
            SQLException.class, () -> dao.promoteStudent(spy::asConnection, 1001L, 1004L, 999999L)
        );
        assertSame(procFailure, thrown);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertFalse(spy.events.contains("FIND_ACTIVE"));
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.callableCloses);
        assertEquals(1, spy.connectionCloses);
    }

    @Test
    void promoteStudentRollsBackOnPostProcedureVerificationFailures() {
        PromotionDao dao = new PromotionDao();

        // 1. Missing resulting active enrollment
        PromotionTxSpy missingSpy = new PromotionTxSpy();
        missingSpy.activeRows = List.of();
        SQLException missingEx = assertThrows(
            SQLException.class, () -> dao.promoteStudent(missingSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertTrue(missingEx.getMessage().contains("could not be retrieved"));
        assertEquals(0, missingSpy.commits);
        assertEquals(1, missingSpy.rollbacks);

        // 2. Multiple active enrollments returned
        PromotionTxSpy multiSpy = new PromotionTxSpy();
        multiSpy.activeRows = List.of(
            new Enrollment(501L, 1001L, 1004L, PROMO_TIME, EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD"),
            new Enrollment(502L, 1001L, 1004L, PROMO_TIME, EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD")
        );
        SQLException multiEx = assertThrows(
            SQLException.class, () -> dao.promoteStudent(multiSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertTrue(multiEx.getMessage().contains("multiple"));
        assertEquals(0, multiSpy.commits);
        assertEquals(1, multiSpy.rollbacks);

        // 3. Mismatched target semester ID
        PromotionTxSpy wrongSemSpy = new PromotionTxSpy();
        wrongSemSpy.activeRows = List.of(
            new Enrollment(501L, 1001L, 1003L, PROMO_TIME, EnrollmentStatus.ACTIVE, 3, "2026-2027", "ODD")
        );
        SQLException wrongSemEx = assertThrows(
            SQLException.class, () -> dao.promoteStudent(wrongSemSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertTrue(wrongSemEx.getMessage().contains("target semester"));
        assertEquals(0, wrongSemSpy.commits);
        assertEquals(1, wrongSemSpy.rollbacks);

        // 4. Mismatched student ID
        PromotionTxSpy wrongStuSpy = new PromotionTxSpy();
        wrongStuSpy.activeRows = List.of(
            new Enrollment(501L, 9999L, 1004L, PROMO_TIME, EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD")
        );
        SQLException wrongStuEx = assertThrows(
            SQLException.class, () -> dao.promoteStudent(wrongStuSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertTrue(wrongStuEx.getMessage().contains("requested student"));
        assertEquals(0, wrongStuSpy.commits);
        assertEquals(1, wrongStuSpy.rollbacks);

        // 5. Incorrect enrollment status (COMPLETED instead of ACTIVE)
        PromotionTxSpy wrongStatusSpy = new PromotionTxSpy();
        wrongStatusSpy.activeRows = List.of(
            new Enrollment(501L, 1001L, 1004L, PROMO_TIME, EnrollmentStatus.COMPLETED, 4, "2026-2027", "ODD")
        );
        SQLException wrongStatusEx = assertThrows(
            SQLException.class, () -> dao.promoteStudent(wrongStatusSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertTrue(wrongStatusEx.getMessage().contains("ACTIVE"));
        assertEquals(0, wrongStatusSpy.commits);
        assertEquals(1, wrongStatusSpy.rollbacks);
    }

    @Test
    void promoteStudentHandlesFailedRollbackAndUncertainCommitSafely() {
        PromotionDao dao = new PromotionDao();

        // 1. Procedure fails AND rollback fails -> original preserved, rollback suppressed, aborted, autoCommit NOT restored
        PromotionTxSpy failedRollbackSpy = new PromotionTxSpy();
        SQLException procErr = new SQLException("ORA-20006: invalid transition", "72000", 20006);
        SQLException rollbackErr = new SQLException("Connection lost during rollback");
        failedRollbackSpy.callFailure = procErr;
        failedRollbackSpy.rollbackFailure = rollbackErr;

        SQLException thrown1 = assertThrows(
            SQLException.class, () -> dao.promoteStudent(failedRollbackSpy::asConnection, 1001L, 1007L, 1L)
        );
        assertSame(procErr, thrown1);
        assertEquals(1, thrown1.getSuppressed().length);
        assertSame(rollbackErr, thrown1.getSuppressed()[0]);
        assertEquals(1, failedRollbackSpy.aborts);
        assertFalse(failedRollbackSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, failedRollbackSpy.connectionCloses);

        // 2. Uncertain commit failure -> aborted, autoCommit NOT restored, never retried automatically
        PromotionTxSpy uncertainCommitSpy = new PromotionTxSpy();
        uncertainCommitSpy.activeRows = List.of(
            new Enrollment(501L, 1001L, 1004L, PROMO_TIME, EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD")
        );
        SQLException commitErr = new SQLException("ORA-17002: IO Error during commit", "08006", 17002);
        uncertainCommitSpy.commitFailure = commitErr;

        SQLException thrown2 = assertThrows(
            SQLException.class, () -> dao.promoteStudent(uncertainCommitSpy::asConnection, 1001L, 1004L, 1L)
        );
        assertSame(commitErr, thrown2);
        assertEquals(1, uncertainCommitSpy.callExecutes);
        assertEquals(1, uncertainCommitSpy.aborts);
        assertFalse(uncertainCommitSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, uncertainCommitSpy.connectionCloses);
    }

    private static final class PromotionTxSpy {
        final List<String> events = new ArrayList<>();
        final Map<Integer, Long> boundCallLongs = new HashMap<>();
        boolean autoCommit = true;
        String callableSql;
        List<Enrollment> activeRows = List.of();
        SQLException callFailure;
        SQLException commitFailure;
        SQLException rollbackFailure;
        int connectionsOpened;
        int callExecutes;
        int executeUpdates;
        int commits;
        int rollbacks;
        int aborts;
        int callableCloses;
        int preparedCloses;
        int resultSetCloses;
        int connectionCloses;

        Connection asConnection() {
            connectionsOpened++;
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
                    case "prepareCall" -> {
                        callableSql = (String) args[0];
                        yield createCallableStatement();
                    }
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
                        Executor exec = (Executor) args[0];
                        if (exec == null) {
                            throw new SQLException("Executor required.");
                        }
                        aborts++;
                        events.add("abort");
                        yield null;
                    }
                    case "close" -> {
                        connectionCloses++;
                        events.add("close");
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private CallableStatement createCallableStatement() {
            return (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[]{CallableStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong" -> {
                        boundCallLongs.put((Integer) args[0], (Long) args[1]);
                        yield null;
                    }
                    case "execute" -> {
                        callExecutes++;
                        events.add("CALL_PROCEDURE");
                        if (callFailure != null) {
                            throw callFailure;
                        }
                        yield false;
                    }
                    case "close" -> {
                        callableCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected CallableStatement method: " + method.getName());
                }
            );
        }

        private PreparedStatement createPreparedStatement(String sql) {
            if (sql.toUpperCase().contains("AUDIT_LOG")) {
                throw new AssertionError("PromotionDao must not perform duplicate Java-side audit_log SQL.");
            }
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong" -> null;
                    case "executeQuery" -> {
                        events.add("FIND_ACTIVE");
                        yield createEnrollmentResultSet(activeRows);
                    }
                    case "executeUpdate" -> {
                        executeUpdates++;
                        throw new AssertionError("PromotionDao must not execute direct DML updates.");
                    }
                    case "close" -> {
                        preparedCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createEnrollmentResultSet(List<Enrollment> rows) {
            final int[] index = {-1};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++index[0] < rows.size();
                    case "wasNull" -> lastNull[0];
                    case "getLong" -> {
                        Enrollment e = rows.get(index[0]);
                        String col = (String) args[0];
                        Long val = switch (col) {
                            case "enrollment_id" -> e.enrollmentId();
                            case "student_id" -> e.studentId();
                            case "semester_id" -> e.semesterId();
                            default -> throw new SQLException("Unexpected long column: " + col);
                        };
                        lastNull[0] = (val == null);
                        yield val == null ? 0L : val;
                    }
                    case "getInt" -> {
                        Enrollment e = rows.get(index[0]);
                        Integer val = e.semesterNumber();
                        lastNull[0] = (val == null);
                        yield val == null ? 0 : val;
                    }
                    case "getTimestamp" -> {
                        Enrollment e = rows.get(index[0]);
                        LocalDateTime dt = e.enrollmentDate();
                        lastNull[0] = (dt == null);
                        yield dt == null ? null : Timestamp.valueOf(dt);
                    }
                    case "getString" -> {
                        Enrollment e = rows.get(index[0]);
                        String col = (String) args[0];
                        String val = switch (col) {
                            case "status" -> e.status() == null ? null : e.status().name();
                            case "academic_year" -> e.academicYear();
                            case "term" -> e.term();
                            default -> throw new SQLException("Unexpected String column: " + col);
                        };
                        lastNull[0] = (val == null);
                        yield val;
                    }
                    case "close" -> {
                        resultSetCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }
}
