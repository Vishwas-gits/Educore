package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.EnrollmentStatus;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class EnrollmentDaoTest {

    private static final LocalDateTime SAMPLE_TIME = LocalDateTime.of(2026, 8, 15, 14, 35, 22);

    @Test
    void sqlDefinitionsUseInnerJoinHistoryOrderingRowLocksAndOracleSysdateDefault() {
        assertTrue(EnrollmentDao.FIND_BY_ID_SQL.contains("INNER JOIN semesters"));
        assertTrue(EnrollmentDao.FIND_ACTIVE_BY_STUDENT_ID_SQL.contains("e.status = 'ACTIVE'"));
        assertTrue(EnrollmentDao.FIND_HISTORY_BY_STUDENT_ID_SQL.contains(
            "ORDER BY e.enrollment_date DESC, e.enrollment_id DESC"
        ));
        assertTrue(EnrollmentDao.LOCK_STUDENT_STATUS_FOR_UPDATE_SQL.contains("FOR UPDATE"));
        assertTrue(EnrollmentDao.LOCK_SEMESTER_FOR_UPDATE_SQL.contains("FOR UPDATE"));
        assertFalse(EnrollmentDao.INSERT_ACTIVE_ENROLLMENT_SQL.toLowerCase().contains("enrollment_date"));
    }

    @Test
    void findByIdFindActiveAndFindHistoryPreserveOracleDateTimeAndHandleEmptyDatasets() throws SQLException {
        EnrollmentDao dao = new EnrollmentDao();
        Enrollment active = new Enrollment(3000L, 1000L, 2000L, SAMPLE_TIME, EnrollmentStatus.ACTIVE, 3, "2026-2027", "ODD");
        Enrollment completed = new Enrollment(
            2999L, 1000L, 1999L, SAMPLE_TIME.minusMonths(6), EnrollmentStatus.COMPLETED, 2, "2025-2026", "EVEN"
        );

        EnrollTxSpy spy = new EnrollTxSpy();
        spy.lookupRows = List.of(active);
        Optional<Enrollment> byId = dao.findById(spy::asConnection, 3000L);
        assertTrue(byId.isPresent());
        assertEquals(SAMPLE_TIME, byId.get().enrollmentDate());
        assertEquals(EnrollmentStatus.ACTIVE, byId.get().status());

        Optional<Enrollment> activeFound = dao.findActiveByStudentId(spy::asConnection, 1000L);
        assertTrue(activeFound.isPresent());
        assertEquals(3000L, activeFound.get().enrollmentId());

        spy.lookupRows = List.of(active, completed);
        List<Enrollment> history = dao.findHistoryByStudentId(spy::asConnection, 1000L);
        assertEquals(2, history.size());
        assertEquals(3000L, history.get(0).enrollmentId());
        assertEquals(2999L, history.get(1).enrollmentId());

        spy.lookupRows = List.of();
        assertTrue(dao.findHistoryByStudentId(spy::asConnection, 1000L).isEmpty());
        assertTrue(dao.findActiveByStudentId(spy::asConnection, 1000L).isEmpty());
        assertTrue(dao.findById(spy::asConnection, null).isEmpty());
        assertTrue(dao.findHistoryByStudentId(spy::asConnection, 0L).isEmpty());
    }

    @Test
    void createActiveLocksStudentThenSemesterInsertsAndVerifiesOnSameConnectionWithLargeIds() throws SQLException {
        EnrollmentDao dao = new EnrollmentDao();
        EnrollTxSpy spy = new EnrollTxSpy();
        spy.lockedStudentStatus = "ACTIVE";
        spy.semesterFound = true;
        spy.generatedEnrollmentId = 3000L;
        spy.lookupRows = List.of(
            new Enrollment(3000L, 1000L, 2000L, SAMPLE_TIME, EnrollmentStatus.ACTIVE, 1, "2026-2027", "ODD")
        );

        Enrollment created = dao.createActive(spy::asConnection, new EnrollmentCreateRequest(1000L, 2000L));

        assertEquals(3000L, created.enrollmentId());
        assertEquals(1000L, created.studentId());
        assertEquals(2000L, created.semesterId());
        assertEquals(SAMPLE_TIME, created.enrollmentDate());
        assertEquals(EnrollmentStatus.ACTIVE, created.status());
        assertArrayEquals(new String[]{"enrollment_id"}, spy.generatedKeyColumns);
        assertEquals(1, spy.connectionsOpened);
        assertEquals(
            List.of(
                "setAutoCommit(false)", "LOCK_STUDENT", "LOCK_SEMESTER",
                "EXISTS_PAIR", "EXISTS_ACTIVE", "EXISTS_ANY",
                "INSERT", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"
            ),
            spy.events
        );
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void createActiveRejectsMissingStudentInactiveStudentMissingSemesterAndAllHistoryConflicts() {
        EnrollmentDao dao = new EnrollmentDao();
        EnrollmentCreateRequest req = new EnrollmentCreateRequest(1000L, 2000L);

        // Missing student
        EnrollTxSpy missingStudent = new EnrollTxSpy();
        missingStudent.lockedStudentStatus = null;
        assertThrows(ResourceNotFoundException.class, () -> dao.createActive(missingStudent::asConnection, req));
        assertEquals(1, missingStudent.rollbacks);

        // Inactive student
        EnrollTxSpy inactiveStudent = new EnrollTxSpy();
        inactiveStudent.lockedStudentStatus = "INACTIVE";
        ConflictException inactiveEx = assertThrows(ConflictException.class, () -> dao.createActive(inactiveStudent::asConnection, req));
        assertEquals(EnrollmentDao.INACTIVE_STUDENT_ENROLLMENT_CONFLICT, inactiveEx.getMessage());
        assertEquals(1, inactiveStudent.rollbacks);

        // Missing semester
        EnrollTxSpy missingSem = new EnrollTxSpy();
        missingSem.lockedStudentStatus = "ACTIVE";
        missingSem.semesterFound = false;
        assertThrows(ResourceNotFoundException.class, () -> dao.createActive(missingSem::asConnection, req));
        assertEquals(1, missingSem.rollbacks);

        // Duplicate (student_id, semester_id)
        EnrollTxSpy dupPair = new EnrollTxSpy();
        dupPair.lockedStudentStatus = "ACTIVE";
        dupPair.semesterFound = true;
        dupPair.pairExists = true;
        ConflictException pairEx = assertThrows(ConflictException.class, () -> dao.createActive(dupPair::asConnection, req));
        assertEquals(EnrollmentDao.DUPLICATE_SEMESTER_ENROLLMENT_CONFLICT, pairEx.getMessage());
        assertEquals(1, dupPair.rollbacks);

        // Existing ACTIVE enrollment
        EnrollTxSpy existingActive = new EnrollTxSpy();
        existingActive.lockedStudentStatus = "ACTIVE";
        existingActive.semesterFound = true;
        existingActive.activeExists = true;
        ConflictException activeEx = assertThrows(ConflictException.class, () -> dao.createActive(existingActive::asConnection, req));
        assertEquals(EnrollmentDao.EXISTING_ACTIVE_ENROLLMENT_CONFLICT, activeEx.getMessage());
        assertEquals(1, existingActive.rollbacks);

        // Existing COMPLETED or WITHDRAWN prior history (no active enrollment)
        for (String priorStatus : List.of("COMPLETED", "WITHDRAWN")) {
            EnrollTxSpy priorHistory = new EnrollTxSpy();
            priorHistory.lockedStudentStatus = "ACTIVE";
            priorHistory.semesterFound = true;
            priorHistory.anyExists = true;
            priorHistory.simulatedPriorStatus = priorStatus;
            ConflictException historyEx = assertThrows(ConflictException.class, () -> dao.createActive(priorHistory::asConnection, req));
            assertEquals(EnrollmentDao.PRIOR_HISTORY_ENROLLMENT_CONFLICT, historyEx.getMessage());
            assertFalse(priorHistory.events.contains("INSERT"));
            assertEquals(1, priorHistory.rollbacks);
        }
    }

    @Test
    void createActiveHandlesKeyFailuresConcurrentErrorsFailedRollbackAndCommitUncertainty() {
        EnrollmentDao dao = new EnrollmentDao();
        EnrollmentCreateRequest req = new EnrollmentCreateRequest(1000L, 2000L);

        // Missing generated key
        EnrollTxSpy missingKey = new EnrollTxSpy();
        missingKey.lockedStudentStatus = "ACTIVE";
        missingKey.semesterFound = true;
        missingKey.generatedEnrollmentId = null;
        assertThrows(SQLException.class, () -> dao.createActive(missingKey::asConnection, req));
        assertEquals(1, missingKey.rollbacks);
        assertTrue(missingKey.autoCommit);

        // Invalid generated key (0)
        EnrollTxSpy zeroKey = new EnrollTxSpy();
        zeroKey.lockedStudentStatus = "ACTIVE";
        zeroKey.semesterFound = true;
        zeroKey.generatedEnrollmentId = 0L;
        assertThrows(SQLException.class, () -> dao.createActive(zeroKey::asConnection, req));
        assertEquals(1, zeroKey.rollbacks);

        // Concurrent ORA-00001 with failed rollback -> abort connection, never setAutoCommit(true)
        EnrollTxSpy rollbackFail = new EnrollTxSpy();
        rollbackFail.lockedStudentStatus = "ACTIVE";
        rollbackFail.semesterFound = true;
        SQLException uniqueErr = new SQLException("ORA-00001: unique constraint violated", "23000", 1);
        SQLException rbErr = new SQLException("ORA-03114: not connected", "08003", 3114);
        rollbackFail.insertFailure = uniqueErr;
        rollbackFail.rollbackFailure = rbErr;
        SQLException thrown = assertThrows(SQLException.class, () -> dao.createActive(rollbackFail::asConnection, req));
        assertSame(uniqueErr, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(rbErr, thrown.getSuppressed()[0]);
        assertFalse(rollbackFail.autoCommit);
        assertFalse(rollbackFail.events.contains("setAutoCommit(true)"));
        assertEquals(1, rollbackFail.aborts);

        // Commit uncertainty -> abort connection, never setAutoCommit(true)
        EnrollTxSpy commitFail = new EnrollTxSpy();
        commitFail.lockedStudentStatus = "ACTIVE";
        commitFail.semesterFound = true;
        commitFail.generatedEnrollmentId = 3001L;
        commitFail.lookupRows = List.of(
            new Enrollment(3001L, 1000L, 2000L, SAMPLE_TIME, EnrollmentStatus.ACTIVE, 1, "2026-2027", "ODD")
        );
        SQLException commitErr = new SQLException("ORA-03113: commit uncertain", "08006", 3113);
        commitFail.commitFailure = commitErr;
        SQLException thrownCommit = assertThrows(SQLException.class, () -> dao.createActive(commitFail::asConnection, req));
        assertSame(commitErr, thrownCommit);
        assertFalse(commitFail.autoCommit);
        assertFalse(commitFail.events.contains("setAutoCommit(true)"));
        assertEquals(1, commitFail.aborts);
    }

    private static final class EnrollTxSpy {
        final List<String> events = new ArrayList<>();
        boolean autoCommit = true;
        String lockedStudentStatus;
        boolean semesterFound;
        boolean pairExists;
        boolean activeExists;
        boolean anyExists;
        String simulatedPriorStatus;
        Long generatedEnrollmentId;
        List<Enrollment> lookupRows = List.of();
        String[] generatedKeyColumns;
        SQLException insertFailure;
        SQLException commitFailure;
        SQLException rollbackFailure;
        int connectionsOpened;
        int commits;
        int rollbacks;
        int aborts;
        int closes;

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
                    case "prepareStatement" -> {
                        String sql = (String) args[0];
                        if (args.length == 2 && args[1] instanceof String[] cols) {
                            generatedKeyColumns = cols;
                        }
                        yield createPreparedStatement(sql);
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
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong", "setString" -> null;
                    case "executeQuery" -> {
                        if (sql.contains("FROM students") && sql.contains("FOR UPDATE")) {
                            events.add("LOCK_STUDENT");
                            yield singleStringRow(lockedStudentStatus);
                        }
                        if (sql.contains("FROM semesters") && sql.contains("FOR UPDATE")) {
                            events.add("LOCK_SEMESTER");
                            yield booleanRow(semesterFound);
                        }
                        if (sql.contains("AND semester_id = ?")) {
                            events.add("EXISTS_PAIR");
                            yield booleanRow(pairExists);
                        }
                        if (sql.contains("AND status = 'ACTIVE'") && sql.contains("FETCH FIRST")) {
                            events.add("EXISTS_ACTIVE");
                            yield booleanRow(activeExists);
                        }
                        if (sql.contains("FROM enrollments") && sql.contains("FETCH FIRST")) {
                            events.add("EXISTS_ANY");
                            yield booleanRow(anyExists);
                        }
                        events.add("FIND_BY_ID");
                        yield enrollmentListResultSet(lookupRows);
                    }
                    case "executeUpdate" -> {
                        events.add("INSERT");
                        if (insertFailure != null) {
                            throw insertFailure;
                        }
                        yield 1;
                    }
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedEnrollmentId);
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private static ResultSet booleanRow(boolean hasRow) {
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

        private static ResultSet singleStringRow(String value) {
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> value != null;
                    case "getString" -> value;
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }

        private static ResultSet enrollmentListResultSet(List<Enrollment> rows) {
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
                            default -> null;
                        };
                        lastNull[0] = (val == null);
                        yield val == null ? 0L : val;
                    }
                    case "getInt" -> {
                        Integer num = rows.get(index[0]).semesterNumber();
                        lastNull[0] = (num == null);
                        yield num == null ? 0 : num;
                    }
                    case "getTimestamp" -> {
                        LocalDateTime dt = rows.get(index[0]).enrollmentDate();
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
                            default -> null;
                        };
                        lastNull[0] = (val == null);
                        yield val;
                    }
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
