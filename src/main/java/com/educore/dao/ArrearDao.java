package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.ArrearClearRequest;
import com.educore.model.ArrearCreateRequest;
import com.educore.model.StudentArrear;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class ArrearDao {

    private static final String BASE_SELECT = """
            SELECT sa.arrear_id,
                   sa.enrollment_id,
                   e.student_id,
                   s.register_number,
                   s.student_name,
                   s.department_id,
                   d.department_code,
                   sec.section_name,
                   b.admission_year,
                   b.graduation_year,
                   t.semester_number,
                   t.academic_year,
                   t.term,
                   sa.department_subject_id,
                   ds.subject_id,
                   sub.subject_code,
                   sub.subject_name,
                   sa.arrear_status,
                   sa.reported_date,
                   sa.cleared_date,
                   sa.reported_by,
                   ur.username AS reported_by_username,
                   sa.cleared_by,
                   uc.username AS cleared_by_username,
                   sa.remarks
            FROM student_arrears sa
            JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
            JOIN students s ON s.student_id = e.student_id
            JOIN departments d ON d.department_id = s.department_id
            LEFT JOIN sections sec ON sec.section_id = s.section_id
            LEFT JOIN batches b ON b.batch_id = sec.batch_id
            JOIN semesters t ON t.semester_id = e.semester_id
            JOIN department_subjects ds ON ds.department_subject_id = sa.department_subject_id
            JOIN subjects sub ON sub.subject_id = ds.subject_id
            JOIN users ur ON ur.user_id = sa.reported_by
            LEFT JOIN users uc ON uc.user_id = sa.cleared_by
            """;

    private static final String FIND_BY_ID_SQL = BASE_SELECT + "WHERE sa.arrear_id = ?";

    private static final String FIND_ENROLLMENT_CONTEXT_SQL = """
            SELECT e.enrollment_id, e.student_id, s.department_id, t.semester_number
            FROM enrollments e
            JOIN students s ON s.student_id = e.student_id
            JOIN semesters t ON t.semester_id = e.semester_id
            WHERE e.enrollment_id = ?
            """;

    private static final String LOCK_STUDENT_SQL = """
            SELECT student_id FROM students WHERE student_id = ? FOR UPDATE
            """;

    private static final String FIND_DEPT_SUBJECT_SQL = """
            SELECT department_id, semester_number, status
            FROM department_subjects
            WHERE department_subject_id = ?
            """;

    private static final String EXISTS_DUP_ARREAR_SQL = """
            SELECT 1 FROM student_arrears
            WHERE enrollment_id = ? AND department_subject_id = ?
            """;

    private static final String INSERT_ARREAR_SQL = """
            INSERT INTO student_arrears (
                enrollment_id, department_subject_id, arrear_status,
                reported_date, reported_by, remarks
            )
            VALUES (?, ?, 'PENDING', ?, ?, ?)
            """;

    private static final String LOCK_ARREAR_WITH_STUDENT_SQL = """
            SELECT sa.arrear_id, e.student_id, sa.arrear_status, sa.reported_date
            FROM student_arrears sa
            JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
            WHERE sa.arrear_id = ?
            """;

    private static final String CLEAR_ARREAR_SQL = """
            UPDATE student_arrears
            SET arrear_status = 'CLEARED',
                cleared_date = ?,
                cleared_by = ?,
                remarks = COALESCE(?, remarks)
            WHERE arrear_id = ?
            """;

    private static final String INSERT_AUDIT_SQL = """
            INSERT INTO audit_log (user_id, action_type, table_name, record_id)
            VALUES (?, ?, 'STUDENT_ARREARS', ?)
            """;

    public ArrearDao() {
    }

    public Optional<StudentArrear> findById(Long arrearId) throws SQLException {
        return findById(DatabaseConnection::getConnection, arrearId);
    }

    Optional<StudentArrear> findById(JdbcTransactionSupport.ConnectionSupplier supplier, Long arrearId)
            throws SQLException {
        if (arrearId == null || arrearId <= 0) {
            return Optional.empty();
        }
        try (Connection db = supplier.get()) {
            return findById(db, arrearId);
        }
    }

    Optional<StudentArrear> findById(Connection db, long arrearId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, arrearId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
            }
        }
    }

    public List<StudentArrear> search(
            Long studentId,
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer semesterNumber,
            Long subjectId,
            String arrearStatus) throws SQLException {
        return search(
            DatabaseConnection::getConnection,
            studentId, departmentId, batchId, sectionId, semesterNumber, subjectId, arrearStatus
        );
    }

    List<StudentArrear> search(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            Long studentId,
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer semesterNumber,
            Long subjectId,
            String arrearStatus) throws SQLException {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<String> conds = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (studentId != null) {
            conds.add("e.student_id = ?");
            params.add(studentId);
        }
        if (departmentId != null) {
            conds.add("s.department_id = ?");
            params.add(departmentId);
        }
        if (batchId != null) {
            conds.add("sec.batch_id = ?");
            params.add(batchId);
        }
        if (sectionId != null) {
            conds.add("s.section_id = ?");
            params.add(sectionId);
        }
        if (semesterNumber != null) {
            conds.add("t.semester_number = ?");
            params.add(semesterNumber);
        }
        if (subjectId != null) {
            conds.add("ds.subject_id = ?");
            params.add(subjectId);
        }
        if (arrearStatus != null && !arrearStatus.isBlank()) {
            conds.add("sa.arrear_status = ?");
            params.add(arrearStatus.strip().toUpperCase(Locale.ROOT));
        }

        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append("ORDER BY sa.arrear_status DESC, sa.reported_date DESC, sa.arrear_id DESC");

        List<StudentArrear> results = new ArrayList<>();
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

    public StudentArrear create(ArrearCreateRequest request, Long reportedByUserId) throws SQLException {
        return create(DatabaseConnection::getConnection, request, reportedByUserId);
    }

    StudentArrear create(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            ArrearCreateRequest request,
            Long reportedByUserId) throws SQLException {
        Objects.requireNonNull(request, "Arrear creation request is required.");
        if (request.enrollmentId() == null || request.enrollmentId() <= 0) {
            throw new ValidationException("A valid enrollment ID is required.");
        }
        if (request.departmentSubjectId() == null || request.departmentSubjectId() <= 0) {
            throw new ValidationException("A valid department subject mapping is required.");
        }
        if (reportedByUserId == null || reportedByUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }
        LocalDate reportedDate = request.reportedDate() == null ? LocalDate.now() : request.reportedDate();
        if (reportedDate.isAfter(LocalDate.now())) {
            throw new ValidationException("Reported date cannot be in the future.");
        }
        String remarks = (request.remarks() == null || request.remarks().isBlank()) ? null : request.remarks().strip();

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            EnrollmentContext enr = findEnrollmentContext(conn, request.enrollmentId())
                .orElseThrow(() -> new ResourceNotFoundException("Enrollment record was not found."));

            // Consistent student-level lock order shared with promotion & graduation
            lockStudent(conn, enr.studentId());

            DeptSubjectContext ds = findDeptSubjectContext(conn, request.departmentSubjectId())
                .orElseThrow(() -> new ResourceNotFoundException("Department subject mapping was not found."));

            if (!"ACTIVE".equalsIgnoreCase(ds.status())) {
                throw new ValidationException("Cannot record an arrear against an inactive curriculum mapping.");
            }
            if (ds.departmentId() != enr.departmentId()) {
                throw new ValidationException("Selected subject does not belong to the student's department.");
            }
            if (ds.semesterNumber() != enr.semesterNumber()) {
                throw new ValidationException(
                    "Selected subject belongs to Semester " + ds.semesterNumber()
                    + ", which does not match enrollment Semester " + enr.semesterNumber() + "."
                );
            }
            if (existsDuplicate(conn, request.enrollmentId(), request.departmentSubjectId())) {
                throw new ConflictException("An arrear for this enrollment and subject already exists.");
            }

            long arrearId = insertArrear(
                conn, request.enrollmentId(), request.departmentSubjectId(), reportedDate, reportedByUserId, remarks
            );
            insertAudit(conn, reportedByUserId, "ARREAR_CREATE", arrearId);

            return findById(conn, arrearId)
                .orElseThrow(() -> new SQLException("Created arrear record could not be retrieved before commit."));
        });
    }

    public StudentArrear clear(ArrearClearRequest request, Long clearedByUserId) throws SQLException {
        return clear(DatabaseConnection::getConnection, request, clearedByUserId);
    }

    StudentArrear clear(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            ArrearClearRequest request,
            Long clearedByUserId) throws SQLException {
        Objects.requireNonNull(request, "Arrear clear request is required.");
        if (request.arrearId() == null || request.arrearId() <= 0) {
            throw new ValidationException("A valid arrear ID is required.");
        }
        if (clearedByUserId == null || clearedByUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }
        LocalDate clearedDate = request.clearedDate() == null ? LocalDate.now() : request.clearedDate();
        if (clearedDate.isAfter(LocalDate.now())) {
            throw new ValidationException("Clearance date cannot be in the future.");
        }
        String remarks = (request.remarks() == null || request.remarks().isBlank()) ? null : request.remarks().strip();

        return JdbcTransactionSupport.executeInNewTransaction(supplier, conn -> {
            ArrearContext ctx = findArrearContext(conn, request.arrearId())
                .orElseThrow(() -> new ResourceNotFoundException("Arrear record was not found."));

            // Acquire consistent student-level row lock first
            lockStudent(conn, ctx.studentId());

            // Re-read arrear state after locking student to prevent races
            ArrearContext lockedCtx = findArrearContext(conn, request.arrearId())
                .orElseThrow(() -> new ResourceNotFoundException("Arrear record was not found."));

            if ("CLEARED".equalsIgnoreCase(lockedCtx.status())) {
                throw new ConflictException("This arrear has already been cleared.");
            }
            if (clearedDate.isBefore(lockedCtx.reportedDate())) {
                throw new ValidationException("Clearance date cannot be earlier than reported date (" + lockedCtx.reportedDate() + ").");
            }

            try (PreparedStatement stmt = conn.prepareStatement(CLEAR_ARREAR_SQL)) {
                stmt.setDate(1, Date.valueOf(clearedDate));
                stmt.setLong(2, clearedByUserId);
                if (remarks == null) {
                    stmt.setNull(3, Types.VARCHAR);
                } else {
                    stmt.setString(3, remarks);
                }
                stmt.setLong(4, request.arrearId());
                if (stmt.executeUpdate() != 1) {
                    throw new SQLException("Expected 1 cleared arrear row.");
                }
            }
            insertAudit(conn, clearedByUserId, "ARREAR_CLEAR", request.arrearId());

            return findById(conn, request.arrearId())
                .orElseThrow(() -> new SQLException("Cleared arrear record could not be retrieved before commit."));
        });
    }

    private static void lockStudent(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_STUDENT_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    throw new ResourceNotFoundException("Student record was not found.");
                }
            }
        }
    }

    private static Optional<EnrollmentContext> findEnrollmentContext(Connection db, long enrollmentId)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_ENROLLMENT_CONTEXT_SQL)) {
            stmt.setLong(1, enrollmentId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new EnrollmentContext(
                    rs.getLong("enrollment_id"),
                    rs.getLong("student_id"),
                    rs.getLong("department_id"),
                    rs.getInt("semester_number")
                ));
            }
        }
    }

    private static Optional<DeptSubjectContext> findDeptSubjectContext(Connection db, long dsId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_DEPT_SUBJECT_SQL)) {
            stmt.setLong(1, dsId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new DeptSubjectContext(
                    rs.getLong("department_id"),
                    rs.getInt("semester_number"),
                    rs.getString("status")
                ));
            }
        }
    }

    private static Optional<ArrearContext> findArrearContext(Connection db, long arrearId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_ARREAR_WITH_STUDENT_SQL)) {
            stmt.setLong(1, arrearId);
            try (ResultSet rs = stmt.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                Date rep = rs.getDate("reported_date");
                return Optional.of(new ArrearContext(
                    rs.getLong("arrear_id"),
                    rs.getLong("student_id"),
                    rs.getString("arrear_status"),
                    rep == null ? LocalDate.now() : rep.toLocalDate()
                ));
            }
        }
    }

    private static boolean existsDuplicate(Connection db, long enrollmentId, long dsId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_DUP_ARREAR_SQL)) {
            stmt.setLong(1, enrollmentId);
            stmt.setLong(2, dsId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static long insertArrear(
            Connection db, long enrollmentId, long dsId, LocalDate reportedDate, long reportedBy, String remarks)
            throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_ARREAR_SQL, new String[]{"arrear_id"})) {
            stmt.setLong(1, enrollmentId);
            stmt.setLong(2, dsId);
            stmt.setDate(3, Date.valueOf(reportedDate));
            stmt.setLong(4, reportedBy);
            if (remarks == null) {
                stmt.setNull(5, Types.VARCHAR);
            } else {
                stmt.setString(5, remarks);
            }
            if (stmt.executeUpdate() != 1) {
                throw new SQLException("Expected 1 inserted student_arrears row.");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated arrear_id.");
                }
                return keys.getLong(1);
            }
        }
    }

    private static void insertAudit(Connection db, long userId, String actionType, long recordId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_AUDIT_SQL)) {
            stmt.setLong(1, userId);
            stmt.setString(2, actionType);
            stmt.setLong(3, recordId);
            stmt.executeUpdate();
        }
    }

    static StudentArrear mapRow(ResultSet row) throws SQLException {
        int rawAdm = row.getInt("admission_year");
        Integer admYear = row.wasNull() ? null : rawAdm;
        int rawGrad = row.getInt("graduation_year");
        Integer gradYear = row.wasNull() ? null : rawGrad;
        Date rawRep = row.getDate("reported_date");
        Date rawClr = row.getDate("cleared_date");
        long rawClrBy = row.getLong("cleared_by");
        Long clearedBy = row.wasNull() ? null : rawClrBy;

        return new StudentArrear(
            row.getLong("arrear_id"),
            row.getLong("enrollment_id"),
            row.getLong("student_id"),
            row.getString("register_number"),
            row.getString("student_name"),
            row.getLong("department_id"),
            row.getString("department_code"),
            row.getString("section_name"),
            admYear,
            gradYear,
            row.getInt("semester_number"),
            row.getString("academic_year"),
            row.getString("term"),
            row.getLong("department_subject_id"),
            row.getLong("subject_id"),
            row.getString("subject_code"),
            row.getString("subject_name"),
            row.getString("arrear_status"),
            rawRep == null ? null : rawRep.toLocalDate(),
            rawClr == null ? null : rawClr.toLocalDate(),
            row.getLong("reported_by"),
            row.getString("reported_by_username"),
            clearedBy,
            row.getString("cleared_by_username"),
            row.getString("remarks")
        );
    }

    private record EnrollmentContext(long enrollmentId, long studentId, long departmentId, int semesterNumber) {}
    private record DeptSubjectContext(long departmentId, int semesterNumber, String status) {}
    private record ArrearContext(long arrearId, long studentId, String status, LocalDate reportedDate) {}
}
