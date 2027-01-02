package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.StudentDao;
import com.educore.dao.UserDao;
import com.educore.exception.ConflictException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end offline workflow regression tests exercising real AuthService, PasswordHasher,
 * shared UserSession, and StudentService together against stateful in-memory test doubles.
 */
class StudentCrudWorkflowRegressionTest {

    private PasswordHasher hasher;
    private InMemoryUserDao userDao;
    private InMemoryStudentDao studentDao;
    private UserSession sharedSession;
    private AuthService authService;
    private StudentService studentService;

    @BeforeEach
    void setUp() {
        hasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);
        userDao = new InMemoryUserDao();
        userDao.seed(new User(1L, "admin", UserRole.ADMIN), hasher.hash("AdminPass#2026".toCharArray()));
        userDao.seed(new User(2L, "staff", UserRole.STAFF), hasher.hash("StaffPass#2026".toCharArray()));

        studentDao = new InMemoryStudentDao(1000L);
        studentDao.addDepartment(1L, "CSE", "Computer Science and Engineering");
        studentDao.addDepartment(2L, "ECE", "Electronics and Communication Engineering");

        sharedSession = new UserSession();
        authService = new AuthService(userDao, hasher, sharedSession);
        studentService = new StudentService(studentDao, sharedSession);
    }

    @Test
    void adminLoginCreateLookupUpdateSearchAndLogoutWorkflowWithLargeIds() {
        // 1. Login as ADMIN
        User loggedIn = authService.login("admin", "AdminPass#2026".toCharArray());
        assertEquals(UserRole.ADMIN, loggedIn.role());
        assertTrue(sharedSession.isAuthenticated());

        // 2. Create student -> receives large generated ID >= 1000L
        LocalDate dob = LocalDate.of(2005, 5, 10);
        Student created = studentService.createStudent(
            new StudentCreateRequest(
                "  cse1000  ",
                "  Kavya Subramanian  ",
                "  Kavya@Example.ORG  ",
                "  +91-9876543210  ",
                dob,
                1L,
                10L
            )
        );
        assertEquals(1000L, created.studentId());
        assertEquals("CSE1000", created.registerNumber());
        assertEquals("kavya@example.org", created.email());
        assertEquals("ACTIVE", created.status());

        // 3. Lookup by ID and register number immediately after creation
        Student byId = studentService.findById(1000L).orElseThrow();
        assertEquals(created, byId);
        Student byReg = studentService.findByRegisterNumber("cse1000").orElseThrow();
        assertEquals(created, byReg);

        // 4. Update profile (including Tamil name, department change, clearing optional phone/DOB)
        Student updated = studentService.updateStudent(
            1000L,
            new StudentUpdateRequest("  காவ்யா சுப்பிரமணியன்  ", "kavya.new@example.org", "  ", null, 2L)
        );
        assertEquals(1000L, updated.studentId());
        assertEquals("CSE1000", updated.registerNumber());
        assertEquals("காவ்யா சுப்பிரமணியன்", updated.studentName());
        assertEquals("kavya.new@example.org", updated.email());
        assertNull(updated.phone());
        assertNull(updated.dateOfBirth());
        assertEquals("ECE", updated.departmentCode());
        assertEquals("ACTIVE", updated.status());

        // 5. Lookup and search reflect updated details
        assertEquals(updated, studentService.findById(1000L).orElseThrow());
        List<Student> foundByNewName = studentService.search("காவ்யா");
        assertEquals(1, foundByNewName.size());
        assertEquals(1000L, foundByNewName.get(0).studentId());
        assertTrue(studentService.search("Subramanian").isEmpty());

        // 6. Logout revokes all protected reads and writes
        authService.logout();
        assertFalse(sharedSession.isAuthenticated());
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.findById(1000L));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.search("CSE1000"));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.createStudent(
            new StudentCreateRequest("CSE1001", "Blocked", "blocked@example.org", null, null, 1L)
        ));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.updateStudent(
            1000L, new StudentUpdateRequest("Blocked", "blocked@example.org", null, null, 1L)
        ));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.deactivateStudent(1000L));
        assertThrows(UnauthenticatedAccessException.class, () -> studentService.deleteStudent(1000L));
    }

    @Test
    void duplicateEmailRejectedAfterEditingWhileSelfEmailRemainsValid() {
        authService.login("admin", "AdminPass#2026".toCharArray());

        Student first = studentService.createStudent(
            new StudentCreateRequest("CSE1001", "Student One", "one@example.org", null, null, 1L, 10L)
        );
        Student second = studentService.createStudent(
            new StudentCreateRequest("CSE1002", "Student Two", "two@example.org", null, null, 1L, 10L)
        );

        // Editing second student with its own unchanged email succeeds
        Student updatedSecond = studentService.updateStudent(
            second.studentId(),
            new StudentUpdateRequest("Student Two Edited", "TWO@Example.ORG", null, null, 1L)
        );
        assertEquals("Student Two Edited", updatedSecond.studentName());
        assertEquals("two@example.org", updatedSecond.email());

        // Editing second student to collide with first student's email is rejected
        assertThrows(ConflictException.class, () -> studentService.updateStudent(
            second.studentId(),
            new StudentUpdateRequest("Student Two Edited", "one@example.org", null, null, 1L)
        ));
        assertEquals("two@example.org", studentService.findById(second.studentId()).orElseThrow().email());
        assertEquals("one@example.org", studentService.findById(first.studentId()).orElseThrow().email());
    }

    @Test
    void deactivationIsIdempotentAndEnrolledStudentsAreProtectedFromDeletionAcrossLargeIds() {
        authService.login("admin", "AdminPass#2026".toCharArray());

        Student enrolled = studentService.createStudent(
            new StudentCreateRequest("CSE2001", "Enrolled Student", "enrolled@example.org", null, null, 1L, 10L)
        );
        Student unlinked = studentService.createStudent(
            new StudentCreateRequest("ECE2002", "Unlinked Student", "unlinked@example.org", null, null, 2L, 20L)
        );
        studentDao.linkEnrollment(enrolled.studentId(), 3);

        // Deleting enrolled student is blocked and does not auto-deactivate
        ConflictException conflict = assertThrows(
            ConflictException.class,
            () -> studentService.deleteStudent(enrolled.studentId())
        );
        assertEquals(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE, conflict.getMessage());
        assertEquals("ACTIVE", studentService.findById(enrolled.studentId()).orElseThrow().status());

        // Explicit deactivation followed by repeated deactivation is idempotent and preserves semester history
        Student firstDeactivation = studentService.deactivateStudent(enrolled.studentId());
        Student secondDeactivation = studentService.deactivateStudent(enrolled.studentId());
        assertEquals("INACTIVE", firstDeactivation.status());
        assertEquals("INACTIVE", secondDeactivation.status());
        assertEquals(3, secondDeactivation.currentSemesterNumber());
        assertEquals(1, studentDao.deactivateWriteCount);

        // Unlinked student deletes permanently and disappears from lookup
        studentService.deleteStudent(unlinked.studentId());
        assertTrue(studentService.findById(unlinked.studentId()).isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> studentService.deleteStudent(unlinked.studentId()));
    }

    @Test
    void staffCanReadAndFilterByDepartmentAndSemesterCombinationsButCannotWrite() {
        authService.login("admin", "AdminPass#2026".toCharArray());
        Student cseSem3 = studentService.createStudent(
            new StudentCreateRequest("CSE3001", "Nila Demo", "nila3@example.org", null, null, 1L, 10L)
        );
        Student cseSem5 = studentService.createStudent(
            new StudentCreateRequest("CSE3002", "Nila Senior", "nila5@example.org", null, null, 1L, 10L)
        );
        Student eceSem3 = studentService.createStudent(
            new StudentCreateRequest("ECE3003", "Nila ECE", "nilaece@example.org", null, null, 2L, 20L)
        );
        studentDao.linkEnrollment(cseSem3.studentId(), 3);
        studentDao.linkEnrollment(cseSem5.studentId(), 5);
        studentDao.linkEnrollment(eceSem3.studentId(), 3);

        // Switch session to STAFF via real AuthService login
        User staff = authService.login("staff", "StaffPass#2026".toCharArray());
        assertEquals(UserRole.STAFF, staff.role());

        // STAFF can read and filter by department, semester, and combined keyword+filters
        assertTrue(studentService.findById(cseSem3.studentId()).isPresent());
        assertEquals(2, studentService.search(null, 1L, null).size());
        assertEquals(2, studentService.search(null, null, 3).size());
        assertEquals(List.of(cseSem3.studentId()),
            studentService.search(null, 1L, 3).stream().map(Student::studentId).toList());
        assertEquals(List.of(eceSem3.studentId()),
            studentService.search("nila", 2L, 3).stream().map(Student::studentId).toList());

        // STAFF cannot create, update, deactivate, or delete
        assertThrows(UnauthorizedAccessException.class, () -> studentService.createStudent(
            new StudentCreateRequest("CSE3004", "Blocked", "b@example.org", null, null, 1L)
        ));
        assertThrows(UnauthorizedAccessException.class, () -> studentService.updateStudent(
            cseSem3.studentId(), new StudentUpdateRequest("Blocked", "b@example.org", null, null, 1L)
        ));
        assertThrows(UnauthorizedAccessException.class, () -> studentService.deactivateStudent(cseSem3.studentId()));
        assertThrows(UnauthorizedAccessException.class, () -> studentService.deleteStudent(cseSem3.studentId()));
    }

    private static final class InMemoryUserDao extends UserDao {
        private final Map<String, UserCredentials> users = new HashMap<>();

        void seed(User user, String passwordHash) {
            users.put(user.username().toLowerCase(Locale.ROOT), new UserCredentials(user, passwordHash));
        }

        @Override
        public Optional<UserCredentials> findByUsername(String username) {
            if (username == null || username.isBlank()) {
                return Optional.empty();
            }
            return Optional.ofNullable(users.get(username.strip().toLowerCase(Locale.ROOT)));
        }
    }

    private static final class InMemoryStudentDao extends StudentDao {
        private long nextId;
        private final Map<Long, String[]> departments = new HashMap<>();
        private final Map<Long, Student> students = new LinkedHashMap<>();
        private final Set<Long> enrolledStudentIds = new HashSet<>();
        int deactivateWriteCount;

        InMemoryStudentDao(long startingId) {
            this.nextId = startingId;
        }

        void addDepartment(long id, String code, String name) {
            departments.put(id, new String[]{code, name});
        }

        void linkEnrollment(long studentId, int activeSemester) {
            enrolledStudentIds.add(studentId);
            Student existing = students.get(studentId);
            if (existing != null) {
                students.put(studentId, new Student(
                    existing.studentId(),
                    existing.registerNumber(),
                    existing.studentName(),
                    existing.email(),
                    existing.phone(),
                    existing.dateOfBirth(),
                    existing.departmentId(),
                    existing.departmentCode(),
                    existing.departmentName(),
                    existing.status(),
                    activeSemester
                ));
            }
        }

        @Override
        public Optional<Student> findById(Long studentId) {
            return Optional.ofNullable(students.get(studentId));
        }

        @Override
        public Optional<Student> findByRegisterNumber(String registerNumber) {
            String normalized = registerNumber.strip().toUpperCase(Locale.ROOT);
            return students.values().stream()
                .filter(s -> s.registerNumber().equalsIgnoreCase(normalized))
                .findFirst();
        }

        @Override
        public List<Student> search(String keyword, Long departmentId, Integer activeSemester) {
            return students.values().stream()
                .filter(s -> {
                    if (keyword != null && !keyword.isBlank()) {
                        String upper = keyword.strip().toUpperCase(Locale.ROOT);
                        boolean regMatch = s.registerNumber().toUpperCase(Locale.ROOT).equals(upper);
                        boolean nameMatch = s.studentName().toUpperCase(Locale.ROOT).contains(upper);
                        if (!regMatch && !nameMatch) {
                            return false;
                        }
                    }
                    if (departmentId != null && !departmentId.equals(s.departmentId())) {
                        return false;
                    }
                    if (activeSemester != null && !activeSemester.equals(s.currentSemesterNumber())) {
                        return false;
                    }
                    return true;
                })
                .sorted(Comparator.comparing(Student::registerNumber).thenComparing(Student::studentId))
                .toList();
        }

        @Override
        public Student create(StudentCreateRequest request) throws SQLException {
            String[] dept = departments.get(request.departmentId());
            if (dept == null) {
                throw new ValidationException("Selected department does not exist.");
            }
            if (students.values().stream().anyMatch(s -> s.registerNumber().equalsIgnoreCase(request.registerNumber()))) {
                throw new ConflictException("Register number already exists.");
            }
            if (students.values().stream().anyMatch(s -> s.email().equalsIgnoreCase(request.email()))) {
                throw new ConflictException("Email address already exists.");
            }
            long id = nextId++;
            Student created = new Student(
                id,
                request.registerNumber(),
                request.studentName(),
                request.email(),
                request.phone(),
                request.dateOfBirth(),
                request.departmentId(),
                dept[0],
                dept[1],
                "ACTIVE",
                null
            );
            students.put(id, created);
            return created;
        }

        @Override
        public Student update(Long studentId, StudentUpdateRequest request) throws SQLException {
            Student existing = students.get(studentId);
            if (existing == null) {
                throw new ResourceNotFoundException("Student record was not found.");
            }
            String[] dept = departments.get(request.departmentId());
            if (dept == null) {
                throw new ValidationException("Selected department does not exist.");
            }
            boolean emailTakenByOther = students.values().stream()
                .anyMatch(s -> !s.studentId().equals(studentId) && s.email().equalsIgnoreCase(request.email()));
            if (emailTakenByOther) {
                throw new ConflictException("Email address already exists.");
            }
            Student updated = new Student(
                existing.studentId(),
                existing.registerNumber(),
                request.studentName(),
                request.email(),
                request.phone(),
                request.dateOfBirth(),
                request.departmentId(),
                dept[0],
                dept[1],
                existing.status(),
                existing.currentSemesterNumber()
            );
            students.put(studentId, updated);
            return updated;
        }

        @Override
        public Student deactivateById(Long studentId) {
            Student existing = students.get(studentId);
            if (existing == null) {
                throw new ResourceNotFoundException("Student record was not found.");
            }
            if ("INACTIVE".equals(existing.status())) {
                return existing;
            }
            deactivateWriteCount++;
            Student inactive = new Student(
                existing.studentId(),
                existing.registerNumber(),
                existing.studentName(),
                existing.email(),
                existing.phone(),
                existing.dateOfBirth(),
                existing.departmentId(),
                existing.departmentCode(),
                existing.departmentName(),
                "INACTIVE",
                existing.currentSemesterNumber()
            );
            students.put(studentId, inactive);
            return inactive;
        }

        @Override
        public void deleteById(Long studentId) {
            if (!students.containsKey(studentId)) {
                throw new ResourceNotFoundException("Student record was not found.");
            }
            if (enrolledStudentIds.contains(studentId)) {
                throw new ConflictException(StudentDao.ACADEMIC_HISTORY_DELETE_CONFLICT_MESSAGE);
            }
            students.remove(studentId);
        }
    }
}
