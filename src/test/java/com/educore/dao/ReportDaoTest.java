package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.model.DepartmentStudentCount;
import com.educore.model.SemesterStudentCount;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class ReportDaoTest {

    @Test
    void departmentStudentCountsSqlUsesLeftJoinCountStudentIdGroupByAndDeterministicOrder() {
        String normalizedSql = ReportDao.DEPARTMENT_STUDENT_COUNTS_SQL
            .replaceAll("\\s+", " ")
            .trim();
        String upperSql = normalizedSql.toUpperCase(Locale.ROOT);

        assertTrue(upperSql.startsWith("SELECT "));
        assertTrue(upperSql.contains("FROM DEPARTMENTS D LEFT JOIN STUDENTS S ON S.DEPARTMENT_ID = D.DEPARTMENT_ID"));
        assertTrue(upperSql.contains("COUNT(S.STUDENT_ID) AS STUDENT_COUNT"));
        assertTrue(upperSql.contains("GROUP BY D.DEPARTMENT_ID, D.DEPARTMENT_CODE, D.DEPARTMENT_NAME"));
        assertTrue(upperSql.contains("ORDER BY D.DEPARTMENT_CODE ASC, D.DEPARTMENT_ID ASC"));

        // Must not use COUNT(*), must not join enrollments, must not filter out INACTIVE students, and must be read-only
        assertFalse(upperSql.contains("COUNT(*)"));
        assertFalse(upperSql.contains("ENROLLMENTS"));
        assertFalse(upperSql.contains("STATUS"));
        assertFalse(upperSql.contains("INSERT "));
        assertFalse(upperSql.contains("UPDATE "));
        assertFalse(upperSql.contains("DELETE "));
    }

    @Test
    void getDepartmentStudentCountsMapsMultipleDepartmentsZeroCountsUnicodeLargeIdsAndLargeCounts()
            throws SQLException {
        ReportDao dao = new ReportDao();
        long largeCount = (long) Integer.MAX_VALUE + 42L;
        long largeDeptId = 10_000_000_001L;

        ReportJdbcSpy spy = new ReportJdbcSpy(List.of(
            new RawRow(1L, "CSE", "Computer Science and Engineering", 100L),
            new RawRow(2L, "ECE", "Electronics and Communication Engineering", 0L),
            new RawRow(largeDeptId, "TAM", "கணினி அறிவியல் துறை", largeCount)
        ));

        List<DepartmentStudentCount> counts = dao.getDepartmentStudentCounts(spy::asConnection);

        assertEquals(3, counts.size());
        assertEquals(new DepartmentStudentCount(1L, "CSE", "Computer Science and Engineering", 100L), counts.get(0));
        assertEquals(new DepartmentStudentCount(2L, "ECE", "Electronics and Communication Engineering", 0L), counts.get(1));
        assertEquals(new DepartmentStudentCount(largeDeptId, "TAM", "கணினி அறிவியல் துறை", largeCount), counts.get(2));

        // Single aggregate query, read-only, immutable list, all resources closed
        assertEquals(1, spy.connectionsOpened);
        assertEquals(1, spy.preparedStatements);
        assertEquals(1, spy.executeQueries);
        assertEquals(0, spy.executeUpdates);
        assertEquals(1, spy.resultSetCloses);
        assertEquals(1, spy.statementCloses);
        assertEquals(1, spy.connectionCloses);
        assertEquals(ReportDao.DEPARTMENT_STUDENT_COUNTS_SQL, spy.lastSql);
        assertThrows(UnsupportedOperationException.class, () -> counts.add(counts.get(0)));
    }

    @Test
    void getDepartmentStudentCountsReturnsImmutableEmptyListWhenNoDepartmentsExist() throws SQLException {
        ReportDao dao = new ReportDao();
        ReportJdbcSpy spy = new ReportJdbcSpy(List.of());

        List<DepartmentStudentCount> counts = dao.getDepartmentStudentCounts(spy::asConnection);

        assertTrue(counts.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> counts.add(new DepartmentStudentCount(1L, "CSE", "CS", 0L)));
        assertEquals(1, spy.resultSetCloses);
        assertEquals(1, spy.statementCloses);
        assertEquals(1, spy.connectionCloses);
    }

    @Test
    void getDepartmentStudentCountsRejectsInvalidRowValuesAndCleansUpResourcesOnSqlFailure() {
        ReportDao dao = new ReportDao();

        ReportJdbcSpy nullIdSpy = new ReportJdbcSpy(List.of(new RawRow(null, "CSE", "CS", 10L)));
        SQLException nullIdEx = assertThrows(SQLException.class, () -> dao.getDepartmentStudentCounts(nullIdSpy::asConnection));
        assertTrue(nullIdEx.getMessage().contains("department_id"));
        assertEquals(1, nullIdSpy.resultSetCloses);
        assertEquals(1, nullIdSpy.statementCloses);
        assertEquals(1, nullIdSpy.connectionCloses);

        ReportJdbcSpy negativeCountSpy = new ReportJdbcSpy(List.of(new RawRow(1L, "CSE", "CS", -1L)));
        SQLException negCountEx = assertThrows(SQLException.class, () -> dao.getDepartmentStudentCounts(negativeCountSpy::asConnection));
        assertTrue(negCountEx.getMessage().contains("student_count"));
        assertEquals(1, negativeCountSpy.resultSetCloses);
        assertEquals(1, negativeCountSpy.statementCloses);
        assertEquals(1, negativeCountSpy.connectionCloses);

        ReportJdbcSpy queryFailureSpy = new ReportJdbcSpy(List.of());
        SQLException dbFailure = new SQLException("ORA-17002: IO Error", "08006", 17002);
        queryFailureSpy.queryFailure = dbFailure;
        SQLException thrown = assertThrows(SQLException.class, () -> dao.getDepartmentStudentCounts(queryFailureSpy::asConnection));
        assertSame(dbFailure, thrown);
        assertEquals(0, queryFailureSpy.resultSetCloses);
        assertEquals(1, queryFailureSpy.statementCloses);
        assertEquals(1, queryFailureSpy.connectionCloses);
    }

    @Test
    void currentSemesterStudentCountsSqlUsesLeftJoinActiveConditionCountEnrollmentIdGroupByAndDeterministicOrder() {
        String normalizedSql = ReportDao.CURRENT_SEMESTER_STUDENT_COUNTS_SQL
            .replaceAll("\\s+", " ")
            .trim();
        String upperSql = normalizedSql.toUpperCase(Locale.ROOT);

        assertTrue(upperSql.startsWith("SELECT "));
        assertTrue(upperSql.contains(
            "FROM SEMESTERS T LEFT JOIN ENROLLMENTS E ON E.SEMESTER_ID = T.SEMESTER_ID AND E.STATUS = 'ACTIVE'"
        ));
        assertTrue(upperSql.contains("COUNT(E.ENROLLMENT_ID) AS ACTIVE_STUDENT_COUNT"));
        assertTrue(upperSql.contains("GROUP BY T.SEMESTER_ID, T.SEMESTER_NUMBER, T.ACADEMIC_YEAR, T.TERM"));
        assertTrue(upperSql.contains(
            "ORDER BY T.ACADEMIC_YEAR DESC, T.SEMESTER_NUMBER ASC, T.TERM ASC, T.SEMESTER_ID ASC"
        ));

        // ACTIVE filter must stay in JOIN ON (not WHERE), no COUNT(*), no students status filter, read-only
        assertFalse(upperSql.contains(" WHERE "));
        assertFalse(upperSql.contains("COUNT(*)"));
        assertFalse(upperSql.contains("STUDENTS"));
        assertFalse(upperSql.contains("INSERT "));
        assertFalse(upperSql.contains("UPDATE "));
        assertFalse(upperSql.contains("DELETE "));
    }

    @Test
    void getCurrentSemesterStudentCountsMapsMultipleYearsTermsZeroCountsLargeIdsAndLargeCounts()
            throws SQLException {
        ReportDao dao = new ReportDao();
        long largeCount = (long) Integer.MAX_VALUE + 125L;
        long largeSemesterId = 10_000_000_003L;

        SemesterReportJdbcSpy spy = new SemesterReportJdbcSpy(List.of(
            new RawSemesterRow(201L, 1, "2027-2028", "ODD", 0L),
            new RawSemesterRow(202L, 1, "2026-2027", "EVEN", 18L),
            new RawSemesterRow(largeSemesterId, 3, "2026-2027", "ODD", largeCount)
        ));

        List<SemesterStudentCount> counts = dao.getCurrentSemesterStudentCounts(spy::asConnection);

        assertEquals(3, counts.size());
        assertEquals(new SemesterStudentCount(201L, 1, "2027-2028", "ODD", 0L), counts.get(0));
        assertEquals(new SemesterStudentCount(202L, 1, "2026-2027", "EVEN", 18L), counts.get(1));
        assertEquals(new SemesterStudentCount(largeSemesterId, 3, "2026-2027", "ODD", largeCount), counts.get(2));

        assertEquals(1, spy.connectionsOpened);
        assertEquals(1, spy.preparedStatements);
        assertEquals(1, spy.executeQueries);
        assertEquals(0, spy.executeUpdates);
        assertEquals(1, spy.resultSetCloses);
        assertEquals(1, spy.statementCloses);
        assertEquals(1, spy.connectionCloses);
        assertEquals(ReportDao.CURRENT_SEMESTER_STUDENT_COUNTS_SQL, spy.lastSql);
        assertThrows(UnsupportedOperationException.class, () -> counts.add(counts.get(0)));
    }

    @Test
    void getCurrentSemesterStudentCountsReturnsImmutableEmptyListWhenNoSemestersExist() throws SQLException {
        ReportDao dao = new ReportDao();
        SemesterReportJdbcSpy spy = new SemesterReportJdbcSpy(List.of());

        List<SemesterStudentCount> counts = dao.getCurrentSemesterStudentCounts(spy::asConnection);

        assertTrue(counts.isEmpty());
        assertThrows(
            UnsupportedOperationException.class,
            () -> counts.add(new SemesterStudentCount(1L, 1, "2026-2027", "ODD", 0L))
        );
        assertEquals(1, spy.resultSetCloses);
        assertEquals(1, spy.statementCloses);
        assertEquals(1, spy.connectionCloses);
    }

    @Test
    void getCurrentSemesterStudentCountsRejectsInvalidRowValuesAndCleansUpResourcesOnSqlFailure() {
        ReportDao dao = new ReportDao();

        SemesterReportJdbcSpy nullIdSpy = new SemesterReportJdbcSpy(
            List.of(new RawSemesterRow(null, 1, "2026-2027", "ODD", 5L))
        );
        SQLException nullIdEx = assertThrows(
            SQLException.class, () -> dao.getCurrentSemesterStudentCounts(nullIdSpy::asConnection)
        );
        assertTrue(nullIdEx.getMessage().contains("semester_id"));
        assertEquals(1, nullIdSpy.resultSetCloses);
        assertEquals(1, nullIdSpy.statementCloses);
        assertEquals(1, nullIdSpy.connectionCloses);

        SemesterReportJdbcSpy badSemNumSpy = new SemesterReportJdbcSpy(
            List.of(new RawSemesterRow(1L, 9, "2026-2027", "ODD", 5L))
        );
        SQLException badSemNumEx = assertThrows(
            SQLException.class, () -> dao.getCurrentSemesterStudentCounts(badSemNumSpy::asConnection)
        );
        assertTrue(badSemNumEx.getMessage().contains("semester_number"));
        assertEquals(1, badSemNumSpy.resultSetCloses);
        assertEquals(1, badSemNumSpy.statementCloses);
        assertEquals(1, badSemNumSpy.connectionCloses);

        SemesterReportJdbcSpy negCountSpy = new SemesterReportJdbcSpy(
            List.of(new RawSemesterRow(1L, 3, "2026-2027", "ODD", -2L))
        );
        SQLException negCountEx = assertThrows(
            SQLException.class, () -> dao.getCurrentSemesterStudentCounts(negCountSpy::asConnection)
        );
        assertTrue(negCountEx.getMessage().contains("active_student_count"));
        assertEquals(1, negCountSpy.resultSetCloses);
        assertEquals(1, negCountSpy.statementCloses);
        assertEquals(1, negCountSpy.connectionCloses);

        SemesterReportJdbcSpy nullCountSpy = new SemesterReportJdbcSpy(
            List.of(new RawSemesterRow(1L, 3, "2026-2027", "ODD", null))
        );
        SQLException nullCountEx = assertThrows(
            SQLException.class, () -> dao.getCurrentSemesterStudentCounts(nullCountSpy::asConnection)
        );
        assertTrue(nullCountEx.getMessage().contains("active_student_count"));
        assertEquals(1, nullCountSpy.resultSetCloses);
        assertEquals(1, nullCountSpy.statementCloses);
        assertEquals(1, nullCountSpy.connectionCloses);

        SemesterReportJdbcSpy queryFailureSpy = new SemesterReportJdbcSpy(List.of());
        SQLException dbFailure = new SQLException("ORA-12541: no listener", "08006", 12541);
        queryFailureSpy.queryFailure = dbFailure;
        SQLException thrown = assertThrows(
            SQLException.class, () -> dao.getCurrentSemesterStudentCounts(queryFailureSpy::asConnection)
        );
        assertSame(dbFailure, thrown);
        assertEquals(0, queryFailureSpy.resultSetCloses);
        assertEquals(1, queryFailureSpy.statementCloses);
        assertEquals(1, queryFailureSpy.connectionCloses);
    }

    private record RawSemesterRow(
        Long semesterId,
        Integer semesterNumber,
        String academicYear,
        String term,
        Long activeStudentCount
    ) {
    }

    private static final class SemesterReportJdbcSpy {
        private final List<RawSemesterRow> rows;
        SQLException queryFailure;
        String lastSql;
        int connectionsOpened;
        int preparedStatements;
        int executeQueries;
        int executeUpdates;
        int resultSetCloses;
        int statementCloses;
        int connectionCloses;

        private SemesterReportJdbcSpy(List<RawSemesterRow> rows) {
            this.rows = rows;
        }

        Connection asConnection() {
            connectionsOpened++;
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "prepareStatement" -> {
                        preparedStatements++;
                        lastSql = (String) args[0];
                        yield createPreparedStatement();
                    }
                    case "close" -> {
                        connectionCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createPreparedStatement() {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "executeQuery" -> {
                        executeQueries++;
                        if (queryFailure != null) {
                            throw queryFailure;
                        }
                        yield createResultSet();
                    }
                    case "executeUpdate" -> {
                        executeUpdates++;
                        throw new UnsupportedOperationException("ReportDao must not execute write statements.");
                    }
                    case "close" -> {
                        statementCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createResultSet() {
            final int[] index = {-1};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++index[0] < rows.size();
                    case "wasNull" -> lastNull[0];
                    case "getLong" -> {
                        RawSemesterRow current = rows.get(index[0]);
                        String col = (String) args[0];
                        Long val = switch (col) {
                            case "semester_id" -> current.semesterId();
                            case "active_student_count" -> current.activeStudentCount();
                            default -> throw new SQLException("Unexpected long column: " + col);
                        };
                        lastNull[0] = (val == null);
                        yield val == null ? 0L : val;
                    }
                    case "getInt" -> {
                        RawSemesterRow current = rows.get(index[0]);
                        String col = (String) args[0];
                        if (!"semester_number".equals(col)) {
                            throw new SQLException("Unexpected int column: " + col);
                        }
                        Integer val = current.semesterNumber();
                        lastNull[0] = (val == null);
                        yield val == null ? 0 : val;
                    }
                    case "getString" -> {
                        RawSemesterRow current = rows.get(index[0]);
                        String col = (String) args[0];
                        String val = switch (col) {
                            case "academic_year" -> current.academicYear();
                            case "term" -> current.term();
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

    private record RawRow(Long departmentId, String departmentCode, String departmentName, Long studentCount) {
    }

    private static final class ReportJdbcSpy {
        private final List<RawRow> rows;
        SQLException queryFailure;
        String lastSql;
        int connectionsOpened;
        int preparedStatements;
        int executeQueries;
        int executeUpdates;
        int resultSetCloses;
        int statementCloses;
        int connectionCloses;

        private ReportJdbcSpy(List<RawRow> rows) {
            this.rows = rows;
        }

        Connection asConnection() {
            connectionsOpened++;
            return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "prepareStatement" -> {
                        preparedStatements++;
                        lastSql = (String) args[0];
                        yield createPreparedStatement();
                    }
                    case "close" -> {
                        connectionCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected Connection method: " + method.getName());
                }
            );
        }

        private PreparedStatement createPreparedStatement() {
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "executeQuery" -> {
                        executeQueries++;
                        if (queryFailure != null) {
                            throw queryFailure;
                        }
                        yield createResultSet();
                    }
                    case "executeUpdate" -> {
                        executeUpdates++;
                        throw new UnsupportedOperationException("ReportDao must not execute write statements.");
                    }
                    case "close" -> {
                        statementCloses++;
                        yield null;
                    }
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private ResultSet createResultSet() {
            final int[] index = {-1};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++index[0] < rows.size();
                    case "wasNull" -> lastNull[0];
                    case "getLong" -> {
                        RawRow current = rows.get(index[0]);
                        String col = (String) args[0];
                        Long val = switch (col) {
                            case "department_id" -> current.departmentId();
                            case "student_count" -> current.studentCount();
                            default -> throw new SQLException("Unexpected long column: " + col);
                        };
                        lastNull[0] = (val == null);
                        yield val == null ? 0L : val;
                    }
                    case "getString" -> {
                        RawRow current = rows.get(index[0]);
                        String col = (String) args[0];
                        String val = switch (col) {
                            case "department_code" -> current.departmentCode();
                            case "department_name" -> current.departmentName();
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
