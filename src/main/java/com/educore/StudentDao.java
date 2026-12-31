package com.educore;

import java.sql.*;

final class StudentDao {
    private static String required(String key) {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Missing " + key);
        return value;
    }

    static String lookup(String register) throws SQLException {
        String query = """
            SELECT s.register_number, s.student_name, d.department_code, t.semester_number
            FROM students s JOIN departments d ON d.department_id = s.department_id
            LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
            LEFT JOIN semesters t ON t.semester_id = e.semester_id
            WHERE s.register_number = ?
            """;
        try (Connection db = DriverManager.getConnection(required("EDU_URL"), required("EDU_USER"), required("EDU_PASSWORD"));
             PreparedStatement stmt = db.prepareStatement(query)) {
            stmt.setString(1, register);
            try (ResultSet row = stmt.executeQuery()) {
                if (!row.next()) return "No student found";
                String semester = row.getString(4);
                return String.join(" | ", row.getString(1), row.getString(2), row.getString(3),
                    semester == null ? "No active semester" : "Semester " + semester);
            }
        }
    }
}
