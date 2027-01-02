package com.educore.service;

import com.educore.dao.PromotionDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.GraduationRequest;
import com.educore.model.GraduationResult;
import com.educore.model.PromotionCandidate;
import com.educore.model.PromotionResult;
import com.educore.model.SelectivePromotionRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

public final class PromotionService {

    private final PromotionDao promotionDao;
    private final UserSession userSession;

    public PromotionService(UserSession userSession) {
        this(new PromotionDao(), userSession);
    }

    public PromotionService(PromotionDao promotionDao, UserSession userSession) {
        this.promotionDao = Objects.requireNonNull(promotionDao, "PromotionDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public Enrollment promoteStudent(Long studentId, Long targetSemesterId) {
        User currentUser = requireAdmin("Administrator privileges are required to promote students.");
        Long validStudentId = validatePositiveId(studentId, "A valid student ID is required.");
        Long validTargetSemesterId = validatePositiveId(targetSemesterId, "A valid target semester ID is required.");
        Long validUserId = validatePositiveId(currentUser.userId(), "A valid authenticated user ID is required.");

        try {
            return promotionDao.promoteStudent(validStudentId, validTargetSemesterId, validUserId);
        } catch (SQLException ex) {
            throw translatePromotionSqlException(ex);
        }
    }

    public PromotionResult promoteSelectedStudents(SelectivePromotionRequest request) {
        User currentUser = requireAdmin("Administrator privileges are required to promote students.");
        if (request == null) {
            throw new ValidationException("Selective promotion request is required.");
        }
        Long validTargetSemesterId = validatePositiveId(
            request.targetSemesterId(), "A valid target semester ID is required."
        );
        Long validUserId = validatePositiveId(currentUser.userId(), "A valid authenticated user ID is required.");
        try {
            return promotionDao.promoteSelectedStudents(request.studentIds(), validTargetSemesterId, validUserId);
        } catch (SQLException ex) {
            throw translatePromotionSqlException(ex);
        }
    }

    public void graduateStudent(Long studentId) {
        User currentUser = requireAdmin("Administrator privileges are required to graduate students.");
        Long validStudentId = validatePositiveId(studentId, "A valid student ID is required.");
        Long validUserId = validatePositiveId(currentUser.userId(), "A valid authenticated user ID is required.");
        try {
            promotionDao.graduateStudent(validStudentId, validUserId);
        } catch (SQLException ex) {
            throw translatePromotionSqlException(ex);
        }
    }

    public GraduationResult graduateSelectedStudents(GraduationRequest request) {
        User currentUser = requireAdmin("Administrator privileges are required to graduate students.");
        if (request == null) {
            throw new ValidationException("Graduation request is required.");
        }
        Long validUserId = validatePositiveId(currentUser.userId(), "A valid authenticated user ID is required.");
        try {
            return promotionDao.graduateSelectedStudents(request.studentIds(), validUserId);
        } catch (SQLException ex) {
            throw translatePromotionSqlException(ex);
        }
    }

    public List<PromotionCandidate> findCandidates(
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer currentSemesterNumber,
            String academicYear,
            String keyword,
            String eligibilityFilter) {
        userSession.requireAuthenticatedUser();
        if (currentSemesterNumber != null) {
            AcademicTermPolicy.validateSemesterNumber(currentSemesterNumber);
        }
        String validYear = (academicYear == null || academicYear.isBlank())
            ? null
            : AcademicTermPolicy.validateAcademicYear(academicYear);
        try {
            return promotionDao.findCandidates(
                departmentId, batchId, sectionId, currentSemesterNumber, validYear, keyword, eligibilityFilter
            );
        } catch (SQLException ex) {
            throw translatePromotionSqlException(ex);
        }
    }

    private User requireAdmin(String message) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(message);
        }
        return currentUser;
    }

    private static Long validatePositiveId(Long id, String message) {
        if (id == null || id <= 0) {
            throw new ValidationException(message);
        }
        return id;
    }

    static RuntimeException translatePromotionSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        return switch (errorCode) {
            case 20001 -> new ResourceNotFoundException("Student record was not found.", ex);
            case 20002 -> new ConflictException("Only active students can be promoted or graduated.", ex);
            case 20003 -> new ConflictException("Student has no active enrollment.", ex);
            case 20004 -> new ConflictException(
                "Student is already in the final semester (Semester 8) and cannot be promoted further.", ex
            );
            case 20005 -> new ResourceNotFoundException("Target semester was not found.", ex);
            case 20006 -> new ValidationException(
                "Invalid semester transition. Students must be promoted sequentially to the next semester.", ex
            );
            case 20007 -> new ConflictException(
                "Student already has an enrollment record for the target semester.", ex
            );
            case 20008 -> new DataAccessException(
                "Authenticated user account is not valid for audit logging.", errorCode, ex
            );
            case 20009 -> new ValidationException(
                "Target semester has an invalid term for its semester number (odd semesters must be ODD; even semesters must be EVEN).",
                ex
            );
            case 20010 -> new ValidationException(
                "Target semester has an invalid academic year for progression (ODD->EVEN stays in the same year; EVEN->ODD advances to the next year).",
                ex
            );
            case 20011 -> new ConflictException(
                "Operation blocked: student has one or more pending arrears that must be cleared first.", ex
            );
            case 20012 -> new ConflictException("Student is already graduated.", ex);
            case 20013 -> new ConflictException(
                "Only students with an active Semester 8 enrollment can be graduated.", ex
            );
            case 20041 -> new ValidationException(
                "Target academic year cannot precede the student's admission batch year.", ex
            );
            case 20042 -> new ValidationException(
                "Enrollment academic year does not match the student's admission batch schedule.", ex
            );
            case 1 -> new ConflictException("Promotion conflicts with an existing enrollment record.", ex);
            case 2291 -> new ResourceNotFoundException(
                "Referenced student, semester, or user record was not found.", ex
            );
            case 4043, 4063, 6550, 6576 -> new DataAccessException(
                "The semester promotion/graduation database procedure is unavailable or invalid. Contact the database administrator.",
                errorCode,
                ex
            );
            case 1017 -> new DataAccessException(
                "Database authentication failed. Check Oracle credentials.", errorCode, ex
            );
            case 12514, 12541, 17002 -> new DataAccessException(
                "Unable to connect to the Oracle database. Check database availability.", errorCode, ex
            );
            default -> new DataAccessException(
                "Student promotion or graduation failed. Check Oracle connection and database state.", errorCode, ex
            );
        };
    }
}
