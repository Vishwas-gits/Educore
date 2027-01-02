package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Batch;
import com.educore.model.BatchRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class BatchDao {

    public static final String REFERENCED_BATCH_DELETE_CONFLICT_MESSAGE =
        "This admission batch has assigned sections and cannot be deleted. You can deactivate it instead.";

    static final String FIND_BY_ID_SQL = """
            SELECT batch_id, admission_year, graduation_year, status
            FROM batches
            WHERE batch_id = ?
            """;

    static final String FIND_ALL_SQL = """
            SELECT batch_id, admission_year, graduation_year, status
            FROM batches
            ORDER BY admission_year DESC, batch_id DESC
            """;

    private static final String EXISTS_YEARS_SQL = """
            SELECT 1 FROM batches WHERE admission_year = ? AND graduation_year = ?
            """;

    private static final String EXISTS_YEARS_OTHER_SQL = """
            SELECT 1 FROM batches WHERE admission_year = ? AND graduation_year = ? AND batch_id <> ?
            """;

    private static final String LOCK_BATCH_SQL = """
            SELECT batch_id FROM batches WHERE batch_id = ? FOR UPDATE
            """;

    private static final String HAS_REFERENCING_SECTION_SQL = """
            SELECT 1 FROM sections WHERE batch_id = ? FETCH FIRST 1 ROWS ONLY
            """;

    private static final String INSERT_SQL = """
            INSERT INTO batches (admission_year, graduation_year, status)
            VALUES (?, ?, ?)
            """;

    private static final String UPDATE_SQL = """
            UPDATE batches
            SET admission_year = ?, graduation_year = ?, status = ?
            WHERE batch_id = ?
            """;

    private static final String UPDATE_STATUS_SQL = """
            UPDATE batches SET status = ? WHERE batch_id = ?
            """;

    private static final String DELETE_SQL = """
            DELETE FROM batches WHERE batch_id = ?
            """;

    public BatchDao() {
    }

    public Optional<Batch> findById(Long batchId) throws SQLException {
        return findById(DatabaseConnection::getConnection, batchId);
    }

    Optional<Batch> findById(JdbcTransactionSupport.ConnectionSupplier supplier, Long batchId) throws SQLException {
        if (batchId == null || batchId <= 0) {
            return Optional.empty();
        }
        try (Connection db = supplier.get()) {
            return findById(db, batchId);
        }
    }

    Optional<Batch> findById(Connection db, long batchId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, batchId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next() ? Optional.of(mapRow(row)) : Optional.empty();
            }
        }
    }

    public List<Batch> findAll() throws SQLException {
        return findAll(DatabaseConnection::getConnection);
    }

    List<Batch> findAll(JdbcTransactionSupport.ConnectionSupplier supplier) throws SQLException {
        List<Batch> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(FIND_ALL_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(mapRow(rows));
            }
        }
        return List.copyOf(results);
    }

    public Batch create(BatchRequest request) throws SQLException {
        return create(DatabaseConnection::getConnection, request);
    }

    Batch create(JdbcTransactionSupport.ConnectionSupplier supplier, BatchRequest request) throws SQLException {
        Objects.requireNonNull(request, "Batch request is required.");
        int admission = validateYear(request.admissionYear(), "Admission year");
        int graduation = validateYear(request.graduationYear(), "Graduation year");
        if (graduation != admission + 4) {
            throw new ValidationException("Graduation year must equal admission year + 4.");
        }
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (existsYears(conn, admission, graduation, null)) {
                throw new ConflictException("Admission batch " + admission + "-" + graduation + " already exists.");
            }
            long id = insertRow(conn, admission, graduation, status);
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Created batch could not be retrieved before commit."));
        });
    }

    public Batch update(Long batchId, BatchRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, batchId, request);
    }

    Batch update(JdbcTransactionSupport.ConnectionSupplier supplier, Long batchId, BatchRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Batch request is required.");
        if (batchId == null || batchId <= 0) {
            throw new ValidationException("A valid batch ID is required.");
        }
        int admission = validateYear(request.admissionYear(), "Admission year");
        int graduation = validateYear(request.graduationYear(), "Graduation year");
        if (graduation != admission + 4) {
            throw new ValidationException("Graduation year must equal admission year + 4.");
        }
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, batchId)) {
                throw new ResourceNotFoundException("Admission batch was not found.");
            }
            Batch existing = findById(conn, batchId)
                .orElseThrow(() -> new ResourceNotFoundException("Admission batch was not found."));
            boolean yearsChanged = existing.admissionYear() != admission || existing.graduationYear() != graduation;
            if (yearsChanged && hasReferencingSections(conn, batchId)) {
                throw new ConflictException("Cannot change admission or graduation year of a batch that has sections.");
            }
            if (existsYears(conn, admission, graduation, batchId)) {
                throw new ConflictException("Admission batch " + admission + "-" + graduation + " already exists.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_SQL)) {
                stmt.setInt(1, admission);
                stmt.setInt(2, graduation);
                stmt.setString(3, status);
                stmt.setLong(4, batchId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated batch row.");
                }
            }
            return findById(conn, batchId)
                .orElseThrow(() -> new SQLException("Updated batch could not be retrieved before commit."));
        });
    }

    public Batch setStatus(Long batchId, String status) throws SQLException {
        return setStatus(DatabaseConnection::getConnection, batchId, status);
    }

    Batch setStatus(JdbcTransactionSupport.ConnectionSupplier supplier, Long batchId, String status)
            throws SQLException {
        if (batchId == null || batchId <= 0) {
            throw new ValidationException("A valid batch ID is required.");
        }
        String normalized = normalizeStatus(status);
        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, batchId)) {
                throw new ResourceNotFoundException("Admission batch was not found.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_STATUS_SQL)) {
                stmt.setString(1, normalized);
                stmt.setLong(2, batchId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated batch row.");
                }
            }
            return findById(conn, batchId)
                .orElseThrow(() -> new SQLException("Updated batch could not be retrieved before commit."));
        });
    }

    public void deleteById(Long batchId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, batchId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier supplier, Long batchId) throws SQLException {
        if (batchId == null || batchId <= 0) {
            throw new ValidationException("A valid batch ID is required.");
        }
        JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!lockForUpdate(conn, batchId)) {
                throw new ResourceNotFoundException("Admission batch was not found.");
            }
            if (hasReferencingSections(conn, batchId)) {
                throw new ConflictException(REFERENCED_BATCH_DELETE_CONFLICT_MESSAGE);
            }
            try (PreparedStatement stmt = conn.prepareStatement(DELETE_SQL)) {
                stmt.setLong(1, batchId);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 deleted batch row.");
                }
            }
            return null;
        });
    }

    private static boolean lockForUpdate(Connection db, long batchId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_BATCH_SQL)) {
            stmt.setLong(1, batchId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean hasReferencingSections(Connection db, long batchId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_REFERENCING_SECTION_SQL)) {
            stmt.setLong(1, batchId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean existsYears(Connection db, int admission, int graduation, Long excludeId) throws SQLException {
        String sql = excludeId == null ? EXISTS_YEARS_SQL : EXISTS_YEARS_OTHER_SQL;
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setInt(1, admission);
            stmt.setInt(2, graduation);
            if (excludeId != null) {
                stmt.setLong(3, excludeId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long insertRow(Connection db, int admission, int graduation, String status) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_SQL, new String[]{"batch_id"})) {
            stmt.setInt(1, admission);
            stmt.setInt(2, graduation);
            stmt.setString(3, status);
            if (stmt.executeUpdate() != 1) {
                throw new SQLException("Expected 1 inserted batch row.");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated batch_id.");
                }
                return keys.getLong(1);
            }
        }
    }

    private static int validateYear(Integer year, String label) {
        if (year == null || year < 2000 || year > 2100) {
            throw new ValidationException(label + " must be a valid 4-digit year between 2000 and 2100.");
        }
        return year;
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"INACTIVE".equals(normalized)) {
            throw new ValidationException("Batch status must be ACTIVE or INACTIVE.");
        }
        return normalized;
    }

    static Batch mapRow(ResultSet row) throws SQLException {
        return new Batch(
            row.getLong("batch_id"),
            row.getInt("admission_year"),
            row.getInt("graduation_year"),
            row.getString("status")
        );
    }
}
