package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.EnrollmentStatus;
import com.educore.model.StudentStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class EnrollmentDao {

    public static final String INACTIVE_STUDENT_ENROLLMENT_CONFLICT =
        "Inactive students cannot be enrolled.";

    public static final String DUPLICATE_SEMESTER_ENROLLMENT_CONFLICT =
        "Student is already enrolled in the selected semester.";

    public static final String EXISTING_ACTIVE_ENROLLMENT_CONFLICT =
        "Student already has an active enrollment. Use semester promotion instead.";

    public static final String PRIOR_HISTORY_ENROLLMENT_CONFLICT =
        "Student already has prior enrollment history. Initial enrollment is only allowed for students without existing enrollment records.";

    private static final String BASE_SELECT = """
            SELECT e.enrollment_id,
                   e.student_id,
                   e.semester_id,
                   e.enrollment_date,
                   e.status,
                   sem.semester_number,
                   sem.academic_year,
                   sem.term
            FROM enrollments e
            INNER JOIN semesters sem ON sem.semester_id = e.semester_id
            """;

    static final String FIND_BY_ID_SQL = BASE_SELECT + "WHERE e.enrollment_id = ?";

    static final String FIND_ACTIVE_BY_STUDENT_ID_SQL =
        BASE_SELECT + "WHERE e.student_id = ? AND e.status = 'ACTIVE'";

    static final String FIND_HISTORY_BY_STUDENT_ID_SQL =
        BASE_SELECT + "WHERE e.student_id = ? ORDER BY e.enrollment_date DESC, e.enrollment_id DESC";

    static final String LOCK_STUDENT_STATUS_FOR_UPDATE_SQL = """
            SELECT status
            FROM students
            WHERE student_id = ?
            FOR UPDATE
            """;

    static final String LOCK_SEMESTER_FOR_UPDATE_SQL = """
            SELECT semester_id
            FROM semesters
            WHERE semester_id = ?
            FOR UPDATE
            """;

    static final String EXISTS_STUDENT_SEMESTER_SQL = """
            SELECT 1
            FROM enrollments
            WHERE student_id = ?
              AND semester_id = ?
            """;

    static final String EXISTS_ACTIVE_ENROLLMENT_SQL = """
            SELECT 1
            FROM enrollments
            WHERE student_id = ?
              AND status = 'ACTIVE'
            FETCH FIRST 1 ROWS ONLY
            """;

    static final String EXISTS_ANY_ENROLLMENT_SQL = """
            SELECT 1
            FROM enrollments
            WHERE student_id = ?
            FETCH FIRST 1 ROWS ONLY
            """;

    static final String INSERT_ACTIVE_ENROLLMENT_SQL = """
            INSERT INTO enrollments (student_id, semester_id, status)
            VALUES (?, ?, ?)
            """;

    public EnrollmentDao() {
    }

    public Optional<Enrollment> findById(Long enrollmentId) throws SQLException {
        return findById(DatabaseConnection::getConnection, enrollmentId);
    }

    Optional<Enrollment> findById(JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long enrollmentId)
            throws SQLException {
        if (enrollmentId == null || enrollmentId <= 0) {
            return Optional.empty();
        }
        try (Connection db = connectionSupplier.get()) {
            return findById(db, enrollmentId);
        }
    }

    Optional<Enrollment> findById(Connection db, long enrollmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, enrollmentId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public Optional<Enrollment> findActiveByStudentId(Long studentId) throws SQLException {
        return findActiveByStudentId(DatabaseConnection::getConnection, studentId);
    }

    Optional<Enrollment> findActiveByStudentId(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            return Optional.empty();
        }
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(FIND_ACTIVE_BY_STUDENT_ID_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public List<Enrollment> findHistoryByStudentId(Long studentId) throws SQLException {
        return findHistoryByStudentId(DatabaseConnection::getConnection, studentId);
    }

    List<Enrollment> findHistoryByStudentId(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            return List.of();
        }
        List<Enrollment> history = new ArrayList<>();
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(FIND_HISTORY_BY_STUDENT_ID_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet rows = stmt.executeQuery()) {
                while (rows.next()) {
                    history.add(mapRow(rows));
                }
            }
        }
        return List.copyOf(history);
    }

    public Enrollment createActive(EnrollmentCreateRequest request) throws SQLException {
        return createActive(DatabaseConnection::getConnection, request);
    }

    Enrollment createActive(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier, EnrollmentCreateRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Enrollment request is required.");
        Long studentId = request.studentId();
        Long semesterId = request.semesterId();
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        if (semesterId == null || semesterId <= 0) {
            throw new ValidationException("A valid semester ID is required.");
        }

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            // Consistent lock order: student row FIRST, then target semester row.
            StudentStatus studentStatus = lockStudentStatusForUpdate(conn, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record was not found."));
            if (studentStatus != StudentStatus.ACTIVE) {
                throw new ConflictException(INACTIVE_STUDENT_ENROLLMENT_CONFLICT);
            }

            if (!lockSemesterForUpdate(conn, semesterId)) {
                throw new ResourceNotFoundException("Semester record was not found.");
            }

            if (studentSemesterExists(conn, studentId, semesterId)) {
                throw new ConflictException(DUPLICATE_SEMESTER_ENROLLMENT_CONFLICT);
            }
            if (activeEnrollmentExists(conn, studentId)) {
                throw new ConflictException(EXISTING_ACTIVE_ENROLLMENT_CONFLICT);
            }
            // Proposed Release 1 application policy: initial enrollment requires no prior enrollment history.
            if (anyEnrollmentExists(conn, studentId)) {
                throw new ConflictException(PRIOR_HISTORY_ENROLLMENT_CONFLICT);
            }

            long generatedId = insertActiveEnrollment(conn, studentId, semesterId);

            Enrollment created = findById(conn, generatedId)
                .orElseThrow(() -> new SQLException(
                    "Created enrollment record could not be retrieved before commit."
                ));

            if (!Objects.equals(created.enrollmentId(), generatedId)
                    || !Objects.equals(created.studentId(), studentId)
                    || !Objects.equals(created.semesterId(), semesterId)
                    || created.status() != EnrollmentStatus.ACTIVE
                    || created.enrollmentDate() == null) {
                throw new SQLException("Retrieved enrollment record does not match created values.");
            }
            return created;
        });
    }

    static Enrollment mapRow(ResultSet row) throws SQLException {
        long rawEnrollmentId = row.getLong("enrollment_id");
        if (row.wasNull() || rawEnrollmentId <= 0) {
            throw new SQLException("Encountered missing or invalid enrollment_id in enrollments table.");
        }
        long rawStudentId = row.getLong("student_id");
        if (row.wasNull() || rawStudentId <= 0) {
            throw new SQLException("Encountered missing or invalid student_id in enrollments table.");
        }
        long rawSemesterId = row.getLong("semester_id");
        if (row.wasNull() || rawSemesterId <= 0) {
            throw new SQLException("Encountered missing or invalid semester_id in enrollments table.");
        }
        Timestamp rawTimestamp = row.getTimestamp("enrollment_date");
        LocalDateTime enrollmentDate = rawTimestamp == null ? null : rawTimestamp.toLocalDateTime();
        EnrollmentStatus status = EnrollmentStatus.fromDatabaseValue(row.getString("status"));

        int rawSemesterNumber = row.getInt("semester_number");
        if (row.wasNull()) {
            throw new SQLException("Encountered null semester_number in joined semesters row.");
        }

        return new Enrollment(
            rawEnrollmentId,
            rawStudentId,
            rawSemesterId,
            enrollmentDate,
            status,
            rawSemesterNumber,
            row.getString("academic_year"),
            row.getString("term")
        );
    }

    private static Optional<StudentStatus> lockStudentStatusForUpdate(Connection db, long studentId)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_STUDENT_STATUS_FOR_UPDATE_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(StudentStatus.fromDatabaseValue(row.getString("status")));
            }
        }
    }

    private static boolean lockSemesterForUpdate(Connection db, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_SEMESTER_FOR_UPDATE_SQL)) {
            stmt.setLong(1, semesterId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean studentSemesterExists(Connection db, long studentId, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_STUDENT_SEMESTER_SQL)) {
            stmt.setLong(1, studentId);
            stmt.setLong(2, semesterId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean activeEnrollmentExists(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_ACTIVE_ENROLLMENT_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean anyEnrollmentExists(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_ANY_ENROLLMENT_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static long insertActiveEnrollment(Connection db, long studentId, long semesterId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_ACTIVE_ENROLLMENT_SQL, new String[]{"enrollment_id"})) {
            stmt.setLong(1, studentId);
            stmt.setLong(2, semesterId);
            stmt.setString(3, EnrollmentStatus.ACTIVE.name());

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted enrollment row, but got " + insertedRows + ".");
            }

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated enrollment_id.");
                }
                long id = keys.getLong(1);
                if (keys.wasNull() || id <= 0) {
                    throw new SQLException("Generated enrollment_id is missing or invalid.");
                }
                return id;
            }
        }
    }
}
