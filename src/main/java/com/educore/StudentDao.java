package com.educore;

import com.educore.model.Student;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public final class StudentDao {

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
                   t.semester_number
            FROM students s
            JOIN departments d ON d.department_id = s.department_id
            LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'
            LEFT JOIN semesters t ON t.semester_id = e.semester_id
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
        SearchQuery searchQuery = buildSearchQuery(keyword, departmentId, activeSemester);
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
            currentSemesterNumber
        );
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

    record SearchQuery(String sql, List<Object> parameters) {
    }
}
