package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.StudentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentStatus;
import com.educore.model.StudentUpdateRequest;
import java.sql.SQLException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class StudentCrudValidationTest {

    private final StudentService service = new StudentService(new FailingStudentDao(), new UserSession());

    @Test
    void validateCreateRequestNormalizesFieldsAndPreservesValidValuesWithoutDatabaseAccess() {
        LocalDate dob = LocalDate.of(2005, 6, 15);
        StudentCreateRequest raw = new StudentCreateRequest(
            "  cse101 \t",
            "  Nila Demo  ",
            "  Nila.Demo@Example.ORG  ",
            "  +91-9876543210  ",
            dob,
            1L,
            10L
        );

        StudentCreateRequest normalized = service.validateCreateRequest(raw);

        assertNotSame(raw, normalized);
        assertEquals("CSE101", normalized.registerNumber());
        assertEquals("Nila Demo", normalized.studentName());
        assertEquals("nila.demo@example.org", normalized.email());
        assertEquals("+91-9876543210", normalized.phone());
        assertEquals(dob, normalized.dateOfBirth());
        assertEquals(1L, normalized.departmentId());
    }

    @Test
    void validateCreateRequestAllowsNullAndBlankOptionalFields() {
        StudentCreateRequest withNulls = new StudentCreateRequest(
            "ece001",
            "Arun Kumar",
            "arun@example.org",
            null,
            null,
            2L,
            10L
        );
        StudentCreateRequest normalizedNulls = service.validateCreateRequest(withNulls);
        assertNull(normalizedNulls.phone());
        assertNull(normalizedNulls.dateOfBirth());

        StudentCreateRequest withBlankPhone = new StudentCreateRequest(
            "ece002",
            "Arun Kumar",
            "arun2@example.org",
            "   \t  ",
            null,
            2L,
            10L
        );
        assertNull(service.validateCreateRequest(withBlankPhone).phone());
    }

    @Test
    void validateUpdateRequestNormalizesFieldsAndHandlesOptionalValues() {
        LocalDate dob = LocalDate.of(2004, 11, 20);
        StudentUpdateRequest raw = new StudentUpdateRequest(
            "  Priya Shankar  ",
            "  PRIYA@College.EDU ",
            "  (044) 2345-6789 ",
            dob,
            3L
        );

        StudentUpdateRequest normalized = service.validateUpdateRequest(raw);

        assertNotSame(raw, normalized);
        assertEquals("Priya Shankar", normalized.studentName());
        assertEquals("priya@college.edu", normalized.email());
        assertEquals("(044) 2345-6789", normalized.phone());
        assertEquals(dob, normalized.dateOfBirth());
        assertEquals(3L, normalized.departmentId());

        StudentUpdateRequest clearedOptionals = service.validateUpdateRequest(
            new StudentUpdateRequest("Priya Shankar", "priya@college.edu", "   ", null, 3L)
        );
        assertNull(clearedOptionals.phone());
        assertNull(clearedOptionals.dateOfBirth());
    }

    @Test
    void validateCreateAndUpdateRejectNullRequests() {
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(null));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(null));
    }

    @Test
    void validateRequiredStudentIdAcceptsPositiveAndRejectsNullZeroAndNegative() {
        assertEquals(1L, service.validateRequiredStudentId(1L));
        assertEquals(Long.MAX_VALUE, service.validateRequiredStudentId(Long.MAX_VALUE));

        assertThrows(ValidationException.class, () -> service.validateRequiredStudentId(null));
        assertThrows(ValidationException.class, () -> service.validateRequiredStudentId(0L));
        assertThrows(ValidationException.class, () -> service.validateRequiredStudentId(-1L));
        assertThrows(ValidationException.class, () -> service.validateRequiredStudentId(Long.MIN_VALUE));
    }

    @Test
    void validateCreateAndUpdateRejectMissingRequiredFieldsAndInvalidDepartmentIds() {
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("   ", "Nila", "nila@example.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "   ", "nila@example.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "Nila", "   ", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "Nila", "nila@example.org", null, null, null)
        ));
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "Nila", "nila@example.org", null, null, 0L)
        ));
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "Nila", "nila@example.org", null, null, -3L)
        ));

        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest(null, "nila@example.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Nila", null, null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Nila", "nila@example.org", null, null, null)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Nila", "nila@example.org", null, null, 0L)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Nila", "nila@example.org", null, null, -1L)
        ));
    }

    @Test
    void validateStudentNamePreservesValidTamilAndUnicodeNamesWithinOracleCharLimit() {
        StudentCreateRequest created = service.validateCreateRequest(
            new StudentCreateRequest(
                "cse050",
                "  நிலா தமிழ்ச்செல்வி  ",
                "nila.tamil@example.org",
                null,
                LocalDate.of(2005, 1, 14),
                1L,
                10L
            )
        );
        assertEquals("நிலா தமிழ்ச்செல்வி", created.studentName());

        StudentUpdateRequest updated = service.validateUpdateRequest(
            new StudentUpdateRequest("  கார்த்திக் குமார்  ", "karthik@example.org", null, null, 1L)
        );
        assertEquals("கார்த்திக் குமார்", updated.studentName());

        String maxUnicodeName = "அ".repeat(StudentService.MAX_STUDENT_NAME_LENGTH);
        assertEquals(maxUnicodeName, service.validateStudentName(maxUnicodeName));

        String overLimitUnicodeName = "அ".repeat(StudentService.MAX_STUDENT_NAME_LENGTH + 1);
        assertThrows(ValidationException.class, () -> service.validateStudentName(overLimitUnicodeName));
    }

    @Test
    void validateFieldLengthBoundariesRespectOracleColumnSizes() {
        String maxReg = "R".repeat(StudentService.MAX_REGISTER_NUMBER_LENGTH);
        String maxName = "N".repeat(StudentService.MAX_STUDENT_NAME_LENGTH);
        String suffix = "@example.org";
        String maxEmail = "a".repeat(StudentService.MAX_EMAIL_LENGTH - suffix.length()) + suffix;
        String maxPhone = "9".repeat(StudentService.MAX_PHONE_LENGTH);

        StudentCreateRequest boundary = service.validateCreateRequest(
            new StudentCreateRequest(maxReg, maxName, maxEmail, maxPhone, LocalDate.of(2000, 1, 1), 1L, 10L)
        );
        assertEquals(maxReg, boundary.registerNumber());
        assertEquals(maxName, boundary.studentName());
        assertEquals(maxEmail, boundary.email());
        assertEquals(maxPhone, boundary.phone());

        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber("R".repeat(25)));
        // 9 Tamil characters = 27 UTF-8 bytes > VARCHAR2(24) byte limit
        assertThrows(ValidationException.class, () -> service.normalizeRegisterNumber("அ".repeat(9)));
        assertThrows(ValidationException.class, () -> service.validateStudentName("N".repeat(101)));
        assertThrows(ValidationException.class, () -> service.normalizeEmail("a".repeat(151 - suffix.length()) + suffix));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("9".repeat(17)));
    }

    @Test
    void validateEmailAndPhoneRejectInvalidFormatsWhilePreservingValidPhoneFormats() {
        assertEquals("+91-9876543210", service.validateOptionalPhone("+91-9876543210"));
        assertEquals("98765 43210", service.validateOptionalPhone("  98765 43210  "));
        assertEquals("(044) 2345-6789", service.validateOptionalPhone("(044) 2345-6789"));

        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("abc12345"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("---"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("++91-9876543210"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("9876543210@"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("98765\t43210"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("98765\n43210"));
        assertThrows(ValidationException.class, () -> service.validateOptionalPhone("98765\r\n43210"));

        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE001", "Nila", "bad-email", "9876543210", null, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Nila", "nila@example.org", "not-a-phone", null, 1L)
        ));
    }

    @Test
    void validateOptionalDateOfBirthAllowsNullTodayAndHistoricalDatesAndRejectsFutureDates() {
        assertNull(service.validateOptionalDateOfBirth(null));

        LocalDate today = LocalDate.now();
        assertEquals(today, service.validateOptionalDateOfBirth(today));

        LocalDate recentHistorical = today.minusDays(1);
        assertEquals(recentHistorical, service.validateOptionalDateOfBirth(recentHistorical));

        LocalDate oldHistorical = LocalDate.of(1950, 1, 26);
        assertEquals(oldHistorical, service.validateOptionalDateOfBirth(oldHistorical));

        LocalDate tomorrow = today.plusDays(1);
        assertThrows(ValidationException.class, () -> service.validateOptionalDateOfBirth(tomorrow));

        LocalDate farFuture = today.plusYears(5);
        assertThrows(ValidationException.class, () -> service.validateCreateRequest(
            new StudentCreateRequest("CSE009", "Future Student", "future@example.org", null, farFuture, 1L)
        ));
        assertThrows(ValidationException.class, () -> service.validateUpdateRequest(
            new StudentUpdateRequest("Future Student", "future@example.org", null, farFuture, 1L)
        ));
    }

    @Test
    void studentStatusEnumAndServiceValidationAcceptValidStatusesAndRejectInvalidOnes() {
        assertEquals(StudentStatus.ACTIVE, StudentStatus.fromDatabaseValue("ACTIVE"));
        assertEquals(StudentStatus.INACTIVE, StudentStatus.fromDatabaseValue("  inactive \t"));
        assertEquals(StudentStatus.GRADUATED, StudentStatus.fromDatabaseValue("GRADUATED"));
        assertThrows(IllegalArgumentException.class, () -> StudentStatus.fromDatabaseValue(null));
        assertThrows(IllegalArgumentException.class, () -> StudentStatus.fromDatabaseValue("   "));
        assertThrows(IllegalArgumentException.class, () -> StudentStatus.fromDatabaseValue("SUSPENDED"));

        assertEquals(StudentStatus.ACTIVE, service.validateRequiredStatus("active"));
        assertEquals(StudentStatus.INACTIVE, service.validateRequiredStatus("  INACTIVE  "));
        assertEquals(StudentStatus.GRADUATED, service.validateRequiredStatus("graduated"));
        assertThrows(ValidationException.class, () -> service.validateRequiredStatus(null));
        assertThrows(ValidationException.class, () -> service.validateRequiredStatus(""));
        assertThrows(ValidationException.class, () -> service.validateRequiredStatus("   "));

        ValidationException invalidStatus = assertThrows(
            ValidationException.class,
            () -> service.validateRequiredStatus("SUSPENDED")
        );
        assertInstanceOf(IllegalArgumentException.class, invalidStatus.getCause());
        assertTrue(invalidStatus.getMessage().contains("ACTIVE, INACTIVE, or GRADUATED"));
    }

    @Test
    void domainExceptionsPreserveMessagesAndUnderlyingCauses() {
        SQLException rootCause = new SQLException("ORA-00001: unique constraint violated", "23000", 1);

        ConflictException conflictOnlyMessage = new ConflictException("Register number already exists.");
        assertEquals("Register number already exists.", conflictOnlyMessage.getMessage());
        assertNull(conflictOnlyMessage.getCause());

        ConflictException conflictWithCause = new ConflictException("Email address already exists.", rootCause);
        assertEquals("Email address already exists.", conflictWithCause.getMessage());
        assertSame(rootCause, conflictWithCause.getCause());

        ResourceNotFoundException notFoundOnlyMessage = new ResourceNotFoundException("Student record was not found.");
        assertEquals("Student record was not found.", notFoundOnlyMessage.getMessage());
        assertNull(notFoundOnlyMessage.getCause());

        IllegalStateException missingCause = new IllegalStateException("No matching row");
        ResourceNotFoundException notFoundWithCause = new ResourceNotFoundException(
            "Student record was not found.",
            missingCause
        );
        assertEquals("Student record was not found.", notFoundWithCause.getMessage());
        assertSame(missingCause, notFoundWithCause.getCause());

        UnauthorizedAccessException forbiddenOnlyMessage = new UnauthorizedAccessException(
            "Administrator privileges are required."
        );
        assertEquals("Administrator privileges are required.", forbiddenOnlyMessage.getMessage());
        assertNull(forbiddenOnlyMessage.getCause());

        SecurityException secCause = new SecurityException("Role mismatch");
        UnauthorizedAccessException forbiddenWithCause = new UnauthorizedAccessException(
            "Administrator privileges are required.",
            secCause
        );
        assertSame(secCause, forbiddenWithCause.getCause());
    }

    private static final class FailingStudentDao extends StudentDao {
        @Override
        public java.util.Optional<com.educore.model.Student> findByRegisterNumber(String registerNumber)
                throws SQLException {
            throw new AssertionError("Validation must not query the database.");
        }

        @Override
        public java.util.List<com.educore.model.Student> search(
                String keyword, Long departmentId, Integer activeSemester) throws SQLException {
            throw new AssertionError("Validation must not query the database.");
        }
    }
}
