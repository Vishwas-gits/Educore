package com.educore.dao;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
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

class SemesterDaoTest {

    @Test
    void sqlDefinitionsEnforceDeterministicOrderingRowLockingAndAllEnrollmentStatusProtection() {
        assertTrue(SemesterDao.FIND_ALL_SQL.contains(
            "ORDER BY academic_year DESC, semester_number ASC, term ASC, semester_id ASC"
        ));
        assertTrue(SemesterDao.LOCK_SEMESTER_FOR_UPDATE_SQL.contains("FOR UPDATE"));
        assertFalse(SemesterDao.LOCK_SEMESTER_FOR_UPDATE_SQL.toUpperCase().contains("LOCK TABLE"));

        // Must protect ACTIVE, COMPLETED, and WITHDRAWN enrollments (no status predicate)
        assertTrue(SemesterDao.HAS_REFERENCING_ENROLLMENT_SQL.contains("FROM enrollments"));
        assertTrue(SemesterDao.HAS_REFERENCING_ENROLLMENT_SQL.contains("WHERE semester_id = ?"));
        assertFalse(SemesterDao.HAS_REFERENCING_ENROLLMENT_SQL.toUpperCase().contains("STATUS"));

        assertTrue(SemesterDao.DELETE_SEMESTER_SQL.contains("DELETE FROM semesters"));
        assertFalse(SemesterDao.DELETE_SEMESTER_SQL.toLowerCase().contains("enrollments"));
    }

    @Test
    void findAllAndFindByIdHandlePopulatedEmptyAndNonPositiveIds() throws SQLException {
        SemesterDao dao = new SemesterDao();

        SemTxSpy populated = new SemTxSpy();
        populated.allRows = List.of(
            new Semester(1000L, 1, "2027-2028", "ODD"),
            new Semester(1001L, 2, "2026-2027", "ODD")
        );
        List<Semester> list = dao.findAll(populated::asConnection);
        assertEquals(2, list.size());
        assertEquals(1000L, list.get(0).semesterId());
        assertEquals(2, list.get(1).semesterNumber());
        assertEquals("ODD", list.get(1).term());

        SemTxSpy empty = new SemTxSpy();
        empty.allRows = List.of();
        assertTrue(dao.findAll(empty::asConnection).isEmpty());

        SemTxSpy byId = new SemTxSpy();
        byId.lookupSemester = new Semester(1001L, 2, "2026-2027", "ODD");
        Optional<Semester> found = dao.findById(byId::asConnection, 1001L);
        assertTrue(found.isPresent());
        assertEquals(1001L, found.get().semesterId());

        byId.lookupSemester = null;
        assertTrue(dao.findById(byId::asConnection, 999L).isEmpty());
        assertEquals(2, byId.connectionsOpened);

        assertTrue(dao.findById(byId::asConnection, null).isEmpty());
        assertTrue(dao.findById(byId::asConnection, 0L).isEmpty());
        assertTrue(dao.findById(byId::asConnection, -5L).isEmpty());
        assertEquals(2, byId.connectionsOpened);
    }

