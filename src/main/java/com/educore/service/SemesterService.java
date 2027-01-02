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
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class SemesterService {

    public static final int MIN_SEMESTER_NUMBER = AcademicTermPolicy.MIN_SEMESTER_NUMBER;
    public static final int MAX_SEMESTER_NUMBER = AcademicTermPolicy.MAX_SEMESTER_NUMBER;
    public static final int MAX_ACADEMIC_YEAR_BYTES = AcademicTermPolicy.MAX_ACADEMIC_YEAR_BYTES;
    public static final int MAX_TERM_BYTES = AcademicTermPolicy.MAX_TERM_BYTES;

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
        return AcademicTermPolicy.validateSemesterNumber(semesterNumber);
    }

    public String validateAcademicYear(String academicYear) {
        return AcademicTermPolicy.validateAcademicYear(academicYear);
    }

    public String normalizeTerm(String term) {
        return AcademicTermPolicy.normalizeTerm(term);
    }

    public SemesterRequest validateSemesterRequest(SemesterRequest request) {
        if (request == null) {
            throw new ValidationException("Semester request is required.");
        }
        int validSemesterNumber = AcademicTermPolicy.validateSemesterNumber(request.semesterNumber());
        String validYear = AcademicTermPolicy.validateAcademicYear(request.academicYear());
        String validTerm = AcademicTermPolicy.validateTermForSemester(validSemesterNumber, request.term());
        return new SemesterRequest(validSemesterNumber, validYear, validTerm);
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
