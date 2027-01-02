package com.educore;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

class StudentDaoTest {

    @Test
    void formatLookupPreservesExactDayOneOutputWithActiveSemester() {
        Student student = new Student(
            1L,
            "CSE001",
            "Nila Demo",
            "nila@example.org",
            null,
            null,
            1L,
            "CSE",
            "Computer Science and Engineering",
            "ACTIVE",
            3
        );

        assertEquals(
            "CSE001 | Nila Demo | CSE | Semester 3",
            StudentDao.formatLookup(Optional.of(student))
        );
    }

    @Test
    void formatLookupPreservesOutputWithoutActiveSemester() {
        Student student = new Student(
            2L,
            "CSE002",
            "Asha Test",
            "asha@example.org",
            null,
            null,
            1L,
            "CSE",
            "Computer Science and Engineering",
            "ACTIVE",
            null
        );

        assertEquals(
            "CSE002 | Asha Test | CSE | No active semester",
            StudentDao.formatLookup(Optional.of(student))
        );
    }

    @Test
    void formatLookupReturnsNotFoundMessageForEmptyOptional() {
        assertEquals("No student found", StudentDao.formatLookup(Optional.empty()));
    }

    @Test
    void lookupReturnsNotFoundForBlankOrNullInputWithoutTouchingDatabase() throws SQLException {
        assertEquals("No student found", StudentDao.lookup(null));
        assertEquals("No student found", StudentDao.lookup("   "));
    }

    @Test
    void mapRowHandlesNullableSemesterPhoneAndDateOfBirth() throws SQLException {
        Map<String, Object> values = new HashMap<>();
        values.put("student_id", 10L);
        values.put("register_number", "CSE010");
        values.put("student_name", "No Enrollment Student");
        values.put("email", "cse010@example.org");
        values.put("phone", null);
        values.put("date_of_birth", null);
        values.put("department_id", 1L);
        values.put("department_code", "CSE");
        values.put("department_name", "Computer Science and Engineering");
        values.put("status", "ACTIVE");
        values.put("semester_number", null);

        Student student = StudentDao.mapRow(stubResultSet(values));

        assertEquals(10L, student.studentId());
        assertEquals("CSE010", student.registerNumber());
        assertEquals("No Enrollment Student", student.studentName());
        assertEquals("cse010@example.org", student.email());
        assertNull(student.phone());
        assertNull(student.dateOfBirth());
        assertEquals(1L, student.departmentId());
        assertEquals("CSE", student.departmentCode());
        assertEquals("ACTIVE", student.status());
        assertNull(student.currentSemesterNumber());
        assertEquals("No active semester", student.currentSemesterLabel());
    }

    @Test
    void mapRowMapsPopulatedFieldsIncludingActiveSemesterAndDateOfBirth() throws SQLException {
        Map<String, Object> values = new HashMap<>();
        values.put("student_id", 1L);
        values.put("register_number", "CSE001");
        values.put("student_name", "Nila Demo");
        values.put("email", "nila@example.org");
        values.put("phone", "9876543210");
        values.put("date_of_birth", Date.valueOf(LocalDate.of(2005, 6, 15)));
        values.put("department_id", 1L);
        values.put("department_code", "CSE");
        values.put("department_name", "Computer Science and Engineering");
        values.put("status", "ACTIVE");
        values.put("semester_number", 3);

        Student student = StudentDao.mapRow(stubResultSet(values));

        assertEquals(1L, student.studentId());
        assertEquals("9876543210", student.phone());
        assertEquals(LocalDate.of(2005, 6, 15), student.dateOfBirth());
        assertEquals(3, student.currentSemesterNumber());
        assertEquals("Semester 3", student.currentSemesterLabel());
    }

    @Test
    void escapeLikeEscapesWildcardsAndBackslash() {
        assertEquals("100\\%\\_TEST\\\\A", StudentDao.escapeLike("100%_TEST\\A"));
    }

    @Test
    void buildSearchQueryKeepsActiveConditionInLeftJoinAndSupportsCombinedFilters() {
        StudentDao.SearchQuery query = StudentDao.buildSearchQuery("  ni%_la  ", 2L, 3);

        assertTrue(query.sql().contains("LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'"));
        assertTrue(query.sql().contains("UPPER(s.register_number) = ? OR UPPER(s.student_name) LIKE ? ESCAPE '\\'"));
        assertTrue(query.sql().contains("s.department_id = ?"));
        assertTrue(query.sql().contains("t.semester_number = ?"));
        assertTrue(query.sql().endsWith("ORDER BY s.register_number ASC, s.student_id ASC"));
        assertEquals(List.of("NI%_LA", "%NI\\%\\_LA%", 2L, 3), query.parameters());
    }

    @Test
    void buildSearchQuerySupportsFilterOnlyAndUnfilteredSearches() {
        StudentDao.SearchQuery deptOnly = StudentDao.buildSearchQuery(null, 1L, null);
        assertTrue(deptOnly.sql().contains("WHERE s.department_id = ?"));
        assertFalse(deptOnly.sql().contains("t.semester_number = ?"));
        assertEquals(List.of(1L), deptOnly.parameters());

        StudentDao.SearchQuery unfiltered = StudentDao.buildSearchQuery("   ", null, null);
        assertFalse(unfiltered.sql().substring(unfiltered.sql().indexOf("FROM students s")).contains("WHERE"));
        assertTrue(unfiltered.sql().endsWith("ORDER BY s.register_number ASC, s.student_id ASC"));
        assertTrue(unfiltered.parameters().isEmpty());
    }

    @Test
    void findByIdReturnsMappedStudentWithDepartmentAndActiveSemester() throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.lookupRow = sampleStudentRow(
            7L, "CSE007", "Nila Demo", "nila@example.org", "9876543210",
            LocalDate.of(2005, 6, 15), 1L, "CSE", "Computer Science and Engineering", "ACTIVE", 3
        );

        Optional<Student> found = dao.findById(spy::asConnection, 7L);

