package com.educore.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.model.Student;
import com.educore.service.StudentService;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class Phase3LiveOracleCrudRunnerTest {

    @Test
    void generateRunTagProducesUniqueIdsWithinSchemaColumnLimits() {
        String tag1 = Phase3LiveOracleCrudRunner.generateRunTag();
        String tag2 = Phase3LiveOracleCrudRunner.generateRunTag();

        assertEquals(12, tag1.length());
        assertEquals(12, tag2.length());
        assertNotEquals(tag1, tag2);
        assertTrue(tag1.matches("[0-9A-F]{12}"));

        String reg = "T3A" + tag1;
        String email = "t3a.upd." + tag1.toLowerCase(Locale.ROOT) + "@verify.invalid";
        assertTrue(reg.length() <= StudentService.MAX_REGISTER_NUMBER_LENGTH);
        assertTrue(reg.getBytes(StandardCharsets.UTF_8).length <= StudentService.MAX_REGISTER_NUMBER_LENGTH);
        assertTrue(email.length() <= StudentService.MAX_EMAIL_LENGTH);
    }

    @Test
    void insertDisposableEnrollmentRollsBackOnMissingOrInvalidGeneratedKeyWithoutTracking() {
        Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
        RunnerTxSpy spy = new RunnerTxSpy();
        spy.generatedEnrollmentId = null;

        SQLException ex = assertThrows(
            SQLException.class,
            () -> runner.insertDisposableEnrollment(spy::asConnection, 1000L, 1L)
        );

        assertTrue(ex.getMessage().contains("enrollment_id"));
        assertTrue(runner.getTrackedEnrollments().isEmpty());
        assertFalse(runner.isUncertainWriteOccurred());
        assertEquals(List.of("setAutoCommit(false)", "INSERT_ENROLLMENT", "rollback", "setAutoCommit(true)", "close"), spy.events);
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
    }

    @Test
    void insertDisposableEnrollmentTracksBeforeCommitAndAbortsOnFailedCommitOrFailedRollback() {
        Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
        RunnerTxSpy spy = new RunnerTxSpy();
        spy.generatedEnrollmentId = 777L;
        SQLException commitError = new SQLException("ORA-03113: commit uncertain", "08006", 3113);
        SQLException rollbackError = new SQLException("ORA-03114: not connected", "08003", 3114);
        spy.commitFailure = commitError;
        spy.rollbackFailure = rollbackError;

        SQLException thrown = assertThrows(
            SQLException.class,
            () -> runner.insertDisposableEnrollment(spy::asConnection, 1000L, 1L)
        );

        assertSame(commitError, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(rollbackError, thrown.getSuppressed()[0]);
        assertTrue(runner.getTrackedEnrollments().contains(new Phase3LiveOracleCrudRunner.TrackedEnrollment(777L, 1000L)));
        assertTrue(runner.isUncertainWriteOccurred());
        assertFalse(spy.autoCommit);
        assertFalse(spy.events.contains("setAutoCommit(true)"));
        assertEquals(1, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void expectStudentCreationRejectedTracksUnexpectedlyCreatedStudentAndStillFailsTest() {
        Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
        Student unexpected = new Student(
            1500L, "T3XABCDEF123456", "Unexpected", "t3x@verify.invalid", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );

        AssertionError err = assertThrows(
            AssertionError.class,
            () -> runner.expectStudentCreationRejected(
                ConflictException.class,
                () -> unexpected,
                "Duplicate email must throw ConflictException."
            )
        );

        assertTrue(err.getMessage().contains("unexpectedly created studentId=1500"));
        assertEquals("T3XABCDEF123456", runner.getTrackedStudents().get(1500L));
    }

    @Test
    void cleanupRefusesToDeleteRecordWhenOwnershipDoesNotMatchAndReturnsFalse() {
        Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
        runner.trackStudent(1000L, "T3AABCDEF123456");

        RunnerTxSpy spy = new RunnerTxSpy();
        // Simulate DB row at student_id=1000 actually belonging to CSE001 (ownership mismatch!)
        spy.studentsById.put(1000L, "CSE001");

        boolean clean = runner.cleanupAndVerifyTrackedFixtures(spy::asConnection, null);

        assertFalse(clean);
        assertEquals("CSE001", spy.studentsById.get(1000L));
        assertEquals(0, spy.studentDeletesExecuted);
    }

    @Test
    void cleanupReturnsFalseWhenVerificationFindsRemainingSyntheticRecord() {
        Phase3LiveOracleCrudRunner runner = new Phase3LiveOracleCrudRunner();
        runner.trackStudent(1001L, "T3BABCDEF123456");

        RunnerTxSpy spy = new RunnerTxSpy();
        spy.studentsById.put(1001L, "T3BABCDEF123456");
        spy.ignoreDeletes = true; // Simulate DELETE not removing the row -> post-check must catch it

        boolean clean = runner.cleanupAndVerifyTrackedFixtures(spy::asConnection, null);

        assertFalse(clean);
        assertEquals(1, spy.studentDeletesExecuted);
        assertTrue(spy.studentsById.containsKey(1001L));
    }

    private static final class RunnerTxSpy {
        final List<String> events = new ArrayList<>();
        final Map<Long, String> studentsById = new HashMap<>();
        boolean autoCommit = true;
        boolean ignoreDeletes;
        Long generatedEnrollmentId;
        SQLException commitFailure;
        SQLException rollbackFailure;
        int commits;
        int rollbacks;
        int aborts;
        int closes;
        int studentDeletesExecuted;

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
                            throw new SQLException("Executor required");
                        }
                        aborts++;
                        events.add("abort");
                        yield null;
                    }
                    case "close" -> {
                        closes++;
                        events.add("close");
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createPreparedStatement(String sql) {
            final Map<Integer, Object> params = new HashMap<>();
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong", "setString" -> {
                        params.put((Integer) args[0], args[1]);
                        yield null;
                    }
                    case "executeUpdate" -> {
                        if (sql.startsWith("INSERT INTO enrollments")) {
                            events.add("INSERT_ENROLLMENT");
                            yield 1;
                        }
                        if (sql.startsWith("DELETE FROM students")) {
                            studentDeletesExecuted++;
                            Long id = (Long) params.get(1);
                            String reg = (String) params.get(2);
                            if (!ignoreDeletes && reg != null && reg.equalsIgnoreCase(studentsById.get(id))) {
                                studentsById.remove(id);
                                yield 1;
                            }
                            yield 0;
                        }
                        yield 0;
                    }
                    case "executeQuery" -> {
                        if (sql.contains("FROM students WHERE student_id = ?")) {
                            Long id = (Long) params.get(1);
                            String reg = studentsById.get(id);
                            yield studentRow(id, reg);
                        }
                        if (sql.contains("FROM students WHERE UPPER(register_number) = ?")) {
                            String targetReg = (String) params.get(1);
                            Long foundId = null;
                            String foundReg = null;
                            for (Map.Entry<Long, String> entry : studentsById.entrySet()) {
                                if (entry.getValue().equalsIgnoreCase(targetReg)) {
                                    foundId = entry.getKey();
                                    foundReg = entry.getValue();
                                    break;
                                }
                            }
                            yield studentRow(foundId, foundReg);
                        }
                        yield studentRow(null, null);
                    }
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedEnrollmentId);
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private static ResultSet studentRow(Long id, String registerNumber) {
            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> {
                        if (id != null && registerNumber != null && !consumed[0]) {
                            consumed[0] = true;
                            yield true;
                        }
                        yield false;
                    }
                    case "getLong" -> id == null ? 0L : id;
                    case "getString" -> registerNumber;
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
