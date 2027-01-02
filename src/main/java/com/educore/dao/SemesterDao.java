package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.service.AcademicTermPolicy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class SemesterDao {

    public static final String REFERENCED_SEMESTER_DELETE_CONFLICT_MESSAGE =
        "This semester has enrollment records and cannot be deleted.";

    public static final String REFERENCED_SEMESTER_UPDATE_CONFLICT_MESSAGE =
        "This semester has enrollment records and its details cannot be modified.";

    static final String FIND_BY_ID_SQL = """
            SELECT semester_id, semester_number, academic_year, term
            FROM semesters
            WHERE semester_id = ?
            """;

    static final String FIND_ALL_SQL = """
            SELECT semester_id, semester_number, academic_year, term
            FROM semesters
            ORDER BY academic_year DESC, semester_number ASC, term ASC, semester_id ASC
            """;

    static final String LOCK_SEMESTER_FOR_UPDATE_SQL = """
            SELECT semester_id, semester_number, academic_year, term
            FROM semesters
            WHERE semester_id = ?
            FOR UPDATE
            """;

    private static final String EXISTS_COMPOSITE_SQL = """
            SELECT 1
            FROM semesters
            WHERE semester_number = ?
              AND academic_year = ?
              AND UPPER(term) = ?
            """;

    private static final String EXISTS_COMPOSITE_FOR_OTHER_SQL = """
            SELECT 1
            FROM semesters
            WHERE semester_number = ?
              AND academic_year = ?
              AND UPPER(term) = ?
              AND semester_id <> ?
            """;

    static final String HAS_REFERENCING_ENROLLMENT_SQL = """
            SELECT 1
            FROM enrollments
            WHERE semester_id = ?
            FETCH FIRST 1 ROWS ONLY
            """;

    static final String INSERT_SEMESTER_SQL = """
            INSERT INTO semesters (semester_number, academic_year, term)
            VALUES (?, ?, ?)
            """;

    static final String UPDATE_SEMESTER_SQL = """
            UPDATE semesters
            SET semester_number = ?,
                academic_year = ?,
                term = ?
            WHERE semester_id = ?
            """;

    static final String DELETE_SEMESTER_SQL = """
            DELETE FROM semesters
            WHERE semester_id = ?
            """;

    public SemesterDao() {
    }

    public Optional<Semester> findById(Long semesterId) throws SQLException {
        return findById(DatabaseConnection::getConnection, semesterId);
    }

    Optional<Semester> findById(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long semesterId)
            throws SQLException {
        if (semesterId == null || semesterId <= 0) {
            return Optional.empty();
        }
        try (Connection db = connectionSupplier.get()) {
            return findById(db, semesterId);
        }
    }

    Optional<Semester> findById(Connection db, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, semesterId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public List<Semester> findAll() throws SQLException {
        return findAll(DatabaseConnection::getConnection);
    }

    List<Semester> findAll(JdbcTransactionSupport.ConnectionSupplier connectionSupplier) throws SQLException {
        List<Semester> semesters = new ArrayList<>();
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(FIND_ALL_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                semesters.add(mapRow(rows));
            }
        }
        return List.copyOf(semesters);
    }

    public Semester create(SemesterRequest request) throws SQLException {
        return create(DatabaseConnection::getConnection, request);
    }

    Semester create(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, SemesterRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Semester request is required.");
        int semesterNumber = AcademicTermPolicy.validateSemesterNumber(request.semesterNumber());
        String academicYear = AcademicTermPolicy.validateAcademicYear(request.academicYear());
        String term = AcademicTermPolicy.validateTermForSemester(semesterNumber, request.term());

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            if (compositeExists(conn, semesterNumber, academicYear, term)) {
                throw new ConflictException(
                    "A semester with the same number, academic year, and term already exists."
                );
            }

            long generatedId = insertSemester(conn, semesterNumber, academicYear, term);

            Semester created = findById(conn, generatedId)
                .orElseThrow(() -> new SQLException(
                    "Created semester record could not be retrieved before commit."
                ));

            if (!Objects.equals(created.semesterId(), generatedId)) {
                throw new SQLException("Retrieved semester record ID does not match generated semester_id.");
            }
            return created;
        });
    }

    public Semester update(Long semesterId, SemesterRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, semesterId, request);
    }

    Semester update(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            Long semesterId,
            SemesterRequest request) throws SQLException {
        Objects.requireNonNull(request, "Semester request is required.");
        if (semesterId == null || semesterId <= 0) {
            throw new ValidationException("A valid semester ID is required.");
        }
        int semesterNumber = AcademicTermPolicy.validateSemesterNumber(request.semesterNumber());
        String academicYear = AcademicTermPolicy.validateAcademicYear(request.academicYear());
        String term = AcademicTermPolicy.validateTermForSemester(semesterNumber, request.term());

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            Semester existing = lockSemesterForUpdate(conn, semesterId)
                .orElseThrow(() -> new ResourceNotFoundException("Semester record was not found."));

            boolean unchanged = Objects.equals(existing.semesterNumber(), semesterNumber)
                && Objects.equals(existing.academicYear(), academicYear)
                && Objects.equals(
                    existing.term() == null ? null : existing.term().strip().toUpperCase(Locale.ROOT),
                    term
                );
            if (unchanged) {
                return existing;
            }

            // Proposed application-level history-preservation policy:
            // reject edits to semesters already referenced by enrollment history.
            if (hasReferencingEnrollments(conn, semesterId)) {
                throw new ConflictException(REFERENCED_SEMESTER_UPDATE_CONFLICT_MESSAGE);
            }

            if (compositeExistsForOther(conn, semesterNumber, academicYear, term, semesterId)) {
                throw new ConflictException(
                    "A semester with the same number, academic year, and term already exists."
                );
            }

            updateSemesterRow(conn, semesterId, semesterNumber, academicYear, term);

            Semester updated = findById(conn, semesterId)
                .orElseThrow(() -> new SQLException(
                    "Updated semester record could not be retrieved before commit."
                ));

            if (!Objects.equals(updated.semesterId(), semesterId)
                    || !Objects.equals(semesterNumber, updated.semesterNumber())
                    || !Objects.equals(academicYear, updated.academicYear())
                    || !Objects.equals(term, updated.term())) {
                throw new SQLException("Retrieved semester record does not match updated values.");
            }
            return updated;
        });
    }

    public void deleteById(Long semesterId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, semesterId);
    }

    void deleteById(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long semesterId)
            throws SQLException {
        if (semesterId == null || semesterId <= 0) {
            throw new ValidationException("A valid semester ID is required.");
        }

        JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            if (lockSemesterForUpdate(conn, semesterId).isEmpty()) {
                throw new ResourceNotFoundException("Semester record was not found.");
            }
            if (hasReferencingEnrollments(conn, semesterId)) {
                throw new ConflictException(REFERENCED_SEMESTER_DELETE_CONFLICT_MESSAGE);
            }

            deleteSemesterRow(conn, semesterId);

            if (findById(conn, semesterId).isPresent()) {
                throw new SQLException("Deleted semester record is still present before commit.");
            }
            return null;
        });
    }

    static Semester mapRow(ResultSet row) throws SQLException {
        long rawId = row.getLong("semester_id");
        if (row.wasNull() || rawId <= 0) {
            throw new SQLException("Encountered missing or invalid semester_id in semesters table.");
        }
        int rawNumber = row.getInt("semester_number");
        if (row.wasNull()) {
            throw new SQLException("Encountered null semester_number in semesters table.");
        }
        return new Semester(
            rawId,
            rawNumber,
            row.getString("academic_year"),
            row.getString("term")
        );
    }

    private static Optional<Semester> lockSemesterForUpdate(Connection db, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_SEMESTER_FOR_UPDATE_SQL)) {
            stmt.setLong(1, semesterId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    private static boolean compositeExists(Connection db, int semesterNumber, String academicYear, String term)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_COMPOSITE_SQL)) {
            stmt.setInt(1, semesterNumber);
            stmt.setString(2, academicYear);
            stmt.setString(3, term);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean compositeExistsForOther(
            Connection db, int semesterNumber, String academicYear, String term, long currentSemesterId)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_COMPOSITE_FOR_OTHER_SQL)) {
            stmt.setInt(1, semesterNumber);
            stmt.setString(2, academicYear);
            stmt.setString(3, term);
            stmt.setLong(4, currentSemesterId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean hasReferencingEnrollments(Connection db, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_REFERENCING_ENROLLMENT_SQL)) {
            stmt.setLong(1, semesterId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static long insertSemester(Connection db, int semesterNumber, String academicYear, String term)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_SEMESTER_SQL, new String[]{"semester_id"})) {
            stmt.setInt(1, semesterNumber);
            stmt.setString(2, academicYear);
            stmt.setString(3, term);

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted semester row, but got " + insertedRows + ".");
            }

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated semester_id.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull() || id <= 0) {
                    throw new SQLException("Generated semester_id is missing or invalid.");
                }
                return id;
            }
        }
    }

    private static void updateSemesterRow(
            Connection db, long semesterId, int semesterNumber, String academicYear, String term)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(UPDATE_SEMESTER_SQL)) {
            stmt.setInt(1, semesterNumber);
            stmt.setString(2, academicYear);
            stmt.setString(3, term);
            stmt.setLong(4, semesterId);

            int updatedRows = stmt.executeUpdate();
            if (updatedRows != 1) {
                throw new SQLException("Expected 1 updated semester row, but got " + updatedRows + ".");
            }
        }
    }

    private static void deleteSemesterRow(Connection db, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(DELETE_SEMESTER_SQL)) {
            stmt.setLong(1, semesterId);
            int deletedRows = stmt.executeUpdate();
            if (deletedRows != 1) {
                throw new SQLException("Expected 1 deleted semester row, but got " + deletedRows + ".");
            }
        }
    }

    private static int requireValidSemesterNumber(Integer semesterNumber) {
        if (semesterNumber == null || semesterNumber < 1 || semesterNumber > 8) {
            throw new ValidationException("Semester number must be between 1 and 8.");
        }
        return semesterNumber;
    }

    private static String requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(label + " is required.");
        }
        return value.strip();
    }
}
