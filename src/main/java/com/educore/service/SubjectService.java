package com.educore.service;

import com.educore.dao.DepartmentSubjectDao;
import com.educore.dao.SubjectDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.DepartmentSubject;
import com.educore.model.Subject;
import com.educore.model.SubjectRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class SubjectService {

    private final SubjectDao subjectDao;
    private final DepartmentSubjectDao mappingDao;
    private final UserSession userSession;

    public SubjectService(UserSession userSession) {
        this(new SubjectDao(), new DepartmentSubjectDao(), userSession);
    }

    public SubjectService(SubjectDao subjectDao, DepartmentSubjectDao mappingDao, UserSession userSession) {
        this.subjectDao = Objects.requireNonNull(subjectDao, "SubjectDao is required.");
        this.mappingDao = Objects.requireNonNull(mappingDao, "DepartmentSubjectDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public List<Subject> searchSubjects(String keyword, String status) {
        userSession.requireAuthenticatedUser();
        try {
            return subjectDao.search(keyword, status);
        } catch (SQLException ex) {
            throw translateSqlException("Loading subjects failed.", ex);
        }
    }

    public Subject findSubjectById(Long subjectId) {
        userSession.requireAuthenticatedUser();
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        try {
            return subjectDao.findById(subjectId)
                .orElseThrow(() -> new ResourceNotFoundException("Subject was not found."));
        } catch (SQLException ex) {
            throw translateSqlException("Loading subject failed.", ex);
        }
    }

    public Subject createSubject(SubjectRequest request) {
        requireAdmin("Administrator privileges are required to create subjects.");
        SubjectRequest normalized = validateSubjectRequest(request);
        try {
            return subjectDao.create(normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Creating subject failed.", ex);
        }
    }

    public Subject updateSubject(Long subjectId, SubjectRequest request) {
        requireAdmin("Administrator privileges are required to update subjects.");
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        SubjectRequest normalized = validateSubjectRequest(request);
        try {
            return subjectDao.update(subjectId, normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Updating subject failed.", ex);
        }
    }

    public Subject deactivateSubject(Long subjectId) {
        requireAdmin("Administrator privileges are required to deactivate subjects.");
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        try {
            return subjectDao.setStatus(subjectId, "INACTIVE");
        } catch (SQLException ex) {
            throw translateSqlException("Deactivating subject failed.", ex);
        }
    }

    public void deleteSubject(Long subjectId) {
        requireAdmin("Administrator privileges are required to delete subjects.");
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        try {
            subjectDao.deleteById(subjectId);
        } catch (SQLException ex) {
            throw translateSqlException("Deleting subject failed.", ex);
        }
    }

    public List<DepartmentSubject> searchMappings(Long departmentId, Integer semesterNumber, String status) {
        userSession.requireAuthenticatedUser();
        if (semesterNumber != null) {
            AcademicTermPolicy.validateSemesterNumber(semesterNumber);
        }
        try {
            return mappingDao.search(departmentId, semesterNumber, status);
        } catch (SQLException ex) {
            throw translateSqlException("Loading department subject mappings failed.", ex);
        }
    }

    public DepartmentSubject assignSubjectToDepartment(Long departmentId, Long subjectId, Integer semesterNumber) {
        requireAdmin("Administrator privileges are required to map subjects to departments.");
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department is required.");
        }
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject is required.");
        }
        int validSem = AcademicTermPolicy.validateSemesterNumber(semesterNumber);
        try {
            return mappingDao.assignSubject(departmentId, subjectId, validSem);
        } catch (SQLException ex) {
            throw translateSqlException("Assigning subject to department failed.", ex);
        }
    }

    public DepartmentSubject deactivateMapping(Long mappingId) {
        requireAdmin("Administrator privileges are required to deactivate curriculum mappings.");
        if (mappingId == null || mappingId <= 0) {
            throw new ValidationException("A valid curriculum mapping ID is required.");
        }
        try {
            return mappingDao.deactivate(mappingId);
        } catch (SQLException ex) {
            throw translateSqlException("Deactivating curriculum mapping failed.", ex);
        }
    }

    public void removeMapping(Long mappingId) {
        requireAdmin("Administrator privileges are required to remove curriculum mappings.");
        if (mappingId == null || mappingId <= 0) {
            throw new ValidationException("A valid curriculum mapping ID is required.");
        }
        try {
            mappingDao.deleteById(mappingId);
        } catch (SQLException ex) {
            throw translateSqlException("Removing curriculum mapping failed.", ex);
        }
    }

    private SubjectRequest validateSubjectRequest(SubjectRequest request) {
        if (request == null) {
            throw new ValidationException("Subject details are required.");
        }
        if (request.subjectCode() == null || request.subjectCode().isBlank()) {
            throw new ValidationException("Subject code is required.");
        }
        String code = request.subjectCode().strip().toUpperCase(Locale.ROOT);
        if (code.length() > 20 || !code.matches("^[A-Z0-9_-]+$")) {
            throw new ValidationException("Subject code must be 1-20 uppercase alphanumeric characters (e.g., CS3301).");
        }
        if (request.subjectName() == null || request.subjectName().isBlank()) {
            throw new ValidationException("Subject name is required.");
        }
        String name = request.subjectName().strip();
        if (name.length() > 120) {
            throw new ValidationException("Subject name must not exceed 120 characters.");
        }
        int credits = request.credits() == null ? 3 : request.credits();
        if (credits < 1 || credits > 10) {
            throw new ValidationException("Subject credits must be between 1 and 10.");
        }
        String status = (request.status() == null || request.status().isBlank())
            ? "ACTIVE"
            : request.status().strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(status) && !"INACTIVE".equals(status)) {
            throw new ValidationException("Subject status must be ACTIVE or INACTIVE.");
        }
        return new SubjectRequest(code, name, credits, status);
    }

    private void requireAdmin(String message) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(message);
        }
    }

    static RuntimeException translateSqlException(String fallbackMessage, SQLException ex) {
        int code = ex.getErrorCode();
        return switch (code) {
            case 1 -> new ConflictException("Subject code or department-semester subject mapping already exists.", ex);
            case 2291 -> new ValidationException("Referenced department or subject does not exist.", ex);
            case 2292 -> new ConflictException("This subject or curriculum mapping is referenced and cannot be deleted.", ex);
            case 1017 -> new DataAccessException("Database authentication failed.", code, ex);
            case 12514, 12541, 17002 -> new DataAccessException("Unable to connect to Oracle database.", code, ex);
            default -> new DataAccessException(fallbackMessage, code, ex);
        };
    }
}
