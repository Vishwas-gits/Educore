package com.educore;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.model.Student;
import java.lang.reflect.Proxy;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class StudentDaoTest {

    @Test
    void formatLookupPreservesExactDayOneOutputWithActiveSemester() {
        Student student = new Student(
            1L,
            "CSE001",
            "Nila Demo",
            "nila@example.org",
            null,
            null,
            1L,
            "CSE",
            "Computer Science and Engineering",
            "ACTIVE",
            3
        );

        assertEquals(
            "CSE001 | Nila Demo | CSE | Semester 3",
            StudentDao.formatLookup(Optional.of(student))
        );
    }

    @Test
    void formatLookupPreservesOutputWithoutActiveSemester() {
        Student student = new Student(
            2L,
            "CSE002",
            "Asha Test",
            "asha@example.org",
            null,
            null,
            1L,
            "CSE",
            "Computer Science and Engineering",
            "ACTIVE",
            null
        );

        assertEquals(
            "CSE002 | Asha Test | CSE | No active semester",
            StudentDao.formatLookup(Optional.of(student))
        );
    }

    @Test
    void formatLookupReturnsNotFoundMessageForEmptyOptional() {
        assertEquals("No student found", StudentDao.formatLookup(Optional.empty()));
    }

    @Test
    void lookupReturnsNotFoundForBlankOrNullInputWithoutTouchingDatabase() throws SQLException {
        assertEquals("No student found", StudentDao.lookup(null));
        assertEquals("No student found", StudentDao.lookup("   "));
    }

    @Test
    void mapRowHandlesNullableSemesterPhoneAndDateOfBirth() throws SQLException {
        Map<String, Object> values = new HashMap<>();
        values.put("student_id", 10L);
        values.put("register_number", "CSE010");
        values.put("student_name", "No Enrollment Student");
        values.put("email", "cse010@example.org");
        values.put("phone", null);
        values.put("date_of_birth", null);
        values.put("department_id", 1L);
        values.put("department_code", "CSE");
        values.put("department_name", "Computer Science and Engineering");
        values.put("status", "ACTIVE");
        values.put("semester_number", null);

        Student student = StudentDao.mapRow(stubResultSet(values));

        assertEquals(10L, student.studentId());
        assertEquals("CSE010", student.registerNumber());
        assertEquals("No Enrollment Student", student.studentName());
        assertEquals("cse010@example.org", student.email());
        assertNull(student.phone());
        assertNull(student.dateOfBirth());
        assertEquals(1L, student.departmentId());
        assertEquals("CSE", student.departmentCode());
        assertEquals("ACTIVE", student.status());
        assertNull(student.currentSemesterNumber());
        assertEquals("No active semester", student.currentSemesterLabel());
    }

    @Test
    void mapRowMapsPopulatedFieldsIncludingActiveSemesterAndDateOfBirth() throws SQLException {
        Map<String, Object> values = new HashMap<>();
        values.put("student_id", 1L);
        values.put("register_number", "CSE001");
        values.put("student_name", "Nila Demo");
        values.put("email", "nila@example.org");
        values.put("phone", "9876543210");
        values.put("date_of_birth", Date.valueOf(LocalDate.of(2005, 6, 15)));
        values.put("department_id", 1L);
        values.put("department_code", "CSE");
        values.put("department_name", "Computer Science and Engineering");
        values.put("status", "ACTIVE");
        values.put("semester_number", 3);

        Student student = StudentDao.mapRow(stubResultSet(values));

        assertEquals(1L, student.studentId());
        assertEquals("9876543210", student.phone());
        assertEquals(LocalDate.of(2005, 6, 15), student.dateOfBirth());
        assertEquals(3, student.currentSemesterNumber());
        assertEquals("Semester 3", student.currentSemesterLabel());
    }

    @Test
    void escapeLikeEscapesWildcardsAndBackslash() {
        assertEquals("100\\%\\_TEST\\\\A", StudentDao.escapeLike("100%_TEST\\A"));
    }

    @Test
    void buildSearchQueryKeepsActiveConditionInLeftJoinAndSupportsCombinedFilters() {
        StudentDao.SearchQuery query = StudentDao.buildSearchQuery("  ni%_la  ", 2L, 3);

        assertTrue(query.sql().contains("LEFT JOIN enrollments e ON e.student_id = s.student_id AND e.status = 'ACTIVE'"));
        assertTrue(query.sql().contains("UPPER(s.register_number) = ? OR UPPER(s.student_name) LIKE ? ESCAPE '\\'"));
        assertTrue(query.sql().contains("s.department_id = ?"));
        assertTrue(query.sql().contains("t.semester_number = ?"));
        assertTrue(query.sql().endsWith("ORDER BY s.register_number ASC, s.student_id ASC"));
        assertEquals(List.of("NI%_LA", "%NI\\%\\_LA%", 2L, 3), query.parameters());
    }

    @Test
    void buildSearchQuerySupportsFilterOnlyAndUnfilteredSearches() {
        StudentDao.SearchQuery deptOnly = StudentDao.buildSearchQuery(null, 1L, null);
        assertTrue(deptOnly.sql().contains("WHERE s.department_id = ?"));
        assertFalse(deptOnly.sql().contains("t.semester_number = ?"));
        assertEquals(List.of(1L), deptOnly.parameters());

        StudentDao.SearchQuery unfiltered = StudentDao.buildSearchQuery("   ", null, null);
        assertFalse(unfiltered.sql().contains("WHERE "));
        assertTrue(unfiltered.sql().endsWith("ORDER BY s.register_number ASC, s.student_id ASC"));
        assertTrue(unfiltered.parameters().isEmpty());
    }

    private static ResultSet stubResultSet(Map<String, Object> columns) {
        final boolean[] lastWasNull = {false};

        return (ResultSet) Proxy.newProxyInstance(
            ResultSet.class.getClassLoader(),
            new Class<?>[]{ResultSet.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if ("wasNull".equals(name)) {
                    return lastWasNull[0];
                }
                if ("getString".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? null : val.toString();
                }
                if ("getLong".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? 0L : ((Number) val).longValue();
                }
                if ("getInt".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val == null ? 0 : ((Number) val).intValue();
                }
                if ("getDate".equals(name) && args != null && args.length == 1) {
                    Object val = columns.get(args[0]);
                    lastWasNull[0] = (val == null);
                    return val;
                }
                throw new UnsupportedOperationException("Unexpected ResultSet method: " + name);
            }
        );
    }
}
