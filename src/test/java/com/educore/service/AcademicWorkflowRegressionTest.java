package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.StudentDao;
import com.educore.dao.DepartmentDao;
import com.educore.dao.EnrollmentDao;
import com.educore.dao.PromotionDao;
import com.educore.dao.ReportDao;
import com.educore.dao.SemesterDao;
import com.educore.dao.UserDao;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.EnrollmentStatus;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.SemesterStudentCount;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Offline end-to-end academic workflow regression tests across AuthService, StudentService,
 * DepartmentService, SemesterService, EnrollmentService, ReportService, and PromotionService
 * sharing a single UserSession.
 *
 * <p>Note: Uses in-memory stub DAOs to verify cross-service orchestration, authorization,
 * validation, and exception contracts offline. Real Oracle SQL, PL/SQL, and database rollback
 * behavior must still be verified via Phase4LiveOracleRunner against EDUCORE_VERIFY.
 */
class AcademicWorkflowRegressionTest {

    @Test
    void fullAcademicWorkflowRegisterEnrollPromoteReportAndLogout() {
        UserSession session = new UserSession();
        InMemoryAcademicState state = new InMemoryAcademicState();

        PasswordHasher passwordHasher = new PasswordHasher();
        char[] adminPass = "AdminPass#2027".toCharArray();
        String adminHash = passwordHasher.hash(adminPass);
        state.users.put("admin", new UserCredentials(new User(1000L, "admin", UserRole.ADMIN), adminHash));

        AuthService authService = new AuthService(state.userDao(), passwordHasher, session);
        DepartmentService departmentService = new DepartmentService(state.departmentDao(), session);
        SemesterService semesterService = new SemesterService(state.semesterDao(), session);
        StudentService studentService = new StudentService(state.studentDao(), session);
        EnrollmentService enrollmentService = new EnrollmentService(state.enrollmentDao(), session);
        ReportService reportService = new ReportService(state.reportDao(), session);
        PromotionService promotionService = new PromotionService(state.promotionDao(), session);

        // 1. Login as ADMIN
        User loggedIn = authService.login("admin", "AdminPass#2027".toCharArray());
        assertEquals(1000L, loggedIn.userId());

        // 2. Create departments (CSE with student, ECE empty) & semesters (Sem 3 and Sem 4)
        Department cse = departmentService.createDepartment(new DepartmentRequest("cse", "Computer Science"));
        Department ece = departmentService.createDepartment(new DepartmentRequest("ece", "Electronics"));
        Semester sem3 = semesterService.createSemester(new SemesterRequest(3, "2026-2027", "odd"));
        Semester sem4 = semesterService.createSemester(new SemesterRequest(4, "2026-2027", "even"));

        // 3. Register student
        Student student = studentService.createStudent(new StudentCreateRequest(
            "cse901", "Nila Workflow", "NILA901@EDUCORE.EDU", "9876543210", LocalDate.of(2005, 5, 10), cse.departmentId(), 1L
        ));
        assertEquals("CSE901", student.registerNumber());

        // 4. Initial active enrollment in Semester 3 + active lookup + history
        Enrollment initial = enrollmentService.createActiveEnrollment(
            new EnrollmentCreateRequest(student.studentId(), sem3.semesterId())
        );
        assertEquals(EnrollmentStatus.ACTIVE, initial.status());
        assertEquals(3, initial.semesterNumber());

        Enrollment activeBefore = enrollmentService.findActiveEnrollmentByStudentId(student.studentId()).orElseThrow();
        assertEquals(initial.enrollmentId(), activeBefore.enrollmentId());
        assertEquals(1, enrollmentService.listEnrollmentHistoryByStudentId(student.studentId()).size());

        // 5. Department and semester reports before promotion
        List<DepartmentStudentCount> deptReport = reportService.getDepartmentStudentCounts();
        assertEquals(2, deptReport.size());
        assertEquals(1L, deptReport.stream().filter(d -> d.departmentId().equals(cse.departmentId())).findFirst().orElseThrow().studentCount());
        assertEquals(0L, deptReport.stream().filter(d -> d.departmentId().equals(ece.departmentId())).findFirst().orElseThrow().studentCount());

        List<SemesterStudentCount> semReportBefore = reportService.getCurrentSemesterStudentCounts();
        assertEquals(1L, semReportBefore.stream().filter(s -> s.semesterId().equals(sem3.semesterId())).findFirst().orElseThrow().activeStudentCount());
        assertEquals(0L, semReportBefore.stream().filter(s -> s.semesterId().equals(sem4.semesterId())).findFirst().orElseThrow().activeStudentCount());

        // 6. Sequential promotion Sem 3 -> Sem 4
        Enrollment promoted = promotionService.promoteStudent(student.studentId(), sem4.semesterId());
        assertEquals(EnrollmentStatus.ACTIVE, promoted.status());
        assertEquals(4, promoted.semesterNumber());
        assertEquals(1000L, state.lastPromotionUserId);

        // 7. Active lookup, history preservation, and updated semester report
        Enrollment activeAfter = enrollmentService.findActiveEnrollmentByStudentId(student.studentId()).orElseThrow();
        assertEquals(sem4.semesterId(), activeAfter.semesterId());

        List<Enrollment> history = enrollmentService.listEnrollmentHistoryByStudentId(student.studentId());
        assertEquals(2, history.size());
        assertTrue(history.stream().anyMatch(e -> e.semesterId().equals(sem3.semesterId()) && e.status() == EnrollmentStatus.COMPLETED));
        assertTrue(history.stream().anyMatch(e -> e.semesterId().equals(sem4.semesterId()) && e.status() == EnrollmentStatus.ACTIVE));

        List<SemesterStudentCount> semReportAfter = reportService.getCurrentSemesterStudentCounts();
        assertEquals(0L, semReportAfter.stream().filter(s -> s.semesterId().equals(sem3.semesterId())).findFirst().orElseThrow().activeStudentCount());
        assertEquals(1L, semReportAfter.stream().filter(s -> s.semesterId().equals(sem4.semesterId())).findFirst().orElseThrow().activeStudentCount());

        // 8. Logout blocks all protected academic services
        authService.logout();
        assertFalse(session.isAuthenticated());
        assertThrows(UnauthenticatedAccessException.class, departmentService::listDepartments);
        assertThrows(UnauthenticatedAccessException.class, semesterService::listSemesters);
        assertThrows(UnauthenticatedAccessException.class, () -> enrollmentService.findActiveEnrollmentByStudentId(student.studentId()));
        assertThrows(UnauthenticatedAccessException.class, reportService::getDepartmentStudentCounts);
        assertThrows(UnauthenticatedAccessException.class, reportService::getCurrentSemesterStudentCounts);
        assertThrows(UnauthenticatedAccessException.class, () -> promotionService.promoteStudent(student.studentId(), sem4.semesterId()));
    }

