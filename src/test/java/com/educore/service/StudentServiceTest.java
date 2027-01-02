package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.DataAccessException;
import com.educore.exception.ValidationException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class StudentServiceTest {

    private final StudentService service = new StudentService();

    @Test
    void normalizeRegisterNumberHandlesLowercaseAndWhitespace() {
        assertEquals("CSE001", service.normalizeRegisterNumber("cse001"));
        assertEquals("CSE001", service.normalizeRegisterNumber("  cse001 \t "));
        assertEquals("ECE2026A", service.normalizeRegisterNumber("Ece2026a"));
    }

    @Test
    void normalizeRegisterNumberRejectsNullEmptyAndOverMaxLength() {
        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber(null));
        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber(""));
        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber("   "));

        String maxValid = "A".repeat(StudentService.MAX_REGISTER_NUMBER_LENGTH);
        assertEquals(maxValid, service.normalizeRegisterNumber(maxValid));

        String tooLong = "A".repeat(StudentService.MAX_REGISTER_NUMBER_LENGTH + 1);
        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber(tooLong));
    }

    @Test
    void validateStudentNameTrimsAndEnforcesLength() {
        assertEquals("Nila Demo", service.validateStudentName("  Nila Demo  "));
        assertThrows(ValidationException.class, () -> service.validateStudentName(null));
        assertThrows(ValidationException.class, () -> service.validateStudentName("   "));

        String maxValid = "N".repeat(StudentService.MAX_STUDENT_NAME_LENGTH);
        assertEquals(maxValid, service.validateStudentName(maxValid));

        String tooLong = "N".repeat(StudentService.MAX_STUDENT_NAME_LENGTH + 1);
        assertThrows(ValidationException.class, () -> service.validateStudentName(tooLong));
    }

    @Test
    void normalizeEmailLowercasesTrimsAndValidatesFormatAndLength() {
        assertEquals("nila@example.org", service.normalizeEmail("  Nila@Example.ORG  "));

        assertThrows(ValidationException.class, () -> service.normalizeEmail(null));
        assertThrows(ValidationException.class, () -> service.normalizeEmail(""));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("   "));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("not-an-email"));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("user@domain"));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("user..name@example.org"));
        assertThrows(ValidationException.class, () -> service.normalizeEmail(".user@example.org"));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("user@-example.org"));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("user name@example.org"));

        String suffix = "@example.org";
        String maxValidEmail = "a".repeat(StudentService.MAX_EMAIL_LENGTH - suffix.length()) + suffix;
        assertEquals(maxValidEmail, service.normalizeEmail(maxValidEmail));

        String tooLongEmail = "a".repeat(StudentService.MAX_EMAIL_LENGTH - suffix.length() + 1) + suffix;
        assertThrows(ValidationException.class, () -> service.normalizeEmail(tooLongEmail));
    }

    @Test
    void validateOptionalPhoneAllowsNullBlankAndMaxLength() {
        assertNull(service.validateOptionalPhone(null));
        assertNull(service.validateOptionalPhone(""));
        assertNull(service.validateOptionalPhone("   "));
        assertEquals("+91-9876543210", service.validateOptionalPhone("  +91-9876543210  "));

        String maxValidPhone = "9".repeat(StudentService.MAX_PHONE_LENGTH);
        assertEquals(maxValidPhone, service.validateOptionalPhone(maxValidPhone));

        String tooLongPhone = "9".repeat(StudentService.MAX_PHONE_LENGTH + 1);
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone(tooLongPhone));
    }

    @Test
    void validateSemesterAllowsOneThroughEightAndRejectsZeroAndNine() {
        assertEquals(1, service.validateRequiredSemester(1));
        assertEquals(8, service.validateRequiredSemester(8));
        assertEquals(1, service.validateOptionalSemester(1));
        assertEquals(8, service.validateOptionalSemester(8));
        assertNull(service.validateOptionalSemester(null));

        assertThrows(ValidationException.class, () -> service.validateRequiredSemester(null));
        assertThrows(ValidationException.class, () -> service.validateRequiredSemester(0));
        assertThrows(ValidationException.class, () -> service.validateRequiredSemester(9));
        assertThrows(ValidationException.class, () -> service.validateOptionalSemester(0));
        assertThrows(ValidationException.class, () -> service.validateOptionalSemester(9));
        assertThrows(ValidationException.class, () -> service.validateOptionalSemester(-2));
    }

    @Test
    void validateDepartmentIdRejectsZeroNegativeAndNullWhenRequired() {
        assertEquals(1L, service.validateRequiredDepartmentId(1L));
        assertNull(service.validateOptionalDepartmentId(null));
        assertEquals(5L, service.validateOptionalDepartmentId(5L));

        assertThrows(ValidationException.class, () -> service.validateRequiredDepartmentId(null));
        assertThrows(ValidationException.class, () -> service.validateRequiredDepartmentId(0L));
        assertThrows(ValidationException.class, () -> service.validateRequiredDepartmentId(-1L));
        assertThrows(ValidationException.class, () -> service.validateOptionalDepartmentId(0L));
        assertThrows(ValidationException.class, () -> service.validateOptionalDepartmentId(-10L));
    }

    @Test
    void searchAndLookupValidateInputsBeforeDatabaseCall() {
        assertThrows(ValidationException.class, () -> service.findByRegisterNumber(null));
        assertThrows(ValidationException.class, () -> service.findByRegisterNumber("  "));
        assertThrows(ValidationException.class, () -> service.search(null));
        assertThrows(ValidationException.class, () -> service.search("   "));
        assertThrows(ValidationException.class, () -> service.search("a".repeat(101)));
        assertThrows(ValidationException.class, () -> service.search(null, 0L, 3));
        assertThrows(ValidationException.class, () -> service.search(null, 1L, 0));
        assertThrows(ValidationException.class, () -> service.search(null, 1L, 9));
    }

    @Test
    void translateSqlExceptionHidesRawSqlAndPreservesCause() {
        SQLException authFailure = new SQLException("ORA-01017: invalid username/password; logon denied", "72000", 1017);
        DataAccessException translatedAuth = StudentService.translateSqlException(authFailure);
        assertSame(authFailure, translatedAuth.getCause());
        assertEquals(1017, translatedAuth.getVendorErrorCode());
        assertTrue(translatedAuth.getMessage().contains("authentication"));

        SQLException networkFailure = new SQLException("IO Error: The Network Adapter could not establish the connection", "08006", 17002);
        DataAccessException translatedNetwork = StudentService.translateSqlException(networkFailure);
        assertSame(networkFailure, translatedNetwork.getCause());
        assertEquals(17002, translatedNetwork.getVendorErrorCode());
        assertTrue(translatedNetwork.getMessage().contains("Unable to connect"));

        SQLException genericFailure = new SQLException("SELECT * FROM students failed", "42000", 942);
        DataAccessException translatedGeneric = StudentService.translateSqlException(genericFailure);
        assertSame(genericFailure, translatedGeneric.getCause());
        assertEquals(942, translatedGeneric.getVendorErrorCode());
        assertFalse(translatedGeneric.getMessage().contains("SELECT"));
    }

    @Test
    void exactSemesterAcceptsIdsAboveEightAndRequiresLogin() {
        assertThrows(ValidationException.class, () -> service.searchBySemesterId(null, null, 0L));
        assertThrows(ValidationException.class, () -> service.searchBySemesterId(null, -1L, 12L));
        assertThrows(com.educore.exception.UnauthenticatedAccessException.class,
            () -> service.searchBySemesterId(null, null, 12L));
    }
}
