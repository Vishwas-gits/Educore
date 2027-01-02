package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.dao.PromotionDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

class PromotionServiceTest {

    private static final User ADMIN_USER = new User(1000L, "admin", UserRole.ADMIN);
    private static final User STAFF_USER = new User(2000L, "staff", UserRole.STAFF);

    private static final Enrollment PROMOTED_SEM4 = new Enrollment(
        5001L, 1001L, 1004L, LocalDateTime.of(2027, 1, 1, 18, 0),
        EnrollmentStatus.ACTIVE, 4, "2026-2027", "ODD"
    );

    @Test
    void adminCanPromoteStudentAndSessionUserIdIsPropagated() {
        StubPromotionDao dao = new StubPromotionDao();
        dao.result = PROMOTED_SEM4;

        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        PromotionService service = new PromotionService(dao, session);

        Enrollment promoted = service.promoteStudent(1001L, 1004L);

        assertSame(PROMOTED_SEM4, promoted);
        assertEquals(1, dao.calls);
        assertEquals(1001L, dao.lastStudentId);
        assertEquals(1004L, dao.lastTargetSemesterId);
        assertEquals(1000L, dao.lastApplicationUserId);
    }

    @Test
    void staffAndUnauthenticatedCallersAreRejectedBeforeValidationOrDaoExecution() {
        StubPromotionDao dao = new StubPromotionDao();
        UserSession session = new UserSession();
        PromotionService service = new PromotionService(dao, session);

        // Unauthenticated (even with invalid IDs)
        assertThrows(UnauthenticatedAccessException.class, () -> service.promoteStudent(null, null));
        assertThrows(UnauthenticatedAccessException.class, () -> service.promoteStudent(1001L, 1004L));
        assertEquals(0, dao.calls);

        // STAFF (even with invalid IDs)
        session.start(STAFF_USER);
        assertThrows(UnauthorizedAccessException.class, () -> service.promoteStudent(null, null));
        assertThrows(UnauthorizedAccessException.class, () -> service.promoteStudent(1001L, 1004L));
        assertEquals(0, dao.calls);

        // After logout
        session.clear();
        assertThrows(UnauthenticatedAccessException.class, () -> service.promoteStudent(1001L, 1004L));
        assertEquals(0, dao.calls);
    }

    @Test
    void invalidIdsAndNullConstructorArgsAreRejectedBeforeDaoExecution() {
        assertThrows(NullPointerException.class, () -> new PromotionService(null));
        assertThrows(NullPointerException.class, () -> new PromotionService(null, new UserSession()));
        assertThrows(NullPointerException.class, () -> new PromotionService(new StubPromotionDao(), null));

        StubPromotionDao dao = new StubPromotionDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        PromotionService service = new PromotionService(dao, session);

        assertThrows(ValidationException.class, () -> service.promoteStudent(null, 4L));
        assertThrows(ValidationException.class, () -> service.promoteStudent(0L, 4L));
        assertThrows(ValidationException.class, () -> service.promoteStudent(-5L, 4L));
        assertThrows(ValidationException.class, () -> service.promoteStudent(1L, null));
        assertThrows(ValidationException.class, () -> service.promoteStudent(1L, 0L));
        assertThrows(ValidationException.class, () -> service.promoteStudent(1L, -2L));
        assertEquals(0, dao.calls);
    }

    @Test
    void translatesAllEightOracleApplicationErrorsAndInfrastructureErrorsWithoutExposingRawSql() {
        StubPromotionDao dao = new StubPromotionDao();
        UserSession session = new UserSession();
        session.start(ADMIN_USER);
        PromotionService service = new PromotionService(dao, session);

        assertTranslated(service, dao, 20001, ResourceNotFoundException.class, "Student");
        assertTranslated(service, dao, 20002, ConflictException.class, "active");
        assertTranslated(service, dao, 20003, ConflictException.class, "active enrollment");
        assertTranslated(service, dao, 20004, ConflictException.class, "Semester 8");
        assertTranslated(service, dao, 20005, ResourceNotFoundException.class, "Target semester");
        assertTranslated(service, dao, 20006, ValidationException.class, "sequentially");
        assertTranslated(service, dao, 20007, ConflictException.class, "already has an enrollment");
        assertTranslated(service, dao, 20008, DataAccessException.class, "audit");
        assertTranslated(service, dao, 20009, ValidationException.class, "invalid term");
        assertTranslated(service, dao, 20010, ValidationException.class, "invalid academic year");

        assertTranslated(service, dao, 1, ConflictException.class, "conflicts");
        assertTranslated(service, dao, 2291, ResourceNotFoundException.class, "not found");
        assertTranslated(service, dao, 6550, DataAccessException.class, "procedure");
        assertTranslated(service, dao, 4063, DataAccessException.class, "procedure");
        assertTranslated(service, dao, 1017, DataAccessException.class, "authentication");
        assertTranslated(service, dao, 17002, DataAccessException.class, "connect");
        assertTranslated(service, dao, 942, DataAccessException.class, "failed");
    }

    private static <T extends RuntimeException> void assertTranslated(
            PromotionService service,
            StubPromotionDao dao,
            int oracleErrorCode,
            Class<T> expectedType,
            String expectedMessageFragment) {
        SQLException rawSql = new SQLException(
            "ORA-" + oracleErrorCode + ": PROMOTE_STUDENT_SEMESTER internal SQL SELECT * FROM enrollments",
            "72000",
            oracleErrorCode
        );
        dao.failure = rawSql;

        T thrown = assertThrows(expectedType, () -> service.promoteStudent(1001L, 1004L));
        assertSame(rawSql, thrown.getCause());
        assertTrue(
            thrown.getMessage().toLowerCase().contains(expectedMessageFragment.toLowerCase()),
            "Expected message to contain '" + expectedMessageFragment + "' but got: " + thrown.getMessage()
        );
        assertFalse(thrown.getMessage().contains("PROMOTE_STUDENT_SEMESTER"));
        assertFalse(thrown.getMessage().contains("SELECT"));
        if (thrown instanceof DataAccessException dae) {
            assertEquals(oracleErrorCode, dae.getVendorErrorCode());
        }
    }

    private static final class StubPromotionDao extends PromotionDao {
        int calls;
        Long lastStudentId;
        Long lastTargetSemesterId;
        Long lastApplicationUserId;
        Enrollment result;
        SQLException failure;

        @Override
        public Enrollment promoteStudent(Long studentId, Long targetSemesterId, Long applicationUserId)
                throws SQLException {
            calls++;
            lastStudentId = studentId;
            lastTargetSemesterId = targetSemesterId;
            lastApplicationUserId = applicationUserId;
            if (failure != null) {
                throw failure;
            }
            return result;
        }
    }
}
