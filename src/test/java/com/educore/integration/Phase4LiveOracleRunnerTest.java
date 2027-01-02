package com.educore.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.model.Department;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import com.educore.model.Semester;
import com.educore.model.Student;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class Phase4LiveOracleRunnerTest {

    @Test
    void runTagFitsSchemaLimitsAndIsUnique() {
        String tag1 = Phase4LiveOracleRunner.generateRunTag();
        String tag2 = Phase4LiveOracleRunner.generateRunTag();

        assertEquals(8, tag1.length());
        assertTrue(tag1.matches("[0-9A-F]{8}"));
        assertFalse(tag1.equals(tag2));
        assertTrue(("T4" + tag1).length() <= 12);
        assertTrue(("T4A" + tag1).length() <= 24);
    }

    @Test
    void disposableSchemaGuardStrictlyRequiresEducoreVerifyUserCurrentSchemaAndContainer() throws SQLException {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();

        // 1. Rejects missing, EDUCORE, or any alternative schema in EDU_USER before opening a connection
        IdentitySpy unusedSpy = new IdentitySpy("EDUCORE_VERIFY", "EDUCORE_VERIFY", "FREEPDB1");
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(unusedSpy::asConnection, null, "FREEPDB1"));
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(unusedSpy::asConnection, "   ", "FREEPDB1"));
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(unusedSpy::asConnection, "EDUCORE", "FREEPDB1"));
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(unusedSpy::asConnection, "ALT_VERIFY", "FREEPDB1"));
        assertEquals(0, unusedSpy.connectionsOpened);

        // 2. Rejects mismatched Oracle USER, CURRENT_SCHEMA (e.g. ALTER SESSION), or CON_NAME
        IdentitySpy wrongUser = new IdentitySpy("EDUCORE", "EDUCORE_VERIFY", "FREEPDB1");
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(wrongUser::asConnection, "EDUCORE_VERIFY", "FREEPDB1"));

        IdentitySpy wrongSchema = new IdentitySpy("EDUCORE_VERIFY", "EDUCORE", "FREEPDB1");
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(wrongSchema::asConnection, "EDUCORE_VERIFY", "FREEPDB1"));

        IdentitySpy wrongContainer = new IdentitySpy("EDUCORE_VERIFY", "EDUCORE_VERIFY", "CDB$ROOT");
        assertThrows(AssertionError.class, () -> runner.verifyDisposableDatabaseIdentity(wrongContainer::asConnection, "EDUCORE_VERIFY", "FREEPDB1"));

        // 3. Accepts strict EDUCORE_VERIFY user + EDUCORE_VERIFY current_schema + expected container
        IdentitySpy valid = new IdentitySpy("EDUCORE_VERIFY", "EDUCORE_VERIFY", "FREEPDB1");
        Phase4LiveOracleRunner.DatabaseIdentity id =
            runner.verifyDisposableDatabaseIdentity(valid::asConnection, " educore_verify ", null);
        assertEquals("EDUCORE_VERIFY", id.user());
        assertEquals("EDUCORE_VERIFY", id.currentSchema());
        assertEquals("FREEPDB1", id.container());
        assertEquals(1, valid.connectionsOpened);
    }

    @Test
    void auditTrackingTracksMultipleTestOwnedEntriesBeforeCountAssertionFails() {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();
        AuditQuerySpy spy = new AuditQuerySpy(List.of(
            new AuditRow(901L, 10L, "PROMOTE", "ENROLLMENTS", 401L),
            new AuditRow(902L, 10L, "PROMOTE", "ENROLLMENTS", 401L)
        ));

        AssertionError err = assertThrows(
            AssertionError.class,
            () -> runner.trackAndVerifyPromotionAuditLogs(spy::asConnection, 10L, 401L)
        );
        assertTrue(err.getMessage().contains("found 2"));
        // BOTH test-owned audit logs were tracked BEFORE the count assertion failed
        assertEquals(2, runner.getTrackedAuditLogs().size());
        assertTrue(runner.getTrackedAuditLogs().contains(new Phase4LiveOracleRunner.TrackedAuditLog(901L, 401L, 10L)));
        assertTrue(runner.getTrackedAuditLogs().contains(new Phase4LiveOracleRunner.TrackedAuditLog(902L, 401L, 10L)));
    }

    @Test
    void auditTrackingRefusesForeignOwnerAndCleanupRefusesMismatchedAuditEntry() {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();
        AuditQuerySpy foreignSpy = new AuditQuerySpy(List.of(
            new AuditRow(999L, 777L, "PROMOTE", "ENROLLMENTS", 401L) // wrong user_id
        ));

        AssertionError err = assertThrows(
            AssertionError.class,
            () -> runner.trackAndVerifyPromotionAuditLogs(foreignSpy::asConnection, 10L, 401L)
        );
        assertTrue(err.getMessage().contains("ownership mismatch"));
        assertTrue(runner.getTrackedAuditLogs().isEmpty());

        // Cleanup must also refuse deleting an audit_log row whose DB owner does not match tracked metadata
        runner.trackAuditLog(501L, 401L, 10L);
        CleanupSpy cleanupSpy = new CleanupSpy();
        cleanupSpy.auditRow = new AuditRow(501L, 999L, "PROMOTE", "ENROLLMENTS", 401L);

        boolean ok = runner.cleanupAndVerifyTrackedFixtures(cleanupSpy::asConnection, null);
        assertFalse(ok);
        assertFalse(cleanupSpy.deleteOrder.contains("DEL_AUDIT"));
    }

    @Test
    void transactionMarkerRejectsUnownedStudentZeroRowUpdateAndReadBackMismatch() throws SQLException {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();

        // 1. Unowned student refused before opening connection
        MarkerTxSpy unownedSpy = new MarkerTxSpy(1, "TX_MARKER_1", true);
        assertThrows(AssertionError.class, () -> runner.runTransactionMarkerRollbackCheck(
            unownedSpy::asConnection, 301L, "T4A12345678", "Original", "TX_MARKER_1", 201L, 202L, 999999L
        ));
        assertEquals(0, unownedSpy.connectionsOpened);

        runner.trackStudent(301L, "T4A12345678");

        // 2. Zero-row marker UPDATE fails and rolls back without calling procedure
        MarkerTxSpy zeroRowSpy = new MarkerTxSpy(0, "TX_MARKER_1", true);
        AssertionError zeroErr = assertThrows(AssertionError.class, () -> runner.runTransactionMarkerRollbackCheck(
            zeroRowSpy::asConnection, 301L, "T4A12345678", "Original", "TX_MARKER_1", 201L, 202L, 999999L
        ));
        assertTrue(zeroErr.getMessage().contains("got 0"));
        assertEquals(0, zeroRowSpy.procedureCalls);
        assertEquals(1, zeroRowSpy.rollbacks);

        // 3. Same-connection read-back mismatch fails and rolls back without calling procedure
        MarkerTxSpy mismatchSpy = new MarkerTxSpy(1, "WRONG_NAME", true);
        AssertionError readBackErr = assertThrows(AssertionError.class, () -> runner.runTransactionMarkerRollbackCheck(
            mismatchSpy::asConnection, 301L, "T4A12345678", "Original", "TX_MARKER_1", 201L, 202L, 999999L
        ));
        assertTrue(readBackErr.getMessage().contains("not visible"));
        assertEquals(0, mismatchSpy.procedureCalls);
        assertEquals(1, mismatchSpy.rollbacks);

        // 4. Valid 1-row marker + read-back match + ORA-20008 + fresh-connection revert verification passes
        MarkerTxSpy okSpy = new MarkerTxSpy(1, "TX_MARKER_1", true);
        runner.runTransactionMarkerRollbackCheck(
            okSpy::asConnection, 301L, "T4A12345678", "Original", "TX_MARKER_1", 201L, 202L, 999999L
        );
        assertEquals(1, okSpy.procedureCalls);
        assertEquals(1, okSpy.rollbacks);
        assertEquals(2, okSpy.connectionsOpened); // 1 tx connection + 1 fresh verification connection
    }

    @Test
    void unexpectedNegativeTestSuccessTracksCreatedRecordsBeforeFailing() {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();

        assertThrows(AssertionError.class, () -> runner.expectDepartmentCreationRejected(
            ConflictException.class, () -> new Department(101L, "T4ABCDEF", "Dept"), "dup dept"
        ));
        assertEquals("T4ABCDEF", runner.getTrackedDepartments().get(101L));

        assertThrows(AssertionError.class, () -> runner.expectSemesterCreationRejected(
            ConflictException.class, () -> new Semester(201L, 3, "2098-2099", "T4ABCDEF"), "dup sem"
        ));
        assertEquals(new Phase4LiveOracleRunner.TrackedSemester(3, "2098-2099", "T4ABCDEF"), runner.getTrackedSemesters().get(201L));

        assertThrows(AssertionError.class, () -> runner.expectStudentCreationRejected(
            ConflictException.class,
            () -> new Student(301L, "T4AABCDEF", "Name", "e@x.com", null, null, 101L, "T4ABCDEF", "Dept", "ACTIVE", null),
            "dup student"
        ));
        assertEquals("T4AABCDEF", runner.getTrackedStudents().get(301L));

        assertThrows(AssertionError.class, () -> runner.expectEnrollmentCreationRejected(
            ConflictException.class,
            () -> new Enrollment(401L, 301L, 201L, LocalDateTime.now(), EnrollmentStatus.ACTIVE, 3, "2098-2099", "T4ABCDEF"),
            "dup enr"
        ));
        assertTrue(runner.getTrackedEnrollments().contains(new Phase4LiveOracleRunner.TrackedEnrollment(401L, 301L)));

        assertThrows(AssertionError.class, () -> runner.expectPromotionRejected(
            ConflictException.class,
            () -> new Enrollment(402L, 301L, 202L, LocalDateTime.now(), EnrollmentStatus.ACTIVE, 4, "2098-2099", "T4ABCDEF"),
            "invalid promo"
        ));
        assertTrue(runner.getTrackedEnrollments().contains(new Phase4LiveOracleRunner.TrackedEnrollment(402L, 301L)));
    }

    @Test
    void cleanupDeletesTrackedFixturesInFkDependencyOrderAndVerifiesOnFreshSecondConnection() {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();
        runner.trackAuditLog(501L, 401L, 1L);
        runner.trackEnrollment(401L, 301L);
        runner.trackStudent(301L, "T4A12345678");
        runner.trackSemester(201L, 3, "2098-2099", "T412345678");
        runner.trackDepartment(101L, "T412345678");

        CleanupSpy spy = new CleanupSpy();
        spy.auditRow = new AuditRow(501L, 1L, "PROMOTE", "ENROLLMENTS", 401L);
        spy.studentReg = "T4A12345678";
        spy.semNumber = 3;
        spy.semYear = "2098-2099";
        spy.semTerm = "T412345678";
        spy.deptCode = "T412345678";

        boolean ok = runner.cleanupAndVerifyTrackedFixtures(spy::asConnection, null);

        assertTrue(ok);
        assertEquals(2, spy.connectionsOpened); // 1 cleanup connection + 1 fresh verification connection
        assertEquals(
            List.of("DEL_AUDIT", "DEL_ENROLLMENT", "DEL_STUDENT", "DEL_SEMESTER", "DEL_DEPARTMENT"),
            spy.deleteOrder
        );
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void cleanupRefusesToDeleteUnrelatedRecordsOnOwnershipMismatch() {
        Phase4LiveOracleRunner runner = new Phase4LiveOracleRunner();
        runner.trackStudent(301L, "T4A12345678");
        runner.trackDepartment(101L, "T412345678");

        CleanupSpy spy = new CleanupSpy();
        spy.studentReg = "CSE001";
        spy.deptCode = "CSE";

        boolean ok = runner.cleanupAndVerifyTrackedFixtures(spy::asConnection, null);

        assertFalse(ok);
        assertFalse(spy.deleteOrder.contains("DEL_STUDENT"));
        assertFalse(spy.deleteOrder.contains("DEL_DEPARTMENT"));
    }

    @Test
    void cleanupDetectsUncertainWriteAndReconcilesResidualCurrentRunRecords() {
        // 1. Uncertain write flag prevents silently claiming clean even when no rows remain
        Phase4LiveOracleRunner uncertainRunner = new Phase4LiveOracleRunner();
        uncertainRunner.markUncertainWrite();
        CleanupSpy cleanSpy = new CleanupSpy();
        assertFalse(uncertainRunner.cleanupAndVerifyTrackedFixtures(cleanSpy::asConnection, null));

        // 2. Pre-registered current-run register number found during fresh-connection reconciliation fails cleanup
        Phase4LiveOracleRunner reconcileRunner = new Phase4LiveOracleRunner();
        reconcileRunner.registerRunRegisterNumber("T4A99999999");
        CleanupSpy residualSpy = new CleanupSpy();
        residualSpy.reconciledResidualStudent = true;
        assertFalse(reconcileRunner.cleanupAndVerifyTrackedFixtures(residualSpy::asConnection, null));
    }

    private record AuditRow(long logId, long userId, String actionType, String tableName, long recordId) {
    }

    private static final class IdentitySpy {
        private final String user;
        private final String currentSchema;
        private final String container;
        int connectionsOpened;

        private IdentitySpy(String user, String currentSchema, String container) {
            this.user = user;
            this.currentSchema = currentSchema;
            this.container = container;
        }

        Connection asConnection() {
            connectionsOpened++;
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "prepareStatement" -> createStmt();
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createStmt() {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "executeQuery" -> createRs();
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createRs() {
            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> {
                        if (!consumed[0]) {
                            consumed[0] = true;
                            yield true;
                        }
                        yield false;
                    }
                    case "getString" -> switch ((String) args[0]) {
                        case "current_user" -> user;
                        case "current_schema" -> currentSchema;
                        case "container_name" -> container;
                        default -> null;
                    };
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }

    private static final class AuditQuerySpy {
        private final List<AuditRow> rows;

        private AuditQuerySpy(List<AuditRow> rows) {
            this.rows = rows;
        }

        Connection asConnection() {
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "prepareStatement" -> createStmt();
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createStmt() {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong", "close" -> null;
                    case "executeQuery" -> createRs();
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createRs() {
            final int[] idx = {-1};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++idx[0] < rows.size();
                    case "getLong" -> {
                        AuditRow r = rows.get(idx[0]);
                        yield switch ((String) args[0]) {
                            case "log_id" -> r.logId();
                            case "user_id" -> r.userId();
                            case "record_id" -> r.recordId();
                            default -> 0L;
                        };
                    }
                    case "getString" -> {
                        AuditRow r = rows.get(idx[0]);
                        yield "action_type".equals(args[0]) ? r.actionType() : r.tableName();
                    }
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }

    private static final class MarkerTxSpy {
        private final int updateRowCount;
        private final String readBackName;
        private final boolean procedureRaises20008;
        int connectionsOpened;
        int procedureCalls;
        int rollbacks;
        boolean autoCommit = true;

        private MarkerTxSpy(int updateRowCount, String readBackName, boolean procedureRaises20008) {
            this.updateRowCount = updateRowCount;
            this.readBackName = readBackName;
            this.procedureRaises20008 = procedureRaises20008;
        }

        Connection asConnection() {
            int connNum = ++connectionsOpened;
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAutoCommit" -> autoCommit;
                    case "setAutoCommit" -> {
                        autoCommit = (Boolean) args[0];
                        yield null;
                    }
                    case "prepareStatement" -> createStmt((String) args[0], connNum);
                    case "prepareCall" -> createCall();
                    case "rollback" -> {
                        rollbacks++;
                        yield null;
                    }
                    case "commit", "abort", "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private CallableStatement createCall() {
            return (CallableStatement) Proxy.newProxyInstance(
                CallableStatement.class.getClassLoader(),
                new Class<?>[]{CallableStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong", "close" -> null;
                    case "execute" -> {
                        procedureCalls++;
                        if (procedureRaises20008) {
                            throw new SQLException("ORA-20008: Invalid application user_id", "72000", 20008);
                        }
                        yield false;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected CallableStatement method: " + method.getName());
                }
            );
        }

        private PreparedStatement createStmt(String sql, int connNum) {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setString", "setLong", "close" -> null;
                    case "executeUpdate" -> updateRowCount;
                    case "executeQuery" -> createVerificationRs(sql, connNum);
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createVerificationRs(String sql, int connNum) {
            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> {
                        if (!consumed[0]) {
                            consumed[0] = true;
                            yield true;
                        }
                        yield false;
                    }
                    case "getString" -> {
                        if (sql.contains("SELECT student_name")) {
                            yield connNum == 1 ? readBackName : "Original";
                        }
                        yield "ACTIVE";
                    }
                    case "getLong" -> {
                        if (sql.contains("AND semester_id = ?") || sql.contains("FROM audit_log")) {
                            yield 0L;
                        }
                        yield 1L;
                    }
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }

    private static final class CleanupSpy {
        final List<String> deleteOrder = new ArrayList<>();
        boolean autoCommit = true;
        AuditRow auditRow;
        String studentReg = "";
        int semNumber = 3;
        String semYear = "2098-2099";
        String semTerm = "";
        String deptCode = "";
        boolean reconciledResidualStudent;
        int connectionsOpened;
        int commits;
        int rollbacks;

        Connection asConnection() {
            connectionsOpened++;
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getAutoCommit" -> autoCommit;
                    case "setAutoCommit" -> {
                        autoCommit = (Boolean) args[0];
                        yield null;
                    }
                    case "prepareStatement" -> createStmt((String) args[0]);
                    case "commit" -> {
                        commits++;
                        yield null;
                    }
                    case "rollback" -> {
                        rollbacks++;
                        yield null;
                    }
                    case "abort", "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createStmt(String sql) {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setLong", "setInt", "setString", "close" -> null;
                    case "executeUpdate" -> {
                        if (sql.contains("DELETE FROM audit_log")) deleteOrder.add("DEL_AUDIT");
                        else if (sql.contains("DELETE FROM enrollments")) deleteOrder.add("DEL_ENROLLMENT");
                        else if (sql.contains("DELETE FROM students")) deleteOrder.add("DEL_STUDENT");
                        else if (sql.contains("DELETE FROM semesters")) deleteOrder.add("DEL_SEMESTER");
                        else if (sql.contains("DELETE FROM departments")) deleteOrder.add("DEL_DEPARTMENT");
                        yield 1;
                    }
                    case "executeQuery" -> createResultSet(sql);
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createResultSet(String sql) {
            boolean hasRow;
            if (sql.startsWith("SELECT user_id, action_type, table_name, record_id FROM audit_log")) {
                hasRow = auditRow != null;
            } else if (sql.startsWith("SELECT register_number FROM students")) {
                hasRow = !studentReg.isEmpty();
            } else if (sql.startsWith("SELECT semester_number, academic_year, term FROM semesters")) {
                hasRow = !semTerm.isEmpty();
            } else if (sql.startsWith("SELECT department_code FROM departments")) {
                hasRow = !deptCode.isEmpty();
            } else if (sql.startsWith("SELECT student_id, register_number FROM students WHERE UPPER(register_number)")) {
                hasRow = reconciledResidualStudent;
            } else {
                hasRow = false;
            }

            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> {
                        if (!consumed[0] && hasRow) {
                            consumed[0] = true;
                            yield true;
                        }
                        yield false;
                    }
                    case "getLong" -> {
                        if (auditRow != null && sql.contains("FROM audit_log")) {
                            yield "user_id".equals(args[0]) ? auditRow.userId() : auditRow.recordId();
                        }
                        yield 999L;
                    }
                    case "getInt" -> semNumber;
                    case "getString" -> switch ((String) args[0]) {
                        case "action_type" -> auditRow == null ? null : auditRow.actionType();
                        case "table_name" -> auditRow == null ? null : auditRow.tableName();
                        case "register_number" -> reconciledResidualStudent ? "T4A99999999" : studentReg;
                        case "academic_year" -> semYear;
                        case "term" -> semTerm;
                        case "department_code" -> deptCode;
                        default -> null;
                    };
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }
}
