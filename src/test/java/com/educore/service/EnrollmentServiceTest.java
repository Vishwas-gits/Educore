package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.EnrollmentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.EnrollmentStatus;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class EnrollmentServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff", UserRole.STAFF);

    private static final Enrollment SAMPLE_ACTIVE = new Enrollment(
        3000L,
        1000L,
        2000L,
        LocalDateTime.of(2026, 8, 15, 10, 30, 0),
        EnrollmentStatus.ACTIVE,
        3,
        "2026-2027",
        "ODD"
    );

    @Test
    void adminCanEnrollAndReadWhileStaffCanReadOnly() {
        StubEnrollmentDao dao = new StubEnrollmentDao();
        dao.createResult = SAMPLE_ACTIVE;
        dao.findByIdResult = Optional.of(SAMPLE_ACTIVE);
        dao.findActiveResult = Optional.of(SAMPLE_ACTIVE);
        dao.historyResult = List.of(SAMPLE_ACTIVE);

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        EnrollmentService service = new EnrollmentService(dao, session);

        Enrollment created = service.createActiveEnrollment(new EnrollmentCreateRequest(1000L, 2000L));
        assertSame(SAMPLE_ACTIVE, created);
        assertEquals(Optional.of(SAMPLE_ACTIVE), service.findById(3000L));
        assertEquals(Optional.of(SAMPLE_ACTIVE), service.findActiveEnrollmentByStudentId(1000L));
        assertEquals(List.of(SAMPLE_ACTIVE), service.listEnrollmentHistoryByStudentId(1000L));

        // STAFF can read active enrollment and history, but cannot create enrollments
        session.start(STAFF_USER);
        assertTrue(service.findById(3000L).isPresent());
        assertTrue(service.findActiveEnrollmentByStudentId(1000L).isPresent());
        assertEquals(1, service.listEnrollmentHistoryByStudentId(1000L).size());

        int createsBefore = dao.createCalls;
        assertThrows(
            UnauthorizedAccessException.class,
            () -> service.createActiveEnrollment(new EnrollmentCreateRequest(1000L, 2000L))
        );
        assertEquals(createsBefore, dao.createCalls);
    }

    @Test
    void unauthenticatedAndInvalidRequestsAreRejectedWithoutCallingDao() {
        StubEnrollmentDao dao = new StubEnrollmentDao();
        UserSession session = new UserSession();
        EnrollmentService service = new EnrollmentService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, () -> service.createActiveEnrollment(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.findById(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.findActiveEnrollmentByStudentId(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.listEnrollmentHistoryByStudentId(null));
        assertEquals(0, dao.totalCalls());

        session.start(ADMIN_USER);
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(null));
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(new EnrollmentCreateRequest(null, 1L)));
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(new EnrollmentCreateRequest(0L, 1L)));
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(new EnrollmentCreateRequest(-1L, 1L)));
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(new EnrollmentCreateRequest(1L, null)));
        assertThrows(ValidationException.class, () -> service.createActiveEnrollment(new EnrollmentCreateRequest(1L, 0L)));
        assertThrows(ValidationException.class, () -> service.findById(0L));
        assertThrows(ValidationException.class, () -> service.findActiveEnrollmentByStudentId(-2L));
        assertThrows(ValidationException.class, () -> service.listEnrollmentHistoryByStudentId(null));
        assertEquals(0, dao.totalCalls());
    }

    @Test
    void enrollmentStatusEnumValidatesDatabaseValues() {
        assertEquals(EnrollmentStatus.ACTIVE, EnrollmentStatus.fromDatabaseValue("active"));
        assertEquals(EnrollmentStatus.COMPLETED, EnrollmentStatus.fromDatabaseValue(" COMPLETED "));
        assertEquals(EnrollmentStatus.WITHDRAWN, EnrollmentStatus.fromDatabaseValue("Withdrawn"));
        assertThrows(IllegalArgumentException.class, () -> EnrollmentStatus.fromDatabaseValue(null));
        assertThrows(IllegalArgumentException.class, () -> EnrollmentStatus.fromDatabaseValue("   "));
        assertThrows(IllegalArgumentException.class, () -> EnrollmentStatus.fromDatabaseValue("DROPPED"));
    }

    @Test
    void translatesOracleConstraintAndDatabaseErrorsSafely() {
        StubEnrollmentDao dao = new StubEnrollmentDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        EnrollmentService service = new EnrollmentService(dao, session);
        EnrollmentCreateRequest valid = new EnrollmentCreateRequest(1000L, 2000L);

        // ORA-00001 -> ConflictException
        SQLException uniqueEx = new SQLException("ORA-00001: unique constraint (EDUCORE.ONE_ACTIVE_PER_STUDENT) violated", "23000", 1);
        dao.createFailure = uniqueEx;
        ConflictException conflict = assertThrows(ConflictException.class, () -> service.createActiveEnrollment(valid));
        assertSame(uniqueEx, conflict.getCause());
        assertFalse(conflict.getMessage().contains("ONE_ACTIVE"));

        // ORA-02291 -> ValidationException
        SQLException fkEx = new SQLException("ORA-02291: integrity constraint violated - parent key not found", "23000", 2291);
        dao.createFailure = fkEx;
        ValidationException fkVe = assertThrows(ValidationException.class, () -> service.createActiveEnrollment(valid));
        assertSame(fkEx, fkVe.getCause());

        // Domain exceptions pass through
        dao.createFailure = null;
        dao.runtimeFailure = new ResourceNotFoundException("Student record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.createActiveEnrollment(valid));
        dao.runtimeFailure = null;

        // Network/DB error -> DataAccessException hiding raw SQL
        SQLException dbEx = new SQLException("SELECT * FROM enrollments failed", "08006", 17002);
        dao.readFailure = dbEx;
        DataAccessException dataEx = assertThrows(DataAccessException.class, () -> service.listEnrollmentHistoryByStudentId(1000L));
        assertSame(dbEx, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("SELECT"));
    }

    private static final class StubEnrollmentDao extends EnrollmentDao {
        int createCalls;
        int readCalls;
        Enrollment createResult;
        Optional<Enrollment> findByIdResult = Optional.empty();
        Optional<Enrollment> findActiveResult = Optional.empty();
        List<Enrollment> historyResult = List.of();
        SQLException createFailure;
        SQLException readFailure;
        RuntimeException runtimeFailure;

        int totalCalls() {
            return createCalls + readCalls;
        }

        @Override
        public Enrollment createActive(EnrollmentCreateRequest request) throws SQLException {
            createCalls++;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (createFailure != null) {
                throw createFailure;
            }
            return createResult;
        }

        @Override
        public Optional<Enrollment> findById(Long enrollmentId) throws SQLException {
            readCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return findByIdResult;
        }

        @Override
        public Optional<Enrollment> findActiveByStudentId(Long studentId) throws SQLException {
            readCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return findActiveResult;
        }

        @Override
        public List<Enrollment> findHistoryByStudentId(Long studentId) throws SQLException {
            readCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return historyResult;
        }
    }
}