    @Test
    void createInsertsRetrievesGeneratedKeyAndLooksUpOnSameConnectionWithLargeId() throws SQLException {
        SemesterDao dao = new SemesterDao();
        SemTxSpy spy = new SemTxSpy();
        spy.generatedSemesterId = 1000L;
        spy.lookupSemester = new Semester(1000L, 2, "2026-2027", "ODD");

        // Explicitly verifies Semester 2 + ODD compatibility with Vijay's 03_seed.sql
        Semester created = dao.create(spy::asConnection, new SemesterRequest(2, "2026-2027", "odd"));

        assertEquals(1000L, created.semesterId());
        assertEquals(2, created.semesterNumber());
        assertEquals("2026-2027", created.academicYear());
        assertEquals("ODD", created.term());
        assertArrayEquals(new String[]{"semester_id"}, spy.generatedKeyColumns);
        assertEquals(1, spy.connectionsOpened);
        assertEquals(
            List.of("setAutoCommit(false)", "EXISTS_COMPOSITE", "INSERT", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void createRollsBackOnDuplicateCompositeKeyOrMissingAndInvalidGeneratedKey() {
        SemesterDao dao = new SemesterDao();
        SemesterRequest req = new SemesterRequest(3, "2026-2027", "ODD");

        SemTxSpy dupSpy = new SemTxSpy();
        dupSpy.compositeExists = true;
        assertThrows(ConflictException.class, () -> dao.create(dupSpy::asConnection, req));
        assertFalse(dupSpy.events.contains("INSERT"));
        assertEquals(1, dupSpy.rollbacks);

        SemTxSpy missingKey = new SemTxSpy();
        missingKey.generatedSemesterId = null;
        SQLException missingEx = assertThrows(SQLException.class, () -> dao.create(missingKey::asConnection, req));
        assertTrue(missingEx.getMessage().contains("generated semester_id"));
        assertEquals(1, missingKey.rollbacks);

        SemTxSpy zeroKey = new SemTxSpy();
        zeroKey.generatedSemesterId = 0L;
        SQLException zeroEx = assertThrows(SQLException.class, () -> dao.create(zeroKey::asConnection, req));
        assertTrue(zeroEx.getMessage().contains("missing or invalid"));
        assertEquals(1, zeroKey.rollbacks);
    }

    @Test
    void updateSucceedsWhenUnreferencedSkipsWriteWhenUnchangedAndProtectsReferencedHistory() throws SQLException {
        SemesterDao dao = new SemesterDao();

        // 1. Unreferenced semester updates cleanly and excludes self from duplicate check
        SemTxSpy updateSpy = new SemTxSpy();
        updateSpy.lockedSemester = new Semester(1000L, 1, "2026-2027", "ODD");
        updateSpy.hasEnrollments = false;
        updateSpy.lookupSemester = new Semester(1000L, 2, "2027-2028", "EVEN");

        Semester updated = dao.update(updateSpy::asConnection, 1000L, new SemesterRequest(2, "2027-2028", "even"));
        assertEquals(1000L, updated.semesterId());
        assertEquals("2027-2028", updated.academicYear());
        assertEquals(1000L, updateSpy.otherCompositeExcludedId);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "HAS_ENROLLMENTS", "EXISTS_OTHER_COMPOSITE", "UPDATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            updateSpy.events
        );
        assertEquals(1, updateSpy.commits);

        // 2. Unchanged request succeeds without issuing UPDATE (even if referenced!)
        SemTxSpy unchangedSpy = new SemTxSpy();
        unchangedSpy.lockedSemester = new Semester(1000L, 3, "2026-2027", "ODD");
        unchangedSpy.hasEnrollments = true;

        Semester unchanged = dao.update(unchangedSpy::asConnection, 1000L, new SemesterRequest(3, "2026-2027", "odd"));
        assertEquals(1000L, unchanged.semesterId());
        assertEquals(List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "commit", "setAutoCommit(true)", "close"), unchangedSpy.events);
        assertFalse(unchangedSpy.events.contains("UPDATE"));

        // 3. Changing a referenced semester is rejected to preserve academic history
        SemTxSpy referencedSpy = new SemTxSpy();
        referencedSpy.lockedSemester = new Semester(1000L, 3, "2026-2027", "ODD");
        referencedSpy.hasEnrollments = true;
        ConflictException conflict = assertThrows(
            ConflictException.class,
            () -> dao.update(referencedSpy::asConnection, 1000L, new SemesterRequest(4, "2026-2027", "ODD"))
        );
        assertEquals(SemesterDao.REFERENCED_SEMESTER_UPDATE_CONFLICT_MESSAGE, conflict.getMessage());
        assertFalse(referencedSpy.events.contains("UPDATE"));
        assertEquals(1, referencedSpy.rollbacks);

        // 4. Missing semester throws ResourceNotFoundException
        SemTxSpy missingSpy = new SemTxSpy();
        missingSpy.lockedSemester = null;
        assertThrows(ResourceNotFoundException.class, () -> dao.update(missingSpy::asConnection, 999L, new SemesterRequest(1, "2026-2027", "ODD")));
        assertEquals(1, missingSpy.rollbacks);

        // 5. Duplicate composite key owned by another semester throws ConflictException
        SemTxSpy dupOtherSpy = new SemTxSpy();
        dupOtherSpy.lockedSemester = new Semester(1000L, 1, "2026-2027", "ODD");
        dupOtherSpy.otherCompositeExists = true;
        assertThrows(ConflictException.class, () -> dao.update(dupOtherSpy::asConnection, 1000L, new SemesterRequest(2, "2026-2027", "ODD")));
        assertFalse(dupOtherSpy.events.contains("UPDATE"));
        assertEquals(1, dupOtherSpy.rollbacks);
    }

    @Test
    void deleteByIdDeletesUnreferencedAndProtectsAllEnrollmentStatusesAndConcurrentOra02292() throws SQLException {
        SemesterDao dao = new SemesterDao();

        // 1. Unreferenced semester deletes cleanly and verifies absence on same connection
        SemTxSpy unlinked = new SemTxSpy();
        unlinked.lockedSemester = new Semester(1000L, 8, "2028-2029", "EVEN");
        unlinked.hasEnrollments = false;
        unlinked.lookupSemester = null;
        dao.deleteById(unlinked::asConnection, 1000L);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "HAS_ENROLLMENTS", "DELETE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            unlinked.events
        );
        assertEquals(1, unlinked.commits);

        // 2. Referenced by ACTIVE, COMPLETED, or WITHDRAWN enrollments -> blocked without deleting enrollments
        for (String status : List.of("ACTIVE", "COMPLETED", "WITHDRAWN")) {
            SemTxSpy refSpy = new SemTxSpy();
            refSpy.lockedSemester = new Semester(1000L, 3, "2026-2027", "ODD");
            refSpy.hasEnrollments = true;
            refSpy.simulatedEnrollmentStatus = status;

            ConflictException conflict = assertThrows(ConflictException.class, () -> dao.deleteById(refSpy::asConnection, 1000L));
            assertEquals(SemesterDao.REFERENCED_SEMESTER_DELETE_CONFLICT_MESSAGE, conflict.getMessage());
            assertFalse(refSpy.events.contains("DELETE"));
            assertEquals(1, refSpy.rollbacks);
        }

        // 3. Missing semester -> ResourceNotFoundException
        SemTxSpy missing = new SemTxSpy();
        missing.lockedSemester = null;
        assertThrows(ResourceNotFoundException.class, () -> dao.deleteById(missing::asConnection, 404L));
        assertEquals(1, missing.rollbacks);

        // 4. Concurrent ORA-02292 rolls back cleanly
        SemTxSpy fkRace = new SemTxSpy();
        fkRace.lockedSemester = new Semester(1000L, 3, "2026-2027", "ODD");
        fkRace.hasEnrollments = false;
        SQLException fkErr = new SQLException("ORA-02292: child record found", "23000", 2292);
        fkRace.deleteFailure = fkErr;
        SQLException thrown = assertThrows(SQLException.class, () -> dao.deleteById(fkRace::asConnection, 1000L));
        assertSame(fkErr, thrown);
        assertEquals(1, fkRace.rollbacks);
        assertTrue(fkRace.autoCommit);
    }

