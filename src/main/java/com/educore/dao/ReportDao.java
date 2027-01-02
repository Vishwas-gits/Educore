package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.model.BatchStudentCount;
import com.educore.model.DashboardSummary;
import com.educore.model.DepartmentArrearReport;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.SectionCapacityReport;
import com.educore.model.SemesterStudentCount;
import com.educore.model.SubjectArrearReport;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public class ReportDao {

    static final String DEPARTMENT_STUDENT_COUNTS_SQL = """
            SELECT
                d.department_id,
                d.department_code,
                d.department_name,
                COUNT(s.student_id) AS student_count
            FROM departments d
            LEFT JOIN students s
                ON s.department_id = d.department_id
            GROUP BY
                d.department_id,
                d.department_code,
                d.department_name
            ORDER BY
                d.department_code ASC,
                d.department_id ASC
            """;

    static final String CURRENT_SEMESTER_STUDENT_COUNTS_SQL = """
            SELECT
                t.semester_id,
                t.semester_number,
                t.academic_year,
                t.term,
                COUNT(e.enrollment_id) AS active_student_count
            FROM semesters t
            LEFT JOIN enrollments e
                ON e.semester_id = t.semester_id
               AND e.status = 'ACTIVE'
            GROUP BY
                t.semester_id,
                t.semester_number,
                t.academic_year,
                t.term
            ORDER BY
                t.academic_year DESC,
                t.semester_number ASC,
                t.term ASC,
                t.semester_id ASC
            """;

    static final String DASHBOARD_SUMMARY_SQL = """
            SELECT
                (SELECT COUNT(*) FROM students) AS total_students,
                (SELECT COUNT(*) FROM students WHERE status = 'ACTIVE') AS active_students,
                (SELECT COUNT(*) FROM departments) AS department_count,
                (SELECT COUNT(*) FROM batches) AS batch_count,
                (SELECT COUNT(*) FROM sections) AS section_count,
                (SELECT COUNT(DISTINCT e.student_id)
                   FROM student_arrears sa
                   JOIN enrollments e ON e.enrollment_id = sa.enrollment_id
                  WHERE sa.arrear_status = 'PENDING') AS students_with_pending_arrears,
                (SELECT COUNT(*)
                   FROM student_arrears
                  WHERE arrear_status = 'PENDING') AS total_pending_subject_arrears,
                (SELECT COUNT(*)
                   FROM students s
                   JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
                   JOIN semesters t ON t.semester_id = e.semester_id
                  WHERE s.status = 'ACTIVE'
                    AND t.semester_number < 8
                    AND NOT EXISTS (
                        SELECT 1
                        FROM student_arrears sa
                        JOIN enrollments e2 ON e2.enrollment_id = sa.enrollment_id
                        WHERE e2.student_id = s.student_id
                          AND sa.arrear_status = 'PENDING'
                    )
                    AND EXISTS (
                        SELECT 1
                        FROM semesters tgt
                        WHERE tgt.semester_number = t.semester_number + 1
                          AND tgt.term = CASE WHEN MOD(t.semester_number + 1, 2) = 1 THEN 'ODD' ELSE 'EVEN' END
                          AND tgt.academic_year = CASE
                              WHEN MOD(t.semester_number, 2) = 1 THEN t.academic_year
                              ELSE TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) + 1) || '-' ||
                                   TO_CHAR(TO_NUMBER(SUBSTR(t.academic_year, 1, 4)) + 2)
                          END
                    )) AS promotion_eligible_students,
                (SELECT COUNT(*) FROM students WHERE status = 'GRADUATED') AS graduated_students
            FROM dual
            """;

    static final String BATCH_STUDENT_COUNTS_SQL = """
            SELECT
                b.batch_id,
                b.admission_year,
                b.graduation_year,
                b.status,
                COUNT(s.student_id) AS student_count
            FROM batches b
            LEFT JOIN sections sec ON sec.batch_id = b.batch_id
            LEFT JOIN students s ON s.section_id = sec.section_id
            GROUP BY b.batch_id, b.admission_year, b.graduation_year, b.status
            ORDER BY b.admission_year DESC, b.batch_id DESC
            """;

    static final String SECTION_CAPACITY_BASE_SQL = """
            SELECT
                sec.section_id,
                d.department_id,
                d.department_code,
                d.department_name,
                b.batch_id,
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

    static final String DEPARTMENT_ARREAR_COUNTS_SQL = """
            SELECT
                d.department_id,
                d.department_code,
                d.department_name,
                COUNT(DISTINCT CASE WHEN sa.arrear_status = 'PENDING' THEN e.student_id END) AS students_with_pending_arrears,
                COUNT(CASE WHEN sa.arrear_status = 'PENDING' THEN sa.arrear_id END) AS total_pending_arrears
            FROM departments d
            LEFT JOIN students s ON s.department_id = d.department_id
            LEFT JOIN enrollments e ON e.student_id = s.student_id
            LEFT JOIN student_arrears sa ON sa.enrollment_id = e.enrollment_id
            GROUP BY d.department_id, d.department_code, d.department_name
            ORDER BY d.department_code ASC, d.department_id ASC
            """;

    static final String SUBJECT_ARREAR_COUNTS_SQL = """
            SELECT
                sub.subject_id,
                sub.subject_code,
                sub.subject_name,
                COUNT(CASE WHEN sa.arrear_status = 'PENDING' THEN sa.arrear_id END) AS pending_arrear_count,
                COUNT(CASE WHEN sa.arrear_status = 'CLEARED' THEN sa.arrear_id END) AS cleared_arrear_count
            FROM subjects sub
            LEFT JOIN department_subjects ds ON ds.subject_id = sub.subject_id
            LEFT JOIN student_arrears sa ON sa.department_subject_id = ds.department_subject_id
            GROUP BY sub.subject_id, sub.subject_code, sub.subject_name
            ORDER BY pending_arrear_count DESC, sub.subject_code ASC
            """;

    public ReportDao() {
    }

    public List<DepartmentStudentCount> getDepartmentStudentCounts() throws SQLException {
        return getDepartmentStudentCounts(DatabaseConnection::getConnection);
    }

    public List<SemesterStudentCount> getCurrentSemesterStudentCounts() throws SQLException {
        return getCurrentSemesterStudentCounts(DatabaseConnection::getConnection);
    }

    public DashboardSummary getDashboardSummary() throws SQLException {
        return getDashboardSummary(DatabaseConnection::getConnection);
    }

    public List<BatchStudentCount> getBatchStudentCounts() throws SQLException {
        return getBatchStudentCounts(DatabaseConnection::getConnection);
    }

    public List<SectionCapacityReport> getSectionCapacityReports(Long departmentId, Long batchId) throws SQLException {
        return getSectionCapacityReports(DatabaseConnection::getConnection, departmentId, batchId);
    }

    public List<DepartmentArrearReport> getDepartmentArrearReports() throws SQLException {
        return getDepartmentArrearReports(DatabaseConnection::getConnection);
    }

    public List<SubjectArrearReport> getSubjectArrearReports() throws SQLException {
        return getSubjectArrearReports(DatabaseConnection::getConnection);
    }

    DashboardSummary getDashboardSummary(JdbcTransactionSupport.ConnectionSupplier supplier) throws SQLException {
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(DASHBOARD_SUMMARY_SQL);
             ResultSet row = stmt.executeQuery()) {
            if (!row.next()) {
                return new DashboardSummary(0, 0, 0, 0, 0, 0, 0, 0, 0);
            }
            return new DashboardSummary(
                row.getLong("total_students"),
                row.getLong("active_students"),
                row.getLong("department_count"),
                row.getLong("batch_count"),
                row.getLong("section_count"),
                row.getLong("students_with_pending_arrears"),
                row.getLong("total_pending_subject_arrears"),
                row.getLong("promotion_eligible_students"),
                row.getLong("graduated_students")
            );
        }
    }

    List<BatchStudentCount> getBatchStudentCounts(JdbcTransactionSupport.ConnectionSupplier supplier)
            throws SQLException {
        List<BatchStudentCount> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(BATCH_STUDENT_COUNTS_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(new BatchStudentCount(
                    rows.getLong("batch_id"),
                    rows.getInt("admission_year"),
                    rows.getInt("graduation_year"),
                    rows.getString("status"),
                    rows.getLong("student_count")
                ));
            }
        }
        return List.copyOf(results);
    }

    List<SectionCapacityReport> getSectionCapacityReports(
            JdbcTransactionSupport.ConnectionSupplier supplier, Long departmentId, Long batchId) throws SQLException {
        StringBuilder sql = new StringBuilder(SECTION_CAPACITY_BASE_SQL);
        List<String> conds = new ArrayList<>();
        List<Long> params = new ArrayList<>();
        if (departmentId != null) {
            conds.add("sec.department_id = ?");
            params.add(departmentId);
        }
        if (batchId != null) {
            conds.add("sec.batch_id = ?");
            params.add(batchId);
        }
        if (!conds.isEmpty()) {
            sql.append("WHERE ").append(String.join(" AND ", conds)).append('\n');
        }
        sql.append("""
            GROUP BY sec.section_id, d.department_id, d.department_code, d.department_name,
                     b.batch_id, b.admission_year, b.graduation_year,
                     sec.section_name, sec.capacity, sec.status
            ORDER BY b.admission_year DESC, d.department_code ASC, sec.section_name ASC
            """);

        List<SectionCapacityReport> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                stmt.setLong(i + 1, params.get(i));
            }
            try (ResultSet rows = stmt.executeQuery()) {
                while (rows.next()) {
                    results.add(new SectionCapacityReport(
                        rows.getLong("section_id"),
                        rows.getLong("department_id"),
                        rows.getString("department_code"),
                        rows.getString("department_name"),
                        rows.getLong("batch_id"),
                        rows.getInt("admission_year"),
                        rows.getInt("graduation_year"),
                        rows.getString("section_name"),
                        rows.getInt("capacity"),
                        rows.getString("status"),
                        rows.getLong("occupied_seats"),
                        rows.getLong("available_seats")
                    ));
                }
            }
        }
        return List.copyOf(results);
    }

    List<DepartmentArrearReport> getDepartmentArrearReports(JdbcTransactionSupport.ConnectionSupplier supplier)
            throws SQLException {
        List<DepartmentArrearReport> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(DEPARTMENT_ARREAR_COUNTS_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(new DepartmentArrearReport(
                    rows.getLong("department_id"),
                    rows.getString("department_code"),
                    rows.getString("department_name"),
                    rows.getLong("students_with_pending_arrears"),
                    rows.getLong("total_pending_arrears")
                ));
            }
        }
        return List.copyOf(results);
    }

    List<SubjectArrearReport> getSubjectArrearReports(JdbcTransactionSupport.ConnectionSupplier supplier)
            throws SQLException {
        List<SubjectArrearReport> results = new ArrayList<>();
        try (Connection db = supplier.get();
             PreparedStatement stmt = db.prepareStatement(SUBJECT_ARREAR_COUNTS_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(new SubjectArrearReport(
                    rows.getLong("subject_id"),
                    rows.getString("subject_code"),
                    rows.getString("subject_name"),
                    rows.getLong("pending_arrear_count"),
                    rows.getLong("cleared_arrear_count")
                ));
            }
        }
        return List.copyOf(results);
    }

    List<DepartmentStudentCount> getDepartmentStudentCounts(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier) throws SQLException {
        List<DepartmentStudentCount> results = new ArrayList<>();
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(DEPARTMENT_STUDENT_COUNTS_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(mapDepartmentStudentCount(rows));
            }
        }
        return List.copyOf(results);
    }

    List<SemesterStudentCount> getCurrentSemesterStudentCounts(
            JdbcTransactionSupport.ConnectionSupplier connectionSupplier) throws SQLException {
        List<SemesterStudentCount> results = new ArrayList<>();
        try (Connection db = connectionSupplier.get();
             PreparedStatement stmt = db.prepareStatement(CURRENT_SEMESTER_STUDENT_COUNTS_SQL);
             ResultSet rows = stmt.executeQuery()) {
            while (rows.next()) {
                results.add(mapSemesterStudentCount(rows));
            }
        }
        return List.copyOf(results);
    }

    static DepartmentStudentCount mapDepartmentStudentCount(ResultSet row) throws SQLException {
        long departmentId = row.getLong("department_id");
        if (row.wasNull() || departmentId <= 0) {
            throw new SQLException("Encountered missing or invalid department_id in department report.");
        }

        long studentCount = row.getLong("student_count");
        if (row.wasNull() || studentCount < 0) {
            throw new SQLException("Encountered missing or negative student_count in department report.");
        }

        return new DepartmentStudentCount(
            departmentId,
            row.getString("department_code"),
            row.getString("department_name"),
            studentCount
        );
    }

    static SemesterStudentCount mapSemesterStudentCount(ResultSet row) throws SQLException {
        long semesterId = row.getLong("semester_id");
        if (row.wasNull() || semesterId <= 0) {
            throw new SQLException("Encountered missing or invalid semester_id in semester report.");
        }

        int semesterNumber = row.getInt("semester_number");
        if (row.wasNull() || semesterNumber < 1 || semesterNumber > 8) {
            throw new SQLException("Encountered missing or invalid semester_number in semester report.");
        }

        String academicYear = row.getString("academic_year");
        if (academicYear == null || academicYear.isBlank()) {
            throw new SQLException("Encountered missing academic_year in semester report.");
        }

        String term = row.getString("term");
        if (term == null || term.isBlank()) {
            throw new SQLException("Encountered missing term in semester report.");
        }

        long activeStudentCount = row.getLong("active_student_count");
        if (row.wasNull() || activeStudentCount < 0) {
            throw new SQLException("Encountered missing or negative active_student_count in semester report.");
        }

        return new SemesterStudentCount(
            semesterId,
            semesterNumber,
            academicYear,
            term,
            activeStudentCount
        );
    }
}
