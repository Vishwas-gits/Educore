package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.DepartmentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DepartmentServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff", UserRole.STAFF);

    private static final Department CSE = new Department(1L, "CSE", "Computer Science and Engineering");
    private static final Department ECE = new Department(2L, "ECE", "Electronics and Communication Engineering");

    @Test
    void adminCanPerformAllDepartmentCrudOperationsAndStaffCanReadOnly() {
        StubDepartmentDao dao = new StubDepartmentDao();
        dao.allResult = List.of(CSE, ECE);
        dao.findByIdResult = Optional.of(CSE);
        dao.createResult = CSE;
        dao.updateResult = new Department(1L, "CSE", "Computer Science & Engineering");

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        DepartmentService service = new DepartmentService(dao, session);

        assertEquals(List.of(CSE, ECE), service.listDepartments());
        assertEquals(Optional.of(CSE), service.findById(1L));

        Department created = service.createDepartment(new DepartmentRequest("  cse  ", "  Computer Science and Engineering  "));
        assertSame(CSE, created);
        assertEquals("CSE", dao.lastCreateRequest.departmentCode());
        assertEquals("Computer Science and Engineering", dao.lastCreateRequest.departmentName());

        Department updated = service.updateDepartment(1L, new DepartmentRequest(" cse ", " Computer Science & Engineering "));
        assertEquals("Computer Science & Engineering", updated.departmentName());
        assertEquals(1L, dao.lastUpdateId);

        service.deleteDepartment(2L);
        assertEquals(2L, dao.lastDeletedId);

        // STAFF can list and findById, but cannot create, update, or delete
        session.start(STAFF_USER);
        assertEquals(2, service.listDepartments().size());
        assertTrue(service.findById(1L).isPresent());

        int writesBefore = dao.writeCount();
        assertThrows(UnauthorizedAccessException.class, () -> service.createDepartment(new DepartmentRequest("IT", "Info Tech")));
        assertThrows(UnauthorizedAccessException.class, () -> service.updateDepartment(1L, new DepartmentRequest("IT", "Info Tech")));
        assertThrows(UnauthorizedAccessException.class, () -> service.deleteDepartment(1L));
        assertEquals(writesBefore, dao.writeCount());
    }

    @Test
    void unauthenticatedCallsAreRejectedBeforeValidationOrDaoAccess() {
        StubDepartmentDao dao = new StubDepartmentDao();
        DepartmentService service = new DepartmentService(dao, new UserSession());

        assertThrows(UnauthenticatedAccessException.class, service::listDepartments);
        assertThrows(UnauthenticatedAccessException.class, () -> service.findById(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.createDepartment(null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.updateDepartment(null, null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.deleteDepartment(null));
        assertEquals(0, dao.totalCalls());
    }

    @Test
    void listDepartmentsReturnsEmptyListCleanly() {
        StubDepartmentDao dao = new StubDepartmentDao();
        dao.allResult = List.of();
        UserSession session = new UserSession();
        session.start(STAFF_USER);
        DepartmentService service = new DepartmentService(dao, session);

        assertTrue(service.listDepartments().isEmpty());
    }

    @Test
    void validationEnforcesOracleByteLimitsUppercaseCodeAndPreservesUnicodeNames() {
        StubDepartmentDao dao = new StubDepartmentDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        DepartmentService service = new DepartmentService(dao, session);

        // Exact boundaries
        assertEquals("A".repeat(12), service.normalizeDepartmentCode("a".repeat(12)));
        assertEquals("N".repeat(100), service.validateDepartmentName("N".repeat(100)));

        // Valid Tamil/Unicode department name within 100 UTF-8 bytes (each Tamil char is 3 bytes -> 33 * 3 = 99 bytes)
        String tamilName = "கணினி அறிவியல் துறை";
        assertEquals(tamilName, service.validateDepartmentName("  " + tamilName + "  "));
        String maxTamil = "அ".repeat(33);
        assertEquals(maxTamil, service.validateDepartmentName(maxTamil));

        // Exceeding Oracle VARCHAR2(12) / VARCHAR2(100) byte limits rejected
        assertThrows(ValidationException.class, () -> service.normalizeDepartmentCode("A".repeat(13)));
        assertThrows(ValidationException.class, () -> service.normalizeDepartmentCode("அ".repeat(5))); // 15 bytes > 12
        assertThrows(ValidationException.class, () -> service.validateDepartmentName("N".repeat(101)));
        assertThrows(ValidationException.class, () -> service.validateDepartmentName("அ".repeat(34))); // 102 bytes > 100

        // Null, blank, and invalid IDs rejected without calling DAO
        assertThrows(ValidationException.class, () -> service.findById(null));
        assertThrows(ValidationException.class, () -> service.findById(0L));
        assertThrows(ValidationException.class, () -> service.findById(-5L));
        assertThrows(ValidationException.class, () -> service.createDepartment(null));
        assertThrows(ValidationException.class, () -> service.createDepartment(new DepartmentRequest("   ", "Valid")));
        assertThrows(ValidationException.class, () -> service.createDepartment(new DepartmentRequest("CSE", "   ")));
        assertThrows(ValidationException.class, () -> service.updateDepartment(0L, new DepartmentRequest("CSE", "Valid")));
        assertThrows(ValidationException.class, () -> service.deleteDepartment(-1L));
        assertEquals(0, dao.totalCalls());
    }

    @Test
    void translatesOracleConstraintAndDatabaseErrorsWithoutExposingRawSql() {
        StubDepartmentDao dao = new StubDepartmentDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        DepartmentService service = new DepartmentService(dao, session);
        DepartmentRequest valid = new DepartmentRequest("IT", "Information Technology");

        // ORA-00001 -> ConflictException
        SQLException uniqueEx = new SQLException("ORA-00001: unique constraint (EDUCORE.SYS_C001) violated", "23000", 1);
        dao.writeFailure = uniqueEx;
        ConflictException conflict = assertThrows(ConflictException.class, () -> service.createDepartment(valid));
        assertSame(uniqueEx, conflict.getCause());
        assertFalse(conflict.getMessage().contains("SYS_C"));

        // ORA-12899 -> ValidationException
        SQLException tooLargeEx = new SQLException("ORA-12899: value too large", "72000", 12899);
        dao.writeFailure = tooLargeEx;
        ValidationException ve = assertThrows(ValidationException.class, () -> service.updateDepartment(1L, valid));
        assertSame(tooLargeEx, ve.getCause());

        // ORA-02292 on delete -> ConflictException with user-friendly message
        SQLException fkEx = new SQLException("ORA-02292: child record found", "23000", 2292);
        dao.deleteFailure = fkEx;
        ConflictException fkConflict = assertThrows(ConflictException.class, () -> service.deleteDepartment(1L));
        assertSame(fkEx, fkConflict.getCause());
        assertEquals(DepartmentDao.REFERENCED_DEPARTMENT_DELETE_CONFLICT_MESSAGE, fkConflict.getMessage());

        // ResourceNotFoundException passes through
        dao.deleteFailure = null;
        dao.runtimeFailure = new ResourceNotFoundException("Department record was not found.");
        assertThrows(ResourceNotFoundException.class, () -> service.deleteDepartment(999L));
        dao.runtimeFailure = null;

        // Generic DB failure -> DataAccessException hiding raw SQL
        SQLException netEx = new SQLException("SELECT * FROM departments failed", "08006", 17002);
        dao.readFailure = netEx;
        DataAccessException dataEx = assertThrows(DataAccessException.class, service::listDepartments);
        assertSame(netEx, dataEx.getCause());
        assertEquals(17002, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("SELECT"));
    }

    private static final class StubDepartmentDao extends DepartmentDao {
        int listCalls;
        int findByIdCalls;
        int createCalls;
        int updateCalls;
        int deleteCalls;
        List<Department> allResult = List.of();
        Optional<Department> findByIdResult = Optional.empty();
        Department createResult;
        Department updateResult;
        DepartmentRequest lastCreateRequest;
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
        public List<Department> findAll() throws SQLException {
            listCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return allResult;
        }

        @Override
        public Optional<Department> findById(Long departmentId) throws SQLException {
            findByIdCalls++;
            if (readFailure != null) {
                throw readFailure;
            }
            return findByIdResult;
        }

        @Override
        public Department create(DepartmentRequest request) throws SQLException {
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
        public Department update(Long departmentId, DepartmentRequest request) throws SQLException {
            updateCalls++;
            lastUpdateId = departmentId;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (writeFailure != null) {
                throw writeFailure;
            }
            return updateResult;
        }

        @Override
        public void deleteById(Long departmentId) throws SQLException {
            deleteCalls++;
            lastDeletedId = departmentId;
            if (runtimeFailure != null) {
                throw runtimeFailure;
            }
            if (deleteFailure != null) {
                throw deleteFailure;
            }
        }
    }
}
