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
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StudentCreateAndFindByIdServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff1", UserRole.STAFF);

    private static final Student SAMPLE_STUDENT = new Student(
        101L,
        "CSE101",
        "Arun Kumar",
        "arun@example.org",
        "+91-9876543210",
        LocalDate.of(2005, 4, 12),
        1L,
        "CSE",
        "Computer Science and Engineering",
        "ACTIVE",
        null
    );

    @Test
    void findByIdSucceedsForAuthenticatedAdminAndStaffAndReturnsEmptyWhenMissing() {
        StubStudentDao dao = new StubStudentDao();
        dao.findByIdResult = Optional.of(SAMPLE_STUDENT);

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        Optional<Student> adminFound = service.findById(101L);
        assertTrue(adminFound.isPresent());
        assertEquals("CSE101", adminFound.get().registerNumber());
        assertEquals(101L, dao.lastFindByIdArg);

        session.start(STAFF_USER);
        Optional<Student> staffFound = service.findById(101L);
        assertTrue(staffFound.isPresent());
        assertEquals("Arun Kumar", staffFound.get().studentName());

        dao.findByIdResult = Optional.empty();
        assertTrue(service.findById(999L).isEmpty());
        assertEquals(3, dao.findByIdCalls);
    }

    @Test
    void findByIdRejectsUnauthenticatedAccessAndInvalidIdsWithoutCallingDao() {
        StubStudentDao dao = new StubStudentDao();
        UserSession session = new UserSession();
        StudentService service = new StudentService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, () -> service.findById(1L));
        assertThrows(UnauthenticatedAccessException.class, () -> service.findById(null));
        assertEquals(0, dao.findByIdCalls);

        session.start(STAFF_USER);
        assertThrows(ValidationException.class, () -> service.findById(null));
        assertThrows(ValidationException.class, () -> service.findById(0L));
        assertThrows(ValidationException.class, () -> service.findById(-10L));
        assertEquals(0, dao.findByIdCalls);
    }

    @Test
    void findByIdTranslatesDatabaseFailureWithoutExposingRawSql() {
        StubStudentDao dao = new StubStudentDao();
        SQLException sqlEx = new SQLException("SELECT * FROM students failed", "08006", 17002);
        dao.findByIdFailure = sqlEx;

        UserSession session = new UserSession();
        session.start(STAFF_USER);
        StudentService service = new StudentService(dao, session);

        DataAccessException thrown = assertThrows(DataAccessException.class, () -> service.findById(1L));
        assertSame(sqlEx, thrown.getCause());
        assertEquals(17002, thrown.getVendorErrorCode());
        assertFalse(thrown.getMessage().contains("SELECT"));
    }

    @Test
    void createStudentSucceedsForAdminWithNormalizedValuesAndOptionalNulls() {
        StubStudentDao dao = new StubStudentDao();
        dao.createResult = SAMPLE_STUDENT;

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        LocalDate dob = LocalDate.of(2005, 4, 12);
        Student created = service.createStudent(
            new StudentCreateRequest(
                "  cse101  ",
                "  Arun Kumar  ",
                "  Arun@Example.ORG ",
                "  +91-9876543210  ",
                dob,
                1L,
                10L
            )
        );

        assertSame(SAMPLE_STUDENT, created);
        assertEquals(1, dao.createCalls);
        assertEquals("CSE101", dao.lastCreateRequest.registerNumber());
        assertEquals("Arun Kumar", dao.lastCreateRequest.studentName());
        assertEquals("arun@example.org", dao.lastCreateRequest.email());
        assertEquals("+91-9876543210", dao.lastCreateRequest.phone());
        assertEquals(dob, dao.lastCreateRequest.dateOfBirth());
        assertEquals(1L, dao.lastCreateRequest.departmentId());

        service.createStudent(new StudentCreateRequest("cse102", "No Phone", "np@example.org", "  ", null, 1L, 10L));
        assertNull(dao.lastCreateRequest.phone());
        assertNull(dao.lastCreateRequest.dateOfBirth());
    }

    @Test
    void createStudentRejectsUnauthenticatedAndStaffUsersWithoutCallingDao() {
        StubStudentDao dao = new StubStudentDao();
        UserSession session = new UserSession();
        StudentService service = new StudentService(dao, session);
        StudentCreateRequest valid = new StudentCreateRequest(
            "CSE101", "Arun Kumar", "arun@example.org", null, null, 1L, 10L
        );

        assertThrows(UnauthenticatedAccessException.class, () -> service.createStudent(valid));
        assertThrows(UnauthenticatedAccessException.class, () -> service.createStudent(null));
        assertEquals(0, dao.createCalls);

        session.start(STAFF_USER);
        UnauthorizedAccessException forbidden = assertThrows(
            UnauthorizedAccessException.class,
            () -> service.createStudent(valid)
        );
        assertTrue(forbidden.getMessage().contains("Administrator"));
        assertThrows(UnauthorizedAccessException.class, () -> service.createStudent(null));
        assertEquals(0, dao.createCalls);
    }

    @Test
    void createStudentRejectsNullAndInvalidInputWithoutCallingDao() {
        StubStudentDao dao = new StubStudentDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);

        assertThrows(ValidationException.class, () -> service.createStudent(null));
        assertThrows(ValidationException.class, () -> service.createStudent(
            new StudentCreateRequest(" ", "Arun", "arun@example.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.createStudent(
            new StudentCreateRequest("CSE101", "Arun", "not-an-email", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.createStudent(
            new StudentCreateRequest("CSE101", "Arun", "arun@example.org", "98765\t43210", null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.createStudent(
            new StudentCreateRequest("CSE101", "Arun", "arun@example.org", null, LocalDate.now().plusDays(1), 1L)
        ));
        assertThrows(ValidationException.class, () -> service.createStudent(
            new StudentCreateRequest("CSE101", "Arun", "arun@example.org", null, null, 0L)
        ));
        assertEquals(0, dao.createCalls);
    }

    @Test
    void createStudentMapsConcurrentOracleConstraintAndDatabaseErrorsSafely() {
        StubStudentDao dao = new StubStudentDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        StudentService service = new StudentService(dao, session);
        StudentCreateRequest valid = new StudentCreateRequest(
            "CSE101", "Arun Kumar", "arun@example.org", null, null, 1L, 10L
        );

        // Concurrent ORA-00001 (without relying on SYS_C constraint name) -> ConflictException
        SQLException uniqueViolation = new SQLException("ORA-00001: unique constraint (EDUCORE.SYS_C008123) violated", "23000", 1);
        dao.createFailure = uniqueViolation;
        ConflictException conflict = assertThrows(ConflictException.class, () -> service.createStudent(valid));
        assertSame(uniqueViolation, conflict.getCause());
        assertFalse(conflict.getMessage().contains("SYS_C"));

        // Concurrent ORA-02291 (missing parent department) -> ValidationException
        SQLException fkViolation = new SQLException("ORA-02291: integrity constraint (EDUCORE.SYS_C008124) violated", "23000", 2291);
        dao.createFailure = fkViolation;
        ValidationException fkEx = assertThrows(ValidationException.class, () -> service.createStudent(valid));
        assertSame(fkViolation, fkEx.getCause());
        assertTrue(fkEx.getMessage().contains("department"));
        assertFalse(fkEx.getMessage().contains("SYS_C"));

        // Generated-key / DB error -> DataAccessException hiding SQL/internal details
        SQLException keyFailure = new SQLException("Failed to retrieve generated student_id.", "72000", 0);
        dao.createFailure = keyFailure;
        DataAccessException dataEx = assertThrows(DataAccessException.class, () -> service.createStudent(valid));
        assertSame(keyFailure, dataEx.getCause());
        assertFalse(dataEx.getMessage().contains("student_id"));

        // Direct DAO pre-check ConflictException and ValidationException pass through untouched
        dao.createFailure = null;
        dao.createRuntimeFailure = new ConflictException("Register number already exists.");
        ConflictException directConflict = assertThrows(ConflictException.class, () -> service.createStudent(valid));
        assertEquals("Register number already exists.", directConflict.getMessage());

        dao.createRuntimeFailure = new ValidationException("Selected department does not exist.");
        ValidationException directValidation = assertThrows(ValidationException.class, () -> service.createStudent(valid));
        assertEquals("Selected department does not exist.", directValidation.getMessage());
    }

    private static final class StubStudentDao extends StudentDao {
        int findByIdCalls;
        Long lastFindByIdArg;
        Optional<Student> findByIdResult = Optional.empty();
        SQLException findByIdFailure;

        int createCalls;
        StudentCreateRequest lastCreateRequest;
        Student createResult;
        SQLException createFailure;
        RuntimeException createRuntimeFailure;

        @Override
        public Optional<Student> findById(Long studentId) throws SQLException {
            findByIdCalls++;
            lastFindByIdArg = studentId;
            if (findByIdFailure != null) {
                throw findByIdFailure;
            }
            return findByIdResult;
        }

        @Override
        public Student create(StudentCreateRequest request) throws SQLException {
            createCalls++;
            lastCreateRequest = request;
            if (createRuntimeFailure != null) {
                throw createRuntimeFailure;
            }
            if (createFailure != null) {
                throw createFailure;
            }
            return createResult;
        }
    }
}
