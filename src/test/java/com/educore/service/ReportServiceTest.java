package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.ReportDao;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.SemesterStudentCount;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportServiceTest {

    private static final User ADMIN_USER = new User(1L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2L, "staff", UserRole.STAFF);

    private static final DepartmentStudentCount CSE_COUNT =
        new DepartmentStudentCount(1L, "CSE", "Computer Science and Engineering", 100L);
    private static final DepartmentStudentCount ECE_COUNT =
        new DepartmentStudentCount(2L, "ECE", "Electronics and Communication Engineering", 0L);

    private static final SemesterStudentCount SEM_3_2026 =
        new SemesterStudentCount(103L, 3, "2026-2027", "ODD", 14L);
    private static final SemesterStudentCount SEM_4_2027 =
        new SemesterStudentCount(204L, 4, "2027-2028", "EVEN", 0L);

    @Test
    void adminAndStaffCanReadDepartmentStudentCounts() {
        StubReportDao dao = new StubReportDao();
        dao.departmentCountsResult = List.of(CSE_COUNT, ECE_COUNT);

        UserSession session = new UserSession();
        ReportService service = new ReportService(dao, session);

        session.start(ADMIN_USER);
        List<DepartmentStudentCount> adminResult = service.getDepartmentStudentCounts();
        assertEquals(List.of(CSE_COUNT, ECE_COUNT), adminResult);
        assertEquals(1, dao.departmentCountsCalls);

        session.start(STAFF_USER);
        List<DepartmentStudentCount> staffResult = service.getDepartmentStudentCounts();
        assertEquals(List.of(CSE_COUNT, ECE_COUNT), staffResult);
        assertEquals(2, dao.departmentCountsCalls);
    }

    @Test
    void unauthenticatedCallerIsRejectedBeforeDaoIsInvoked() {
        StubReportDao dao = new StubReportDao();
        UserSession session = new UserSession();
        ReportService service = new ReportService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, service::getDepartmentStudentCounts);
        assertEquals(0, dao.departmentCountsCalls);

        // After logout, report access must again be rejected without touching the DAO
        session.start(ADMIN_USER);
        service.getDepartmentStudentCounts();
        assertEquals(1, dao.departmentCountsCalls);

        session.clear();
        assertThrows(UnauthenticatedAccessException.class, service::getDepartmentStudentCounts);
        assertEquals(1, dao.departmentCountsCalls);
    }

    @Test
    void handlesEmptyReportAndLargeCountsCleanly() {
        StubReportDao dao = new StubReportDao();
        UserSession session = new UserSession();
        session.start(STAFF_USER);
        ReportService service = new ReportService(dao, session);

        dao.departmentCountsResult = List.of();
        assertTrue(service.getDepartmentStudentCounts().isEmpty());

        long largeTotal = (long) Integer.MAX_VALUE + 1000L;
        DepartmentStudentCount hugeDept = new DepartmentStudentCount(5000L, "BIG", "Large Department", largeTotal);
        dao.departmentCountsResult = List.of(hugeDept);
        List<DepartmentStudentCount> result = service.getDepartmentStudentCounts();
        assertEquals(1, result.size());
        assertEquals(largeTotal, result.get(0).studentCount());
    }

    @Test
    void translatesDatabaseErrorsWithoutExposingRawSqlOrCredentialsAndValidatesConstructors() {
        assertThrows(NullPointerException.class, () -> new ReportService(null));
        assertThrows(NullPointerException.class, () -> new ReportService(null, new UserSession()));
        assertThrows(NullPointerException.class, () -> new ReportService(new StubReportDao(), null));

        StubReportDao dao = new StubReportDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        ReportService service = new ReportService(dao, session);

        SQLException authEx = new SQLException("ORA-01017: invalid username/password; logon denied", "72000", 1017);
        dao.failure = authEx;
        DataAccessException authDataEx = assertThrows(DataAccessException.class, service::getDepartmentStudentCounts);
        assertSame(authEx, authDataEx.getCause());
        assertEquals(1017, authDataEx.getVendorErrorCode());
        assertTrue(authDataEx.getMessage().contains("authentication"));

        SQLException netEx = new SQLException("SELECT d.department_id FROM departments failed on FREEPDB1", "08006", 17002);
        dao.failure = netEx;
        DataAccessException netDataEx = assertThrows(DataAccessException.class, service::getDepartmentStudentCounts);
        assertSame(netEx, netDataEx.getCause());
        assertEquals(17002, netDataEx.getVendorErrorCode());
        assertFalse(netDataEx.getMessage().contains("SELECT"));
        assertFalse(netDataEx.getMessage().contains("FREEPDB1"));

        SQLException genericEx = new SQLException("ORA-00942: table or view does not exist", "42000", 942);
        dao.failure = genericEx;
        DataAccessException genericDataEx = assertThrows(DataAccessException.class, service::getDepartmentStudentCounts);
        assertSame(genericEx, genericDataEx.getCause());
        assertEquals(942, genericDataEx.getVendorErrorCode());
        assertFalse(genericDataEx.getMessage().contains("ORA-00942"));
    }

    @Test
    void adminAndStaffCanReadCurrentSemesterStudentCounts() {
        StubReportDao dao = new StubReportDao();
        dao.semesterCountsResult = List.of(SEM_4_2027, SEM_3_2026);

        UserSession session = new UserSession();
        ReportService service = new ReportService(dao, session);

        session.start(ADMIN_USER);
        assertEquals(List.of(SEM_4_2027, SEM_3_2026), service.getCurrentSemesterStudentCounts());
        assertEquals(1, dao.semesterCountsCalls);

        session.start(STAFF_USER);
        assertEquals(List.of(SEM_4_2027, SEM_3_2026), service.getCurrentSemesterStudentCounts());
        assertEquals(2, dao.semesterCountsCalls);
    }

    @Test
    void unauthenticatedSemesterReportCallIsRejectedBeforeDaoIsInvoked() {
        StubReportDao dao = new StubReportDao();
        UserSession session = new UserSession();
        ReportService service = new ReportService(dao, session);

        assertThrows(UnauthenticatedAccessException.class, service::getCurrentSemesterStudentCounts);
        assertEquals(0, dao.semesterCountsCalls);

        session.start(STAFF_USER);
        service.getCurrentSemesterStudentCounts();
        assertEquals(1, dao.semesterCountsCalls);

        session.clear();
        assertThrows(UnauthenticatedAccessException.class, service::getCurrentSemesterStudentCounts);
        assertEquals(1, dao.semesterCountsCalls);
    }

    @Test
    void handlesEmptySemesterReportLargeCountsAndTranslatesErrorsWithoutExposingSql() {
        StubReportDao dao = new StubReportDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        ReportService service = new ReportService(dao, session);

        dao.semesterCountsResult = List.of();
        assertTrue(service.getCurrentSemesterStudentCounts().isEmpty());

        long largeActiveCount = (long) Integer.MAX_VALUE + 500L;
        SemesterStudentCount largeSem = new SemesterStudentCount(9001L, 1, "2026-2027", "ODD", largeActiveCount);
        dao.semesterCountsResult = List.of(largeSem);
        List<SemesterStudentCount> result = service.getCurrentSemesterStudentCounts();
        assertEquals(1, result.size());
        assertEquals(largeActiveCount, result.get(0).activeStudentCount());

        SQLException listenerEx = new SQLException("SELECT t.semester_id FROM semesters failed", "08006", 12541);
        dao.failure = listenerEx;
        DataAccessException dataEx = assertThrows(DataAccessException.class, service::getCurrentSemesterStudentCounts);
        assertSame(listenerEx, dataEx.getCause());
        assertEquals(12541, dataEx.getVendorErrorCode());
        assertFalse(dataEx.getMessage().contains("SELECT"));
        assertFalse(dataEx.getMessage().contains("semesters"));
    }

    private static final class StubReportDao extends ReportDao {
        int departmentCountsCalls;
        int semesterCountsCalls;
        List<DepartmentStudentCount> departmentCountsResult = List.of();
        List<SemesterStudentCount> semesterCountsResult = List.of();
        SQLException failure;

        @Override
        public List<DepartmentStudentCount> getDepartmentStudentCounts() throws SQLException {
            departmentCountsCalls++;
            if (failure != null) {
                throw failure;
            }
            return departmentCountsResult;
        }

        @Override
        public List<SemesterStudentCount> getCurrentSemesterStudentCounts() throws SQLException {
            semesterCountsCalls++;
            if (failure != null) {
                throw failure;
            }
            return semesterCountsResult;
        }
    }
}
