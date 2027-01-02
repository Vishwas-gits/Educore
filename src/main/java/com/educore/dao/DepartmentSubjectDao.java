package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.DepartmentSubject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class DepartmentSubjectDao {

    public static final String REFERENCED_MAPPING_DELETE_CONFLICT_MESSAGE =
        "This curriculum mapping has historical arrear records and cannot be removed. You can deactivate it instead.";

    private static final String BASE_SELECT = """
            SELECT ds.department_subject_id,
                   ds.department_id,
                   d.department_code,
                   d.department_name,
                   ds.subject_id,
                   sub.subject_code,
                   sub.subject_name,
                   sub.credits,
                   ds.semester_number,
                   ds.status
            FROM department_subjects ds
            JOIN departments d ON d.department_id = ds.department_id
            JOIN subjects sub ON sub.subject_id = ds.subject_id
            """;

    private static final String FIND_BY_ID_SQL = BASE_SELECT + "WHERE ds.department_subject_id = ?";
    private static final String EXISTS_DUP_SQL = """
            SELECT 1 FROM department_subjects
            WHERE department_id = ? AND subject_id = ? AND semester_number = ?
            """;
    private static final String EXISTS_DEPT_SQL = "SELECT 1 FROM departments WHERE department_id = ?";
    private static final String EXISTS_SUBJ_SQL = "SELECT 1 FROM subjects WHERE subject_id = ?";
    private static final String LOCK_SQL = "SELECT department_subject_id FROM department_subjects WHERE department_subject_id = ? FOR UPDATE";
    private static final String HAS_ARREARS_SQL = "SELECT 1 FROM student_arrears WHERE department_subject_id = ? FETCH FIRST 1 ROWS ONLY";

    private static final String INSERT_SQL = """
            INSERT INTO department_subjects (department_id, subject_id, semester_number, status)
            VALUES (?, ?, ?, 'ACTIVE')
            """;

    private static final String UPDATE_STATUS_SQL = """
            UPDATE department_subjects SET status = ? WHERE department_subject_id = ?
            """;

    private static final String DELETE_SQL = """
            DELETE FROM department_subjects WHERE department_subject_id = ?
            """;

    public DepartmentSubjectDao() {
    }

    public Optional<DepartmentSubject> findById(Long id) throws SQLException {
        return findById(DatabaseConnection::getConnection, id);
    }

    Optional<DepartmentSubject> findById(JdbcTransactionSupport.ConnectionSupplier supplier, Long id)
            throws SQLException {
        if (id == null || id <= 0) {
            return Optional.empty();
        }
        try (Connection db = supplier.get()) {
            return findById(db, id);
        }
    }

    Optional<DepartmentSubject> findById(Connection db, long id) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public List<DepartmentSubject> search(Long departmentId, Integer semesterNumber, String status)
            throws SQLException {
        return search(DatabaseConnection::getConnection, departmentId, semesterNumber, status);
    }

    List<DepartmentSubject> search(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            Long departmentId,
            Integer semesterNumber,
            String status) throws SQLException {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<String> conds = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (departmentId != null) {
            conds.add("ds.department_id = ?");
            params.add(departmentId);
        }
        if (semesterNumber != null) {
            conds.add("ds.semester_number = ?");
            params.add(semesterNumber);
        }
        if (status != null && !status.isBlank()) {
            conds.add("ds.status = ?");
            params.add(status.strip().toUpperCase());
        }
        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append("ORDER BY d.department_code ASC, ds.semester_number ASC, sub.subject_code ASC");

        List<DepartmentSubject> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                if (p instanceof Long l) {
                    stmt.setLong(i + 1, l);
                } else if (p instanceof Integer n) {
                    stmt.setInt(i + 1, n);
                } else {
                    stmt.setString(i + 1, p.toString());
                }
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
        }
        return List.copyOf(results);
    }

    public DepartmentSubject assignSubject(Long departmentId, Long subjectId, Integer semesterNumber)
            throws SQLException {
        return assignSubject(DatabaseConnection::getConnection, departmentId, subjectId, semesterNumber);
    }

    DepartmentSubject assignSubject(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            Long departmentId,
            Long subjectId,
            Integer semesterNumber) throws SQLException {
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department is required.");
        }
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject is required.");
        }
        if (semesterNumber == null || semesterNumber < 1 || semesterNumber > 8) {
            throw new ValidationException("Semester number must be between 1 and 8.");
        }

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!existsById(conn, EXISTS_DEPT_SQL, departmentId)) {
                throw new ValidationException("Selected department does not exist.");
            }
            if (!existsById(conn, EXISTS_SUBJ_SQL, subjectId)) {
                throw new ValidationException("Selected subject does not exist.");
            }
            if (existsDuplicate(conn, departmentId, subjectId, semesterNumber)) {
                throw new ConflictException("This subject is already assigned to the selected department and semester.");
            }
            long id = insertRow(conn, departmentId, subjectId, semesterNumber);
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Created curriculum mapping could not be retrieved before commit."));
        });
    }

    public DepartmentSubject deactivate(Long mappingId) throws SQLException {
        return deactivate(DatabaseConnection::getConnection, mappingId);
    }

    DepartmentSubject deactivate(JdbcTransactionSupport.ConnectionSupplier supplier, Long mappingId)
            throws SQLException {
        if (mappingId == null || mappingId <= 0) {
            throw new ValidationException("A valid curriculum mapping ID is required.");
        }
        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, mappingId)) {
                throw new ResourceNotFoundException("Curriculum mapping was not found.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_STATUS_SQL)) {
                stmt.setString(1, "INACTIVE");
                stmt.setLong(2, mappingId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated curriculum mapping row.");
                }
            }
            return findById(conn, mappingId)
                .orElseThrow(() -> new SQLException("Updated curriculum mapping could not be retrieved before commit."));
        });
    }

    public void deleteById(Long mappingId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, mappingId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier supplier, Long mappingId) throws SQLException {
        if (mappingId == null || mappingId <= 0) {
            throw new ValidationException("A valid curriculum mapping ID is required.");
        }
        JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, mappingId)) {
                throw new ResourceNotFoundException("Curriculum mapping was not found.");
            }
            if (hasArrears(conn, mappingId)) {
                throw new ConflictException(REFERENCED_MAPPING_DELETE_CONFLICT_MESSAGE);
            }
            try (PreparedStatement stmt = conn.prepareStatement(DELETE_SQL)) {
                stmt.setLong(1, mappingId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 deleted curriculum mapping row.");
                }
            }
            return null;
        });
    }

    private static boolean existsById(Connection db, String sql, long id) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean existsDuplicate(Connection db, long deptId, long subjId, int semNum) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_DUP_SQL)) {
            stmt.setLong(1, deptId);
            stmt.setLong(2, subjId);
            stmt.setInt(3, semNum);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean lockForUpdate(Connection db, long id) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_SQL)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean hasArrears(Connection db, long id) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_ARREARS_SQL)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long insertRow(Connection db, long deptId, long subjId, int semNum) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_SQL, new String[]{"department_subject_id"})) {
            stmt.setLong(1, deptId);
            stmt.setLong(2, subjId);
            stmt.setInt(3, semNum);
            if (stmt.executeUpdate() != 1) {
                throw new SQLException("Expected 1 inserted department_subject row.");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated department_subject_id.");
                }
                return keys.getLong(1);
            }
        }
    }

    static DepartmentSubject mapRow(ResultSet row) throws SQLException {
        return new DepartmentSubject(
            row.getLong("department_subject_id"),
            row.getLong("department_id"),
            row.getString("department_code"),
            row.getString("department_name"),
            row.getLong("subject_id"),
            row.getString("subject_code"),
            row.getString("subject_name"),
            row.getInt("credits"),
            row.getInt("semester_number"),
            row.getString("status")
        );
    }
}
