package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import com.educore.model.GraduationResult;
import com.educore.model.PromotionCandidate;
import com.educore.model.PromotionEligibility;
import com.educore.model.PromotionResult;
import com.educore.service.AcademicTermPolicy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * JDBC DAO for executing Oracle PL/SQL {@code PROMOTE_STUDENT_SEMESTER} and {@code GRADUATE_STUDENT}
 * inside Java-controlled single-connection transactions, including atomic selective promotion.
 */
public class PromotionDao {

    static final String PROMOTE_PROCEDURE_CALL = "{ call PROMOTE_STUDENT_SEMESTER(?, ?, ?) }";
    static final String GRADUATE_PROCEDURE_CALL = "{ call GRADUATE_STUDENT(?, ?) }";

    private static final String CANDIDATES_BASE_SQL = """
            SELECT s.student_id,
                   s.register_number,
                   s.student_name,
                   s.department_id,
                   d.department_code,
                   s.section_id,
                   sec.section_name,
                   sec.batch_id,
                   b.admission_year,
                   b.graduation_year,
                   s.status AS student_status,
                   e.semester_id AS current_semester_id,
                   t.semester_number AS current_semester_number,
                   t.academic_year AS current_academic_year,
                   t.term AS current_term,
                   NVL(ar.pending_arrear_count, 0) AS pending_arrear_count
            FROM students s
            JOIN departments d ON d.department_id = s.department_id
            LEFT JOIN sections sec ON sec.section_id = s.section_id
            LEFT JOIN batches b ON b.batch_id = sec.batch_id
            LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
            LEFT JOIN semesters t ON t.semester_id = e.semester_id
            LEFT JOIN (
                SELECT e2.student_id, COUNT(*) AS pending_arrear_count
                FROM student_arrears sa
                JOIN enrollments e2 ON e2.enrollment_id = sa.enrollment_id
                WHERE sa.arrear_status = 'PENDING'
                GROUP BY e2.student_id
            ) ar ON ar.student_id = s.student_id
            """;

    private static final String ALL_SEMESTERS_SQL = """
            SELECT semester_id, semester_number, academic_year, term
            FROM semesters
            """;

    public PromotionDao() {
    }

    public Enrollment promoteStudent(
            Long studentId,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        return promoteStudent(
            DatabaseConnection::getConnection,
            studentId,
            targetSemesterId,
            applicationUserId
        );
    }

