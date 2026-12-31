package com.educore.service;

import com.educore.StudentDao;
import com.educore.exception.DataAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import java.sql.SQLException;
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
        if (normalized.length() > MAX_REGISTER_NUMBER_LENGTH) {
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
        if (normalized.length() > MAX_STUDENT_NAME_LENGTH) {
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
        return normalized;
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
