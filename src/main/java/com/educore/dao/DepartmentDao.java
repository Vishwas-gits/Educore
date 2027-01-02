package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class DepartmentDao {

    public static final String REFERENCED_DEPARTMENT_DELETE_CONFLICT_MESSAGE =
        "This department has assigned students and cannot be deleted.";

    static final String FIND_BY_ID_SQL = """
            SELECT department_id, department_code, department_name
            FROM departments
            WHERE department_id = ?
            """;

    static final String FIND_ALL_SQL = """
            SELECT department_id, department_code, department_name
            FROM departments
            ORDER BY department_code ASC, department_id ASC
            """;

    static final String LOCK_DEPARTMENT_FOR_UPDATE_SQL = """
            SELECT department_id
            FROM departments
            WHERE department_id = ?
            FOR UPDATE
            """;

    private static final String EXISTS_CODE_SQL = """
            SELECT 1
            FROM departments
            WHERE UPPER(department_code) = ?
            """;

    private static final String EXISTS_NAME_SQL = """
            SELECT 1
            FROM departments
            WHERE LOWER(department_name) = ?
            """;

    private static final String EXISTS_CODE_FOR_OTHER_SQL = """
            SELECT 1
            FROM departments
            WHERE UPPER(department_code) = ?
              AND department_id <> ?
            """;

    private static final String EXISTS_NAME_FOR_OTHER_SQL = """
            SELECT 1
            FROM departments
            WHERE LOWER(department_name) = ?
              AND department_id <> ?
            """;

    static final String HAS_REFERENCING_STUDENT_SQL = """
            SELECT 1
            FROM students
            WHERE department_id = ?
            FETCH FIRST 1 ROWS ONLY
            """;

    static final String INSERT_DEPARTMENT_SQL = """
            INSERT INTO departments (department_code, department_name)
            VALUES (?, ?)
            """;

    static final String UPDATE_DEPARTMENT_SQL = """
            UPDATE departments
            SET department_code = ?,
                department_name = ?
            WHERE department_id = ?
            """;

    static final String DELETE_DEPARTMENT_SQL = """
            DELETE FROM departments
            WHERE department_id = ?
            """;

    public DepartmentDao() {
    }

    public Optional<Department> findById(Long departmentId) throws SQLException {
        return findById(DatabaseConnection::getConnection, departmentId);
    }

    Optional<Department> findById(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long departmentId)
            throws SQLException {
        if (departmentId == null || departmentId <= 0) {
            return Optional.empty();
        }
        try (Connection db = connectionSupplier.get()) {
            return findById(db, departmentId);
        }
    }

    Optional<Department> findById(Connection db, long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, departmentId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public List<Department> findAll() throws SQLException {
        return findAll(DatabaseConnection::getConnection);
    }

    List<Department> findAll(JdbcTransactionSupport.ConnectionSupplier connectionSupplier) throws SQLException {
        List<Department> departments = new ArrayList<>();
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(FIND_ALL_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                departments.add(mapRow(rows));
            }
        }
        return List.copyOf(departments);
    }

    public Department create(DepartmentRequest request) throws SQLException {
        return create(DatabaseConnection::getConnection, request);
    }

    Department create(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, DepartmentRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Department request is required.");
        String code = requireNonBlank(request.departmentCode(), "Department code").toUpperCase(Locale.ROOT);
        String name = requireNonBlank(request.departmentName(), "Department name");

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            if (codeExists(conn, code)) {
                throw new ConflictException("Department code already exists.");
            }
            if (nameExists(conn, name)) {
                throw new ConflictException("Department name already exists.");
            }

            long generatedId = insertDepartment(conn, code, name);

            Department created = findById(conn, generatedId)
                .orElseThrow(() -> new SQLException(
                    "Created department record could not be retrieved before commit."
                ));

            if (!Objects.equals(created.departmentId(), generatedId)) {
                throw new SQLException("Retrieved department record ID does not match generated department_id.");
            }
            return created;
        });
    }

    public Department update(Long departmentId, DepartmentRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, departmentId, request);
    }

    Department update(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            Long departmentId,
            DepartmentRequest request) throws SQLException {
        Objects.requireNonNull(request, "Department request is required.");
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department ID is required.");
        }
        String code = requireNonBlank(request.departmentCode(), "Department code").toUpperCase(Locale.ROOT);
        String name = requireNonBlank(request.departmentName(), "Department name");

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            if (!lockDepartmentForUpdate(conn, departmentId)) {
                throw new ResourceNotFoundException("Department record was not found.");
            }
            if (codeExistsForOtherDepartment(conn, code, departmentId)) {
                throw new ConflictException("Department code already exists.");
            }
            if (nameExistsForOtherDepartment(conn, name, departmentId)) {
                throw new ConflictException("Department name already exists.");
            }

            updateDepartmentRow(conn, departmentId, code, name);

            Department updated = findById(conn, departmentId)
                .orElseThrow(() -> new SQLException(
                    "Updated department record could not be retrieved before commit."
                ));

            if (!Objects.equals(updated.departmentId(), departmentId)
                    || !Objects.equals(code, updated.departmentCode())
                    || !Objects.equals(name, updated.departmentName())) {
                throw new SQLException("Retrieved department record does not match updated values.");
            }
            return updated;
        });
    }

    public void deleteById(Long departmentId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, departmentId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long departmentId)
            throws SQLException {
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department ID is required.");
        }

        JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            if (!lockDepartmentForUpdate(conn, departmentId)) {
                throw new ResourceNotFoundException("Department record was not found.");
            }
            if (hasReferencingStudents(conn, departmentId)) {
                throw new ConflictException(REFERENCED_DEPARTMENT_DELETE_CONFLICT_MESSAGE);
            }

            deleteDepartmentRow(conn, departmentId);

            if (findById(conn, departmentId).isPresent()) {
                throw new SQLException("Deleted department record is still present before commit.");
            }
            return null;
        });
    }

    static Department mapRow(ResultSet row) throws SQLException {
        long rawId = row.getLong("department_id");
        if (row.wasNull() || rawId <= 0) {
            throw new SQLException("Encountered missing or invalid department_id in departments table.");
        }
        return new Department(
            rawId,
            row.getString("department_code"),
            row.getString("department_name")
        );
    }

    private static boolean lockDepartmentForUpdate(Connection db, long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_DEPARTMENT_FOR_UPDATE_SQL)) {
            stmt.setLong(1, departmentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean codeExists(Connection db, String normalizedCode) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_CODE_SQL)) {
            stmt.setString(1, normalizedCode);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean nameExists(Connection db, String trimmedName) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_NAME_SQL)) {
            stmt.setString(1, trimmedName.toLowerCase(Locale.ROOT));
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean codeExistsForOtherDepartment(
            Connection db, String normalizedCode, long currentDepartmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_CODE_FOR_OTHER_SQL)) {
            stmt.setString(1, normalizedCode);
            stmt.setLong(2, currentDepartmentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean nameExistsForOtherDepartment(
            Connection db, String trimmedName, long currentDepartmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_NAME_FOR_OTHER_SQL)) {
            stmt.setString(1, trimmedName.toLowerCase(Locale.ROOT));
            stmt.setLong(2, currentDepartmentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean hasReferencingStudents(Connection db, long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_REFERENCING_STUDENT_SQL)) {
            stmt.setLong(1, departmentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static long insertDepartment(Connection db, String code, String name) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_DEPARTMENT_SQL, new String[]{"department_id"})) {
            stmt.setString(1, code);
            stmt.setString(2, name);

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted department row, but got " + insertedRows + ".");
            }

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated department_id.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull() || id <= 0) {
                    throw new SQLException("Generated department_id is missing or invalid.");
                }
                return id;
            }
        }
    }

    private static void updateDepartmentRow(Connection db, long departmentId, String code, String name)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(UPDATE_DEPARTMENT_SQL)) {
            stmt.setString(1, code);
            stmt.setString(2, name);
            stmt.setLong(3, departmentId);

            int updatedRows = stmt.executeUpdate();
            if (updatedRows != 1) {
                throw new SQLException("Expected 1 updated department row, but got " + updatedRows + ".");
            }
        }
    }

    private static void deleteDepartmentRow(Connection db, long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(DELETE_DEPARTMENT_SQL)) {
            stmt.setLong(1, departmentId);
            int deletedRows = stmt.executeUpdate();
            if (deletedRows != 1) {
                throw new SQLException("Expected 1 deleted department row, but got " + deletedRows + ".");
            }
        }
    }

    private static String requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(label + " is required.");
        }
        return value.strip();
    }
}
