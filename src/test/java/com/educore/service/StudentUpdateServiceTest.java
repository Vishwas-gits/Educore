package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import com.educore.model.StudentUpdateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class StudentUpdateServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff1", UserRole.STAFF);

    private static final Student UPDATED_STUDENT = new Student(
        1L,
        "CSE001",
        "Nila Updated",
        "nila.updated@example.org",
        "+91-9876543210",
        LocalDate.of(2005, 6, 15),
        2L,
        "ECE",
        "Electronics and Communication Engineering",
        "ACTIVE",
        3
    );

    @Test
    void updateStudentSucceedsForAdminWithNormalizedInputAndClearedOptionals() {
        StubUpdateDao dao = new StubUpdateDao();
        dao.updateResult = UPDATED_STUDENT;

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        LocalDate dob = LocalDate.of(2005, 6, 15);
        Student result = service.updateStudent(
            1L,
            new StudentUpdateRequest(
                "  Nila Updated  ",
                "  Nila.Updated@Example.ORG  ",
                "  +91-9876543210  ",
                dob,
                2L
            )
        );

        assertSame(UPDATED_STUDENT, result);
        assertEquals(1, dao.updateCalls);
        assertEquals(1L, dao.lastStudentId);
        assertEquals("Nila Updated", dao.lastRequest.studentName());
        assertEquals("nila.updated@example.org", dao.lastRequest.email());
        assertEquals("+91-9876543210", dao.lastRequest.phone());
        assertEquals(dob, dao.lastRequest.dateOfBirth());
        assertEquals(2L, dao.lastRequest.departmentId());

        service.updateStudent(1L, new StudentUpdateRequest("Nila Updated", "nila@example.org", "   ", null, 2L));
        assertNull(dao.lastRequest.phone());
        assertNull(dao.lastRequest.dateOfBirth());
    }

    @Test
    void updateStudentRejectsUnauthenticatedAndStaffUsersBeforeValidationOrDaoCall() {
        StubUpdateDao dao = new StubUpdateDao();
        UserSession session = new UserSession();
        StudentService service = new StudentService(dao, session);
        StudentUpdateRequest valid = new StudentUpdateRequest(
            "Nila Updated", "nila@example.org", null, null, 1L
        );

        assertThrows(UnauthenticatedAccessException.class, () -> service.updateStudent(1L, valid));
        assertThrows(UnauthenticatedAccessException.class, () -> service.updateStudent(null, null));
        assertEquals(0, dao.updateCalls);

        session.start(STAFF_USER);
        UnauthorizedAccessException forbidden = assertThrows(
            UnauthorizedAccessException.class,
            () -> service.updateStudent(1L, valid)
        );
        assertTrue(forbidden.getMessage().contains("Administrator"));
        assertThrows(UnauthorizedAccessException.class, () -> service.updateStudent(null, null));
        assertEquals(0, dao.updateCalls);
    }

    @Test
    void updateStudentRejectsInvalidIdsNullRequestAndInvalidFieldsWithoutCallingDao() {
        StubUpdateDao dao = new StubUpdateDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);
        StudentUpdateRequest valid = new StudentUpdateRequest(
            "Nila Updated", "nila@example.org", null, null, 1L
        );

        assertThrows(ValidationException.class, () -> service.updateStudent(null, valid));
        assertThrows(ValidationException.class, () -> service.updateStudent(0L, valid));
        assertThrows(ValidationException.class, () -> service.updateStudent(-4L, valid));
        assertThrows(ValidationException.class, () -> service.updateStudent(1L, null));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("   ", "nila@example.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("Nila", "bad-email", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("Nila", "nila@example.org", "98765\n43210", null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("Nila", "nila@example.org", null, LocalDate.now().plusDays(1), 1L)
        ));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("Nila", "nila@example.org", null, null, null)
        ));
        assertThrows(ValidationException.class, () -> service.updateStudent(
            1L, new StudentUpdateRequest("Nila", "nila@example.org", null, null, 0L)
        ));
        assertEquals(0, dao.updateCalls);
    }

    @Test
    void updateStudentPropagatesDomainExceptionsAndTranslatesOracleSqlErrorsSafely() {
        StubUpdateDao dao = new StubUpdateDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);
        StudentUpdateRequest valid = new StudentUpdateRequest(
            "Nila Updated", "nila@example.org", null, null, 1L
        );

        // Domain exceptions from DAO pass through unchanged
        dao.updateRuntimeFailure = new ResourceNotFoundException("Student record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.updateStudent(999L, valid));

        dao.updateRuntimeFailure = new ConflictException("Email address already exists.");
        assertThrows(ConflictException.class, () -> service.updateStudent(1L, valid));

        dao.updateRuntimeFailure = new ValidationException("Selected department does not exist.");
        assertThrows(ValidationException.class, () -> service.updateStudent(1L, valid));
        dao.updateRuntimeFailure = null;

        // ORA-00001 -> ConflictException without exposing SYS_C constraint names
        SQLException uniqueEx = new SQLException("ORA-00001: unique constraint (EDUCORE.SYS_C008125) violated", "23000", 1);
        dao.updateFailure = uniqueEx;
        ConflictException conflict = assertThrows(ConflictException.class, () -> service.updateStudent(1L, valid));
        assertSame(uniqueEx, conflict.getCause());
        assertEquals("Email address already exists.", conflict.getMessage());
        assertFalse(conflict.getMessage().contains("SYS_C"));

        // ORA-02291 -> ValidationException (missing department)
        SQLException fkEx = new SQLException("ORA-02291: integrity constraint violated", "23000", 2291);
        dao.updateFailure = fkEx;
        ValidationException fkThrown = assertThrows(ValidationException.class, () -> service.updateStudent(1L, valid));
        assertSame(fkEx, fkThrown.getCause());
        assertTrue(fkThrown.getMessage().contains("department"));

        // ORA-01400, ORA-02290, ORA-12899 -> ValidationException
        for (int code : new int[]{1400, 2290, 12899}) {
            SQLException sql = new SQLException("Oracle error " + code, "72000", code);
            dao.updateFailure = sql;
            ValidationException ve = assertThrows(ValidationException.class, () -> service.updateStudent(1L, valid));
            assertSame(sql, ve.getCause());
        }

        // Network / generic SQL failure -> DataAccessException hiding raw SQL
        SQLException dbFailure = new SQLException("UPDATE students SET ... failed", "08006", 17002);
        dao.updateFailure = dbFailure;
        DataAccessException dataEx = assertThrows(DataAccessException.class, () -> service.updateStudent(1L, valid));
        assertSame(dbFailure, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("UPDATE"));
    }

    private static final class StubUpdateDao extends StudentDao {
        int updateCalls;
        Long lastStudentId;
        StudentUpdateRequest lastRequest;
        Student updateResult;
        SQLException updateFailure;
        RuntimeException updateRuntimeFailure;

        @Override
        public Student update(Long studentId, StudentUpdateRequest request) throws SQLException {
            updateCalls++;
            lastStudentId = studentId;
            lastRequest = request;
            if (updateRuntimeFailure != null) {
                throw updateRuntimeFailure;
            }
            if (updateFailure != null) {
                throw updateFailure;
            }
            return updateResult;
        }
    }
}
