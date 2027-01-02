package com.educore.service;

import com.educore.dao.SectionDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Section;
import com.educore.model.SectionRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class SectionService {

    private final SectionDao sectionDao;
    private final UserSession userSession;

    public SectionService(UserSession userSession) {
        this(new SectionDao(), userSession);
    }

    public SectionService(SectionDao sectionDao, UserSession userSession) {
        this.sectionDao = Objects.requireNonNull(sectionDao, "SectionDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public List<Section> findAll() {
        return search(null, null, null);
    }

    public List<Section> search(Long departmentId, Long batchId, String status) {
        userSession.requireAuthenticatedUser();
        try {
            return sectionDao.search(departmentId, batchId, status);
        } catch (SQLException ex) {
            throw translateSqlException("Loading sections failed.", ex);
        }
    }

    public Section findById(Long sectionId) {
        userSession.requireAuthenticatedUser();
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section ID is required.");
        }
        try {
            return sectionDao.findById(sectionId)
                .orElseThrow(() -> new ResourceNotFoundException("Section was not found."));
        } catch (SQLException ex) {
            throw translateSqlException("Loading section failed.", ex);
        }
    }

    public Section create(SectionRequest request) {
        requireAdmin("Administrator privileges are required to create sections.");
        SectionRequest normalized = validateCreateRequest(request);
        try {
            return sectionDao.create(normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Creating section failed.", ex);
        }
    }

    public Section update(Long sectionId, SectionRequest request) {
        requireAdmin("Administrator privileges are required to update sections.");
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section ID is required.");
        }
        SectionRequest normalized = validateUpdateRequest(request);
        try {
            return sectionDao.update(sectionId, normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Updating section failed.", ex);
        }
    }

    public Section deactivate(Long sectionId) {
        requireAdmin("Administrator privileges are required to deactivate sections.");
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section ID is required.");
        }
        try {
            return sectionDao.setStatus(sectionId, "INACTIVE");
        } catch (SQLException ex) {
            throw translateSqlException("Deactivating section failed.", ex);
        }
    }

    public void delete(Long sectionId) {
        requireAdmin("Administrator privileges are required to delete sections.");
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section ID is required.");
        }
        try {
            sectionDao.deleteById(sectionId);
        } catch (SQLException ex) {
            throw translateSqlException("Deleting section failed.", ex);
        }
    }

    private SectionRequest validateCreateRequest(SectionRequest request) {
        if (request == null) {
            throw new ValidationException("Section details are required.");
        }
        if (request.departmentId() == null || request.departmentId() <= 0) {
            throw new ValidationException("A valid department is required.");
        }
        if (request.batchId() == null || request.batchId() <= 0) {
            throw new ValidationException("A valid admission batch is required.");
        }
        return validateUpdateRequest(request);
    }

    private SectionRequest validateUpdateRequest(SectionRequest request) {
        if (request == null) {
            throw new ValidationException("Section details are required.");
        }
        if (request.sectionName() == null || request.sectionName().isBlank()) {
            throw new ValidationException("Section name is required.");
        }
        String name = request.sectionName().strip().toUpperCase(Locale.ROOT);
        if (name.length() > 10 || !name.matches("^[A-Z0-9_-]+$")) {
            throw new ValidationException("Section name must be 1-10 uppercase letters or digits (e.g., A, B, C, D).");
        }
        int capacity = request.capacity() == null ? SectionDao.MAX_CAPACITY : request.capacity();
        if (capacity < 1 || capacity > SectionDao.MAX_CAPACITY) {
            throw new ValidationException("Section capacity must be between 1 and " + SectionDao.MAX_CAPACITY + ".");
        }
        String status = (request.status() == null || request.status().isBlank())
            ? "ACTIVE"
            : request.status().strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(status) && !"INACTIVE".equals(status)) {
            throw new ValidationException("Section status must be ACTIVE or INACTIVE.");
        }
        return new SectionRequest(request.departmentId(), request.batchId(), name, capacity, status);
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
            case 1 -> new ConflictException("A section with this name already exists for the selected department and batch.", ex);
            case 2291 -> new ValidationException("Referenced department or admission batch does not exist.", ex);
            case 2292 -> new ConflictException(SectionDao.REFERENCED_SECTION_DELETE_CONFLICT_MESSAGE, ex);
            case 20024 -> new ConflictException("Cannot reduce section capacity below the occupied student count.", ex);
            case 20025 -> new ConflictException("Cannot change department or batch of a section with assigned students.", ex);
            case 1017 -> new DataAccessException("Database authentication failed.", code, ex);
            case 12514, 12541, 17002 -> new DataAccessException("Unable to connect to Oracle database.", code, ex);
            default -> new DataAccessException(fallbackMessage, code, ex);
        };
    }
}
