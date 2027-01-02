package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Subject;
import com.educore.model.SubjectRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class SubjectDao {

    public static final String REFERENCED_SUBJECT_DELETE_CONFLICT_MESSAGE =
        "This subject is mapped to a department curriculum and cannot be deleted. You can deactivate it instead.";

    private static final String FIND_BY_ID_SQL = """
            SELECT subject_id, subject_code, subject_name, credits, status
            FROM subjects
            WHERE subject_id = ?
            """;

    private static final String SEARCH_BASE_SQL = """
            SELECT subject_id, subject_code, subject_name, credits, status
            FROM subjects
            """;

    private static final String LOCK_SQL = "SELECT subject_id FROM subjects WHERE subject_id = ? FOR UPDATE";
    private static final String EXISTS_CODE_SQL = "SELECT 1 FROM subjects WHERE UPPER(subject_code) = ?";
    private static final String EXISTS_CODE_OTHER_SQL = "SELECT 1 FROM subjects WHERE UPPER(subject_code) = ? AND subject_id <> ?";
    private static final String HAS_MAPPINGS_SQL = "SELECT 1 FROM department_subjects WHERE subject_id = ? FETCH FIRST 1 ROWS ONLY";

    private static final String INSERT_SQL = """
            INSERT INTO subjects (subject_code, subject_name, credits, status)
            VALUES (?, ?, ?, ?)
            """;

    private static final String UPDATE_SQL = """
            UPDATE subjects
            SET subject_code = ?, subject_name = ?, credits = ?, status = ?
            WHERE subject_id = ?
            """;

    private static final String UPDATE_STATUS_SQL = "UPDATE subjects SET status = ? WHERE subject_id = ?";
    private static final String DELETE_SQL = "DELETE FROM subjects WHERE subject_id = ?";

    public SubjectDao() {
    }

    public Optional<Subject> findById(Long subjectId) throws SQLException {
        return findById(DatabaseConnection::getConnection, subjectId);
    }

    Optional<Subject> findById(JdbcTransactionSupport.ConnectionSupplier supplier, Long subjectId) throws SQLException {
        if (subjectId == null || subjectId <= 0) {
            return Optional.empty();
        }
        try (Connection db = supplier.get()) {
            return findById(db, subjectId);
        }
    }

    Optional<Subject> findById(Connection db, long subjectId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, subjectId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public List<Subject> search(String keyword, String status) throws SQLException {
        return search(DatabaseConnection::getConnection, keyword, status);
    }

    List<Subject> search(JdbcTransactionSupport.ConnectionSupplier supplier, String keyword, String status)
            throws SQLException {
        StringBuilder sql = new StringBuilder(SEARCH_BASE_SQL);
        List<String> conds = new ArrayList<>();
        List<String> params = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            String upper = keyword.strip().toUpperCase(Locale.ROOT);
            String escaped = "%" + upper.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            conds.add("(UPPER(subject_code) LIKE ? ESCAPE '\\' OR UPPER(subject_name) LIKE ? ESCAPE '\\')");
            params.add(escaped);
            params.add(escaped);
        }
        if (status != null && !status.isBlank()) {
            conds.add("status = ?");
            params.add(status.strip().toUpperCase(Locale.ROOT));
        }
        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append("ORDER BY subject_code ASC, subject_id ASC");

        List<Subject> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                stmt.setString(i + 1, params.get(i));
            }
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
        }
        return List.copyOf(results);
    }

    public Subject create(SubjectRequest request) throws SQLException {
        return create(DatabaseConnection::getConnection, request);
    }

    Subject create(JdbcTransactionSupport.ConnectionSupplier supplier, SubjectRequest request) throws SQLException {
        Objects.requireNonNull(request, "Subject request is required.");
        String code = normalizeCode(request.subjectCode());
        String name = normalizeName(request.subjectName());
        int credits = validateCredits(request.credits());
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (existsCode(conn, code, null)) {
                throw new ConflictException("Subject code " + code + " already exists.");
            }
            long id = insertRow(conn, code, name, credits, status);
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Created subject could not be retrieved before commit."));
        });
    }

    public Subject update(Long subjectId, SubjectRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, subjectId, request);
    }

    Subject update(JdbcTransactionSupport.ConnectionSupplier supplier, Long subjectId, SubjectRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Subject request is required.");
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        String code = normalizeCode(request.subjectCode());
        String name = normalizeName(request.subjectName());
        int credits = validateCredits(request.credits());
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, subjectId)) {
                throw new ResourceNotFoundException("Subject was not found.");
            }
            if (existsCode(conn, code, subjectId)) {
                throw new ConflictException("Subject code " + code + " already exists.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_SQL)) {
                stmt.setString(1, code);
                stmt.setString(2, name);
                stmt.setInt(3, credits);
                stmt.setString(4, status);
                stmt.setLong(5, subjectId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated subject row.");
                }
            }
            return findById(conn, subjectId)
                .orElseThrow(() -> new SQLException("Updated subject could not be retrieved before commit."));
        });
    }

    public Subject setStatus(Long subjectId, String status) throws SQLException {
        return setStatus(DatabaseConnection::getConnection, subjectId, status);
    }

    Subject setStatus(JdbcTransactionSupport.ConnectionSupplier supplier, Long subjectId, String status)
            throws SQLException {
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        String normalized = normalizeStatus(status);
        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, subjectId)) {
                throw new ResourceNotFoundException("Subject was not found.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_STATUS_SQL)) {
                stmt.setString(1, normalized);
                stmt.setLong(2, subjectId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated subject row.");
                }
            }
            return findById(conn, subjectId)
                .orElseThrow(() -> new SQLException("Updated subject could not be retrieved before commit."));
        });
    }

    public void deleteById(Long subjectId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, subjectId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier supplier, Long subjectId) throws SQLException {
        if (subjectId == null || subjectId <= 0) {
            throw new ValidationException("A valid subject ID is required.");
        }
        JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, subjectId)) {
                throw new ResourceNotFoundException("Subject was not found.");
            }
            if (hasMappings(conn, subjectId)) {
                throw new ConflictException(REFERENCED_SUBJECT_DELETE_CONFLICT_MESSAGE);
            }
            try (PreparedStatement stmt = conn.prepareStatement(DELETE_SQL)) {
                stmt.setLong(1, subjectId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 deleted subject row.");
                }
            }
            return null;
        });
    }

    private static boolean lockForUpdate(Connection db, long subjectId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_SQL)) {
            stmt.setLong(1, subjectId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean existsCode(Connection db, String code, Long excludeId) throws SQLException {
        String sql = excludeId == null ? EXISTS_CODE_SQL : EXISTS_CODE_OTHER_SQL;
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setString(1, code);
            if (excludeId != null) {
                stmt.setLong(2, excludeId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean hasMappings(Connection db, long subjectId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_MAPPINGS_SQL)) {
            stmt.setLong(1, subjectId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long insertRow(Connection db, String code, String name, int credits, String status)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_SQL, new String[]{"subject_id"})) {
            stmt.setString(1, code);
            stmt.setString(2, name);
            stmt.setInt(3, credits);
            stmt.setString(4, status);
            if (stmt.executeUpdate() != 1) {
                throw new SQLException("Expected 1 inserted subject row.");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated subject_id.");
                }
                return keys.getLong(1);
            }
        }
    }

    private static String normalizeCode(String code) {
        if (code == null || code.isBlank()) {
            throw new ValidationException("Subject code is required.");
        }
        String normalized = code.strip().toUpperCase(Locale.ROOT);
        if (normalized.length() > 20) {
            throw new ValidationException("Subject code must not exceed 20 characters.");
        }
        return normalized;
    }

    private static String normalizeName(String name) {
        if (name == null || name.isBlank()) {
            throw new ValidationException("Subject name is required.");
        }
        String normalized = name.strip();
        if (normalized.length() > 120) {
            throw new ValidationException("Subject name must not exceed 120 characters.");
        }
        return normalized;
    }

    private static int validateCredits(Integer credits) {
        int val = credits == null ? 3 : credits;
        if (val < 1 || val > 10) {
            throw new ValidationException("Credits must be between 1 and 10.");
        }
        return val;
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"INACTIVE".equals(normalized)) {
            throw new ValidationException("Subject status must be ACTIVE or INACTIVE.");
        }
        return normalized;
    }

    static Subject mapRow(ResultSet row) throws SQLException {
        return new Subject(
            row.getLong("subject_id"),
            row.getString("subject_code"),
            row.getString("subject_name"),
            row.getInt("credits"),
            row.getString("status")
        );
    }
}
