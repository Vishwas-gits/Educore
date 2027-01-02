package com.educore;

import com.educore.dao.PromotionTargetSql;
import com.educore.dao.SectionDao;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentStatus;
import com.educore.model.StudentUpdateRequest;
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

public class StudentDao {

    private static final StudentDao DEFAULT_INSTANCE = new StudentDao();

    private static final String BASE_SELECT = """
            SELECT s.student_id,
                   s.register_number,
                   s.student_name,
                   s.email,
                   s.phone,
                   s.date_of_birth,
                   s.department_id,
                   d.department_code,
                   d.department_name,
                   s.status,
                   t.semester_number,
                   s.section_id,
                   sec.section_name,
                   sec.batch_id,
                   b.admission_year,
                   b.graduation_year,
                   t.academic_year,
                   t.term,
                   CASE WHEN\s""" + PromotionTargetSql.EXISTS + """
                       THEN 1 ELSE 0 END AS target_available,
                   NVL(ar.pending_arrear_count, 0) AS pending_arrear_count
            FROM students s
            JOIN departments d ON d.department_id = s.department_id
            LEFT JOIN sections sec ON sec.section_id = s.section_id
            LEFT JOIN batches b ON b.batch_id = sec.batch_id
            LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
            LEFT JOIN semesters t ON t.semester_id = e.semester_id
            LEFT JOIN (
                SELECT e2.student_id,
                       COUNT(CASE WHEN sa.arrear_status = 'PENDING' THEN sa.arrear_id END) AS pending_arrear_count
                FROM student_arrears sa
                JOIN enrollments e2 ON e2.enrollment_id = sa.enrollment_id
                GROUP BY e2.student_id
            ) ar ON ar.student_id = s.student_id
            """;

    private static final String FIND_BY_ID_SQL = BASE_SELECT + "WHERE s.student_id = ?";

    private static final String EXISTS_DEPARTMENT_SQL = """
            SELECT 1
            FROM departments
            WHERE department_id = ?
            """;

    private static final String EXISTS_REGISTER_NUMBER_SQL = """
            SELECT 1
            FROM students
            WHERE UPPER(register_number) = ?
            """;

    private static final String EXISTS_EMAIL_SQL = """
            SELECT 1
            FROM students
            WHERE LOWER(email) = ?
            """;

    private static final String EXISTS_EMAIL_FOR_OTHER_STUDENT_SQL = """
            SELECT 1
            FROM students
            WHERE LOWER(email) = ?
              AND student_id <> ?
            """;

    public static final String ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE =
        "This student has academic history and cannot be permanently deleted. You can deactivate the student.";

    static final String LOCK_STUDENT_FOR_UPDATE_SQL = """
            SELECT student_id
            FROM students
            WHERE student_id = ?
            FOR UPDATE
            """;

    static final String LOCK_STUDENT_STATUS_FOR_UPDATE_SQL = """
            SELECT status
            FROM students
            WHERE student_id = ?
            FOR UPDATE
            """;

    static final String HAS_ANY_ENROLLMENT_SQL = """
            SELECT 1
            FROM enrollments
            WHERE student_id = ?
            FETCH FIRST 1 ROWS ONLY
            """;

    static final String DELETE_STUDENT_SQL = """
            DELETE FROM students
            WHERE student_id = ?
            """;

    static final String DEACTIVATE_STUDENT_SQL = """
            UPDATE students
            SET status = ?
            WHERE student_id = ?
            """;

    private static final String INSERT_STUDENT_SQL = """
            INSERT INTO students (
                register_number,
                student_name,
                email,
                phone,
                date_of_birth,
                department_id
            )
            VALUES (?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_STUDENT_WITH_SECTION_SQL = """
            INSERT INTO students (
                register_number,
                student_name,
                email,
                phone,
                date_of_birth,
                department_id,
                section_id
            )
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

