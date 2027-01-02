package com.educore.service;

import com.educore.dao.DepartmentDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public final class DepartmentService {

    public static final int MAX_DEPARTMENT_CODE_BYTES = 12;
    public static final int MAX_DEPARTMENT_NAME_BYTES = 100;

    private final DepartmentDao departmentDao;
    private final UserSession userSession;

    public DepartmentService(UserSession userSession) {
        this(new DepartmentDao(), userSession);
    }

    public DepartmentService(DepartmentDao departmentDao, UserSession userSession) {
        this.departmentDao = Objects.requireNonNull(departmentDao, "DepartmentDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public Long validateRequiredDepartmentId(Long departmentId) {
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department ID is required.");
        }
        return departmentId;
    }

    public String normalizeDepartmentCode(String departmentCode) {
        if (departmentCode == null || departmentCode.isBlank()) {
            throw new ValidationException("Department code is required.");
        }
        String normalized = departmentCode.strip().toUpperCase(Locale.ROOT);
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_DEPARTMENT_CODE_BYTES) {
            throw new ValidationException(
                "Department code must not exceed " + MAX_DEPARTMENT_CODE_BYTES + " bytes."
            );
        }
        return normalized;
    }

    public String validateDepartmentName(String departmentName) {
        if (departmentName == null || departmentName.isBlank()) {
            throw new ValidationException("Department name is required.");
        }
        String normalized = departmentName.strip();
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_DEPARTMENT_NAME_BYTES) {
            throw new ValidationException(
                "Department name must not exceed " + MAX_DEPARTMENT_NAME_BYTES + " bytes."
            );
        }
        return normalized;
    }

    public DepartmentRequest validateDepartmentRequest(DepartmentRequest request) {
        if (request == null) {
            throw new ValidationException("Department request is required.");
        }
        return new DepartmentRequest(
            normalizeDepartmentCode(request.departmentCode()),
            validateDepartmentName(request.departmentName())
        );
    }

    public List<Department> listDepartments() {
        userSession.requireAuthenticatedUser();
        try {
            return departmentDao.findAll();
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Optional<Department> findById(Long departmentId) {
        userSession.requireAuthenticatedUser();
        Long validId = validateRequiredDepartmentId(departmentId);
        try {
            return departmentDao.findById(validId);
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    public Department createDepartment(DepartmentRequest request) {
        requireAdmin("Administrator privileges are required to create departments.");
        DepartmentRequest normalized = validateDepartmentRequest(request);
        try {
            return departmentDao.create(normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex);
        }
    }

    public Department updateDepartment(Long departmentId, DepartmentRequest request) {
        requireAdmin("Administrator privileges are required to update departments.");
        Long validId = validateRequiredDepartmentId(departmentId);
        DepartmentRequest normalized = validateDepartmentRequest(request);
        try {
            return departmentDao.update(validId, normalized);
        } catch (SQLException ex) {
            throw translateWriteSqlException(ex);
        }
    }

    public void deleteDepartment(Long departmentId) {
        requireAdmin("Administrator privileges are required to delete departments.");
        Long validId = validateRequiredDepartmentId(departmentId);
        try {
            departmentDao.deleteById(validId);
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
            return new ConflictException(DepartmentDao.REFERENCED_DEPARTMENT_DELETE_CONFLICT_MESSAGE, ex);
        }
        return translateSqlException(ex);
    }

    static RuntimeException translateWriteSqlException(SQLException ex) {
        return switch (ex.getErrorCode()) {
            case 1 -> new ConflictException("A department with the same code or name already exists.", ex);
            case 1400 -> new ValidationException("A required department field is missing.", ex);
            case 2290 -> new ValidationException("Department data violates a database validation rule.", ex);
            case 12899 -> new ValidationException(
                "One or more department fields exceed the maximum allowed length.", ex
            );
            default -> translateSqlException(ex);
        };
    }

    static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Department database operation failed. Check Oracle connection and schema.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
