package com.educore.service;

import com.educore.StudentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentStatus;
import com.educore.model.StudentUpdateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

public final class StudentService {

    public static final int MAX_REGISTER_NUMBER_LENGTH = 24;
    public static final int MAX_STUDENT_NAME_LENGTH = 100;
    public static final int MAX_EMAIL_LENGTH = 150;
    public static final int MAX_PHONE_LENGTH = 16;
    public static final int MIN_SEMESTER = 1;
    public static final int MAX_SEMESTER = 8;
    public static final int MAX_SEARCH_KEYWORD_LENGTH = 100;

    private static final Pattern EMAIL_PATTERN =
        Pattern.compile("^[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}$");
    private static final Pattern PHONE_PATTERN =
        Pattern.compile("^\\+?[0-9 \\-()]+$");

    private final StudentDao studentDao;
    private final UserSession userSession;

    public StudentService() {
        this(new StudentDao(), new UserSession());
    }

    public StudentService(UserSession userSession) {
        this(new StudentDao(), userSession);
    }

    public StudentService(StudentDao studentDao) {
        this(studentDao, new UserSession());
    }

    public StudentService(StudentDao studentDao, UserSession userSession) {
        this.studentDao = Objects.requireNonNull(studentDao, "StudentDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public String normalizeRegisterNumber(String registerNumber) {
        if (registerNumber == null || registerNumber.isBlank()) {
            throw new ValidationException("Register number is required.");
        }
        String normalized = registerNumber.strip().toUpperCase(Locale.ROOT);
        if (normalized.length() > MAX_REGISTER_NUMBER_LENGTH
                || normalized.getBytes(StandardCharsets.UTF_8).length > MAX_REGISTER_NUMBER_LENGTH) {
            throw new ValidationException(
                "Register number must not exceed " + MAX_REGISTER_NUMBER_LENGTH + " characters."
            );
        }
        return normalized;
    }

    public String validateStudentName(String studentName) {
        if (studentName == null || studentName.isBlank()) {
            throw new ValidationException("Student name is required.");
        }
        String normalized = studentName.strip();
        if (normalized.codePointCount(0, normalized.length()) > MAX_STUDENT_NAME_LENGTH) {
            throw new ValidationException(
                "Student name must not exceed " + MAX_STUDENT_NAME_LENGTH + " characters."
            );
        }
        return normalized;
    }

    public String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ValidationException("Email is required.");
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > MAX_EMAIL_LENGTH) {
            throw new ValidationException(
                "Email must not exceed " + MAX_EMAIL_LENGTH + " characters."
            );
        }
        if (!isValidEmailFormat(normalized)) {
            throw new ValidationException("Email format is invalid.");
        }
        return normalized;
    }

    public String validateOptionalPhone(String phone) {
        if (phone == null || phone.isBlank()) {
            return null;
        }
        String normalized = phone.strip();
        if (normalized.length() > MAX_PHONE_LENGTH) {
            throw new ValidationException(
                "Phone number must not exceed " + MAX_PHONE_LENGTH + " characters."
            );
        }
        if (!PHONE_PATTERN.matcher(normalized).matches() || !containsAsciiDigit(normalized)) {
            throw new ValidationException("Phone number format is invalid.");
        }
        return normalized;
    }

    public Long validateRequiredStudentId(Long studentId) {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        return studentId;
    }

    public LocalDate validateOptionalDateOfBirth(LocalDate dateOfBirth) {
        if (dateOfBirth == null) {
            return null;
        }
        if (dateOfBirth.isAfter(LocalDate.now())) {
            throw new ValidationException("Date of birth cannot be in the future.");
        }
        return dateOfBirth;
    }

    public StudentStatus validateRequiredStatus(String status) {
        if (status == null || status.isBlank()) {
            throw new ValidationException("Student status is required.");
        }
        try {
            return StudentStatus.fromDatabaseValue(status);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("Student status must be ACTIVE, INACTIVE, or GRADUATED.", ex);
        }
    }

    public StudentCreateRequest validateCreateRequest(StudentCreateRequest request) {
        if (request == null) {
            throw new ValidationException("Student creation request is required.");
        }
        Long sectionId = request.sectionId();
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section assignment is required for new student registration.");
        }
        Long batchId = request.batchId();
        if (batchId != null && batchId <= 0) {
            throw new ValidationException("Batch ID must be a positive number.");
        }
        return new StudentCreateRequest(
            normalizeRegisterNumber(request.registerNumber()),
            validateStudentName(request.studentName()),
            normalizeEmail(request.email()),
            validateOptionalPhone(request.phone()),
            validateOptionalDateOfBirth(request.dateOfBirth()),
            validateRequiredDepartmentId(request.departmentId()),
            sectionId,
            batchId
        );
    }

    public StudentUpdateRequest validateUpdateRequest(StudentUpdateRequest request) {
        if (request == null) {
            throw new ValidationException("Student update request is required.");
        }
        return new StudentUpdateRequest(
            validateStudentName(request.studentName()),
            normalizeEmail(request.email()),
            validateOptionalPhone(request.phone()),
            validateOptionalDateOfBirth(request.dateOfBirth()),
            validateRequiredDepartmentId(request.departmentId())
        );
    }

    public Long validateRequiredDepartmentId(Long departmentId) {
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department is required.");
        }
        return departmentId;
    }

    public Long validateOptionalDepartmentId(Long departmentId) {
        if (departmentId != null && departmentId <= 0) {
            throw new ValidationException("Department ID must be a positive number.");
        }
        return departmentId;
    }

    public Integer validateRequiredSemester(Integer semesterNumber) {
        if (semesterNumber == null) {
            throw new ValidationException("Semester number is required.");
        }
        return validateOptionalSemester(semesterNumber);
    }

    public Integer validateOptionalSemester(Integer semesterNumber) {
        if (semesterNumber != null
                && (semesterNumber < MIN_SEMESTER || semesterNumber > MAX_SEMESTER)) {
            throw new ValidationException(
                "Semester number must be between " + MIN_SEMESTER + " and " + MAX_SEMESTER + "."
            );
        }
        return semesterNumber;
    }

    public void validateStudentInput(
            String registerNumber,
            String studentName,
            String email,
            String phone,
            Long departmentId) {
        normalizeRegisterNumber(registerNumber);
        validateStudentName(studentName);
        normalizeEmail(email);
        validateOptionalPhone(phone);
        validateRequiredDepartmentId(departmentId);
    }

    public Optional<Student> findById(Long studentId) {
        userSession.requireAuthenticatedUser();
        Long validStudentId = validateRequiredStudentId(studentId);
        try {
            return studentDao.findById(validStudentId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Student createStudent(StudentCreateRequest request) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to create students."
            );
        }
        StudentCreateRequest normalized = validateCreateRequest(request);
        try {
            return studentDao.create(normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex, "A student with the same register number or email already exists.");
        }
    }

    public Student updateStudent(Long studentId, StudentUpdateRequest request) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to update students."
            );
        }
        Long validStudentId = validateRequiredStudentId(studentId);
        StudentUpdateRequest normalized = validateUpdateRequest(request);
        try {
            return studentDao.update(validStudentId, normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex, "Email address already exists.");
        }
    }

    public void deleteStudent(Long studentId) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to delete students."
            );
        }
        Long validStudentId = validateRequiredStudentId(studentId);
        try {
            studentDao.deleteById(validStudentId);
        } catch (SQLException ex) {
            throw translateDeleteSqlException(ex);
        }
    }

    public Student deactivateStudent(Long studentId) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to deactivate students."
            );
        }
        Long validStudentId = validateRequiredStudentId(studentId);
        try {
            return studentDao.deactivateById(validStudentId);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex, "Student status conflict occurred.");
        }
    }

    public Student assignSectionToLegacyStudent(Long studentId, Long sectionId) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to assign sections to students."
            );
        }
        Long validStudentId = validateRequiredStudentId(studentId);
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section is required.");
        }
        try {
            return studentDao.assignSectionOnce(validStudentId, sectionId, currentUser.userId());
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex, "Section assignment conflict occurred.");
        }
    }

    public Optional<Student> findByRegisterNumber(String registerNumber) {
        String normalized = normalizeRegisterNumber(registerNumber);
        userSession.requireAuthenticatedUser();
        try {
            return studentDao.findByRegisterNumber(normalized);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public List<Student> search(String nameOrRegisterNumber) {
        if (nameOrRegisterNumber == null || nameOrRegisterNumber.isBlank()) {
            throw new ValidationException("Search keyword is required.");
        }
        String normalizedKeyword = validateOptionalKeyword(nameOrRegisterNumber);
        userSession.requireAuthenticatedUser();
        try {
            return studentDao.search(normalizedKeyword, null, null);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public List<Student> search(String keyword, Long departmentId, Integer activeSemester) {
        String normalizedKeyword = validateOptionalKeyword(keyword);
        Long validDepartmentId = validateOptionalDepartmentId(departmentId);
        Integer validSemester = validateOptionalSemester(activeSemester);
        userSession.requireAuthenticatedUser();

        try {
            return studentDao.search(normalizedKeyword, validDepartmentId, validSemester);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    /** Match the exact active semester, including its academic year. Null selects all semesters. */
    public List<Student> searchBySemesterId(String keyword, Long departmentId, Long semesterId) {
        String normalized = validateOptionalKeyword(keyword);
        Long department = validateOptionalDepartmentId(departmentId);
        if (semesterId != null && semesterId <= 0) {
            throw new ValidationException("Semester ID must be positive.");
        }
        userSession.requireAuthenticatedUser();
        try {
            return studentDao.searchBySemesterId(normalized, department, semesterId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public List<Student> searchFiltered(
            String keyword,
            Long departmentId,
            Long batchId,
            Long sectionId,
            String academicYear,
            Long semesterId,
            String status,
            String arrearFilter) {
        String normalized = validateOptionalKeyword(keyword);
        Long department = validateOptionalDepartmentId(departmentId);
        if (batchId != null && batchId <= 0) {
            throw new ValidationException("Batch ID must be positive.");
        }
        if (sectionId != null && sectionId <= 0) {
            throw new ValidationException("Section ID must be positive.");
        }
        if (semesterId != null && semesterId <= 0) {
            throw new ValidationException("Semester ID must be positive.");
        }
        String validYear = (academicYear == null || academicYear.isBlank())
            ? null
            : AcademicTermPolicy.validateAcademicYear(academicYear);
        String validStatus = (status == null || status.isBlank())
            ? null
            : validateRequiredStatus(status).name();
        userSession.requireAuthenticatedUser();
        try {
            return studentDao.searchFiltered(
                normalized, department, batchId, sectionId, validYear, semesterId, validStatus, arrearFilter
            );
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    private String validateOptionalKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        String normalized = keyword.strip();
        if (normalized.length() > MAX_SEARCH_KEYWORD_LENGTH) {
            throw new ValidationException(
                "Search keyword must not exceed " + MAX_SEARCH_KEYWORD_LENGTH + " characters."
            );
        }
        return normalized;
    }

    private static boolean containsAsciiDigit(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= '0' && c <= '9') {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidEmailFormat(String normalizedEmail) {
        if (!EMAIL_PATTERN.matcher(normalizedEmail).matches() || normalizedEmail.contains("..")) {
            return false;
        }
        int atIndex = normalizedEmail.indexOf('@');
        String local = normalizedEmail.substring(0, atIndex);
        String domain = normalizedEmail.substring(atIndex + 1);
        return !local.startsWith(".")
            && !local.endsWith(".")
            && !domain.startsWith(".")
            && !domain.startsWith("-")
            && !domain.endsWith("-");
    }

    static RuntimeException translateDeleteSqlException(SQLException ex) {
        if (ex.getErrorCode() == 2292) {
            return new ConflictException(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE, ex);
        }
        return translateSqlException(ex);
    }

    static RuntimeException translateWriteSqlException(SQLException ex, String uniqueViolationMessage) {
        return switch (ex.getErrorCode()) {
            case 1 -> new ConflictException(uniqueViolationMessage, ex);
            case 2291 -> new ValidationException("Selected department or section does not exist or does not match.", ex);
            case 1400 -> new ValidationException("A required student field is missing.", ex);
            case 2290 -> new ValidationException("Student data violates a database validation rule.", ex);
            case 12899 -> new ValidationException(
                "One or more student fields exceed the maximum allowed length.", ex
            );
            case 20021 -> new ConflictException("Assigned student section is permanent and cannot be changed.", ex);
            case 20022 -> new ConflictException("Cannot assign student to an inactive section.", ex);
            case 20023 -> new ConflictException("Selected section has reached maximum seat capacity.", ex);
            case 20026 -> new ValidationException("A valid section assignment is required for new student registration.", ex);
            default -> translateSqlException(ex);
        };
    }

    public static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Database operation failed. Check Oracle connection and schema.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
