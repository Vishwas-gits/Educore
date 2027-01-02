package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Section;
import com.educore.model.SectionRequest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class SectionDao {

    public static final int MAX_CAPACITY = 60;
    public static final String REFERENCED_SECTION_DELETE_CONFLICT_MESSAGE =
        "This section has assigned students and cannot be deleted. You can deactivate it instead.";

    private static final String BASE_SELECT = """
            SELECT sec.section_id,
                   sec.department_id,
                   d.department_code,
                   d.department_name,
                   sec.batch_id,
                   b.admission_year,
                   b.graduation_year,
                   sec.section_name,
                   sec.capacity,
                   sec.status,
                   COUNT(s.student_id) AS occupied_seats,
                   sec.capacity - COUNT(s.student_id) AS available_seats
            FROM sections sec
            JOIN departments d ON d.department_id = sec.department_id
            JOIN batches b ON b.batch_id = sec.batch_id
            LEFT JOIN students s ON s.section_id = sec.section_id
            """;

    private static final String GROUP_BY_CLAUSE = """
            GROUP BY sec.section_id, sec.department_id, d.department_code, d.department_name,
                     sec.batch_id, b.admission_year, b.graduation_year,
                     sec.section_name, sec.capacity, sec.status
            """;

    private static final String FIND_BY_ID_SQL = BASE_SELECT + "WHERE sec.section_id = ?\n" + GROUP_BY_CLAUSE;

    private static final String LOCK_SECTION_SQL = """
            SELECT section_id, department_id, batch_id, section_name, capacity, status
            FROM sections
            WHERE section_id = ?
            FOR UPDATE
            """;

    private static final String COUNT_OCCUPIED_SQL = """
            SELECT COUNT(*) FROM students WHERE section_id = ?
            """;

    private static final String EXISTS_DEPT_SQL = "SELECT 1 FROM departments WHERE department_id = ?";
    private static final String EXISTS_BATCH_SQL = "SELECT 1 FROM batches WHERE batch_id = ?";

    private static final String EXISTS_DUP_SQL = """
            SELECT 1 FROM sections
            WHERE department_id = ? AND batch_id = ? AND UPPER(section_name) = ?
            """;

    private static final String EXISTS_DUP_OTHER_SQL = """
            SELECT 1 FROM sections
            WHERE department_id = ? AND batch_id = ? AND UPPER(section_name) = ? AND section_id <> ?
            """;

    private static final String INSERT_SQL = """
            INSERT INTO sections (department_id, batch_id, section_name, capacity, status)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String UPDATE_SQL = """
            UPDATE sections
            SET section_name = ?, capacity = ?, status = ?
            WHERE section_id = ?
            """;

    private static final String UPDATE_STATUS_SQL = """
            UPDATE sections SET status = ? WHERE section_id = ?
            """;

    private static final String DELETE_SQL = """
            DELETE FROM sections WHERE section_id = ?
            """;

    public SectionDao() {
    }

    public Optional<Section> findById(Long sectionId) throws SQLException {
        return findById(DatabaseConnection::getConnection, sectionId);
    }

    Optional<Section> findById(JdbcTransactionSupport.ConnectionSupplier supplier, Long sectionId) throws SQLException {
        if (sectionId == null || sectionId <= 0) {
            return Optional.empty();
        }
        try (Connection db = supplier.get()) {
            return findById(db, sectionId);
        }
    }

    Optional<Section> findById(Connection db, long sectionId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, sectionId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next() ? Optional.of(mapRow(row)) : Optional.empty();
            }
        }
    }

    public List<Section> search(Long departmentId, Long batchId, String status) throws SQLException {
        return search(DatabaseConnection::getConnection, departmentId, batchId, status);
    }

    List<Section> search(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            Long departmentId,
            Long batchId,
            String status) throws SQLException {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<String> conds = new ArrayList<>();
        List<Object> params = new ArrayList<>();
        if (departmentId != null) {
            conds.add("sec.department_id = ?");
            params.add(departmentId);
        }
        if (batchId != null) {
            conds.add("sec.batch_id = ?");
            params.add(batchId);
        }
        if (status != null && !status.isBlank()) {
            conds.add("sec.status = ?");
            params.add(status.strip().toUpperCase(Locale.ROOT));
        }
        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append(GROUP_BY_CLAUSE);
        sql.append("ORDER BY b.admission_year DESC, d.department_code ASC, sec.section_name ASC, sec.section_id ASC");

        List<Section> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                Object p = params.get(i);
                if (p instanceof Long l) {
                    stmt.setLong(i + 1, l);
                } else {
                    stmt.setString(i + 1, p.toString());
                }
            }
            try (ResultSet rows = stmt.executeQuery()) {
                while (rows.next()) {
                    results.add(mapRow(rows));
                }
            }
        }
        return List.copyOf(results);
    }

    public Section create(SectionRequest request) throws SQLException {
        return create(DatabaseConnection::getConnection, request);
    }

    Section create(JdbcTransactionSupport.ConnectionSupplier supplier, SectionRequest request) throws SQLException {
        Objects.requireNonNull(request, "Section request is required.");
        long deptId = requirePositiveId(request.departmentId(), "Department");
        long batchId = requirePositiveId(request.batchId(), "Admission batch");
        String sectionName = normalizeSectionName(request.sectionName());
        int capacity = validateCapacity(request.capacity());
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (!existsById(conn, EXISTS_DEPT_SQL, deptId)) {
                throw new ValidationException("Selected department does not exist.");
            }
            if (!existsById(conn, EXISTS_BATCH_SQL, batchId)) {
                throw new ValidationException("Selected admission batch does not exist.");
            }
            if (existsDuplicate(conn, deptId, batchId, sectionName, null)) {
                throw new ConflictException("Section " + sectionName + " already exists for this department and batch.");
            }
            long id = insertRow(conn, deptId, batchId, sectionName, capacity, status);
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Created section could not be retrieved before commit."));
        });
    }

    public Section update(Long sectionId, SectionRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, sectionId, request);
    }

    Section update(JdbcTransactionSupport.ConnectionSupplier supplier, Long sectionId, SectionRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Section request is required.");
        long id = requirePositiveId(sectionId, "Section");
        String sectionName = normalizeSectionName(request.sectionName());
        int capacity = validateCapacity(request.capacity());
        String status = normalizeStatus(request.status());

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            LockedSection locked = lockSection(conn, id)
                .orElseThrow(() -> new ResourceNotFoundException("Section was not found."));
            int occupied = countOccupied(conn, id);

            if (request.departmentId() != null && !Objects.equals(request.departmentId(), locked.departmentId())) {
                throw new ConflictException("Section department cannot be changed after creation.");
            }
            if (request.batchId() != null && !Objects.equals(request.batchId(), locked.batchId())) {
                throw new ConflictException("Section admission batch cannot be changed after creation.");
            }
            if (occupied > 0 && !locked.sectionName().equalsIgnoreCase(sectionName)) {
                throw new ConflictException("Cannot rename a section that already has assigned students.");
            }
            if (capacity < occupied) {
                throw new ConflictException(
                    "Cannot reduce section capacity (" + capacity + ") below occupied seats (" + occupied + ")."
                );
            }
            if (existsDuplicate(conn, locked.departmentId(), locked.batchId(), sectionName, id)) {
                throw new ConflictException("Section " + sectionName + " already exists for this department and batch.");
            }

            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_SQL)) {
                stmt.setString(1, sectionName);
                stmt.setInt(2, capacity);
                stmt.setString(3, status);
                stmt.setLong(4, id);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated section row.");
                }
            }
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Updated section could not be retrieved before commit."));
        });
    }

    public Section setStatus(Long sectionId, String status) throws SQLException {
        return setStatus(DatabaseConnection::getConnection, sectionId, status);
    }

    Section setStatus(JdbcTransactionSupport.ConnectionSupplier supplier, Long sectionId, String status)
            throws SQLException {
        long id = requirePositiveId(sectionId, "Section");
        String normalized = normalizeStatus(status);
        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (lockSection(conn, id).isEmpty()) {
                throw new ResourceNotFoundException("Section was not found.");
            }
            try (PreparedStatement stmt = conn.prepareStatement(UPDATE_STATUS_SQL)) {
                stmt.setString(1, normalized);
                stmt.setLong(2, id);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 updated section row.");
                }
            }
            return findById(conn, id)
                .orElseThrow(() -> new SQLException("Updated section could not be retrieved before commit."));
        });
    }

    public void deleteById(Long sectionId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, sectionId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier supplier, Long sectionId) throws SQLException {
        long id = requirePositiveId(sectionId, "Section");
        JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            if (lockSection(conn, id).isEmpty()) {
                throw new ResourceNotFoundException("Section was not found.");
            }
            if (countOccupied(conn, id) > 0) {
                throw new ConflictException(REFERENCED_SECTION_DELETE_CONFLICT_MESSAGE);
            }
            try (PreparedStatement stmt = conn.prepareStatement(DELETE_SQL)) {
                stmt.setLong(1, id);
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 deleted section row.");
                }
            }
            return null;
        });
    }

    public static Optional<LockedSection> lockSection(Connection db, long sectionId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_SECTION_SQL)) {
            stmt.setLong(1, sectionId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new LockedSection(
                    rs.getLong("section_id"),
                    rs.getLong("department_id"),
                    rs.getLong("batch_id"),
                    rs.getString("section_name"),
                    rs.getInt("capacity"),
                    rs.getString("status")
                ));
            }
        }
    }

    public static int countOccupied(Connection db, long sectionId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(COUNT_OCCUPIED_SQL)) {
            stmt.setLong(1, sectionId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private static boolean existsById(Connection db, String sql, long id) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setLong(1, id);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean existsDuplicate(Connection db, long deptId, long batchId, String name, Long excludeId)
            throws SQLException {
        String sql = excludeId == null ? EXISTS_DUP_SQL : EXISTS_DUP_OTHER_SQL;
        try (PreparedStatement stmt = db.prepareStatement(sql)) {
            stmt.setLong(1, deptId);
            stmt.setLong(2, batchId);
            stmt.setString(3, name);
            if (excludeId != null) {
                stmt.setLong(4, excludeId);
            }
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long insertRow(
            Connection db, long deptId, long batchId, String name, int capacity, String status) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_SQL, new String[]{"section_id"})) {
            stmt.setLong(1, deptId);
            stmt.setLong(2, batchId);
            stmt.setString(3, name);
            stmt.setInt(4, capacity);
            stmt.setString(5, status);
            if (stmt.executeUpdate() != 1) {
                throw new SQLException("Expected 1 inserted section row.");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated section_id.");
                }
                return keys.getLong(1);
            }
        }
    }

    private static long requirePositiveId(Long id, String label) {
        if (id == null || id <= 0) {
            throw new ValidationException("A valid " + label + " ID is required.");
        }
        return id;
    }

    private static String normalizeSectionName(String name) {
        if (name == null || name.isBlank()) {
            throw new ValidationException("Section name is required.");
        }
        String normalized = name.strip().toUpperCase(Locale.ROOT);
        if (normalized.length() > 10) {
            throw new ValidationException("Section name must not exceed 10 characters.");
        }
        return normalized;
    }

    private static int validateCapacity(Integer capacity) {
        int value = capacity == null ? MAX_CAPACITY : capacity;
        if (value < 1 || value > MAX_CAPACITY) {
            throw new ValidationException("Section capacity must be between 1 and " + MAX_CAPACITY + ".");
        }
        return value;
    }

    private static String normalizeStatus(String status) {
        if (status == null || status.isBlank()) {
            return "ACTIVE";
        }
        String normalized = status.strip().toUpperCase(Locale.ROOT);
        if (!"ACTIVE".equals(normalized) && !"INACTIVE".equals(normalized)) {
            throw new ValidationException("Section status must be ACTIVE or INACTIVE.");
        }
        return normalized;
    }

    static Section mapRow(ResultSet row) throws SQLException {
        return new Section(
            row.getLong("section_id"),
            row.getLong("department_id"),
            row.getString("department_code"),
            row.getString("department_name"),
            row.getLong("batch_id"),
            row.getInt("admission_year"),
            row.getInt("graduation_year"),
            row.getString("section_name"),
            row.getInt("capacity"),
            row.getString("status"),
            row.getInt("occupied_seats"),
            row.getInt("available_seats")
        );
    }

    public record LockedSection(
        long sectionId,
        long departmentId,
        long batchId,
        String sectionName,
        int capacity,
        String status
    ) {
    }
}
