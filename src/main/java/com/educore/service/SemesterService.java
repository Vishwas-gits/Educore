package com.educore.service;

import com.educore.dao.SemesterDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class SemesterService {

    public static final int MIN_SEMESTER_NUMBER = 1;
    public static final int MAX_SEMESTER_NUMBER = 8;
    public static final int MAX_ACADEMIC_YEAR_BYTES = 9;
    public static final int MAX_TERM_BYTES = 12;

    private static final Pattern ACADEMIC_YEAR_PATTERN = Pattern.compile("^(\\d{4})-(\\d{4})$");

    private final SemesterDao semesterDao;
    private final UserSession userSession;

    public SemesterService(UserSession userSession) {
        this(new SemesterDao(), userSession);
    }

    public SemesterService(SemesterDao semesterDao, UserSession userSession) {
        this.semesterDao = Objects.requireNonNull(semesterDao, "SemesterDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public Long validateRequiredSemesterId(Long semesterId) {
        if (semesterId == null || semesterId <= 0) {
            throw new ValidationException("A valid semester ID is required.");
        }
        return semesterId;
    }

    public Integer validateRequiredSemesterNumber(Integer semesterNumber) {
        if (semesterNumber == null
                || semesterNumber < MIN_SEMESTER_NUMBER
                || semesterNumber > MAX_SEMESTER_NUMBER) {
            throw new ValidationException(
                "Semester number must be between " + MIN_SEMESTER_NUMBER + " and " + MAX_SEMESTER_NUMBER + "."
            );
        }
        return semesterNumber;
    }

    public String validateAcademicYear(String academicYear) {
        if (academicYear == null || academicYear.isBlank()) {
            throw new ValidationException("Academic year is required.");
        }
        String normalized = academicYear.strip();
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_ACADEMIC_YEAR_BYTES) {
            throw new ValidationException(
                "Academic year must use YYYY-YYYY format (max " + MAX_ACADEMIC_YEAR_BYTES + " characters)."
            );
        }
        Matcher matcher = ACADEMIC_YEAR_PATTERN.matcher(normalized);
        if (!matcher.matches()) {
            throw new ValidationException("Academic year must use YYYY-YYYY format (e.g., 2026-2027).");
        }
        int startYear = Integer.parseInt(matcher.group(1));
        int endYear = Integer.parseInt(matcher.group(2));
        if (endYear != startYear + 1) {
            throw new ValidationException(
                "Academic year must span consecutive years (e.g., 2026-2027)."
            );
        }
        return normalized;
    }

    public String normalizeTerm(String term) {
        if (term == null || term.isBlank()) {
            throw new ValidationException("Term is required.");
        }
        String normalized = term.strip().toUpperCase(Locale.ROOT);
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_TERM_BYTES) {
            throw new ValidationException("Term must not exceed " + MAX_TERM_BYTES + " bytes.");
        }
        return normalized;
    }

    public SemesterRequest validateSemesterRequest(SemesterRequest request) {
        if (request == null) {
            throw new ValidationException("Semester request is required.");
        }
        return new SemesterRequest(
            validateRequiredSemesterNumber(request.semesterNumber()),
            validateAcademicYear(request.academicYear()),
            normalizeTerm(request.term())
        );
    }

    public List<Semester> listSemesters() {
        userSession.requireAuthenticatedUser();
        try {
            return semesterDao.findAll();
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Optional<Semester> findById(Long semesterId) {
        userSession.requireAuthenticatedUser();
        Long validId = validateRequiredSemesterId(semesterId);
        try {
            return semesterDao.findById(validId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Semester createSemester(SemesterRequest request) {
        requireAdmin("Administrator privileges are required to create semesters.");
        SemesterRequest normalized = validateSemesterRequest(request);
        try {
            return semesterDao.create(normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex);
        }
    }

    public Semester updateSemester(Long semesterId, SemesterRequest request) {
        requireAdmin("Administrator privileges are required to update semesters.");
        Long validId = validateRequiredSemesterId(semesterId);
        SemesterRequest normalized = validateSemesterRequest(request);
        try {
            return semesterDao.update(validId, normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex);
        }
    }

    public void deleteSemester(Long semesterId) {
        requireAdmin("Administrator privileges are required to delete semesters.");
        Long validId = validateRequiredSemesterId(semesterId);
        try {
            semesterDao.deleteById(validId);
        } catch (SQLException ex) {
            throw translateDeleteSqlException(ex);
        }
    }

    private void requireAdmin(String message) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(message);
        }
    }

    static RuntimeException translateDeleteSqlException(SQLException ex) {
        if (ex.getErrorCode() == 2292) {
            return new ConflictException(SemesterDao.REFERENCED_SEMESTER_DELETE_CONFLICT_MESSAGE, ex);
        }
        return translateSqlException(ex);
    }

    static RuntimeException translateWriteSqlException(SQLException ex) {
        return switch (ex.getErrorCode()) {
            case 1 -> new ConflictException(
                "A semester with the same number, academic year, and term already exists.", ex
            );
            case 1400 -> new ValidationException("A required semester field is missing.", ex);
            case 2290 -> new ValidationException("Semester data violates a database validation rule.", ex);
            case 12899 -> new ValidationException(
                "One or more semester fields exceed the maximum allowed length.", ex
            );
            default -> translateSqlException(ex);
        };
    }

    static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Semester database operation failed. Check Oracle connection and schema.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