    @Test
    void rejectsInvalidTransitionsFinalSemesterDuplicatePromotionAndStaffWrites() {
        UserSession session = new UserSession();
        InMemoryAcademicState state = new InMemoryAcademicState();

        DepartmentService departmentService = new DepartmentService(state.departmentDao(), session);
        SemesterService semesterService = new SemesterService(state.semesterDao(), session);
        EnrollmentService enrollmentService = new EnrollmentService(state.enrollmentDao(), session);
        ReportService reportService = new ReportService(state.reportDao(), session);
        PromotionService promotionService = new PromotionService(state.promotionDao(), session);

        // STAFF can read reports/lists but cannot perform academic writes or promotions
        session.start(new User(2000L, "staff", UserRole.STAFF));
        assertTrue(departmentService.listDepartments().isEmpty());
        assertTrue(semesterService.listSemesters().isEmpty());
        assertTrue(reportService.getDepartmentStudentCounts().isEmpty());
        assertTrue(reportService.getCurrentSemesterStudentCounts().isEmpty());
        assertThrows(UnauthorizedAccessException.class, () -> departmentService.createDepartment(new DepartmentRequest("IT", "Info Tech")));
        assertThrows(UnauthorizedAccessException.class, () -> semesterService.createSemester(new SemesterRequest(1, "2026-2027", "ODD")));
        assertThrows(UnauthorizedAccessException.class, () -> enrollmentService.createActiveEnrollment(new EnrollmentCreateRequest(1L, 1L)));
        assertThrows(UnauthorizedAccessException.class, () -> promotionService.promoteStudent(1L, 2L));

        // ADMIN triggers business-rule rejections from procedure error codes
        session.start(new User(1000L, "admin", UserRole.ADMIN));
        state.nextPromotionError = new SQLException("ORA-20006: non-sequential", "72000", 20006);
        assertThrows(ValidationException.class, () -> promotionService.promoteStudent(1001L, 1007L));

        state.nextPromotionError = new SQLException("ORA-20004: final semester", "72000", 20004);
        assertThrows(ConflictException.class, () -> promotionService.promoteStudent(1001L, 1008L));

        state.nextPromotionError = new SQLException("ORA-20007: duplicate target", "72000", 20007);
        assertThrows(ConflictException.class, () -> promotionService.promoteStudent(1001L, 1004L));

        state.nextPromotionError = new SQLException("ORA-20008: invalid audit user", "72000", 20008);
        DataAccessException auditEx = assertThrows(DataAccessException.class, () -> promotionService.promoteStudent(1001L, 1004L));
        assertEquals(20008, auditEx.getVendorErrorCode());
    }

    private static final class InMemoryAcademicState {
        final Map<String, UserCredentials> users = new LinkedHashMap<>();
        final Map<Long, Department> departments = new LinkedHashMap<>();
        final Map<Long, Semester> semesters = new LinkedHashMap<>();
        final Map<Long, Student> students = new LinkedHashMap<>();
        final List<Enrollment> enrollments = new ArrayList<>();
        long nextDeptId = 100L;
        long nextSemId = 200L;
        long nextStudentId = 300L;
        long nextEnrollmentId = 400L;
        Long lastPromotionUserId;
        SQLException nextPromotionError;

