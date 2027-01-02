package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class DepartmentDaoTest {

    @Test
    void sqlDefinitionsEnforceOrderingRowLockingAndActivePlusInactiveStudentProtection() {
        assertTrue(DepartmentDao.FIND_ALL_SQL.contains("ORDER BY department_code ASC, department_id ASC"));
        assertTrue(DepartmentDao.LOCK_DEPARTMENT_FOR_UPDATE_SQL.contains("FOR UPDATE"));
        assertFalse(DepartmentDao.LOCK_DEPARTMENT_FOR_UPDATE_SQL.toUpperCase().contains("LOCK TABLE"));

        // Must check ANY referencing student regardless of ACTIVE or INACTIVE status
        assertTrue(DepartmentDao.HAS_REFERENCING_STUDENT_SQL.contains("FROM students"));
        assertTrue(DepartmentDao.HAS_REFERENCING_STUDENT_SQL.contains("WHERE department_id = ?"));
        assertFalse(DepartmentDao.HAS_REFERENCING_STUDENT_SQL.toUpperCase().contains("STATUS"));

        assertTrue(DepartmentDao.DELETE_DEPARTMENT_SQL.contains("DELETE FROM departments"));
        assertFalse(DepartmentDao.DELETE_DEPARTMENT_SQL.toLowerCase().contains("students"));
    }

    @Test
    void findAllReturnsOrderedDepartmentsAndHandlesEmptyResultSet() throws SQLException {
        DepartmentDao dao = new DepartmentDao();

        DeptTxSpy populated = new DeptTxSpy();
        populated.allRows = List.of(
            new Department(1L, "CSE", "Computer Science and Engineering"),
            new Department(2L, "ECE", "Electronics and Communication Engineering")
        );
        List<Department> list = dao.findAll(populated::asConnection);
        assertEquals(2, list.size());
        assertEquals("CSE", list.get(0).departmentCode());
        assertEquals("ECE", list.get(1).departmentCode());
        assertEquals(1, populated.closes);

        DeptTxSpy empty = new DeptTxSpy();
        empty.allRows = List.of();
        assertTrue(dao.findAll(empty::asConnection).isEmpty());
        assertEquals(1, empty.closes);
    }

    @Test
    void findByIdReturnsDepartmentOrEmptyForMissingAndNonPositiveIds() throws SQLException {
        DepartmentDao dao = new DepartmentDao();
        DeptTxSpy spy = new DeptTxSpy();
        spy.lookupDepartment = new Department(1000L, "MECH", "Mechanical Engineering");

        Optional<Department> found = dao.findById(spy::asConnection, 1000L);
        assertTrue(found.isPresent());
        assertEquals(1000L, found.get().departmentId());
        assertEquals("MECH", found.get().departmentCode());

        spy.lookupDepartment = null;
        assertTrue(dao.findById(spy::asConnection, 999L).isEmpty());
        assertEquals(2, spy.connectionsOpened);

        assertTrue(dao.findById(spy::asConnection, null).isEmpty());
        assertTrue(dao.findById(spy::asConnection, 0L).isEmpty());
        assertTrue(dao.findById(spy::asConnection, -1L).isEmpty());
        assertEquals(2, spy.connectionsOpened);
    }

    @Test
    void createInsertsRetrievesGeneratedKeyAndLooksUpOnSameConnectionBeforeCommit() throws SQLException {
        DepartmentDao dao = new DepartmentDao();
        DeptTxSpy spy = new DeptTxSpy();
        spy.generatedDepartmentId = 1000L;
        spy.lookupDepartment = new Department(1000L, "AIML", "Artificial Intelligence and Machine Learning");

        Department created = dao.create(
            spy::asConnection,
            new DepartmentRequest("aiml", "Artificial Intelligence and Machine Learning")
        );

        assertEquals(1000L, created.departmentId());
        assertEquals("AIML", created.departmentCode());
        assertArrayEquals(new String[]{"department_id"}, spy.generatedKeyColumns);
        assertEquals(1, spy.connectionsOpened);
        assertEquals(
            List.of("setAutoCommit(false)", "EXISTS_CODE", "EXISTS_NAME", "INSERT", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void createRollsBackOnDuplicateCodeNameOrMissingAndInvalidGeneratedKey() {
        DepartmentDao dao = new DepartmentDao();
        DepartmentRequest req = new DepartmentRequest("CSE", "Computer Science");

        DeptTxSpy dupCode = new DeptTxSpy();
        dupCode.codeExists = true;
        assertThrows(ConflictException.class, () -> dao.create(dupCode::asConnection, req));
        assertEquals(0, dupCode.commits);
        assertEquals(1, dupCode.rollbacks);
        assertFalse(dupCode.events.contains("INSERT"));

        DeptTxSpy dupName = new DeptTxSpy();
        dupName.nameExists = true;
        assertThrows(ConflictException.class, () -> dao.create(dupName::asConnection, req));
        assertEquals(0, dupName.commits);
        assertEquals(1, dupName.rollbacks);

        DeptTxSpy missingKey = new DeptTxSpy();
        missingKey.generatedDepartmentId = null;
        SQLException missingEx = assertThrows(SQLException.class, () -> dao.create(missingKey::asConnection, req));
        assertTrue(missingEx.getMessage().contains("generated department_id"));
        assertEquals(0, missingKey.commits);
        assertEquals(1, missingKey.rollbacks);

        DeptTxSpy invalidKey = new DeptTxSpy();
        invalidKey.generatedDepartmentId = 0L;
        SQLException invalidEx = assertThrows(SQLException.class, () -> dao.create(invalidKey::asConnection, req));
        assertTrue(invalidEx.getMessage().contains("missing or invalid"));
        assertEquals(0, invalidKey.commits);
        assertEquals(1, invalidKey.rollbacks);
    }

    @Test
    void updateLocksRowAcceptsUnchangedValuesExcludesSelfAndRejectsMissingOrDuplicates() throws SQLException {
        DepartmentDao dao = new DepartmentDao();
        DeptTxSpy okSpy = new DeptTxSpy();
        okSpy.lockFound = true;
        okSpy.lookupDepartment = new Department(1000L, "CSE", "Computer Science & Engineering");

        Department updated = dao.update(
            okSpy::asConnection,
            1000L,
            new DepartmentRequest("CSE", "Computer Science & Engineering")
        );
        assertEquals(1000L, updated.departmentId());
        assertEquals(1000L, okSpy.otherCodeExcludedId);
        assertEquals(1000L, okSpy.otherNameExcludedId);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "EXISTS_OTHER_CODE", "EXISTS_OTHER_NAME", "UPDATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            okSpy.events
        );
        assertEquals(1, okSpy.commits);

        DeptTxSpy missingSpy = new DeptTxSpy();
        missingSpy.lockFound = false;
        assertThrows(ResourceNotFoundException.class, () -> dao.update(missingSpy::asConnection, 999L, new DepartmentRequest("IT", "Info Tech")));
        assertEquals(1, missingSpy.rollbacks);

        DeptTxSpy dupOtherCode = new DeptTxSpy();
        dupOtherCode.lockFound = true;
        dupOtherCode.otherCodeExists = true;
        assertThrows(ConflictException.class, () -> dao.update(dupOtherCode::asConnection, 1000L, new DepartmentRequest("ECE", "Info Tech")));
        assertEquals(1, dupOtherCode.rollbacks);
        assertFalse(dupOtherCode.events.contains("UPDATE"));
    }

    @Test
    void deleteByIdDeletesUnlinkedDepartmentAndBlocksReferencedOrConcurrentFkViolation() throws SQLException {
        DepartmentDao dao = new DepartmentDao();

        // 1. Unlinked department deletes cleanly and verifies absence on same connection before commit
        DeptTxSpy unlinked = new DeptTxSpy();
        unlinked.lockFound = true;
        unlinked.hasStudents = false;
        unlinked.lookupDepartment = null;
        dao.deleteById(unlinked::asConnection, 1000L);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "HAS_STUDENTS", "DELETE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            unlinked.events
        );
        assertEquals(1, unlinked.commits);

        // 2. Referenced department (ACTIVE or INACTIVE student) is rejected without deleting/reassigning students
        DeptTxSpy referenced = new DeptTxSpy();
        referenced.lockFound = true;
        referenced.hasStudents = true;
        ConflictException conflict = assertThrows(ConflictException.class, () -> dao.deleteById(referenced::asConnection, 1L));
        assertEquals(DepartmentDao.REFERENCED_DEPARTMENT_DELETE_CONFLICT_MESSAGE, conflict.getMessage());
        assertFalse(referenced.events.contains("DELETE"));
        assertEquals(1, referenced.rollbacks);

        // 3. Missing department throws ResourceNotFoundException
        DeptTxSpy missing = new DeptTxSpy();
        missing.lockFound = false;
        assertThrows(ResourceNotFoundException.class, () -> dao.deleteById(missing::asConnection, 404L));
        assertEquals(1, missing.rollbacks);

        // 4. Concurrent ORA-02292 rolls back cleanly
        DeptTxSpy fkRace = new DeptTxSpy();
        fkRace.lockFound = true;
        fkRace.hasStudents = false;
        SQLException fkErr = new SQLException("ORA-02292: child record found", "23000", 2292);
        fkRace.deleteFailure = fkErr;
        SQLException thrown = assertThrows(SQLException.class, () -> dao.deleteById(fkRace::asConnection, 2L));
        assertSame(fkErr, thrown);
        assertEquals(1, fkRace.rollbacks);
        assertTrue(fkRace.autoCommit);
    }

    private static final class DeptTxSpy {
        final List<String> events = new ArrayList<>();
        boolean autoCommit = true;
        boolean lockFound;
        boolean codeExists;
        boolean nameExists;
        boolean otherCodeExists;
        boolean otherNameExists;
        boolean hasStudents;
        Long otherCodeExcludedId;
        Long otherNameExcludedId;
        Long generatedDepartmentId;
        Department lookupDepartment;
        List<Department> allRows = List.of();
        String[] generatedKeyColumns;
        SQLException deleteFailure;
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
                        yield null;
                    }
                    case "rollback" -> {
                        rollbacks++;
                        events.add("rollback");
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
            boolean isOtherCode = sql.contains("UPPER(department_code)") && sql.contains("department_id <> ?");
            boolean isOtherName = sql.contains("LOWER(department_name)") && sql.contains("department_id <> ?");
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setString" -> null;
                    case "setLong" -> {
                        if (isOtherCode && ((Integer) args[0]) == 2) {
                            otherCodeExcludedId = (Long) args[1];
                        } else if (isOtherName && ((Integer) args[0]) == 2) {
                            otherNameExcludedId = (Long) args[1];
                        }
                        yield null;
                    }
                    case "executeQuery" -> {
                        if (sql.contains("FOR UPDATE")) {
                            events.add("LOCK_FOR_UPDATE");
                            yield booleanRow(lockFound);
                        }
                        if (sql.contains("FROM students")) {
                            events.add("HAS_STUDENTS");
                            yield booleanRow(hasStudents);
                        }
                        if (isOtherCode) {
                            events.add("EXISTS_OTHER_CODE");
                            yield booleanRow(otherCodeExists);
                        }
                        if (isOtherName) {
                            events.add("EXISTS_OTHER_NAME");
                            yield booleanRow(otherNameExists);
                        }
                        if (sql.contains("UPPER(department_code)")) {
                            events.add("EXISTS_CODE");
                            yield booleanRow(codeExists);
                        }
                        if (sql.contains("LOWER(department_name)")) {
                            events.add("EXISTS_NAME");
                            yield booleanRow(nameExists);
                        }
                        if (sql.contains("ORDER BY")) {
                            events.add("FIND_ALL");
                            yield departmentListResultSet(allRows);
                        }
                        events.add("FIND_BY_ID");
                        yield departmentListResultSet(lookupDepartment == null ? List.of() : List.of(lookupDepartment));
                    }
                    case "executeUpdate" -> {
                        if (sql.trim().startsWith("INSERT")) {
                            events.add("INSERT");
                            yield 1;
                        }
                        if (sql.trim().startsWith("UPDATE")) {
                            events.add("UPDATE");
                            yield 1;
                        }
                        events.add("DELETE");
                        if (deleteFailure != null) {
                            throw deleteFailure;
                        }
                        yield 1;
                    }
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedDepartmentId);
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

        private static ResultSet departmentListResultSet(List<Department> rows) {
            final int[] index = {-1};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++index[0] < rows.size();
                    case "wasNull" -> lastNull[0];
                    case "getLong" -> {
                        Long id = rows.get(index[0]).departmentId();
                        lastNull[0] = (id == null);
                        yield id == null ? 0L : id;
                    }
                    case "getString" -> {
                        Department d = rows.get(index[0]);
                        String col = (String) args[0];
                        String val = "department_code".equals(col) ? d.departmentCode() : d.departmentName();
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