    private static final class SemTxSpy {
        final List<String> events = new ArrayList<>();
        boolean autoCommit = true;
        Semester lockedSemester;
        boolean compositeExists;
        boolean otherCompositeExists;
        boolean hasEnrollments;
        String simulatedEnrollmentStatus;
        Long otherCompositeExcludedId;
        Long generatedSemesterId;
        Semester lookupSemester;
        List<Semester> allRows = List.of();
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
            boolean isOtherComposite = sql.contains("UPPER(term) = ?") && sql.contains("semester_id <> ?");
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setInt", "setString" -> null;
                    case "setLong" -> {
                        if (isOtherComposite && ((Integer) args[0]) == 4) {
                            otherCompositeExcludedId = (Long) args[1];
                        }
                        yield null;
                    }
                    case "executeQuery" -> {
                        if (sql.contains("FOR UPDATE")) {
                            events.add("LOCK_FOR_UPDATE");
                            yield semesterListResultSet(lockedSemester == null ? List.of() : List.of(lockedSemester));
                        }
                        if (sql.contains("FROM enrollments")) {
                            events.add("HAS_ENROLLMENTS");
                            yield booleanRow(hasEnrollments);
                        }
                        if (isOtherComposite) {
                            events.add("EXISTS_OTHER_COMPOSITE");
                            yield booleanRow(otherCompositeExists);
                        }
                        if (sql.contains("UPPER(term) = ?")) {
                            events.add("EXISTS_COMPOSITE");
                            yield booleanRow(compositeExists);
                        }
                        if (sql.contains("ORDER BY")) {
                            events.add("FIND_ALL");
                            yield semesterListResultSet(allRows);
                        }
                        events.add("FIND_BY_ID");
                        yield semesterListResultSet(lookupSemester == null ? List.of() : List.of(lookupSemester));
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
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedSemesterId);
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

        private static ResultSet semesterListResultSet(List<Semester> rows) {
            final int[] index = {-1};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> ++index[0] < rows.size();
                    case "wasNull" -> lastNull[0];
                    case "getLong" -> {
                        Long id = rows.get(index[0]).semesterId();
                        lastNull[0] = (id == null);
                        yield id == null ? 0L : id;
                    }
                    case "getInt" -> {
                        Integer num = rows.get(index[0]).semesterNumber();
                        lastNull[0] = (num == null);
                        yield num == null ? 0 : num;
                    }
                    case "getString" -> {
                        Semester s = rows.get(index[0]);
                        String col = (String) args[0];
                        String val = "academic_year".equals(col) ? s.academicYear() : s.term();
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