    static final String UPDATE_STUDENT_SQL = """
            UPDATE students
            SET student_name = ?,
                email = ?,
                phone = ?,
                date_of_birth = ?,
                department_id = ?
            WHERE student_id = ?
            """;

    public StudentDao() {
    }

    public static String lookup(String register) throws SQLException {
        if (register == null || register.isBlank()) {
            return "No student found";
        }
        String normalized = register.strip().toUpperCase(Locale.ROOT);
        Optional<Student> student = DEFAULT_INSTANCE.findByRegisterNumber(normalized);
        return formatLookup(student);
    }

    public Optional<Student> findById(Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            return Optional.empty();
        }
        return findById(DatabaseConnection::getConnection, studentId);
    }

    Optional<Student> findById(ConnectionSupplier connectionSupplier, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            return Optional.empty();
        }
        try (Connection db = connectionSupplier.get()) {
            return findById(db, studentId);
        }
    }

    Optional<Student> findById(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(FIND_BY_ID_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public Student create(StudentCreateRequest request) throws SQLException {
        Objects.requireNonNull(request, "Student creation request is required.");
        return create(DatabaseConnection::getConnection, request);
    }

    Student create(ConnectionSupplier connectionSupplier, StudentCreateRequest request) throws SQLException {
        Objects.requireNonNull(request, "Student creation request is required.");
        try (Connection db = connectionSupplier.get()) {
            return create(db, request);
        }
    }

    Student create(Connection db, StudentCreateRequest request) throws SQLException {
        Objects.requireNonNull(request, "Student creation request is required.");

        String registerNumber = requireNonBlank(request.registerNumber(), "Register number")
            .toUpperCase(Locale.ROOT);
        String studentName = requireNonBlank(request.studentName(), "Student name");
        String email = requireNonBlank(request.email(), "Email").toLowerCase(Locale.ROOT);
        String phone = (request.phone() == null || request.phone().isBlank()) ? null : request.phone().strip();
        LocalDate dateOfBirth = request.dateOfBirth();
        Long departmentId = request.departmentId();
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department is required.");
        }
        Long sectionId = request.sectionId();
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section assignment is required for new student registration.");
        }
        Long batchId = request.batchId();
        if (batchId != null && batchId <= 0) {
            throw new ValidationException("A valid admission batch is required.");
        }

        return executeInTransaction(db, conn -> {
            if (!departmentExists(conn, departmentId)) {
                throw new ValidationException("Selected department does not exist.");
            }
            SectionDao.LockedSection locked = SectionDao.lockSection(conn, sectionId)
                .orElseThrow(() -> new ValidationException("Selected section does not exist."));
            if (!"ACTIVE".equalsIgnoreCase(locked.status())) {
                throw new ConflictException("Selected section is inactive and cannot accept students.");
            }
            if (locked.departmentId() != departmentId) {
                throw new ValidationException("Selected section does not belong to the chosen department.");
            }
            if (batchId != null && locked.batchId() != batchId) {
                throw new ValidationException("Selected section does not belong to the chosen admission batch.");
            }
            int occupied = SectionDao.countOccupied(conn, sectionId);
            if (occupied >= locked.capacity()) {
                throw new ConflictException(
                    "Selected section is full (" + occupied + "/" + locked.capacity() + " seats occupied)."
                );
            }
            if (registerNumberExists(conn, registerNumber)) {
                throw new ConflictException("Register number already exists.");
            }
            if (emailExists(conn, email)) {
                throw new ConflictException("Email address already exists.");
            }

            long generatedStudentId = insertStudentWithSection(
                conn, registerNumber, studentName, email, phone, dateOfBirth, departmentId, sectionId
            );

            Student created = findById(conn, generatedStudentId)
                .orElseThrow(() -> new SQLException(
                    "Created student record could not be retrieved before commit."
                ));

            if (created.studentId() == null || created.studentId() != generatedStudentId) {
                throw new SQLException("Retrieved student record ID does not match generated student_id.");
            }
            return created;
        });
    }

    public Student update(Long studentId, StudentUpdateRequest request) throws SQLException {
        return update(DatabaseConnection::getConnection, studentId, request);
    }

    Student update(ConnectionSupplier connectionSupplier, Long studentId, StudentUpdateRequest request)
            throws SQLException {
        Objects.requireNonNull(request, "Student update request is required.");
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        try (Connection db = connectionSupplier.get()) {
            return update(db, studentId, request);
        }
    }

    Student update(Connection db, Long studentId, StudentUpdateRequest request) throws SQLException {
        Objects.requireNonNull(request, "Student update request is required.");
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }

        String studentName = requireNonBlank(request.studentName(), "Student name");
        String email = requireNonBlank(request.email(), "Email").toLowerCase(Locale.ROOT);
        String phone = (request.phone() == null || request.phone().isBlank()) ? null : request.phone().strip();
        LocalDate dateOfBirth = request.dateOfBirth();
        Long departmentId = request.departmentId();
        if (departmentId == null || departmentId <= 0) {
            throw new ValidationException("A valid department is required.");
        }

        return executeInTransaction(db, conn -> {
            if (!lockStudentForUpdate(conn, studentId)) {
                throw new ResourceNotFoundException("Student record was not found.");
            }
            if (!departmentExists(conn, departmentId)) {
                throw new ValidationException("Selected department does not exist.");
            }
            if (emailExistsForOtherStudent(conn, email, studentId)) {
                throw new ConflictException("Email address already exists.");
            }

            updateStudentRow(conn, studentId, studentName, email, phone, dateOfBirth, departmentId);

            Student updated = findById(conn, studentId)
                .orElseThrow(() -> new SQLException(
                    "Updated student record could not be retrieved before commit."
                ));

            validateUpdatedStudent(updated, studentId, studentName, email, phone, dateOfBirth, departmentId);
            return updated;
        });
    }

    public void deleteById(Long studentId) throws SQLException {
        deleteById(DatabaseConnection::getConnection, studentId);
    }

    void deleteById(ConnectionSupplier connectionSupplier, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        try (Connection db = connectionSupplier.get()) {
            deleteById(db, studentId);
        }
    }

    void deleteById(Connection db, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }

        executeInTransaction(db, conn -> {
            if (!lockStudentForUpdate(conn, studentId)) {
                throw new ResourceNotFoundException("Student record was not found.");
            }
            if (hasAnyEnrollment(conn, studentId)) {
                throw new ConflictException(ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE);
            }

            deleteStudentRow(conn, studentId);

            if (findById(conn, studentId).isPresent()) {
                throw new SQLException("Deleted student record is still present before commit.");
            }
            return null;
        });
    }

    public Student deactivateById(Long studentId) throws SQLException {
        return deactivateById(DatabaseConnection::getConnection, studentId);
    }

    /**
     * Administrator-controlled one-time permanent section assignment for legacy unassigned students.
     * Rejects students who already have a permanent section, inactive sections, full sections,
     * and department-section mismatches.
     */
    public Student assignSectionOnce(Long studentId, Long sectionId, Long adminUserId) throws SQLException {
        return assignSectionOnce(DatabaseConnection::getConnection, studentId, sectionId, adminUserId);
    }

    Student assignSectionOnce(
            ConnectionSupplier connectionSupplier, Long studentId, Long sectionId, Long adminUserId)
            throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        if (sectionId == null || sectionId <= 0) {
            throw new ValidationException("A valid section ID is required.");
        }
        try (Connection db = connectionSupplier.get()) {
            return executeInTransaction(db, conn -> {
                if (!lockStudentForUpdate(conn, studentId)) {
                    throw new ResourceNotFoundException("Student record was not found.");
                }
                Student existing = findById(conn, studentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Student record was not found."));
                if (existing.sectionId() != null) {
                    throw new ConflictException("Student already has a permanent section assignment and cannot be moved.");
                }
                SectionDao.LockedSection locked = SectionDao.lockSection(conn, sectionId)
                    .orElseThrow(() -> new ValidationException("Selected section does not exist."));
                if (!"ACTIVE".equalsIgnoreCase(locked.status())) {
                    throw new ConflictException("Selected section is inactive and cannot accept students.");
                }
                if (!Objects.equals(existing.departmentId(), locked.departmentId())) {
                    throw new ValidationException("Selected section does not belong to the student's department.");
                }
                // The enrollment trigger cannot validate rows that predate section assignment.
                try (PreparedStatement history = conn.prepareStatement("""
                        SELECT COUNT(*)
                        FROM enrollments e
                        JOIN semesters t ON t.semester_id = e.semester_id
                        CROSS JOIN batches b
                        WHERE e.student_id = ? AND b.batch_id = ?
                          AND TO_NUMBER(SUBSTR(t.academic_year, 1, 4))
                              <> b.admission_year + FLOOR((t.semester_number - 1) / 2)
                        """)) {
                    history.setLong(1, studentId);
                    history.setLong(2, locked.batchId());
                    try (ResultSet rows = history.executeQuery()) {
                        if (!rows.next() || rows.getLong(1) != 0) {
                            throw new ValidationException("Admission batch conflicts with existing semester history.");
                        }
                    }
                }
                int occupied = SectionDao.countOccupied(conn, sectionId);
                if (occupied >= locked.capacity()) {
                    throw new ConflictException(
                        "Selected section is full (" + occupied + "/" + locked.capacity() + " seats occupied)."
                    );
                }
                try (PreparedStatement stmt = conn.prepareStatement(
                        "UPDATE students SET section_id = ? WHERE student_id = ? AND section_id IS NULL")) {
                    stmt.setLong(1, sectionId);
                    stmt.setLong(2, studentId);
                    if (stmt.executeUpdate() != 1) {
                        throw new ConflictException("Student section could not be assigned (already assigned).");
                    }
                }
                if (adminUserId != null && adminUserId > 0) {
                    try (PreparedStatement aud = conn.prepareStatement(
                            "INSERT INTO audit_log (user_id, action_type, table_name, record_id) VALUES (?, 'SECTION_ASSIGN', 'STUDENTS', ?)")) {
                        aud.setLong(1, adminUserId);
                        aud.setLong(2, studentId);
                        aud.executeUpdate();
                    }
                }
                return findById(conn, studentId)
                    .orElseThrow(() -> new SQLException("Updated student could not be retrieved before commit."));
            });
        }
    }

    Student deactivateById(ConnectionSupplier connectionSupplier, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        try (Connection db = connectionSupplier.get()) {
            return deactivateById(db, studentId);
        }
    }

    Student deactivateById(Connection db, Long studentId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }

        return executeInTransaction(db, conn -> {
            StudentStatus currentStatus = lockStudentStatusForUpdate(conn, studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student record was not found."));

            if (currentStatus != StudentStatus.INACTIVE) {
                deactivateStudentRow(conn, studentId);
            }

            Student deactivated = findById(conn, studentId)
                .orElseThrow(() -> new SQLException(
                    "Deactivated student record could not be retrieved before commit."
                ));

            if (!Objects.equals(deactivated.studentId(), studentId)) {
                throw new SQLException(
                    "Retrieved student record ID does not match deactivated student_id."
                );
            }
            if (!StudentStatus.INACTIVE.name().equals(deactivated.status())) {
                throw new SQLException("Retrieved student record does not have INACTIVE status.");
            }
            return deactivated;
        });
    }

    public Optional<Student> findByRegisterNumber(String registerNumber) throws SQLException {
        if (registerNumber == null || registerNumber.isBlank()) {
            return Optional.empty();
        }
        String normalized = registerNumber.strip().toUpperCase(Locale.ROOT);
        String query = BASE_SELECT + "WHERE s.register_number = ?";

        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(query)) {
            stmt.setString(1, normalized);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapRow(row));
            }
        }
    }

    public List<Student> search(String keyword, Long departmentId, Integer activeSemester) throws SQLException {
        return executeSearch(buildSearchQuery(keyword, departmentId, activeSemester));
    }

    public List<Student> searchBySemesterId(String keyword, Long departmentId, Long semesterId) throws SQLException {
        return executeSearch(buildSearchQuery(keyword, departmentId, null, semesterId));
    }

    public List<Student> searchFiltered(
            String keyword,
            Long departmentId,
            Long batchId,
            Long sectionId,
            String academicYear,
            Long semesterId,
            String status,
            String arrearFilter) throws SQLException {
        return executeSearch(buildAdvancedSearchQuery(
            keyword, departmentId, batchId, sectionId, academicYear, semesterId, status, arrearFilter
        ));
    }

    private List<Student> executeSearch(SearchQuery searchQuery) throws SQLException {
        List<Student> results = new ArrayList<>();

        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement stmt = db.prepareStatement(searchQuery.sql())) {
            bindParameters(stmt, searchQuery.parameters());
            try (ResultSet rows = stmt.executeQuery()) {
                while (rows.next()) {
                    results.add(mapRow(rows));
                }
            }
        }

        return List.copyOf(results);
    }

    static SearchQuery buildSearchQuery(String keyword, Long departmentId, Integer activeSemester) {
        return buildSearchQuery(keyword, departmentId, activeSemester, null);
    }

    static SearchQuery buildSearchQuery(String keyword, Long departmentId, Integer activeSemester, Long semesterId) {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<String> conditions = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();

        if (keyword != null && !keyword.isBlank()) {
            String upperKeyword = keyword.strip().toUpperCase(Locale.ROOT);
            String likePattern = "%" + escapeLike(upperKeyword) + "%";
            conditions.add("(UPPER(s.register_number) = ? OR UPPER(s.student_name) LIKE ? ESCAPE '\\')");
            parameters.add(upperKeyword);
            parameters.add(likePattern);
        }

        if (departmentId != null) {
            conditions.add("s.department_id = ?");
            parameters.add(departmentId);
        }

        if (activeSemester != null) {
            conditions.add("t.semester_number = ?");
            parameters.add(activeSemester);
        }

        if (semesterId != null) {
            conditions.add("e.semester_id = ?");
            parameters.add(semesterId);
        }

        if (!conditions.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conditions)).append('\n');
        }

        sql.append("ORDER BY s.register_number ASC, s.student_id ASC");
        return new SearchQuery(sql.toString(), List.copyOf(parameters));
    }

    static SearchQuery buildAdvancedSearchQuery(
            String keyword,
            Long departmentId,
            Long batchId,
            Long sectionId,
            String academicYear,
            Long semesterId,
            String status,
            String arrearFilter) {
        StringBuilder sql = new StringBuilder(BASE_SELECT);
        List<String> conditions = new ArrayList<>();
        List<Object> parameters = new ArrayList<>();

        if (keyword != null && !keyword.isBlank()) {
            String upperKeyword = keyword.strip().toUpperCase(Locale.ROOT);
            String likePattern = "%" + escapeLike(upperKeyword) + "%";
            conditions.add("(UPPER(s.register_number) = ? OR UPPER(s.student_name) LIKE ? ESCAPE '\\')");
            parameters.add(upperKeyword);
            parameters.add(likePattern);
        }
        if (departmentId != null) {
            conditions.add("s.department_id = ?");
            parameters.add(departmentId);
        }
        if (batchId != null) {
            conditions.add("sec.batch_id = ?");
            parameters.add(batchId);
        }
        if (sectionId != null) {
            conditions.add("s.section_id = ?");
            parameters.add(sectionId);
        }
        if (academicYear != null && !academicYear.isBlank()) {
            conditions.add("t.academic_year = ?");
            parameters.add(academicYear.strip());
        }
        if (semesterId != null) {
            conditions.add("e.semester_id = ?");
            parameters.add(semesterId);
        }
        if (status != null && !status.isBlank()) {
            conditions.add("s.status = ?");
            parameters.add(status.strip().toUpperCase(Locale.ROOT));
        }
        if ("HAS_ARREARS".equalsIgnoreCase(arrearFilter)) {
            conditions.add("NVL(ar.pending_arrear_count, 0) > 0");
        } else if ("NO_ARREARS".equalsIgnoreCase(arrearFilter)) {
            conditions.add("NVL(ar.pending_arrear_count, 0) = 0");
        }

        if (!conditions.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conditions)).append('\n');
        }
        sql.append("ORDER BY s.register_number ASC, s.student_id ASC");
        return new SearchQuery(sql.toString(), List.copyOf(parameters));
    }

    static String formatLookup(Optional<Student> student) {
        if (student.isEmpty()) {
            return "No student found";
        }
        Student record = student.get();
        return String.join(
            " | ",
            record.registerNumber(),
            record.studentName(),
            record.departmentCode(),
            record.currentSemesterLabel()
        );
    }

    static String escapeLike(String value) {
        return value
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_");
    }

    static Student mapRow(ResultSet row) throws SQLException {
        long rawStudentId = row.getLong("student_id");
        Long studentId = row.wasNull() ? null : rawStudentId;

        Date rawDob = row.getDate("date_of_birth");
        LocalDate dateOfBirth = rawDob == null ? null : rawDob.toLocalDate();

        long rawDepartmentId = row.getLong("department_id");
        Long departmentId = row.wasNull() ? null : rawDepartmentId;

        int rawSemester = row.getInt("semester_number");
        Integer currentSemesterNumber = row.wasNull() ? null : rawSemester;

        return new Student(
            studentId,
            row.getString("register_number"),
            row.getString("student_name"),
            row.getString("email"),
            row.getString("phone"),
            dateOfBirth,
            departmentId,
            row.getString("department_code"),
            row.getString("department_name"),
            row.getString("status"),
            currentSemesterNumber,
            getOptionalLong(row, "section_id"),
            getOptionalString(row, "section_name"),
            getOptionalLong(row, "batch_id"),
            getOptionalInt(row, "admission_year"),
            getOptionalInt(row, "graduation_year"),
            getOptionalString(row, "academic_year"),
            getOptionalString(row, "term"),
            getOptionalIntOrZero(row, "pending_arrear_count"),
            row.getInt("target_available") == 1
        );
    }

    private static Long getOptionalLong(ResultSet row, String column) {
        try {
            long val = row.getLong(column);
            return row.wasNull() ? null : val;
        } catch (SQLException ex) {
            return null;
        }
    }

    private static Integer getOptionalInt(ResultSet row, String column) {
        try {
            int val = row.getInt(column);
            return row.wasNull() ? null : val;
        } catch (SQLException ex) {
            return null;
        }
    }

    private static int getOptionalIntOrZero(ResultSet row, String column) {
        Integer value = getOptionalInt(row, column);
        return value == null ? 0 : value;
    }

    private static String getOptionalString(ResultSet row, String column) {
        try {
            return row.getString(column);
        } catch (SQLException ex) {
            return null;
        }
    }

    private static void bindParameters(PreparedStatement stmt, List<Object> parameters) throws SQLException {
        for (int i = 0; i < parameters.size(); i++) {
            int index = i + 1;
            Object param = parameters.get(i);
            if (param instanceof String s) {
                stmt.setString(index, s);
            } else if (param instanceof Long l) {
                stmt.setLong(index, l);
            } else if (param instanceof Integer n) {
                stmt.setInt(index, n);
            } else {
                stmt.setObject(index, param);
            }
        }
    }

    private static boolean departmentExists(Connection db, long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_DEPARTMENT_SQL)) {
            stmt.setLong(1, departmentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean registerNumberExists(Connection db, String normalizedRegisterNumber) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_REGISTER_NUMBER_SQL)) {
            stmt.setString(1, normalizedRegisterNumber);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean emailExists(Connection db, String normalizedEmail) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_EMAIL_SQL)) {
            stmt.setString(1, normalizedEmail);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean emailExistsForOtherStudent(
            Connection db, String normalizedEmail, long currentStudentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EXISTS_EMAIL_FOR_OTHER_STUDENT_SQL)) {
            stmt.setString(1, normalizedEmail);
            stmt.setLong(2, currentStudentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static boolean lockStudentForUpdate(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(LOCK_STUDENT_FOR_UPDATE_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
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

    private static boolean hasAnyEnrollment(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(HAS_ANY_ENROLLMENT_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet row = stmt.executeQuery()) {
                return row.next();
            }
        }
    }

    private static void deleteStudentRow(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(DELETE_STUDENT_SQL)) {
            stmt.setLong(1, studentId);
            int deletedRows = stmt.executeUpdate();
            if (deletedRows != 1) {
                throw new SQLException("Expected 1 deleted student row, but got " + deletedRows + ".");
            }
        }
    }

    private static void deactivateStudentRow(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(DEACTIVATE_STUDENT_SQL)) {
            stmt.setString(1, StudentStatus.INACTIVE.name());
            stmt.setLong(2, studentId);
            int updatedRows = stmt.executeUpdate();
            if (updatedRows != 1) {
                throw new SQLException("Expected 1 deactivated student row, but got " + updatedRows + ".");
            }
        }
    }

    private static void updateStudentRow(
            Connection db,
            long studentId,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(UPDATE_STUDENT_SQL)) {
            stmt.setString(1, studentName);
            stmt.setString(2, email);
            if (phone == null) {
                stmt.setNull(3, Types.VARCHAR);
            } else {
                stmt.setString(3, phone);
            }
            if (dateOfBirth == null) {
                stmt.setNull(4, Types.DATE);
            } else {
                stmt.setDate(4, Date.valueOf(dateOfBirth));
            }
            stmt.setLong(5, departmentId);
            stmt.setLong(6, studentId);

            int updatedRows = stmt.executeUpdate();
            if (updatedRows != 1) {
                throw new SQLException("Expected 1 updated student row, but got " + updatedRows + ".");
            }
        }
    }

    private static void validateUpdatedStudent(
            Student updated,
            long expectedStudentId,
            String expectedName,
            String expectedEmail,
            String expectedPhone,
            LocalDate expectedDob,
            long expectedDepartmentId) throws SQLException {
        if (updated.studentId() == null || updated.studentId() != expectedStudentId) {
            throw new SQLException("Retrieved student record ID does not match updated student_id.");
        }
        if (!Objects.equals(expectedName, updated.studentName())
                || !Objects.equals(expectedEmail, updated.email())
                || !Objects.equals(expectedPhone, updated.phone())
                || !Objects.equals(expectedDob, updated.dateOfBirth())
                || !Objects.equals(expectedDepartmentId, updated.departmentId())) {
            throw new SQLException("Retrieved student record does not match updated values.");
        }
    }

    private static <T> T executeInTransaction(Connection db, TransactionalWork<T> work) throws SQLException {
        boolean originalAutoCommit = db.getAutoCommit();
        boolean commitAttempted = false;
        boolean transactionResolved = false;
        Throwable primaryFailure = null;

        if (originalAutoCommit) {
            db.setAutoCommit(false);
        }

        try {
            T result = work.execute(db);
            commitAttempted = true;
            db.commit();
            transactionResolved = true;
            return result;
        } catch (SQLException | RuntimeException | Error ex) {
            primaryFailure = ex;
            boolean rollbackSucceeded = rollbackSafely(db, ex);
            if (rollbackSucceeded && !commitAttempted) {
                transactionResolved = true;
            } else {
                invalidateConnectionSafely(db, ex);
            }
            throw ex;
        } finally {
            if (transactionResolved) {
                restoreAutoCommitSafely(db, originalAutoCommit, primaryFailure);
            }
        }
    }

    @FunctionalInterface
    private interface TransactionalWork<T> {
        T execute(Connection db) throws SQLException;
    }

    private static long insertStudent(
            Connection db,
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            long departmentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_STUDENT_SQL, new String[]{"student_id"})) {
            stmt.setString(1, registerNumber);
            stmt.setString(2, studentName);
            stmt.setString(3, email);
            if (phone == null) {
                stmt.setNull(4, Types.VARCHAR);
            } else {
                stmt.setString(4, phone);
            }
            if (dateOfBirth == null) {
                stmt.setNull(5, Types.DATE);
            } else {
                stmt.setDate(5, Date.valueOf(dateOfBirth));
            }
            stmt.setLong(6, departmentId);

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted student row, but got " + insertedRows + ".");
            }

            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated student_id.");
                }
                long studentId = keys.getLong(1);
                if (keys.wasNull() || studentId <= 0) {
                    throw new SQLException("Generated student_id is missing or invalid.");
                }
                return studentId;
            }
        }
    }

    private static long insertStudentWithSection(
            Connection db,
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            long departmentId,
            long sectionId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(INSERT_STUDENT_WITH_SECTION_SQL, new String[]{"student_id"})) {
            stmt.setString(1, registerNumber);
            stmt.setString(2, studentName);
            stmt.setString(3, email);
            if (phone == null) {
                stmt.setNull(4, Types.VARCHAR);
            } else {
                stmt.setString(4, phone);
            }
            if (dateOfBirth == null) {
                stmt.setNull(5, Types.DATE);
            } else {
                stmt.setDate(5, Date.valueOf(dateOfBirth));
            }
            stmt.setLong(6, departmentId);
            stmt.setLong(7, sectionId);

            int insertedRows = stmt.executeUpdate();
            if (insertedRows != 1) {
                throw new SQLException("Expected 1 inserted student row, but got " + insertedRows + ".");
            }
            try (ResultSet keys = stmt.getGeneratedKeys()) {
                if (keys == null || !keys.next()) {
                    throw new SQLException("Failed to retrieve generated student_id.");
                }
                long studentId = keys.getLong(1);
                if (keys.wasNull() || studentId <= 0) {
                    throw new SQLException("Generated student_id is missing or invalid.");
                }
                return studentId;
            }
        }
    }

    private static String requireNonBlank(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new ValidationException(label + " is required.");
        }
        return value.strip();
    }

    private static boolean rollbackSafely(Connection db, Throwable primaryFailure) {
        try {
            db.rollback();
            return true;
        } catch (SQLException | RuntimeException rollbackEx) {
            primaryFailure.addSuppressed(rollbackEx);
            return false;
        }
    }

    private static void invalidateConnectionSafely(Connection db, Throwable primaryFailure) {
        try {
            db.abort(Runnable::run);
        } catch (SQLException | RuntimeException abortEx) {
            primaryFailure.addSuppressed(abortEx);
        }
    }

    private static void restoreAutoCommitSafely(
            Connection db, boolean originalAutoCommit, Throwable primaryFailure) {
        try {
            if (db.getAutoCommit() != originalAutoCommit) {
                db.setAutoCommit(originalAutoCommit);
            }
        } catch (SQLException | RuntimeException restoreEx) {
            if (primaryFailure != null) {
                primaryFailure.addSuppressed(restoreEx);
            }
        }
    }

    @FunctionalInterface
    interface ConnectionSupplier {
        Connection get() throws SQLException;
    }

    record SearchQuery(String sql, List<Object> parameters) {
    }
}