        assertTrue(found.isPresent());
        Student student = found.get();
        assertEquals(7L, student.studentId());
        assertEquals("CSE007", student.registerNumber());
        assertEquals("CSE", student.departmentCode());
        assertEquals(3, student.currentSemesterNumber());
        assertEquals(1, spy.connectionsOpened);
        assertEquals(1, spy.closes);
    }

    @Test
    void findByIdReturnsEmptyForMissingOrNonPositiveStudentId() throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.lookupRow = null;

        assertTrue(dao.findById(spy::asConnection, 999L).isEmpty());
        assertEquals(1, spy.connectionsOpened);
        assertEquals(1, spy.closes);

        assertTrue(dao.findById(spy::asConnection, null).isEmpty());
        assertTrue(dao.findById(spy::asConnection, 0L).isEmpty());
        assertTrue(dao.findById(spy::asConnection, -5L).isEmpty());
        assertEquals(1, spy.connectionsOpened);
    }

    @Test
    void createExecutesInSingleTransactionRetrievesGeneratedKeyAndLooksUpOnSameConnectionBeforeCommit()
            throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        LocalDate dob = LocalDate.of(2005, 4, 12);
        spy.departmentExists = true;
        spy.generatedStudentId = 101L;
        spy.lookupRow = sampleStudentRow(
            101L, "CSE101", "Arun Kumar", "arun@example.org", "+91-9876543210",
            dob, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );

        Student created = dao.create(
            spy::asConnection,
            new StudentCreateRequest("CSE101", "Arun Kumar", "arun@example.org", "+91-9876543210", dob, 1L, 10L)
        );

        assertEquals(101L, created.studentId());
        assertEquals("CSE101", created.registerNumber());
        assertEquals("ACTIVE", created.status());
        assertNull(created.currentSemesterNumber());
        assertEquals(dob, created.dateOfBirth());
        assertArrayEquals(new String[]{"student_id"}, spy.generatedKeyColumns);
        assertEquals("+91-9876543210", spy.boundInsertParams.get(4));
        assertEquals(Date.valueOf(dob), spy.boundInsertParams.get(5));
        assertEquals(1, spy.connectionsOpened);
        assertEquals(
            List.of(
                "setAutoCommit(false)", "EXISTS_DEPT", "LOCK_SECTION", "COUNT_OCCUPIED",
                "EXISTS_REG", "EXISTS_EMAIL",
                "INSERT", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"
            ),
            spy.events
        );
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void createBindsSqlNullForOptionalPhoneAndDateOfBirth() throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.departmentExists = true;
        spy.generatedStudentId = 102L;
        spy.lookupRow = sampleStudentRow(
            102L, "CSE102", "No Optional Fields", "noopt@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );

        Student created = dao.create(
            spy::asConnection,
            new StudentCreateRequest("CSE102", "No Optional Fields", "noopt@example.org", null, null, 1L, 10L)
        );

        assertEquals(102L, created.studentId());
        assertNull(created.phone());
        assertNull(created.dateOfBirth());
        assertEquals(Types.VARCHAR, spy.boundNullTypes.get(4));
        assertEquals(Types.DATE, spy.boundNullTypes.get(5));
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void createRollsBackCleanlyOnMissingDepartmentOrDuplicateRegisterOrDuplicateEmail() {
        StudentDao dao = new StudentDao();
        StudentCreateRequest request = new StudentCreateRequest(
            "CSE103", "Duplicate Test", "dup@example.org", null, null, 99L, 10L
        );

        StudentTxSpy missingDept = new StudentTxSpy();
        missingDept.departmentExists = false;
        assertThrows(ValidationException.class, () -> dao.create(missingDept::asConnection, request));
        assertEquals(List.of("setAutoCommit(false)", "EXISTS_DEPT", "rollback", "setAutoCommit(true)", "close"), missingDept.events);
        assertEquals(0, missingDept.commits);
        assertEquals(1, missingDept.rollbacks);
        assertEquals(0, missingDept.aborts);

        StudentTxSpy dupReg = new StudentTxSpy();
        dupReg.departmentExists = true;
        dupReg.sectionDeptId = 99L;
        dupReg.registerExists = true;
        assertThrows(ConflictException.class, () -> dao.create(dupReg::asConnection, request));
        assertEquals(List.of("setAutoCommit(false)", "EXISTS_DEPT", "LOCK_SECTION", "COUNT_OCCUPIED", "EXISTS_REG", "rollback", "setAutoCommit(true)", "close"), dupReg.events);
        assertEquals(0, dupReg.commits);
        assertEquals(1, dupReg.rollbacks);

        StudentTxSpy dupEmail = new StudentTxSpy();
        dupEmail.departmentExists = true;
        dupEmail.sectionDeptId = 99L;
        dupEmail.emailExists = true;
        assertThrows(ConflictException.class, () -> dao.create(dupEmail::asConnection, request));
        assertEquals(
            List.of("setAutoCommit(false)", "EXISTS_DEPT", "LOCK_SECTION", "COUNT_OCCUPIED", "EXISTS_REG", "EXISTS_EMAIL", "rollback", "setAutoCommit(true)", "close"),
            dupEmail.events
        );
        assertEquals(0, dupEmail.commits);
        assertEquals(1, dupEmail.rollbacks);
    }

    @Test
    void createRollsBackWhenGeneratedKeyIsMissingOrInvalidOrAffectedRowCountIsUnexpected() {
        StudentDao dao = new StudentDao();
        StudentCreateRequest request = new StudentCreateRequest(
            "CSE104", "Key Failure", "key@example.org", null, null, 1L, 10L
        );

        StudentTxSpy missingKey = new StudentTxSpy();
        missingKey.departmentExists = true;
        missingKey.generatedStudentId = null;
        SQLException missingEx = assertThrows(SQLException.class, () -> dao.create(missingKey::asConnection, request));
        assertTrue(missingEx.getMessage().contains("generated student_id"));
        assertEquals(0, missingKey.commits);
        assertEquals(1, missingKey.rollbacks);
        assertTrue(missingKey.autoCommit);

        StudentTxSpy zeroKey = new StudentTxSpy();
        zeroKey.departmentExists = true;
        zeroKey.generatedStudentId = 0L;
        SQLException zeroEx = assertThrows(SQLException.class, () -> dao.create(zeroKey::asConnection, request));
        assertTrue(zeroEx.getMessage().contains("missing or invalid"));
        assertEquals(0, zeroKey.commits);
        assertEquals(1, zeroKey.rollbacks);
        assertTrue(zeroKey.autoCommit);

        StudentTxSpy badRowCount = new StudentTxSpy();
        badRowCount.departmentExists = true;
        badRowCount.affectedRows = 0;
        SQLException rowCountEx = assertThrows(SQLException.class, () -> dao.create(badRowCount::asConnection, request));
        assertTrue(rowCountEx.getMessage().contains("Expected 1 inserted student row"));
        assertEquals(0, badRowCount.commits);
        assertEquals(1, badRowCount.rollbacks);
        assertTrue(badRowCount.autoCommit);
    }

    @Test
    void createRollsBackWhenPostInsertLookupFailsOrReturnsMismatchedId() {
        StudentDao dao = new StudentDao();
        StudentCreateRequest request = new StudentCreateRequest(
            "CSE105", "Lookup Failure", "lookup@example.org", null, null, 1L, 10L
        );

        StudentTxSpy emptyLookup = new StudentTxSpy();
        emptyLookup.departmentExists = true;
        emptyLookup.generatedStudentId = 105L;
        emptyLookup.lookupRow = null;
        SQLException emptyEx = assertThrows(SQLException.class, () -> dao.create(emptyLookup::asConnection, request));
        assertTrue(emptyEx.getMessage().contains("could not be retrieved"));
        assertEquals(0, emptyLookup.commits);
        assertEquals(1, emptyLookup.rollbacks);
        assertTrue(emptyLookup.autoCommit);

        StudentTxSpy mismatchedLookup = new StudentTxSpy();
        mismatchedLookup.departmentExists = true;
        mismatchedLookup.generatedStudentId = 105L;
        mismatchedLookup.lookupRow = sampleStudentRow(
            999L, "CSE105", "Lookup Failure", "lookup@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );
        SQLException mismatchEx = assertThrows(SQLException.class, () -> dao.create(mismatchedLookup::asConnection, request));
        assertTrue(mismatchEx.getMessage().contains("does not match"));
        assertEquals(0, mismatchedLookup.commits);
        assertEquals(1, mismatchedLookup.rollbacks);
    }

    @Test
    void createDoesNotRestoreAutoCommitAndAbortsConnectionOnFailedRollbackOrCommitAndCleanupFailures() {
        StudentDao dao = new StudentDao();
        StudentCreateRequest request = new StudentCreateRequest(
            "CSE106", "Rollback Fail", "rb@example.org", null, null, 1L, 10L
        );

        // 1. Insert fails + rollback fails -> no setAutoCommit(true), abort called, rollback error suppressed
        StudentTxSpy rollbackFailSpy = new StudentTxSpy();
        rollbackFailSpy.departmentExists = true;
        SQLException insertError = new SQLException("ORA-00001: unique constraint violated", "23000", 1);
        SQLException rollbackError = new SQLException("ORA-03114: not connected", "08003", 3114);
        rollbackFailSpy.insertFailure = insertError;
        rollbackFailSpy.rollbackFailure = rollbackError;

        SQLException thrownInsert = assertThrows(
            SQLException.class,
            () -> dao.create(rollbackFailSpy::asConnection, request)
        );
        assertSame(insertError, thrownInsert);
        assertEquals(1, thrownInsert.getSuppressed().length);
        assertSame(rollbackError, thrownInsert.getSuppressed()[0]);
        assertFalse(rollbackFailSpy.autoCommit);
        assertFalse(rollbackFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, rollbackFailSpy.aborts);
        assertEquals(1, rollbackFailSpy.closes);

        // 2. Commit fails + rollback fails + abort fails + close fails -> all cleanup failures suppressed
        StudentTxSpy commitAndCleanupFailSpy = new StudentTxSpy();
        commitAndCleanupFailSpy.departmentExists = true;
        commitAndCleanupFailSpy.generatedStudentId = 106L;
        commitAndCleanupFailSpy.lookupRow = sampleStudentRow(
            106L, "CSE106", "Rollback Fail", "rb@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );
        SQLException commitError = new SQLException("ORA-03113: end-of-file", "08006", 3113);
        SQLException rbError2 = new SQLException("Rollback failed", "08003", 3114);
        SQLException abortError = new SQLException("Abort failed", "08006", 17002);
        SQLException closeError = new SQLException("Close failed", "08006", 17008);
        commitAndCleanupFailSpy.commitFailure = commitError;
        commitAndCleanupFailSpy.rollbackFailure = rbError2;
        commitAndCleanupFailSpy.abortFailure = abortError;
        commitAndCleanupFailSpy.closeFailure = closeError;

        SQLException thrownCommit = assertThrows(
            SQLException.class,
            () -> dao.create(commitAndCleanupFailSpy::asConnection, request)
        );
        assertSame(commitError, thrownCommit);
        assertEquals(3, thrownCommit.getSuppressed().length);
        assertSame(rbError2, thrownCommit.getSuppressed()[0]);
        assertSame(abortError, thrownCommit.getSuppressed()[1]);
        assertSame(closeError, thrownCommit.getSuppressed()[2]);
        assertFalse(commitAndCleanupFailSpy.autoCommit);
        assertFalse(commitAndCleanupFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, commitAndCleanupFailSpy.aborts);
        assertEquals(1, commitAndCleanupFailSpy.closes);

        // 3. Commit fails + rollback does not throw -> still uncertain, abort called, no setAutoCommit(true)
        StudentTxSpy uncertainCommitSpy = new StudentTxSpy();
        uncertainCommitSpy.departmentExists = true;
        uncertainCommitSpy.generatedStudentId = 107L;
        uncertainCommitSpy.lookupRow = sampleStudentRow(
            107L, "CSE106", "Rollback Fail", "rb@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );
        SQLException uncertainError = new SQLException("Commit outcome uncertain", "08006", 3113);
        uncertainCommitSpy.commitFailure = uncertainError;

        SQLException thrownUncertain = assertThrows(
            SQLException.class,
            () -> dao.create(uncertainCommitSpy::asConnection, request)
        );
        assertSame(uncertainError, thrownUncertain);
        assertFalse(uncertainCommitSpy.autoCommit);
        assertFalse(uncertainCommitSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, uncertainCommitSpy.rollbacks);
        assertEquals(1, uncertainCommitSpy.aborts);
        assertEquals(1, uncertainCommitSpy.closes);
    }

    @Test
    void updateStudentSqlTargetsOnlyFiveEditableColumnsAndUsesRowLevelForUpdateLock() {
        String updateSql = StudentDao.UPDATE_STUDENT_SQL;
        assertTrue(updateSql.contains("SET student_name = ?"));
        assertTrue(updateSql.contains("email = ?"));
        assertTrue(updateSql.contains("phone = ?"));
        assertTrue(updateSql.contains("date_of_birth = ?"));
        assertTrue(updateSql.contains("department_id = ?"));
        assertTrue(updateSql.contains("WHERE student_id = ?"));
        assertFalse(updateSql.contains("register_number"));
        assertFalse(updateSql.contains("status"));
        assertFalse(updateSql.toLowerCase().contains("enrollments"));
        assertFalse(updateSql.toLowerCase().contains("semesters"));

        String lockSql = StudentDao.LOCK_STUDENT_FOR_UPDATE_SQL;
        assertTrue(lockSql.contains("WHERE student_id = ?"));
        assertTrue(lockSql.contains("FOR UPDATE"));
        assertFalse(lockSql.toUpperCase().contains("LOCK TABLE"));
    }

    @Test
    void updateLocksRowAcceptsUnchangedEmailPreservesImmutableFieldsAndCommitsInSingleTransaction()
            throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        LocalDate dob = LocalDate.of(2005, 6, 15);
        spy.lockStudentFound = true;
        spy.departmentExists = true;
        spy.otherStudentEmailExists = false;
        spy.lookupRow = sampleStudentRow(
            1L, "CSE001", "நிலா தமிழ்ச்செல்வி", "nila@example.org", "+91-9876543210",
            dob, 2L, "ECE", "Electronics and Communication Engineering", "ACTIVE", 3
        );

        Student updated = dao.update(
            spy::asConnection,
            1L,
            new StudentUpdateRequest("நிலா தமிழ்ச்செல்வி", "nila@example.org", "+91-9876543210", dob, 2L)
        );

        assertEquals(1L, updated.studentId());
        assertEquals("CSE001", updated.registerNumber());
        assertEquals("நிலா தமிழ்ச்செல்வி", updated.studentName());
        assertEquals("nila@example.org", updated.email());
        assertEquals("ECE", updated.departmentCode());
        assertEquals("ACTIVE", updated.status());
        assertEquals(3, updated.currentSemesterNumber());
        assertEquals(1L, spy.otherEmailExcludedStudentId);
        assertEquals(1L, spy.boundUpdateParams.get(6));
        assertEquals(1, spy.connectionsOpened);
        assertEquals(
            List.of(
                "setAutoCommit(false)", "LOCK_FOR_UPDATE", "EXISTS_DEPT", "EXISTS_OTHER_EMAIL",
                "UPDATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"
            ),
            spy.events
        );
        assertTrue(spy.executedSqls.stream().noneMatch(s -> s.toLowerCase().contains("insert into enrollments")
            || s.toLowerCase().contains("update enrollments")
            || s.toLowerCase().contains("delete from enrollments")));
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void updateClearsOptionalPhoneAndDateOfBirthWithSqlNull() throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.lockStudentFound = true;
        spy.departmentExists = true;
        spy.lookupRow = sampleStudentRow(
            5L, "CSE005", "Cleared Optionals", "cleared@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", 2
        );

        Student updated = dao.update(
            spy::asConnection,
            5L,
            new StudentUpdateRequest("Cleared Optionals", "cleared@example.org", null, null, 1L)
        );

        assertNull(updated.phone());
        assertNull(updated.dateOfBirth());
        assertEquals(Types.VARCHAR, spy.boundUpdateNullTypes.get(3));
        assertEquals(Types.DATE, spy.boundUpdateNullTypes.get(4));
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
    }

    @Test
    void updateRollsBackCleanlyOnNonexistentStudentMissingDepartmentOrOtherStudentsEmail() {
        StudentDao dao = new StudentDao();
        StudentUpdateRequest request = new StudentUpdateRequest(
            "Updated Name", "taken@example.org", null, null, 1L
        );

        StudentTxSpy missingStudent = new StudentTxSpy();
        missingStudent.lockStudentFound = false;
        assertThrows(ResourceNotFoundException.class, () -> dao.update(missingStudent::asConnection, 999L, request));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "rollback", "setAutoCommit(true)", "close"),
            missingStudent.events
        );
        assertEquals(0, missingStudent.commits);
        assertEquals(1, missingStudent.rollbacks);
        assertEquals(0, missingStudent.aborts);

        StudentTxSpy missingDept = new StudentTxSpy();
        missingDept.lockStudentFound = true;
        missingDept.departmentExists = false;
        assertThrows(ValidationException.class, () -> dao.update(missingDept::asConnection, 1L, request));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "EXISTS_DEPT", "rollback", "setAutoCommit(true)", "close"),
            missingDept.events
        );
        assertEquals(0, missingDept.commits);
        assertEquals(1, missingDept.rollbacks);

        StudentTxSpy dupEmail = new StudentTxSpy();
        dupEmail.lockStudentFound = true;
        dupEmail.departmentExists = true;
        dupEmail.otherStudentEmailExists = true;
        assertThrows(ConflictException.class, () -> dao.update(dupEmail::asConnection, 1L, request));
        assertEquals(
            List.of(
                "setAutoCommit(false)", "LOCK_FOR_UPDATE", "EXISTS_DEPT", "EXISTS_OTHER_EMAIL",
                "rollback", "setAutoCommit(true)", "close"
            ),
            dupEmail.events
        );
        assertEquals(0, dupEmail.commits);
        assertEquals(1, dupEmail.rollbacks);
    }

    @Test
    void updateRollsBackOnUnexpectedAffectedRowCountOrFailedOrMismatchedPostUpdateLookup() {
        StudentDao dao = new StudentDao();
        StudentUpdateRequest request = new StudentUpdateRequest(
            "Updated Name", "updated@example.org", null, null, 1L
        );

        StudentTxSpy zeroRows = new StudentTxSpy();
        zeroRows.lockStudentFound = true;
        zeroRows.departmentExists = true;
        zeroRows.affectedRows = 0;
        SQLException rowEx = assertThrows(SQLException.class, () -> dao.update(zeroRows::asConnection, 1L, request));
        assertTrue(rowEx.getMessage().contains("Expected 1 updated student row"));
        assertEquals(0, zeroRows.commits);
        assertEquals(1, zeroRows.rollbacks);
        assertTrue(zeroRows.autoCommit);

        StudentTxSpy emptyLookup = new StudentTxSpy();
        emptyLookup.lockStudentFound = true;
        emptyLookup.departmentExists = true;
        emptyLookup.lookupRow = null;
        SQLException emptyEx = assertThrows(SQLException.class, () -> dao.update(emptyLookup::asConnection, 1L, request));
        assertTrue(emptyEx.getMessage().contains("could not be retrieved"));
        assertEquals(0, emptyLookup.commits);
        assertEquals(1, emptyLookup.rollbacks);
        assertTrue(emptyLookup.autoCommit);

        StudentTxSpy mismatchedValues = new StudentTxSpy();
        mismatchedValues.lockStudentFound = true;
        mismatchedValues.departmentExists = true;
        mismatchedValues.lookupRow = sampleStudentRow(
            1L, "CSE001", "Stale Name", "updated@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", 3
        );
        SQLException mismatchEx = assertThrows(SQLException.class, () -> dao.update(mismatchedValues::asConnection, 1L, request));
        assertTrue(mismatchEx.getMessage().contains("does not match updated values"));
        assertEquals(0, mismatchedValues.commits);
        assertEquals(1, mismatchedValues.rollbacks);
    }

    @Test
    void updateHandlesConcurrentUniqueViolationRollbackFailureCommitFailureAndCleanupFailure() {
        StudentDao dao = new StudentDao();
        StudentUpdateRequest request = new StudentUpdateRequest(
            "Race Update", "race@example.org", null, null, 1L
        );

        // 1. Concurrent ORA-00001 on UPDATE with clean rollback
        StudentTxSpy uniqueRaceSpy = new StudentTxSpy();
        uniqueRaceSpy.lockStudentFound = true;
        uniqueRaceSpy.departmentExists = true;
        SQLException uniqueErr = new SQLException("ORA-00001: unique constraint violated", "23000", 1);
        uniqueRaceSpy.updateFailure = uniqueErr;
        SQLException thrownUnique = assertThrows(SQLException.class, () -> dao.update(uniqueRaceSpy::asConnection, 1L, request));
        assertSame(uniqueErr, thrownUnique);
        assertTrue(uniqueRaceSpy.autoCommit);
        assertEquals(1, uniqueRaceSpy.rollbacks);
        assertEquals(0, uniqueRaceSpy.aborts);

        // 2. UPDATE failure + rollback failure -> abort connection, never setAutoCommit(true)
        StudentTxSpy rollbackFailSpy = new StudentTxSpy();
        rollbackFailSpy.lockStudentFound = true;
        rollbackFailSpy.departmentExists = true;
        SQLException updateErr = new SQLException("ORA-03113: lost connection", "08006", 3113);
        SQLException rollbackErr = new SQLException("ORA-03114: not connected", "08003", 3114);
        rollbackFailSpy.updateFailure = updateErr;
        rollbackFailSpy.rollbackFailure = rollbackErr;
        SQLException thrownUpdate = assertThrows(SQLException.class, () -> dao.update(rollbackFailSpy::asConnection, 1L, request));
        assertSame(updateErr, thrownUpdate);
        assertEquals(1, thrownUpdate.getSuppressed().length);
        assertSame(rollbackErr, thrownUpdate.getSuppressed()[0]);
        assertFalse(rollbackFailSpy.autoCommit);
        assertFalse(rollbackFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, rollbackFailSpy.aborts);
        assertEquals(1, rollbackFailSpy.closes);

        // 3. Commit failure + rollback failure + abort failure + close failure -> preserve all
        StudentTxSpy commitCleanupFailSpy = new StudentTxSpy();
        commitCleanupFailSpy.lockStudentFound = true;
        commitCleanupFailSpy.departmentExists = true;
        commitCleanupFailSpy.lookupRow = sampleStudentRow(
            1L, "CSE001", "Race Update", "race@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", 3
        );
        SQLException commitErr = new SQLException("Commit failed", "08006", 3113);
        SQLException rbErr = new SQLException("Rollback failed", "08003", 3114);
        SQLException abortErr = new SQLException("Abort failed", "08006", 17002);
        SQLException closeErr = new SQLException("Close failed", "08006", 17008);
        commitCleanupFailSpy.commitFailure = commitErr;
        commitCleanupFailSpy.rollbackFailure = rbErr;
        commitCleanupFailSpy.abortFailure = abortErr;
        commitCleanupFailSpy.closeFailure = closeErr;

        SQLException thrownCommit = assertThrows(
            SQLException.class,
            () -> dao.update(commitCleanupFailSpy::asConnection, 1L, request)
        );
        assertSame(commitErr, thrownCommit);
        assertEquals(3, thrownCommit.getSuppressed().length);
        assertSame(rbErr, thrownCommit.getSuppressed()[0]);
        assertSame(abortErr, thrownCommit.getSuppressed()[1]);
        assertSame(closeErr, thrownCommit.getSuppressed()[2]);
        assertFalse(commitCleanupFailSpy.autoCommit);
        assertFalse(commitCleanupFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, commitCleanupFailSpy.aborts);
        assertEquals(1, commitCleanupFailSpy.closes);
    }

    @Test
    void deleteAndDeactivateSqlProtectEnrollmentsAndUseRowLevelLocks() {
        String enrollmentCheckSql = StudentDao.HAS_ANY_ENROLLMENT_SQL;
        assertTrue(enrollmentCheckSql.contains("FROM enrollments"));
        assertTrue(enrollmentCheckSql.contains("WHERE student_id = ?"));
        assertFalse(enrollmentCheckSql.toUpperCase().contains("STATUS"));

        String deleteSql = StudentDao.DELETE_STUDENT_SQL;
        assertTrue(deleteSql.contains("DELETE FROM students"));
        assertTrue(deleteSql.contains("WHERE student_id = ?"));
        assertFalse(deleteSql.toLowerCase().contains("enrollments"));

        String deactivateSql = StudentDao.DEACTIVATE_STUDENT_SQL;
        assertTrue(deactivateSql.contains("UPDATE students"));
        assertTrue(deactivateSql.contains("SET status = ?"));
        assertTrue(deactivateSql.contains("WHERE student_id = ?"));
        assertFalse(deactivateSql.contains("register_number"));
        assertFalse(deactivateSql.contains("student_name"));
        assertFalse(deactivateSql.toLowerCase().contains("enrollments"));

        String lockStatusSql = StudentDao.LOCK_STUDENT_STATUS_FOR_UPDATE_SQL;
        assertTrue(lockStatusSql.contains("SELECT status"));
        assertTrue(lockStatusSql.contains("WHERE student_id = ?"));
        assertTrue(lockStatusSql.contains("FOR UPDATE"));
        assertFalse(lockStatusSql.toUpperCase().contains("LOCK TABLE"));
    }

    @Test
    void deleteByIdDeletesUnlinkedStudentVerifiesAbsenceOnSameConnectionAndCommits() throws SQLException {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.lockStudentFound = true;
        spy.hasEnrollment = false;
        spy.lookupRow = null;

        dao.deleteById(spy::asConnection, 55L);

        assertEquals(1, spy.connectionsOpened);
        assertEquals(55L, spy.deletedStudentId);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "HAS_ENROLLMENT", "DELETE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertTrue(spy.executedSqls.stream().noneMatch(s -> s.toLowerCase().contains("delete from enrollments")));
        assertTrue(spy.autoCommit);
        assertEquals(1, spy.commits);
        assertEquals(0, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertEquals(1, spy.closes);
    }

    @Test
    void deleteByIdRejectsMissingStudentAndAllEnrollmentStatusesWithoutDeletingEnrollmentsOrDeactivating() {
        StudentDao dao = new StudentDao();

        StudentTxSpy missingSpy = new StudentTxSpy();
        missingSpy.lockStudentFound = false;
        assertThrows(ResourceNotFoundException.class, () -> dao.deleteById(missingSpy::asConnection, 404L));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "rollback", "setAutoCommit(true)", "close"),
            missingSpy.events
        );
        assertEquals(0, missingSpy.commits);
        assertEquals(1, missingSpy.rollbacks);

        for (String enrollmentStatus : List.of("ACTIVE", "COMPLETED", "WITHDRAWN")) {
            StudentTxSpy historySpy = new StudentTxSpy();
            historySpy.lockStudentFound = true;
            historySpy.hasEnrollment = true;
            historySpy.simulatedEnrollmentStatus = enrollmentStatus;

            ConflictException conflict = assertThrows(
                ConflictException.class,
                () -> dao.deleteById(historySpy::asConnection, 1L)
            );

            assertEquals(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE, conflict.getMessage());
            assertEquals(
                List.of("setAutoCommit(false)", "LOCK_FOR_UPDATE", "HAS_ENROLLMENT", "rollback", "setAutoCommit(true)", "close"),
                historySpy.events
            );
            assertFalse(historySpy.events.contains("DELETE"));
            assertFalse(historySpy.events.contains("DEACTIVATE"));
            assertTrue(historySpy.executedSqls.stream().noneMatch(s -> s.toLowerCase().contains("delete from enrollments")));
            assertEquals(0, historySpy.commits);
            assertEquals(1, historySpy.rollbacks);
            assertEquals(0, historySpy.aborts);
        }
    }

    @Test
    void deleteByIdRollsBackOnConcurrentOra02292UnexpectedRowCountOrPostDeleteStillPresent() {
        StudentDao dao = new StudentDao();

        // 1. Concurrent ORA-02292 foreign key violation
        StudentTxSpy fkSpy = new StudentTxSpy();
        fkSpy.lockStudentFound = true;
        fkSpy.hasEnrollment = false;
        SQLException fkErr = new SQLException("ORA-02292: integrity constraint violated - child record found", "23000", 2292);
        fkSpy.deleteFailure = fkErr;
        SQLException thrownFk = assertThrows(SQLException.class, () -> dao.deleteById(fkSpy::asConnection, 10L));
        assertSame(fkErr, thrownFk);
        assertEquals(0, fkSpy.commits);
        assertEquals(1, fkSpy.rollbacks);
        assertTrue(fkSpy.autoCommit);

        // 2. Unexpected affected row count
        StudentTxSpy zeroRowsSpy = new StudentTxSpy();
        zeroRowsSpy.lockStudentFound = true;
        zeroRowsSpy.hasEnrollment = false;
        zeroRowsSpy.affectedRows = 0;
        SQLException rowEx = assertThrows(SQLException.class, () -> dao.deleteById(zeroRowsSpy::asConnection, 10L));
        assertTrue(rowEx.getMessage().contains("Expected 1 deleted student row"));
        assertEquals(0, zeroRowsSpy.commits);
        assertEquals(1, zeroRowsSpy.rollbacks);

        // 3. Failed post-delete verification (row still present on same connection)
        StudentTxSpy stillPresentSpy = new StudentTxSpy();
        stillPresentSpy.lockStudentFound = true;
        stillPresentSpy.hasEnrollment = false;
        stillPresentSpy.lookupRow = sampleStudentRow(
            10L, "CSE010", "Still Here", "still@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );
        SQLException verifyEx = assertThrows(SQLException.class, () -> dao.deleteById(stillPresentSpy::asConnection, 10L));
        assertTrue(verifyEx.getMessage().contains("still present"));
        assertEquals(0, stillPresentSpy.commits);
        assertEquals(1, stillPresentSpy.rollbacks);
    }

    @Test
    void deactivateByIdUpdatesOnlyStatusPreservesProfileAndHistoryAndIsIdempotentWhenAlreadyInactive()
            throws SQLException {
        StudentDao dao = new StudentDao();
        LocalDate dob = LocalDate.of(2005, 6, 15);
        Map<String, Object> inactiveRow = sampleStudentRow(
            1L, "CSE001", "Nila Demo", "nila@example.org", "+91-9876543210",
            dob, 1L, "CSE", "Computer Science and Engineering", "INACTIVE", 3
        );

        // 1. Active -> INACTIVE updates only status, preserves all profile fields and Semester 3 enrollment
        StudentTxSpy activeSpy = new StudentTxSpy();
        activeSpy.lockedStudentStatus = "ACTIVE";
        activeSpy.lookupRow = inactiveRow;

        Student deactivated = dao.deactivateById(activeSpy::asConnection, 1L);

        assertEquals(1L, deactivated.studentId());
        assertEquals("CSE001", deactivated.registerNumber());
        assertEquals("Nila Demo", deactivated.studentName());
        assertEquals("nila@example.org", deactivated.email());
        assertEquals("+91-9876543210", deactivated.phone());
        assertEquals(dob, deactivated.dateOfBirth());
        assertEquals("INACTIVE", deactivated.status());
        assertEquals(3, deactivated.currentSemesterNumber());
        assertEquals("INACTIVE", activeSpy.deactivatedStatusArg);
        assertEquals(1L, activeSpy.deactivatedStudentIdArg);
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_STATUS_FOR_UPDATE", "DEACTIVATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            activeSpy.events
        );
        assertTrue(activeSpy.executedSqls.stream().noneMatch(s -> s.toLowerCase().contains("update enrollments")
            || s.toLowerCase().contains("delete from enrollments")));
        assertEquals(1, activeSpy.commits);
        assertEquals(0, activeSpy.rollbacks);

        // 2. Already INACTIVE (repeated deactivation) -> idempotent, NO UPDATE issued
        StudentTxSpy alreadyInactiveSpy = new StudentTxSpy();
        alreadyInactiveSpy.lockedStudentStatus = "INACTIVE";
        alreadyInactiveSpy.lookupRow = inactiveRow;

        Student repeated = dao.deactivateById(alreadyInactiveSpy::asConnection, 1L);

        assertEquals("INACTIVE", repeated.status());
        assertEquals("CSE001", repeated.registerNumber());
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_STATUS_FOR_UPDATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            alreadyInactiveSpy.events
        );
        assertFalse(alreadyInactiveSpy.events.contains("DEACTIVATE"));
        assertEquals(1, alreadyInactiveSpy.commits);
        assertEquals(0, alreadyInactiveSpy.rollbacks);
    }

    /**
     * Returns a Long guaranteed to be a distinct object from any cached or autoboxed instance,
     * so regression tests never depend on java.lang.Long's valueOf cache (-128..127).
     */
    @SuppressWarnings("removal")
    private static Long distinctLong(long value) {
        return new Long(value);
    }

    @Test
    void deactivateByIdSucceedsForLargeStudentIdAndIsIdempotentOnRepeat() throws SQLException {
        StudentDao dao = new StudentDao();
        Map<String, Object> inactiveRow = sampleStudentRow(
            1000L, "CSE1000", "Large Id Student", "large@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "INACTIVE", 4
        );

        StudentTxSpy firstSpy = new StudentTxSpy();
        firstSpy.lockedStudentStatus = "ACTIVE";
        firstSpy.lookupRow = inactiveRow;

        Student first = dao.deactivateById(firstSpy::asConnection, 1000L);

        assertEquals(1000L, first.studentId());
        assertEquals("INACTIVE", first.status());
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_STATUS_FOR_UPDATE", "DEACTIVATE", "FIND_BY_ID", "commit", "setAutoCommit(true)", "close"),
            firstSpy.events
        );
        assertEquals(1, firstSpy.commits);
        assertEquals(0, firstSpy.rollbacks);

        StudentTxSpy repeatSpy = new StudentTxSpy();
        repeatSpy.lockedStudentStatus = "INACTIVE";
        repeatSpy.lookupRow = inactiveRow;

        Student repeated = dao.deactivateById(repeatSpy::asConnection, 1000L);

        assertEquals(1000L, repeated.studentId());
        assertEquals("INACTIVE", repeated.status());
        assertFalse(repeatSpy.events.contains("DEACTIVATE"));
        assertEquals(1, repeatSpy.commits);
        assertEquals(0, repeatSpy.rollbacks);
    }

    @Test
    void deactivateByIdAcceptsNumericallyEqualIdsHeldInDistinctLongObjects() throws SQLException {
        StudentDao dao = new StudentDao();

        // Covers both a small (normally cached) and a large (normally uncached) ID.
        for (long rawId : new long[]{1L, 1000L, 987654321L}) {
            Long requestedId = distinctLong(rawId);
            StudentTxSpy spy = new StudentTxSpy();
            spy.lockedStudentStatus = "ACTIVE";
            spy.lookupRow = sampleStudentRow(
                distinctLong(rawId), "CSE" + rawId, "Distinct Object " + rawId, "d" + rawId + "@example.org", null,
                null, 1L, "CSE", "Computer Science and Engineering", "INACTIVE", null
            );

            Student deactivated = dao.deactivateById(spy::asConnection, requestedId);

            // Precondition proves the test does not rely on identity: the IDs are different objects.
            assertNotSame(requestedId, deactivated.studentId());
            assertEquals(requestedId, deactivated.studentId());
            assertEquals("INACTIVE", deactivated.status());
            assertEquals(1, spy.commits);
            assertEquals(0, spy.rollbacks);
            assertEquals(0, spy.aborts);
        }
    }

    @Test
    void deactivateByIdRejectsGenuineIdMismatchAndRollsBack() {
        StudentDao dao = new StudentDao();
        StudentTxSpy spy = new StudentTxSpy();
        spy.lockedStudentStatus = "ACTIVE";
        spy.lookupRow = sampleStudentRow(
            1001L, "CSE1001", "Wrong Row", "wrong@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "INACTIVE", null
        );

        SQLException mismatch = assertThrows(
            SQLException.class,
            () -> dao.deactivateById(spy::asConnection, distinctLong(1000L))
        );

        assertEquals("Retrieved student record ID does not match deactivated student_id.", mismatch.getMessage());
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_STATUS_FOR_UPDATE", "DEACTIVATE", "FIND_BY_ID", "rollback", "setAutoCommit(true)", "close"),
            spy.events
        );
        assertEquals(0, spy.commits);
        assertEquals(1, spy.rollbacks);
        assertEquals(0, spy.aborts);
        assertTrue(spy.autoCommit);
    }

    @Test
    void createAndUpdateAcceptLargeIdsBecauseTheyCompareAgainstPrimitiveLong() throws SQLException {
        StudentDao dao = new StudentDao();

        StudentTxSpy createSpy = new StudentTxSpy();
        createSpy.departmentExists = true;
        createSpy.generatedStudentId = 1000L;
        createSpy.lookupRow = sampleStudentRow(
            distinctLong(1000L), "CSE1000", "Audit Create", "auditc@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", null
        );
        Student created = dao.create(
            createSpy::asConnection,
            new StudentCreateRequest("CSE1000", "Audit Create", "auditc@example.org", null, null, 1L, 10L)
        );
        assertEquals(1000L, created.studentId());
        assertEquals(1, createSpy.commits);

        StudentTxSpy updateSpy = new StudentTxSpy();
        updateSpy.lockStudentFound = true;
        updateSpy.departmentExists = true;
        updateSpy.lookupRow = sampleStudentRow(
            distinctLong(1000L), "CSE1000", "Audit Update", "auditu@example.org", null,
            null, distinctLong(2000L), "ECE", "Electronics and Communication Engineering", "ACTIVE", null
        );
        Student updated = dao.update(
            updateSpy::asConnection,
            distinctLong(1000L),
            new StudentUpdateRequest("Audit Update", "auditu@example.org", null, null, distinctLong(2000L))
        );
        assertEquals(1000L, updated.studentId());
        assertEquals(2000L, updated.departmentId());
        assertEquals(1, updateSpy.commits);
        assertEquals(0, updateSpy.rollbacks);
    }

    @Test
    void deactivateByIdRollsBackOnMissingStudentUnexpectedRowCountOrFailedStatusVerification() {
        StudentDao dao = new StudentDao();

        StudentTxSpy missingSpy = new StudentTxSpy();
        missingSpy.lockedStudentStatus = null;
        assertThrows(ResourceNotFoundException.class, () -> dao.deactivateById(missingSpy::asConnection, 999L));
        assertEquals(
            List.of("setAutoCommit(false)", "LOCK_STATUS_FOR_UPDATE", "rollback", "setAutoCommit(true)", "close"),
            missingSpy.events
        );
        assertEquals(0, missingSpy.commits);
        assertEquals(1, missingSpy.rollbacks);

        StudentTxSpy zeroRowsSpy = new StudentTxSpy();
        zeroRowsSpy.lockedStudentStatus = "ACTIVE";
        zeroRowsSpy.affectedRows = 0;
        SQLException rowEx = assertThrows(SQLException.class, () -> dao.deactivateById(zeroRowsSpy::asConnection, 1L));
        assertTrue(rowEx.getMessage().contains("Expected 1 deactivated student row"));
        assertEquals(0, zeroRowsSpy.commits);
        assertEquals(1, zeroRowsSpy.rollbacks);

        StudentTxSpy wrongStatusSpy = new StudentTxSpy();
        wrongStatusSpy.lockedStudentStatus = "ACTIVE";
        wrongStatusSpy.lookupRow = sampleStudentRow(
            1L, "CSE001", "Nila Demo", "nila@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "ACTIVE", 3
        );
        SQLException statusEx = assertThrows(SQLException.class, () -> dao.deactivateById(wrongStatusSpy::asConnection, 1L));
        assertTrue(statusEx.getMessage().contains("INACTIVE status"));
        assertEquals(0, wrongStatusSpy.commits);
        assertEquals(1, wrongStatusSpy.rollbacks);
    }

    @Test
    void deleteAndDeactivatePreserveSharedTransactionSafetyOnRollbackAndCommitFailures() {
        StudentDao dao = new StudentDao();

        // 1. Delete failure + rollback failure -> abort connection, never setAutoCommit(true)
        StudentTxSpy delFailSpy = new StudentTxSpy();
        delFailSpy.lockStudentFound = true;
        delFailSpy.hasEnrollment = false;
        SQLException delErr = new SQLException("Delete failed", "08006", 3113);
        SQLException rbErr = new SQLException("Rollback failed", "08003", 3114);
        delFailSpy.deleteFailure = delErr;
        delFailSpy.rollbackFailure = rbErr;

        SQLException thrownDel = assertThrows(SQLException.class, () -> dao.deleteById(delFailSpy::asConnection, 10L));
        assertSame(delErr, thrownDel);
        assertEquals(1, thrownDel.getSuppressed().length);
        assertSame(rbErr, thrownDel.getSuppressed()[0]);
        assertFalse(delFailSpy.autoCommit);
        assertFalse(delFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, delFailSpy.aborts);
        assertEquals(1, delFailSpy.closes);

        // 2. Deactivate commit failure + rollback failure + abort failure + close failure -> preserve all
        StudentTxSpy deactFailSpy = new StudentTxSpy();
        deactFailSpy.lockedStudentStatus = "ACTIVE";
        deactFailSpy.lookupRow = sampleStudentRow(
            1L, "CSE001", "Nila Demo", "nila@example.org", null,
            null, 1L, "CSE", "Computer Science and Engineering", "INACTIVE", 3
        );
        SQLException commitErr = new SQLException("Commit failed", "08006", 3113);
        SQLException rbErr2 = new SQLException("Rollback failed", "08003", 3114);
        SQLException abortErr = new SQLException("Abort failed", "08006", 17002);
        SQLException closeErr = new SQLException("Close failed", "08006", 17008);
        deactFailSpy.commitFailure = commitErr;
        deactFailSpy.rollbackFailure = rbErr2;
        deactFailSpy.abortFailure = abortErr;
        deactFailSpy.closeFailure = closeErr;

        SQLException thrownDeact = assertThrows(SQLException.class, () -> dao.deactivateById(deactFailSpy::asConnection, 1L));
        assertSame(commitErr, thrownDeact);
        assertEquals(3, thrownDeact.getSuppressed().length);
        assertSame(rbErr2, thrownDeact.getSuppressed()[0]);
        assertSame(abortErr, thrownDeact.getSuppressed()[1]);
        assertSame(closeErr, thrownDeact.getSuppressed()[2]);
        assertFalse(deactFailSpy.autoCommit);
        assertFalse(deactFailSpy.events.contains("setAutoCommit(true)"));
        assertEquals(1, deactFailSpy.aborts);
        assertEquals(1, deactFailSpy.closes);
    }

    private static Map<String, Object> sampleStudentRow(
            Long studentId,
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dob,
            Long departmentId,
            String departmentCode,
            String departmentName,
            String status,
            Integer semesterNumber) {
        Map<String, Object> row = new HashMap<>();
        row.put("student_id", studentId);
        row.put("register_number", registerNumber);
        row.put("student_name", studentName);
        row.put("email", email);
        row.put("phone", phone);
        row.put("date_of_birth", dob == null ? null : Date.valueOf(dob));
        row.put("department_id", departmentId);
        row.put("department_code", departmentCode);
        row.put("department_name", departmentName);
        row.put("status", status);
        row.put("semester_number", semesterNumber);
        return row;
    }

    private static final class StudentTxSpy {
        final List<String> events = new ArrayList<>();
        final List<String> executedSqls = new ArrayList<>();
        final Map<Integer, Object> boundInsertParams = new HashMap<>();
        final Map<Integer, Integer> boundNullTypes = new HashMap<>();
        final Map<Integer, Object> boundUpdateParams = new HashMap<>();
        final Map<Integer, Integer> boundUpdateNullTypes = new HashMap<>();
        boolean autoCommit = true;
        boolean lockStudentFound;
        String lockedStudentStatus;
        boolean hasEnrollment;
        String simulatedEnrollmentStatus;
        boolean departmentExists;
        long sectionDeptId = 1L;
        int sectionCapacity = 60;
        int sectionOccupied = 0;
        String sectionStatus = "ACTIVE";
        boolean registerExists;
        boolean emailExists;
        boolean otherStudentEmailExists;
        Long otherEmailExcludedStudentId;
        Long deletedStudentId;
        String deactivatedStatusArg;
        Long deactivatedStudentIdArg;
        int affectedRows = 1;
        Long generatedStudentId;
        Map<String, Object> lookupRow;
        String[] generatedKeyColumns;
        SQLException insertFailure;
        SQLException updateFailure;
        SQLException deleteFailure;
        SQLException commitFailure;
        SQLException rollbackFailure;
        SQLException abortFailure;
        SQLException closeFailure;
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
                        Executor executor = (Executor) args[0];
                        if (executor == null) {
                            throw new SQLException("Executor is required.");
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

        private PreparedStatement createPreparedStatement(String sql) {
            executedSqls.add(sql);
            boolean isInsert = sql.trim().startsWith("INSERT INTO students");
            boolean isDeactivate = sql.contains("SET status = ?");
            boolean isUpdate = sql.trim().startsWith("UPDATE students") && !isDeactivate;
            boolean isDelete = sql.trim().startsWith("DELETE FROM students");
            boolean isOtherEmailCheck = sql.contains("LOWER(email)") && sql.contains("student_id <> ?");
            return (PreparedStatement) Proxy.newProxyInstance(
                PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setString", "setLong", "setDate" -> {
                        if (isInsert) {
                            boundInsertParams.put((Integer) args[0], args[1]);
                        } else if (isUpdate) {
                            boundUpdateParams.put((Integer) args[0], args[1]);
                        } else if (isDeactivate) {
                            if (((Integer) args[0]) == 1) {
                                deactivatedStatusArg = (String) args[1];
                            } else if (((Integer) args[0]) == 2) {
                                deactivatedStudentIdArg = (Long) args[1];
                            }
                        } else if (isDelete && ((Integer) args[0]) == 1) {
                            deletedStudentId = (Long) args[1];
                        } else if (isOtherEmailCheck && ((Integer) args[0]) == 2) {
                            otherEmailExcludedStudentId = (Long) args[1];
                        }
                        yield null;
                    }
                    case "setNull" -> {
                        if (isInsert) {
                            boundNullTypes.put((Integer) args[0], (Integer) args[1]);
                        } else if (isUpdate) {
                            boundUpdateNullTypes.put((Integer) args[0], (Integer) args[1]);
                        }
                        yield null;
                    }
                    case "executeQuery" -> {
                        if (sql.contains("FROM sections") && sql.contains("FOR UPDATE")) {
                            events.add("LOCK_SECTION");
                            yield singleSectionRow(10L, sectionDeptId, 1L, "A", sectionCapacity, sectionStatus);
                        }
                        if (sql.contains("SELECT COUNT(*) FROM students WHERE section_id")) {
                            events.add("COUNT_OCCUPIED");
                            yield singleIntRow(sectionOccupied);
                        }
                        if (sql.contains("SELECT status") && sql.contains("FOR UPDATE")) {
                            events.add("LOCK_STATUS_FOR_UPDATE");
                            yield singleStatusRow(lockedStudentStatus);
                        }
                        if (sql.contains("FOR UPDATE")) {
                            events.add("LOCK_FOR_UPDATE");
                            yield singleBooleanRow(lockStudentFound);
                        }
                        if (sql.contains("FROM enrollments")) {
                            events.add("HAS_ENROLLMENT");
                            yield singleBooleanRow(hasEnrollment);
                        }
                        if (sql.contains("FROM departments")) {
                            events.add("EXISTS_DEPT");
                            yield singleBooleanRow(departmentExists);
                        }
                        if (sql.contains("UPPER(register_number)")) {
                            events.add("EXISTS_REG");
                            yield singleBooleanRow(registerExists);
                        }
                        if (isOtherEmailCheck) {
                            events.add("EXISTS_OTHER_EMAIL");
                            yield singleBooleanRow(otherStudentEmailExists);
                        }
                        if (sql.contains("LOWER(email)")) {
                            events.add("EXISTS_EMAIL");
                            yield singleBooleanRow(emailExists);
                        }
                        events.add("FIND_BY_ID");
                        yield singleStudentRow(lookupRow);
                    }
                    case "executeUpdate" -> {
                        if (isDelete) {
                            events.add("DELETE");
                            if (deleteFailure != null) {
                                throw deleteFailure;
                            }
                            yield affectedRows;
                        }
                        if (isDeactivate) {
                            events.add("DEACTIVATE");
                            if (updateFailure != null) {
                                throw updateFailure;
                            }
                            yield affectedRows;
                        }
                        if (isUpdate) {
                            events.add("UPDATE");
                            if (updateFailure != null) {
                                throw updateFailure;
                            }
                            yield affectedRows;
                        }
                        events.add("INSERT");
                        if (insertFailure != null) {
                            throw insertFailure;
                        }
                        yield affectedRows;
                    }
                    case "getGeneratedKeys" -> generatedKeyResultSet(generatedStudentId);
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected PreparedStatement method: " + method.getName());
                }
            );
        }

        private static ResultSet singleStatusRow(String status) {
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> status != null;
                    case "getString" -> status;
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }

        private static ResultSet singleBooleanRow(boolean hasRow) {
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

        private static ResultSet singleStudentRow(Map<String, Object> row) {
            final boolean[] consumed = {false};
            final boolean[] lastNull = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> {
                        if (row != null && !consumed[0]) {
                            consumed[0] = true;
                            yield true;
                        }
                        yield false;
                    }
                    case "wasNull" -> lastNull[0];
                    case "getString" -> {
                        Object val = row.get(args[0]);
                        lastNull[0] = (val == null);
                        yield val == null ? null : val.toString();
                    }
                    case "getLong" -> {
                        Object val = row.get(args[0]);
                        lastNull[0] = (val == null);
                        yield val == null ? 0L : ((Number) val).longValue();
                    }
                    case "getInt" -> {
                        Object val = row.get(args[0]);
                        lastNull[0] = (val == null);
                        yield val == null ? 0 : ((Number) val).intValue();
                    }
                    case "getDate" -> {
                        Object val = row.get(args[0]);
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

        private static ResultSet singleSectionRow(long id, long deptId, long batchId, String name, int cap, String st) {
            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> { boolean r = !consumed[0]; consumed[0] = true; yield r; }
                    case "getLong" -> switch ((String) args[0]) {
                        case "section_id" -> id;
                        case "department_id" -> deptId;
                        case "batch_id" -> batchId;
                        default -> 0L;
                    };
                    case "getInt" -> cap;
                    case "getString" -> "section_name".equals(args[0]) ? name : st;
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }

        private static ResultSet singleIntRow(int value) {
            final boolean[] consumed = {false};
            return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "next" -> { boolean r = !consumed[0]; consumed[0] = true; yield r; }
                    case "getInt" -> value;
                    case "close" -> null;
                    default -> throw new UnsupportedOperationException("Unexpected ResultSet method: " + method.getName());
                }
            );
        }
    }

    private static ResultSet stubResultSet(Map<String, Object> columns) {
        final boolean[] lastWasNull = {false};

        return (ResultSet) Proxy.newProxyInstance(
            ResultSet.class.getClassLoader(),
            new Class<?>[]{ResultSet.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if ("wasNull".equals(name)) {
                    return lastWasNull[0];
                }
                if ("getString".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? null : val.toString();
                }
                if ("getLong".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? 0L : ((Number) val).longValue();
                }
                if ("getInt".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? 0 : ((Number) val).intValue();
                }
                if ("getDate".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val;
                }
                throw new UnsupportedOperationException("Unexpected ResultSet method: " + name);
            }
        );
    }

    @Test
    void exactSemesterIncludesYearThroughIdAndKeepsCombinedFilters() {
        var q = StudentDao.buildSearchQuery("nila", 2L, null, 12L);
        assertTrue(q.sql().contains("e.status = 'ACTIVE'"));
        assertTrue(q.sql().contains("s.department_id = ?"));
        assertTrue(q.sql().contains("e.semester_id = ?"));
        assertFalse(q.sql().contains("t.semester_number = ?"));
        assertEquals(java.util.List.of("NILA", "%NILA%", 2L, 12L), q.parameters());
    }

    @Test
    void allSemestersIncludesStudentsWithoutEnrollments() {
        var q = StudentDao.buildSearchQuery(null, null, null, null);
        assertTrue(q.sql().contains("LEFT JOIN enrollments"));
        assertFalse(q.sql().substring(q.sql().indexOf("FROM students s")).contains("WHERE"));
        assertTrue(q.parameters().isEmpty());
    }
}
