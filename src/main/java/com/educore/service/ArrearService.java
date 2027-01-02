package com.educore.service;

import com.educore.dao.ArrearDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.ArrearClearRequest;
import com.educore.model.ArrearCreateRequest;
import com.educore.model.StudentArrear;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

public final class ArrearService {

    private final ArrearDao arrearDao;
    private final UserSession userSession;

    public ArrearService(UserSession userSession) {
        this(new ArrearDao(), userSession);
    }

    public ArrearService(ArrearDao arrearDao, UserSession userSession) {
        this.arrearDao = Objects.requireNonNull(arrearDao, "ArrearDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public List<StudentArrear> findByStudent(Long studentId) {
        userSession.requireAuthenticatedUser();
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        try {
            return arrearDao.search(studentId, null, null, null, null, null, null);
        } catch (SQLException ex) {
            throw translateSqlException("Loading student arrears failed.", ex);
        }
    }

    public List<StudentArrear> search(
            Long studentId,
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer semesterNumber,
            Long subjectId,
            String arrearStatus) {
        userSession.requireAuthenticatedUser();
        if (semesterNumber != null) {
            AcademicTermPolicy.validateSemesterNumber(semesterNumber);
        }
        try {
            return arrearDao.search(
                studentId, departmentId, batchId, sectionId, semesterNumber, subjectId, arrearStatus
            );
        } catch (SQLException ex) {
            throw translateSqlException("Searching student arrears failed.", ex);
        }
    }

    public StudentArrear addArrear(ArrearCreateRequest request) {
        User admin = requireAdmin("Administrator privileges are required to record arrears.");
        if (request == null) {
            throw new ValidationException("Arrear details are required.");
        }
        if (request.remarks() != null && request.remarks().strip().length() > 250) {
            throw new ValidationException("Remarks must not exceed 250 characters.");
        }
        try {
            return arrearDao.create(request, admin.userId());
        } catch (SQLException ex) {
            throw translateSqlException("Recording arrear failed.", ex);
        }
    }

    public StudentArrear clearArrear(ArrearClearRequest request) {
        User admin = requireAdmin("Administrator privileges are required to clear arrears.");
        if (request == null) {
            throw new ValidationException("Arrear clearance details are required.");
        }
        if (request.remarks() != null && request.remarks().strip().length() > 250) {
            throw new ValidationException("Remarks must not exceed 250 characters.");
        }
        try {
            return arrearDao.clear(request, admin.userId());
        } catch (SQLException ex) {
            throw translateSqlException("Clearing arrear failed.", ex);
        }
    }

    private User requireAdmin(String message) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(message);
        }
        return currentUser;
    }

    static RuntimeException translateSqlException(String fallbackMessage, SQLException ex) {
        int code = ex.getErrorCode();
        return switch (code) {
            case 1 -> new ConflictException("An arrear for this enrollment and subject already exists.", ex);
            case 2291 -> new ResourceNotFoundException("Referenced enrollment, subject mapping, or user was not found.", ex);
            case 2290 -> new ValidationException("Invalid arrear status or clearance date.", ex);
            case 20031 -> new ConflictException("Arrear enrollment and subject mapping cannot be altered.", ex);
            case 20032 -> new ConflictException("Cleared arrear records are immutable and cannot be cleared again.", ex);
            case 20033 -> new ValidationException("Cannot record an arrear against an inactive subject mapping.", ex);
            case 20034 -> new ValidationException("Selected subject does not belong to the student's department.", ex);
            case 20035 -> new ValidationException("Selected subject semester does not match the enrollment semester.", ex);
            case 1017 -> new DataAccessException("Database authentication failed.", code, ex);
            case 12514, 12541, 17002 -> new DataAccessException("Unable to connect to Oracle database.", code, ex);
            default -> new DataAccessException(fallbackMessage, code, ex);
        };
    }
}
