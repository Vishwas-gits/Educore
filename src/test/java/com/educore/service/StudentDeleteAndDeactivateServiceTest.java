package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.StudentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class StudentDeleteAndDeactivateServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff1", UserRole.STAFF);

    private static final Student INACTIVE_STUDENT = new Student(
        1L,
        "CSE001",
        "Nila Demo",
        "nila@example.org",
        "+91-9876543210",
        LocalDate.of(2005, 6, 15),
        1L,
        "CSE",
        "Computer Science and Engineering",
        "INACTIVE",
        3
    );

    @Test
    void deleteStudentSucceedsForAuthenticatedAdmin() {
        StubLifecycleDao dao = new StubLifecycleDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        service.deleteStudent(55L);

        assertEquals(1, dao.deleteCalls);
        assertEquals(55L, dao.lastDeletedId);
    }

    @Test
    void deleteStudentRejectsUnauthenticatedStaffAndInvalidIdsWithoutCallingDao() {
        StubLifecycleDao dao = new StubLifecycleDao();
        UserSession session = new UserSession();
        StudentService service = new StudentService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, () -> service.deleteStudent(1L));
        assertThrows(UnauthenticatedAccessException.class, () -> service.deleteStudent(null));
        assertEquals(0, dao.deleteCalls);

        session.start(STAFF_USER);
        UnauthorizedAccessException forbidden = assertThrows(
            UnauthorizedAccessException.class,
            () -> service.deleteStudent(1L)
        );
        assertTrue(forbidden.getMessage().contains("Administrator"));
        assertThrows(UnauthorizedAccessException.class, () -> service.deleteStudent(null));
        assertEquals(0, dao.deleteCalls);

        session.start(ADMIN_USER);
        assertThrows(ValidationException.class, () -> service.deleteStudent(null));
        assertThrows(ValidationException.class, () -> service.deleteStudent(0L));
        assertThrows(ValidationException.class, () -> service.deleteStudent(-7L));
        assertEquals(0, dao.deleteCalls);
    }

    @Test
    void deleteStudentPropagatesDomainExceptionsAndTranslatesOra02292AndDatabaseFailures() {
        StubLifecycleDao dao = new StubLifecycleDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        dao.deleteRuntimeFailure = new ResourceNotFoundException("Student record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.deleteStudent(999L));

        dao.deleteRuntimeFailure = new ConflictException(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE);
        ConflictException historyConflict = assertThrows(ConflictException.class, () -> service.deleteStudent(1L));
        assertEquals(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE, historyConflict.getMessage());
        dao.deleteRuntimeFailure = null;

        SQLException fkSql = new SQLException(
            "ORA-02292: integrity constraint (EDUCORE.SYS_C008130) violated - child record found",
            "23000",
            2292
        );
        dao.deleteFailure = fkSql;
        ConflictException translatedFk = assertThrows(ConflictException.class, () -> service.deleteStudent(1L));
        assertSame(fkSql, translatedFk.getCause());
        assertEquals(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE, translatedFk.getMessage());
        assertFalse(translatedFk.getMessage().contains("SYS_C"));

        SQLException dbFailure = new SQLException("DELETE FROM students WHERE student_id = 1 failed", "08006", 17002);
        dao.deleteFailure = dbFailure;
        DataAccessException dataEx = assertThrows(DataAccessException.class, () -> service.deleteStudent(1L));
        assertSame(dbFailure, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("DELETE"));
    }

    @Test
    void deactivateStudentSucceedsForAdminAndSupportsRepeatedIdempotentDeactivation() {
        StubLifecycleDao dao = new StubLifecycleDao();
        dao.deactivateResult = INACTIVE_STUDENT;

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        Student first = service.deactivateStudent(1L);
        Student second = service.deactivateStudent(1L);

        assertSame(INACTIVE_STUDENT, first);
        assertSame(INACTIVE_STUDENT, second);
        assertEquals("INACTIVE", first.status());
        assertEquals("CSE001", first.registerNumber());
        assertEquals(3, first.currentSemesterNumber());
        assertEquals(2, dao.deactivateCalls);
        assertEquals(1L, dao.lastDeactivatedId);
    }

    @Test
    void deactivateStudentRejectsUnauthenticatedStaffAndInvalidIdsWithoutCallingDao() {
        StubLifecycleDao dao = new StubLifecycleDao();
        UserSession session = new UserSession();
        StudentService service = new StudentService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, () -> service.deactivateStudent(1L));
        assertThrows(UnauthenticatedAccessException.class, () -> service.deactivateStudent(null));
        assertEquals(0, dao.deactivateCalls);

        session.start(STAFF_USER);
        UnauthorizedAccessException forbidden = assertThrows(
            UnauthorizedAccessException.class,
            () -> service.deactivateStudent(1L)
        );
        assertTrue(forbidden.getMessage().contains("Administrator"));
        assertThrows(UnauthorizedAccessException.class, () -> service.deactivateStudent(null));
        assertEquals(0, dao.deactivateCalls);

        session.start(ADMIN_USER);
        assertThrows(ValidationException.class, () -> service.deactivateStudent(null));
        assertThrows(ValidationException.class, () -> service.deactivateStudent(0L));
        assertThrows(ValidationException.class, () -> service.deactivateStudent(-2L));
        assertEquals(0, dao.deactivateCalls);
    }

    @Test
    void deactivateStudentPropagatesNotFoundAndTranslatesDatabaseFailureSafely() {
        StubLifecycleDao dao = new StubLifecycleDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        dao.deactivateRuntimeFailure = new ResourceNotFoundException("Student record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.deactivateStudent(999L));
        dao.deactivateRuntimeFailure = null;

        SQLException dbFailure = new SQLException("UPDATE students SET status = 'INACTIVE' failed", "08006", 17002);
        dao.deactivateFailure = dbFailure;
        DataAccessException dataEx = assertThrows(DataAccessException.class, () -> service.deactivateStudent(1L));
        assertSame(dbFailure, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("UPDATE"));
    }

    private static final class StubLifecycleDao extends StudentDao {
        int deleteCalls;
        Long lastDeletedId;
        SQLException deleteFailure;
        RuntimeException deleteRuntimeFailure;

        int deactivateCalls;
        Long lastDeactivatedId;
        Student deactivateResult;
        SQLException deactivateFailure;
        RuntimeException deactivateRuntimeFailure;

        @Override
        public void deleteById(Long studentId) throws SQLException {
            deleteCalls++;
            lastDeletedId = studentId;
            if (deleteRuntimeFailure != null) {
                throw deleteRuntimeFailure;
            }
            if (deleteFailure != null) {
                throw deleteFailure;
            }
        }

        @Override
        public Student deactivateById(Long studentId) throws SQLException {
            deactivateCalls++;
            lastDeactivatedId = studentId;
            if (deactivateRuntimeFailure != null) {
                throw deactivateRuntimeFailure;
            }
            if (deactivateFailure != null) {
                throw deactivateFailure;
            }
            return deactivateResult;
        }
    }
}