        UserDao userDao() {
            return new UserDao() {
                @Override
                public Optional<UserCredentials> findByUsername(String username) {
                    return Optional.ofNullable(users.get(username));
                }
            };
        }

        DepartmentDao departmentDao() {
            return new DepartmentDao() {
                @Override
                public List<Department> findAll() {
                    return List.copyOf(departments.values());
                }

                @Override
                public Department create(DepartmentRequest req) {
                    Department d = new Department(++nextDeptId, req.departmentCode(), req.departmentName());
                    departments.put(d.departmentId(), d);
                    return d;
                }
            };
        }

        SemesterDao semesterDao() {
            return new SemesterDao() {
                @Override
                public List<Semester> findAll() {
                    return List.copyOf(semesters.values());
                }

                @Override
                public Semester create(SemesterRequest req) {
                    Semester s = new Semester(++nextSemId, req.semesterNumber(), req.academicYear(), req.term());
                    semesters.put(s.semesterId(), s);
                    return s;
                }
            };
        }

        StudentDao studentDao() {
            return new StudentDao() {
                @Override
                public Student create(StudentCreateRequest req) {
                    Department d = departments.get(req.departmentId());
                    Student s = new Student(
                        ++nextStudentId, req.registerNumber(), req.studentName(), req.email(),
                        req.phone(), req.dateOfBirth(), d.departmentId(), d.departmentCode(),
                        d.departmentName(), "ACTIVE", null
                    );
                    students.put(s.studentId(), s);
                    return s;
                }
            };
        }

        EnrollmentDao enrollmentDao() {
            return new EnrollmentDao() {
                @Override
                public Enrollment createActive(EnrollmentCreateRequest req) {
                    Semester sem = semesters.get(req.semesterId());
                    Enrollment e = new Enrollment(
                        ++nextEnrollmentId, req.studentId(), sem.semesterId(),
                        LocalDateTime.of(2027, 1, 1, 12, 0), EnrollmentStatus.ACTIVE,
                        sem.semesterNumber(), sem.academicYear(), sem.term()
                    );
                    enrollments.add(e);
                    return e;
                }

                @Override
                public Optional<Enrollment> findActiveByStudentId(Long studentId) {
                    return enrollments.stream()
                        .filter(e -> e.studentId().equals(studentId) && e.status() == EnrollmentStatus.ACTIVE)
                        .findFirst();
                }

                @Override
                public List<Enrollment> findHistoryByStudentId(Long studentId) {
                    return enrollments.stream().filter(e -> e.studentId().equals(studentId)).toList();
                }
            };
        }

        ReportDao reportDao() {
            return new ReportDao() {
                @Override
                public List<DepartmentStudentCount> getDepartmentStudentCounts() {
                    return departments.values().stream()
                        .map(d -> new DepartmentStudentCount(
                            d.departmentId(), d.departmentCode(), d.departmentName(),
                            students.values().stream().filter(s -> s.departmentId().equals(d.departmentId())).count()
                        ))
                        .toList();
                }

                @Override
                public List<SemesterStudentCount> getCurrentSemesterStudentCounts() {
                    return semesters.values().stream()
                        .map(sem -> new SemesterStudentCount(
                            sem.semesterId(), sem.semesterNumber(), sem.academicYear(), sem.term(),
                            enrollments.stream().filter(
                                e -> e.semesterId().equals(sem.semesterId()) && e.status() == EnrollmentStatus.ACTIVE
                            ).count()
                        ))
                        .toList();
                }
            };
        }

        PromotionDao promotionDao() {
            return new PromotionDao() {
                @Override
                public Enrollment promoteStudent(Long studentId, Long targetSemesterId, Long applicationUserId)
                        throws SQLException {
                    lastPromotionUserId = applicationUserId;
                    if (nextPromotionError != null) {
                        SQLException ex = nextPromotionError;
                        nextPromotionError = null;
                        throw ex;
                    }
                    for (int i = 0; i < enrollments.size(); i++) {
                        Enrollment existing = enrollments.get(i);
                        if (existing.studentId().equals(studentId) && existing.status() == EnrollmentStatus.ACTIVE) {
                            enrollments.set(i, new Enrollment(
                                existing.enrollmentId(), existing.studentId(), existing.semesterId(),
                                existing.enrollmentDate(), EnrollmentStatus.COMPLETED,
                                existing.semesterNumber(), existing.academicYear(), existing.term()
                            ));
                        }
                    }
                    Semester target = semesters.get(targetSemesterId);
                    Enrollment next = new Enrollment(
                        ++nextEnrollmentId, studentId, target.semesterId(),
                        LocalDateTime.of(2027, 1, 1, 18, 0), EnrollmentStatus.ACTIVE,
                        target.semesterNumber(), target.academicYear(), target.term()
                    );
                    enrollments.add(next);
                    return next;
                }
            };
        }
    }
}