    Enrollment promoteStudent(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            Long studentId,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        if (targetSemesterId == null || targetSemesterId <= 0) {
            throw new ValidationException("A valid target semester ID is required.");
        }
        if (applicationUserId == null || applicationUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }

        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            executePromotionProcedure(conn, studentId, targetSemesterId, applicationUserId);

            Enrollment promoted = findSingleActiveEnrollment(conn, studentId);
            verifyPromotedEnrollment(promoted, studentId, targetSemesterId);
            return promoted;
        });
    }

    public PromotionResult promoteSelectedStudents(
            List<Long> studentIds,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        return promoteSelectedStudents(
            DatabaseConnection::getConnection,
            studentIds,
            targetSemesterId,
            applicationUserId
        );
    }

    PromotionResult promoteSelectedStudents(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            List<Long> studentIds,
            Long targetSemesterId,
            Long applicationUserId) throws SQLException {
        List<Long> sortedIds = validateUniquePositiveIds(studentIds, "At least one student must be selected for promotion.");
        if (targetSemesterId == null || targetSemesterId <= 0) {
            throw new ValidationException("A valid target semester ID is required.");
        }
        if (applicationUserId == null || applicationUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }

        // Single atomic transaction: any failure rolls back the entire selected group
        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            List<Enrollment> promotedList = new ArrayList<>(sortedIds.size());
            for (Long studentId : sortedIds) {
                executePromotionProcedure(conn, studentId, targetSemesterId, applicationUserId);
                Enrollment promoted = findSingleActiveEnrollment(conn, studentId);
                verifyPromotedEnrollment(promoted, studentId, targetSemesterId);
                promotedList.add(promoted);
            }
            return new PromotionResult(promotedList.size(), List.copyOf(promotedList));
        });
    }

    public void graduateStudent(Long studentId, Long applicationUserId) throws SQLException {
        graduateStudent(DatabaseConnection::getConnection, studentId, applicationUserId);
    }

    void graduateStudent(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            Long studentId,
            Long applicationUserId) throws SQLException {
        if (studentId == null || studentId <= 0) {
            throw new ValidationException("A valid student ID is required.");
        }
        if (applicationUserId == null || applicationUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }
        JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            executeGraduateProcedure(conn, studentId, applicationUserId);
            return null;
        });
    }

    public GraduationResult graduateSelectedStudents(List<Long> studentIds, Long applicationUserId) throws SQLException {
        return graduateSelectedStudents(DatabaseConnection::getConnection, studentIds, applicationUserId);
    }

    GraduationResult graduateSelectedStudents(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier,
            List<Long> studentIds,
            Long applicationUserId) throws SQLException {
        List<Long> sortedIds = validateUniquePositiveIds(studentIds, "At least one student must be selected for graduation.");
        if (applicationUserId == null || applicationUserId <= 0) {
            throw new ValidationException("A valid authenticated user ID is required.");
        }
        return JdbcTransactionSupport.executeInNewTransaction(connectionSupplier, conn -> {
            for (Long studentId : sortedIds) {
                executeGraduateProcedure(conn, studentId, applicationUserId);
            }
            return new GraduationResult(sortedIds.size(), sortedIds);
        });
    }

    public List<PromotionCandidate> findCandidates(
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer currentSemesterNumber,
            String academicYear,
            String keyword,
            String eligibilityFilter) throws SQLException {
        return findCandidates(
            DatabaseConnection::getConnection,
            departmentId, batchId, sectionId, currentSemesterNumber, academicYear, keyword, eligibilityFilter
        );
    }

    List<PromotionCandidate> findCandidates(
            JdbcTransactionSupport.ConnectionSupplier supplier,
            Long departmentId,
            Long batchId,
            Long sectionId,
            Integer currentSemesterNumber,
            String academicYear,
            String keyword,
            String eligibilityFilter) throws SQLException {
        StringBuilder sql = new StringBuilder(CANDIDATES_BASE_SQL);
        List<String> conds = new ArrayList<>();
        List<Object> params = new ArrayList<>();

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
        if (currentSemesterNumber != null) {
            conds.add("t.semester_number = ?");
            params.add(currentSemesterNumber);
        }
        if (academicYear != null && !academicYear.isBlank()) {
            conds.add("t.academic_year = ?");
            params.add(academicYear.strip());
        }
        if (keyword != null && !keyword.isBlank()) {
            String upper = keyword.strip().toUpperCase(Locale.ROOT);
            String escaped = "%" + upper.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            conds.add("(UPPER(s.register_number) LIKE ? ESCAPE '\\' OR UPPER(s.student_name) LIKE ? ESCAPE '\\')");
            params.add(escaped);
            params.add(escaped);
        }
        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append("ORDER BY d.department_code ASC, sec.section_name ASC, s.register_number ASC");

        List<PromotionCandidate> results = new ArrayList<>();
        try (Connection db = supplier.get()) {
            Map<String, Long> semesterLookup = loadSemesterLookup(db);
            try (PreparedStatement stmt = db.prepareStatement(sql.toString())) {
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
                        PromotionCandidate candidate = mapCandidate(rs, semesterLookup);
                        if (matchesEligibilityFilter(candidate, eligibilityFilter)) {
                            results.add(candidate);
                        }
                    }
                }
            }
        }
        return List.copyOf(results);
    }

    private static Map<String, Long> loadSemesterLookup(Connection db) throws SQLException {
        Map<String, Long> map = new HashMap<>();
        try (PreparedStatement stmt = db.prepareStatement(ALL_SEMESTERS_SQL);
             ResultSet rs = stmt.executeQuery()) {
            while (rs.next()) {
                String key = semesterKey(
                    rs.getInt("semester_number"),
                    rs.getString("academic_year"),
                    rs.getString("term")
                );
                map.put(key, rs.getLong("semester_id"));
            }
        }
        return map;
    }

    private static String semesterKey(int semNum, String year, String term) {
        return semNum + "|" + (year == null ? "" : year.strip()) + "|" + (term == null ? "" : term.strip().toUpperCase(Locale.ROOT));
    }

    private static PromotionCandidate mapCandidate(ResultSet rs, Map<String, Long> semesterLookup) throws SQLException {
        long studentId = rs.getLong("student_id");
        String regNo = rs.getString("register_number");
        String name = rs.getString("student_name");
        long deptId = rs.getLong("department_id");
        String deptCode = rs.getString("department_code");
        long rawSecId = rs.getLong("section_id");
        Long sectionId = rs.wasNull() ? null : rawSecId;
        String sectionName = rs.getString("section_name");
        long rawBatchId = rs.getLong("batch_id");
        Long batchId = rs.wasNull() ? null : rawBatchId;
        int rawAdm = rs.getInt("admission_year");
        Integer admYear = rs.wasNull() ? null : rawAdm;
        int rawGrad = rs.getInt("graduation_year");
        Integer gradYear = rs.wasNull() ? null : rawGrad;
        String status = rs.getString("student_status");
        long rawCurrSemId = rs.getLong("current_semester_id");
        Long currSemId = rs.wasNull() ? null : rawCurrSemId;
        int rawCurrSemNum = rs.getInt("current_semester_number");
        Integer currSemNum = rs.wasNull() ? null : rawCurrSemNum;
        String currAcadYear = rs.getString("current_academic_year");
        String currTerm = rs.getString("current_term");
        int pendingArrears = rs.getInt("pending_arrear_count");

        PromotionEligibility eligibility;
        String reason;
        Long targetSemId = null;
        Integer nextSemNum = null;
        String nextAcadYear = null;
        String nextTerm = null;

        if ("GRADUATED".equalsIgnoreCase(status)) {
            eligibility = PromotionEligibility.BLOCKED_GRADUATED;
            reason = "Student has already graduated.";
        } else if (!"ACTIVE".equalsIgnoreCase(status)) {
            eligibility = PromotionEligibility.BLOCKED_INACTIVE;
            reason = "Student status is " + status + " (must be ACTIVE).";
        } else if (currSemId == null || currSemNum == null) {
            eligibility = PromotionEligibility.BLOCKED_NO_ACTIVE_ENROLLMENT;
            reason = "Student has no active semester enrollment.";
        } else if (pendingArrears > 0) {
            eligibility = PromotionEligibility.BLOCKED_PENDING_ARREARS;
            reason = "Blocked by " + pendingArrears + " pending arrear" + (pendingArrears == 1 ? "." : "s.");
        } else if (currSemNum >= 8) {
            eligibility = PromotionEligibility.BLOCKED_FINAL_SEMESTER;
            reason = "In final Semester 8 — eligible for Graduation.";
        } else {
            nextSemNum = AcademicTermPolicy.nextSemesterNumberForPromotion(currSemNum);
            nextAcadYear = AcademicTermPolicy.nextAcademicYearForPromotion(currSemNum, currAcadYear);
            nextTerm = AcademicTermPolicy.expectedTermForSemester(nextSemNum);
            targetSemId = semesterLookup.get(semesterKey(nextSemNum, nextAcadYear, nextTerm));
            if (targetSemId == null) {
                eligibility = PromotionEligibility.BLOCKED_MISSING_TARGET;
                reason = "Target Semester " + nextSemNum + " (" + nextAcadYear + " " + nextTerm + ") not created yet.";
            } else {
                eligibility = PromotionEligibility.ELIGIBLE;
                reason = "Eligible for Semester " + nextSemNum + " (" + nextAcadYear + " " + nextTerm + ").";
            }
        }

        return new PromotionCandidate(
            studentId, regNo, name, deptId, deptCode, sectionId, sectionName,
            batchId, admYear, gradYear, status, currSemId, currSemNum,
            currAcadYear, currTerm, pendingArrears, eligibility, reason,
            targetSemId, nextSemNum, nextAcadYear, nextTerm
        );
    }

    private static boolean matchesEligibilityFilter(PromotionCandidate candidate, String filter) {
        if (filter == null || filter.isBlank() || "ALL".equalsIgnoreCase(filter)) {
            return true;
        }
        if ("ELIGIBLE".equalsIgnoreCase(filter)) {
            return candidate.isSelectableForPromotion();
        }
        if ("BLOCKED".equalsIgnoreCase(filter)) {
            return !candidate.isSelectableForPromotion() && !candidate.isEligibleForGraduation();
        }
        if ("GRADUATION_ELIGIBLE".equalsIgnoreCase(filter)) {
            return candidate.isEligibleForGraduation();
        }
        return candidate.eligibility().name().equalsIgnoreCase(filter.strip());
    }

    private static List<Long> validateUniquePositiveIds(List<Long> ids, String emptyMessage) {
        if (ids == null || ids.isEmpty()) {
            throw new ValidationException(emptyMessage);
        }
        Set<Long> seen = new HashSet<>();
        List<Long> sorted = new ArrayList<>(ids.size());
        for (Long id : ids) {
            if (id == null || id <= 0) {
                throw new ValidationException("All selected student IDs must be valid positive numbers.");
            }
            if (!seen.add(id)) {
                throw new ValidationException("Duplicate student selection detected (student_id=" + id + ").");
            }
            sorted.add(id);
        }
        // Consistent ascending lock acquisition order to prevent deadlocks
        sorted.sort(Long::compareTo);
        return List.copyOf(sorted);
    }

    private static void executePromotionProcedure(
            Connection db,
            long studentId,
            long targetSemesterId,
            long applicationUserId) throws SQLException {
        try (CallableStatement call = db.prepareCall(PROMOTE_PROCEDURE_CALL)) {
            call.setLong(1, studentId);
            call.setLong(2, targetSemesterId);
            call.setLong(3, applicationUserId);
            call.execute();
        }
    }

    private static void executeGraduateProcedure(
            Connection db,
            long studentId,
            long applicationUserId) throws SQLException {
        try (CallableStatement call = db.prepareCall(GRADUATE_PROCEDURE_CALL)) {
            call.setLong(1, studentId);
            call.setLong(2, applicationUserId);
            call.execute();
        }
    }

    private static Enrollment findSingleActiveEnrollment(Connection db, long studentId) throws SQLException {
        try (PreparedStatement stmt = db.prepareStatement(EnrollmentDao.FIND_ACTIVE_BY_STUDENT_ID_SQL)) {
            stmt.setLong(1, studentId);
            try (ResultSet rows = stmt.executeQuery()) {
                if (!rows.next()) {
                    throw new SQLException("Promoted active enrollment could not be retrieved before commit.");
                }
                Enrollment promoted = EnrollmentDao.mapRow(rows);
                if (rows.next()) {
                    throw new SQLException(
                        "Expected exactly one ACTIVE enrollment after promotion, but found multiple."
                    );
                }
                return promoted;
            }
        }
    }

    private static void verifyPromotedEnrollment(
            Enrollment promoted,
            long expectedStudentId,
            long expectedTargetSemesterId) throws SQLException {
        if (promoted.enrollmentId() == null || promoted.enrollmentId() <= 0) {
            throw new SQLException("Promoted enrollment has a missing or invalid enrollment_id.");
        }
        if (!Objects.equals(promoted.studentId(), expectedStudentId)) {
            throw new SQLException("Promoted enrollment student_id does not match requested student.");
        }
        if (!Objects.equals(promoted.semesterId(), expectedTargetSemesterId)) {
            throw new SQLException("Promoted enrollment semester_id does not match target semester.");
        }
        if (promoted.status() != EnrollmentStatus.ACTIVE) {
            throw new SQLException("Promoted enrollment does not have ACTIVE status.");
        }
    }
}
