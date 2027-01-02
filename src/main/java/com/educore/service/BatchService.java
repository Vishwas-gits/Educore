package com.educore.service;

import com.educore.dao.BatchDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Batch;
import com.educore.model.BatchRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public final class BatchService {

    private final BatchDao batchDao;
    private final UserSession userSession;

    public BatchService(UserSession userSession) {
        this(new BatchDao(), userSession);
    }

    public BatchService(BatchDao batchDao, UserSession userSession) {
        this.batchDao = Objects.requireNonNull(batchDao, "BatchDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public List<Batch> findAll() {
        userSession.requireAuthenticatedUser();
        try {
            return batchDao.findAll();
        } catch (SQLException ex) {
            throw translateSqlException("Loading admission batches failed.", ex);
        }
    }

    public Batch findById(Long batchId) {
        userSession.requireAuthenticatedUser();
        Long validId = validatePositiveId(batchId);
        try {
            return batchDao.findById(validId)
                .orElseThrow(() -> new ResourceNotFoundException("Admission batch was not found."));
        } catch (SQLException ex) {
            throw translateSqlException("Loading admission batch failed.", ex);
        }
    }

    public Batch create(BatchRequest request) {
        requireAdmin("Administrator privileges are required to create admission batches.");
        BatchRequest normalized = validateRequest(request);
        try {
            return batchDao.create(normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Creating admission batch failed.", ex);
        }
    }

    public Batch update(Long batchId, BatchRequest request) {
        requireAdmin("Administrator privileges are required to update admission batches.");
        Long validId = validatePositiveId(batchId);
        BatchRequest normalized = validateRequest(request);
        try {
            return batchDao.update(validId, normalized);
        } catch (SQLException ex) {
            throw translateSqlException("Updating admission batch failed.", ex);
        }
    }

    public Batch deactivate(Long batchId) {
        requireAdmin("Administrator privileges are required to deactivate admission batches.");
        Long validId = validatePositiveId(batchId);
        try {
            return batchDao.setStatus(validId, "INACTIVE");
        } catch (SQLException ex) {
            throw translateSqlException("Deactivating admission batch failed.", ex);
        }
    }

    public void delete(Long batchId) {
        requireAdmin("Administrator privileges are required to delete admission batches.");
        Long validId = validatePositiveId(batchId);
        try {
            batchDao.deleteById(validId);
        } catch (SQLException ex) {
            throw translateSqlException("Deleting admission batch failed.", ex);
        }
    }

    public BatchRequest validateRequest(BatchRequest request) {
        if (request == null) {
            throw new ValidationException("Batch details are required.");
        }
        if (request.admissionYear() == null || request.admissionYear() < 2000 || request.admissionYear() > 2100) {
            throw new ValidationException("Admission year must be between 2000 and 2100.");
        }
        int admission = request.admissionYear();
        int graduation = request.graduationYear() == null ? admission + 4 : request.graduationYear();
        if (graduation != admission + 4) {
            throw new ValidationException("Batch duration must be exactly 4 years (graduation year = admission year + 4).");
        }
        String status = (request.status() == null || request.status().isBlank())
            ? "ACTIVE"
            : request.status().strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(status) && !"INACTIVE".equals(status)) {
            throw new ValidationException("Batch status must be ACTIVE or INACTIVE.");
        }
        return new BatchRequest(admission, graduation, status);
    }

    private void requireAdmin(String message) {
        User currentUser = userSession.requireAuthenticatedUser();
        if (currentUser.role() != UserRole.ADMIN) {
            throw new UnauthorizedAccessException(message);
        }
    }

    private static Long validatePositiveId(Long id) {
        if (id == null || id <= 0) {
            throw new ValidationException("A valid batch ID is required.");
        }
        return id;
    }

    static RuntimeException translateSqlException(String fallbackMessage, SQLException ex) {
        int code = ex.getErrorCode();
        return switch (code) {
            case 1 -> new ConflictException("Admission batch already exists.", ex);
            case 2292 -> new ConflictException(BatchDao.REFERENCED_BATCH_DELETE_CONFLICT_MESSAGE, ex);
            case 2290 -> new ValidationException("Invalid admission batch duration or status.", ex);
            case 1017 -> new DataAccessException("Database authentication failed.", code, ex);
            case 12514, 12541, 17002 -> new DataAccessException("Unable to connect to Oracle database.", code, ex);
            default -> new DataAccessException(fallbackMessage, code, ex);
        };
    }
}
