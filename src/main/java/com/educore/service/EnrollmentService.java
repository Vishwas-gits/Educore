package com.educore.service;

import com.educore.dao.EnrollmentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class EnrollmentService {

    private final EnrollmentDao enrollmentDao;
    private final UserSession userSession;

    public EnrollmentService(UserSession userSession) {
        this(new EnrollmentDao(), userSession);
    }

    public EnrollmentService(EnrollmentDao enrollmentDao, UserSession userSession) {
        this.enrollmentDao = Objects.requireNonNull(enrollmentDao, "EnrollmentDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public Long validateRequiredEnrollmentId(Long enrollmentId) {
        if (enrollmentId == null || enrollmentId <= 0) {
            throw new ValidationException("A valid enrollment ID is required.");
        }
        return enrollmentId;
    }

    public Long validateRequiredStudentId(Long studentId) {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        return studentId;
    }

    public Long validateRequiredSemesterId(Long semesterId) {
        if (semesterId == null || semesterId <= 0) {
            throw new ValidationException("A valid semester ID is required.");
        }
        return semesterId;
    }

    public EnrollmentCreateRequest validateCreateRequest(EnrollmentCreateRequest request) {
        if (request == null) {
            throw new ValidationException("Enrollment request is required.");
        }
        return new EnrollmentCreateRequest(
            validateRequiredStudentId(request.studentId()),
            validateRequiredSemesterId(request.semesterId())
        );
    }

    public Enrollment createActiveEnrollment(EnrollmentCreateRequest request) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(
                "Administrator privileges are required to enroll students."
            );
        }
        EnrollmentCreateRequest validated = validateCreateRequest(request);
        try {
            return enrollmentDao.createActive(validated);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex);
        }
    }

    public Optional<Enrollment> findById(Long enrollmentId) {
        userSession.requireAuthenticatedUser();
        Long validId = validateRequiredEnrollmentId(enrollmentId);
        try {
            return enrollmentDao.findById(validId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Optional<Enrollment> findActiveEnrollmentByStudentId(Long studentId) {
        userSession.requireAuthenticatedUser();
        Long validStudentId = validateRequiredStudentId(studentId);
        try {
            return enrollmentDao.findActiveByStudentId(validStudentId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public List<Enrollment> listEnrollmentHistoryByStudentId(Long studentId) {
        userSession.requireAuthenticatedUser();
        Long validStudentId = validateRequiredStudentId(studentId);
        try {
            return enrollmentDao.findHistoryByStudentId(validStudentId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    static RuntimeException translateWriteSqlException(SQLException ex) {
        return switch (ex.getErrorCode()) {
            case 1 -> new ConflictException(
                "Student already has an active or duplicate enrollment for this semester.", ex
            );
            case 2291 -> new ValidationException("Referenced student or semester does not exist.", ex);
            case 1400 -> new ValidationException("A required enrollment field is missing.", ex);
            case 2290 -> new ValidationException("Enrollment data violates a database validation rule.", ex);
            case 20041 -> new ValidationException("Enrollment academic year cannot precede the student's admission batch year.", ex);
            case 20042 -> new ValidationException("Initial enrollment academic year does not match the student's admission batch schedule.", ex);
            default -> translateSqlException(ex);
        };
    }

    static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Enrollment database operation failed. Check Oracle connection and schema.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
