package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.SemesterDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SemesterServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff", UserRole.STAFF);

    private static final Semester SEM2_EVEN = new Semester(1000L, 2, "2026-2027", "EVEN");
    private static final Semester SEM3_NEXT_YEAR = new Semester(1001L, 3, "2027-2028", "ODD");

    @Test
    void adminCanPerformAllSemesterCrudOperationsAndStaffCanReadOnly() {
        StubSemesterDao dao = new StubSemesterDao();
        dao.allResult = List.of(SEM3_NEXT_YEAR, SEM2_EVEN);
        dao.findByIdResult = Optional.of(SEM2_EVEN);
        dao.createResult = SEM2_EVEN;
        dao.updateResult = new Semester(1000L, 2, "2027-2028", "EVEN");

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        SemesterService service = new SemesterService(dao, session);

        assertEquals(List.of(SEM3_NEXT_YEAR, SEM2_EVEN), service.listSemesters());
        assertEquals(Optional.of(SEM2_EVEN), service.findById(1000L));

        Semester created = service.createSemester(new SemesterRequest(2, "  2026-2027  ", "  even  "));
        assertSame(SEM2_EVEN, created);
        assertEquals(2, dao.lastCreateRequest.semesterNumber());
        assertEquals("2026-2027", dao.lastCreateRequest.academicYear());
        assertEquals("EVEN", dao.lastCreateRequest.term());

        Semester updated = service.updateSemester(1000L, new SemesterRequest(2, "2027-2028", " even "));
        assertEquals("EVEN", updated.term());
        assertEquals(1000L, dao.lastUpdateId);

        service.deleteSemester(1001L);
        assertEquals(1001L, dao.lastDeletedId);

        // STAFF can read/list, but cannot create, update, or delete
        session.start(STAFF_USER);
        assertEquals(2, service.listSemesters().size());
        assertTrue(service.findById(1000L).isPresent());

        int writesBefore = dao.writeCount();
        assertThrows(UnauthorizedAccessException.class, () -> service.createSemester(new SemesterRequest(1, "2026-2027", "ODD")));
        assertThrows(UnauthorizedAccessException.class, () -> service.updateSemester(1000L, new SemesterRequest(1, "2026-2027", "ODD")));
        assertThrows(UnauthorizedAccessException.class, () -> service.deleteSemester(1000L));
        assertEquals(writesBefore, dao.writeCount());
    }

    @Test
    void unauthenticatedCallsAreRejectedBeforeValidationOrDaoAccess() {
        StubSemesterDao dao = new StubSemesterDao();
        SemesterService service = new SemesterService(dao, new UserSession());

        assertThrows(UnauthenticatedAccessException.class, service::listSemesters);
        assertThrows(UnauthenticatedAccessException.class, () -> service.findById(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.createSemester(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.updateSemester(null, null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.deleteSemester(null));
        assertEquals(0, dao.totalCalls());
    }

    @Test
    void validationEnforcesSemesterRangeConsecutiveAcademicYearAndTermLimits() {
        StubSemesterDao dao = new StubSemesterDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        SemesterService service = new SemesterService(dao, session);

        // Valid boundaries: 1, 8, consecutive years, ODD/EVEN terms
        assertEquals(1, service.validateRequiredSemesterNumber(1));
        assertEquals(8, service.validateRequiredSemesterNumber(8));
        assertEquals("2026-2027", service.validateAcademicYear("  2026-2027  "));
        assertEquals("ODD", service.normalizeTerm("  odd  "));
        assertEquals("EVEN", service.normalizeTerm("  even  "));

        // Mismatched parity and arbitrary terms rejected
        assertThrows(ValidationException.class, () -> service.normalizeTerm("SUMMER"));
        assertThrows(ValidationException.class, () -> service.validateSemesterRequest(new SemesterRequest(2, "2026-2027", "ODD")));
        assertThrows(ValidationException.class, () -> service.validateSemesterRequest(new SemesterRequest(3, "2026-2027", "EVEN")));

        // Invalid semester numbers: null, 0, 9, negative
        assertThrows(ValidationException.class, () -> service.validateRequiredSemesterNumber(null));
        assertThrows(ValidationException.class, () -> service.validateRequiredSemesterNumber(0));
        assertThrows(ValidationException.class, () -> service.validateRequiredSemesterNumber(9));
        assertThrows(ValidationException.class, () -> service.validateRequiredSemesterNumber(-1));

        // Invalid academic year formats and non-consecutive years
        assertThrows(ValidationException.class, () -> service.validateAcademicYear(null));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("   "));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("2026/2027"));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("26-27"));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("2026-2026"));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("2026-2029"));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("2027-2026"));
        assertThrows(ValidationException.class, () -> service.validateAcademicYear("2026-20270"));

        // Blank and oversized term (> 12 UTF-8 bytes)
        assertThrows(ValidationException.class, () -> service.normalizeTerm(null));
        assertThrows(ValidationException.class, () -> service.normalizeTerm("   "));
        assertThrows(ValidationException.class, () -> service.normalizeTerm("T".repeat(13)));
        assertThrows(ValidationException.class, () -> service.normalizeTerm("அ".repeat(5))); // 15 bytes > 12

        // Null requests and invalid IDs never reach DAO
        assertThrows(ValidationException.class, () -> service.findById(null));
        assertThrows(ValidationException.class, () -> service.findById(0L));
        assertThrows(ValidationException.class, () -> service.createSemester(null));
        assertThrows(ValidationException.class, () -> service.updateSemester(-1L, new SemesterRequest(1, "2026-2027", "ODD")));
        assertThrows(ValidationException.class, () -> service.deleteSemester(0L));
        assertEquals(0, dao.totalCalls());
    }

    @Test
    void translatesOracleConstraintAndDatabaseErrorsSafely() {
        StubSemesterDao dao = new StubSemesterDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        SemesterService service = new SemesterService(dao, session);
        SemesterRequest valid = new SemesterRequest(3, "2026-2027", "ODD");

        // ORA-00001 -> ConflictException
        SQLException uniqueEx = new SQLException("ORA-00001: unique constraint (EDUCORE.SYS_C002) violated", "23000", 1);
        dao.writeFailure = uniqueEx;
        ConflictException conflict = assertThrows(ConflictException.class, () -> service.createSemester(valid));
        assertSame(uniqueEx, conflict.getCause());
        assertFalse(conflict.getMessage().contains("SYS_C"));

        // ORA-02290 -> ValidationException
        SQLException checkEx = new SQLException("ORA-02290: check constraint violated", "23000", 2290);
        dao.writeFailure = checkEx;
        ValidationException ve = assertThrows(ValidationException.class, () -> service.updateSemester(1L, valid));
        assertSame(checkEx, ve.getCause());

        // ORA-02292 -> ConflictException with history message
        SQLException fkEx = new SQLException("ORA-02292: child record found", "23000", 2292);
        dao.deleteFailure = fkEx;
        ConflictException fkConflict = assertThrows(ConflictException.class, () -> service.deleteSemester(1L));
        assertSame(fkEx, fkConflict.getCause());
        assertEquals(SemesterDao.REFERENCED_SEMESTER_DELETE_CONFLICT_MESSAGE, fkConflict.getMessage());

        // ResourceNotFoundException passes through
        dao.deleteFailure = null;
        dao.runtimeFailure = new ResourceNotFoundException("Semester record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.deleteSemester(999L));
        dao.runtimeFailure = null;

        // Generic DB failure -> DataAccessException hiding raw SQL
        SQLException netEx = new SQLException("SELECT * FROM semesters failed", "08006", 17002);
        dao.readFailure = netEx;
        DataAccessException dataEx = assertThrows(DataAccessException.class, service::listSemesters);
        assertSame(netEx, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("SELECT"));
    }

    private static final class StubSemesterDao extends SemesterDao {
        int listCalls;
        int findByIdCalls;
        int createCalls;
        int updateCalls;
        int deleteCalls;
        List<Semester> allResult = List.of();
        Optional<Semester> findByIdResult = Optional.empty();
        Semester createResult;
        Semester updateResult;
        SemesterRequest lastCreateRequest;
        Long lastUpdateId;
        Long lastDeletedId;
        SQLException readFailure;
        SQLException writeFailure;
        SQLException deleteFailure;
        RuntimeException runtimeFailure;

        int writeCount() {
            return createCalls + updateCalls + deleteCalls;
        }

        int totalCalls() {
            return listCalls + findByIdCalls + writeCount();
        }

        @Override
        public List<Semester> findAll() throws SQLException {
            listCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return allResult;
        }

        @Override
        public Optional<Semester> findById(Long semesterId) throws SQLException {
            findByIdCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return findByIdResult;
        }

        @Override
        public Semester create(SemesterRequest request) throws SQLException {
            createCalls++;
            lastCreateRequest = request;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (writeFailure != null) {
                throw writeFailure;
            }
            return createResult;
        }

        @Override
        public Semester update(Long semesterId, SemesterRequest request) throws SQLException {
            updateCalls++;
            lastUpdateId = semesterId;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (writeFailure != null) {
                throw writeFailure;
            }
            return updateResult;
        }

        @Override
        public void deleteById(Long semesterId) throws SQLException {
            deleteCalls++;
            lastDeletedId = semesterId;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (deleteFailure != null) {
                throw deleteFailure;
            }
        }
    }
}
