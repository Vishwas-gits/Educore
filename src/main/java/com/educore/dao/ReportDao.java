package com.educore.dao;

import com.educore.DatabaseConnection;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.SemesterStudentCount;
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

    public ReportDao() {
    }

    public List<DepartmentStudentCount> getDepartmentStudentCounts() throws SQLException {
        return getDepartmentStudentCounts(DatabaseConnection::getConnection);
    }

    public List<SemesterStudentCount> getCurrentSemesterStudentCounts() throws SQLException {
        return getCurrentSemesterStudentCounts(DatabaseConnection::getConnection);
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
