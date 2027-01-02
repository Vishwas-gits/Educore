package com.educore.integration;

import com.educore.DatabaseConnection;
import com.educore.exception.ConflictException;
import com.educore.exception.ValidationException;
import com.educore.model.ArrearClearRequest;
import com.educore.model.ArrearCreateRequest;
import com.educore.model.Batch;
import com.educore.model.BatchRequest;
import com.educore.model.DashboardSummary;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.DepartmentSubject;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.GraduationRequest;
import com.educore.model.PromotionCandidate;
import com.educore.model.PromotionResult;
import com.educore.model.Section;
import com.educore.model.SectionRequest;
import com.educore.model.SelectivePromotionRequest;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.Student;
import com.educore.model.StudentArrear;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import com.educore.model.Subject;
import com.educore.model.SubjectRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import com.educore.security.PasswordHasher;
import com.educore.service.ArrearService;
import com.educore.service.AuthService;
import com.educore.service.BatchService;
import com.educore.service.DepartmentService;
import com.educore.service.EnrollmentService;
import com.educore.service.PromotionService;
import com.educore.service.ReportService;
import com.educore.service.SectionService;
import com.educore.service.SemesterService;
import com.educore.service.StudentService;
import com.educore.service.SubjectService;
import com.educore.service.UserSession;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Live Oracle end-to-end verification runner for Academic Management enhancements.
 * Strictly refuses to run against protected EDUCORE or EDUCORE_VERIFY schemas.
 */
public final class AcademicManagementLiveOracleRunner {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        String currentUser;
        String runnerUsername = "lvt_live_admin";
        char[] runnerPassword = "LiveTestPass2026!".toCharArray();
        try (Connection db = DatabaseConnection.getConnection()) {
            try (PreparedStatement ps = db.prepareStatement("SELECT USER FROM dual");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                currentUser = rs.getString(1);
            }
            if ("EDUCORE".equalsIgnoreCase(currentUser) || "EDUCORE_VERIFY".equalsIgnoreCase(currentUser)) {
                throw new IllegalStateException("SAFETY ABORT: Refusing to run live integration runner on " + currentUser);
            }
            try (PreparedStatement ps = db.prepareStatement("DELETE FROM users WHERE username = ?")) {
                ps.setString(1, runnerUsername);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = db.prepareStatement(
                    "INSERT INTO users (username, password_hash, user_role) VALUES (?, ?, 'ADMIN')")) {
                ps.setString(1, runnerUsername);
                ps.setString(2, new PasswordHasher().hash(runnerPassword));
                ps.executeUpdate();
            }
        }

        UserSession session = new UserSession();
        AuthService authSvc = new AuthService(session);
        User authenticated = authSvc.login(runnerUsername, runnerPassword);
        System.out.println("Connected to isolated Oracle schema: " + currentUser + " (authenticated admin user_id=" + authenticated.userId() + ")");

        DepartmentService deptSvc = new DepartmentService(session);
        BatchService batchSvc = new BatchService(session);
        SectionService secSvc = new SectionService(session);
        SubjectService subjSvc = new SubjectService(session);
        SemesterService semSvc = new SemesterService(session);
        StudentService stuSvc = new StudentService(session);
        EnrollmentService enrSvc = new EnrollmentService(session);
        ArrearService arrSvc = new ArrearService(session);
        PromotionService promoSvc = new PromotionService(session);
        ReportService reportSvc = new ReportService(session);

        // 1. Verify Dashboard Summary & Reports on 2,160-student dataset
        DashboardSummary summary = reportSvc.getDashboardSummary();
        check(summary.totalStudents() == 2160, "Dashboard totalStudents == 2160 (got " + summary.totalStudents() + ")");
        check(summary.departmentCount() == 5, "Dashboard departmentCount == 5");
        check(summary.batchCount() == 4, "Dashboard batchCount == 4");
        check(summary.sectionCount() == 36, "Dashboard sectionCount == 36");
        check(summary.studentsWithPendingArrears() == 108, "Distinct arrear students == 108 (got " + summary.studentsWithPendingArrears() + ")");
        check(summary.totalPendingSubjectArrears() == 117, "Total pending subject arrears == 117 (got " + summary.totalPendingSubjectArrears() + ")");
        check(reportSvc.getBatchStudentCounts().size() == 4, "Batch student count report has 4 rows");
        check(reportSvc.getSectionCapacityReports(null, null).size() == 36, "Section capacity report has 36 rows");
        check(reportSvc.getDepartmentArrearReports().size() == 5, "Department arrear report has 5 rows");

        // 2. Isolated synthetic workflow (cleaned up at end)
        Department d1 = null, d2 = null;
        Batch batch = null;
        Section sec1 = null, secCap2 = null;
        Subject sub1 = null, sub2 = null;
        DepartmentSubject ds1 = null, ds2 = null, ds8 = null;
        Semester sem1 = null, sem2 = null, sem8 = null;
        Student sA = null, sB = null, sC = null, sG = null;

        try {
            d1 = deptSvc.createDepartment(new DepartmentRequest("LVT1", "Live Test Dept 1"));
            d2 = deptSvc.createDepartment(new DepartmentRequest("LVT2", "Live Test Dept 2"));
            batch = batchSvc.create(new BatchRequest(2050, 2054, "ACTIVE"));
            sec1 = secSvc.create(new SectionRequest(d1.departmentId(), batch.batchId(), "A", 60, "ACTIVE"));
            secCap2 = secSvc.create(new SectionRequest(d1.departmentId(), batch.batchId(), "B", 1, "ACTIVE"));
            check(sec1.availableSeats() == 60, "New section has 60 available seats");

            // 3. Concurrency test: 2 simultaneous registrations competing for the final 1 seat in secCap2
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch go = new CountDownLatch(1);
            AtomicInteger wins = new AtomicInteger();
            AtomicInteger conflicts = new AtomicInteger();
            long deptIdFinal = d1.departmentId();
            long secCap2Id = secCap2.sectionId();

            Future<Student> f1 = pool.submit(() -> {
                ready.countDown(); go.await();
                try {
                    Student st = stuSvc.createStudent(new StudentCreateRequest("LVTC1", "Concurrent 1", "lvtc1@test.edu", null, null, deptIdFinal, secCap2Id));
                    wins.incrementAndGet();
                    return st;
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                    return null;
                }
            });
            Future<Student> f2 = pool.submit(() -> {
                ready.countDown(); go.await();
                try {
                    Student st = stuSvc.createStudent(new StudentCreateRequest("LVTC2", "Concurrent 2", "lvtc2@test.edu", null, null, deptIdFinal, secCap2Id));
                    wins.incrementAndGet();
                    return st;
                } catch (ConflictException ex) {
                    conflicts.incrementAndGet();
                    return null;
                }
            });
            ready.await();
            go.countDown();
            Student r1 = f1.get();
            Student r2 = f2.get();
            Student winner = r1 != null ? r1 : r2;
            pool.shutdown();
            check(wins.get() == 1 && conflicts.get() == 1,
                "Concurrent final-seat test: exactly 1 win and 1 conflict (wins=" + wins.get() + ", conflicts=" + conflicts.get() + ")");
            if (winner != null) stuSvc.deleteStudent(winner.studentId());

            // 4. Permanent section immutability on student update
            sA = stuSvc.createStudent(new StudentCreateRequest("LVTSA", "Student A", "lvtsa@test.edu", null, null, d1.departmentId(), sec1.sectionId()));
            sB = stuSvc.createStudent(new StudentCreateRequest("LVTSB", "Student B", "lvtsb@test.edu", null, null, d1.departmentId(), sec1.sectionId()));
            sC = stuSvc.createStudent(new StudentCreateRequest("LVTSC", "Student C", "lvtsc@test.edu", null, null, d1.departmentId(), sec1.sectionId()));
            sG = stuSvc.createStudent(new StudentCreateRequest("LVTSG", "Student Grad", "lvtsg@test.edu", null, null, d1.departmentId(), sec1.sectionId()));

            long sAId = sA.studentId();
            long d2Id = d2.departmentId();
            expectThrows(ValidationException.class, () ->
                stuSvc.updateStudent(sAId, new StudentUpdateRequest("Student A", "lvtsa@test.edu", null, null, d2Id)),
                "Cross-department update on section-assigned student rejected");

            // 5. Subjects, Curriculum, Enrollments & Arrears
            sub1 = subjSvc.createSubject(new SubjectRequest("LVT101", "Live Test Subj 1", 4));
            sub2 = subjSvc.createSubject(new SubjectRequest("LVT102", "Live Test Subj 2", 3));
            ds1 = subjSvc.assignSubjectToDepartment(d1.departmentId(), sub1.subjectId(), 1);
            ds2 = subjSvc.assignSubjectToDepartment(d1.departmentId(), sub2.subjectId(), 1);
            ds8 = subjSvc.assignSubjectToDepartment(d1.departmentId(), sub1.subjectId(), 8);

            sem1 = semSvc.createSemester(new SemesterRequest(1, "2050-2051", "ODD"));
            sem2 = semSvc.createSemester(new SemesterRequest(2, "2050-2051", "EVEN"));
            sem8 = semSvc.createSemester(new SemesterRequest(8, "2053-2054", "EVEN"));

            Enrollment eA = enrSvc.createActiveEnrollment(new EnrollmentCreateRequest(sA.studentId(), sem1.semesterId()));
            Enrollment eB = enrSvc.createActiveEnrollment(new EnrollmentCreateRequest(sB.studentId(), sem1.semesterId()));
            Enrollment eC = enrSvc.createActiveEnrollment(new EnrollmentCreateRequest(sC.studentId(), sem1.semesterId()));
            Enrollment eG = enrSvc.createActiveEnrollment(new EnrollmentCreateRequest(sG.studentId(), sem8.semesterId()));

            // Add 2 pending arrears to Student B
            StudentArrear arr1 = arrSvc.addArrear(new ArrearCreateRequest(eB.enrollmentId(), ds1.departmentSubjectId(), LocalDate.now(), "Failed midterm"));
            StudentArrear arr2 = arrSvc.addArrear(new ArrearCreateRequest(eB.enrollmentId(), ds2.departmentSubjectId(), LocalDate.now(), "Failed lab"));
            check(arrSvc.findByStudent(sB.studentId()).size() == 2, "Student B has 2 pending arrears");

            // 6. Selective promotion mixed group rollback (sA eligible + sB blocked -> ENTIRE group rolls back!)
            long sem2Id = sem2.semesterId();
            long sBId = sB.studentId();
            expectThrows(ConflictException.class, () ->
                promoSvc.promoteSelectedStudents(new SelectivePromotionRequest(List.of(sAId, sBId), sem2Id)),
                "Mixed selective promotion with arrear-blocked student rejected");
            check(enrSvc.findActiveEnrollmentByStudentId(sAId).orElseThrow().semesterNumber() == 1,
                "Student A remained in Sem 1 after atomic group rollback");

            // Clear 1 of 2 arrears -> still blocked!
            arrSvc.clearArrear(new ArrearClearRequest(arr1.arrearId(), LocalDate.now(), "Cleared 1"));
            expectThrows(ConflictException.class, () -> promoSvc.promoteStudent(sBId, sem2Id),
                "Student B still blocked with 1 remaining arrear");

            // Clear final arrear -> eligible!
            arrSvc.clearArrear(new ArrearClearRequest(arr2.arrearId(), LocalDate.now(), "Cleared 2"));
            List<PromotionCandidate> cands = promoSvc.findCandidates(d1.departmentId(), batch.batchId(), sec1.sectionId(), 1, "2050-2051", null, "ELIGIBLE");
            check(cands.size() == 3, "All 3 Sem-1 students now eligible for selective promotion");

            // Select ONLY sA and sB (leave sC unselected!)
            PromotionResult res = promoSvc.promoteSelectedStudents(new SelectivePromotionRequest(List.of(sAId, sBId), sem2Id));
            check(res.promotedCount() == 2, "Selective promotion promoted exactly 2 students");
            check(enrSvc.findActiveEnrollmentByStudentId(sAId).orElseThrow().semesterNumber() == 2, "sA promoted to Sem 2");
            check(enrSvc.findActiveEnrollmentByStudentId(sBId).orElseThrow().semesterNumber() == 2, "sB promoted to Sem 2");
            check(enrSvc.findActiveEnrollmentByStudentId(sC.studentId()).orElseThrow().semesterNumber() == 1, "Unselected sC remained in Sem 1");

            // 7. Semester 8 Graduation workflow
            StudentArrear arrG = arrSvc.addArrear(new ArrearCreateRequest(eG.enrollmentId(), ds8.departmentSubjectId(), LocalDate.now(), "Pending capstone"));
            long sGId = sG.studentId();
            expectThrows(ConflictException.class, () -> promoSvc.graduateStudent(sGId),
                "Sem 8 student with pending arrear blocked from graduating");
            arrSvc.clearArrear(new ArrearClearRequest(arrG.arrearId(), LocalDate.now(), "Capstone passed"));

            promoSvc.graduateSelectedStudents(new GraduationRequest(List.of(sGId)));
            Student graduated = stuSvc.findById(sGId).orElseThrow();
            check("GRADUATED".equals(graduated.status()), "Student G status is now GRADUATED");
            check(enrSvc.findActiveEnrollmentByStudentId(sGId).isEmpty(), "Graduated student has no active enrollment");
            expectThrows(ConflictException.class, () -> promoSvc.graduateStudent(sGId), "Duplicate graduation rejected");
            expectThrows(ConflictException.class, () -> promoSvc.promoteStudent(sGId, sem2Id), "Graduated student promotion rejected");

            System.out.println("\n[ALL PASS] AcademicManagementLiveOracleRunner completed " + passed + " live Oracle checks.");
        } finally {
            // Cleanup all synthetic LVT* records in strict FK dependency order
            cleanup(d1, d2, batch, sec1, secCap2, sub1, sub2, sem1, sem2, sem8, sA, sB, sC, sG);
        }
    }

    private static void cleanup(
            Department d1, Department d2, Batch batch, Section sec1, Section secCap2,
            Subject sub1, Subject sub2, Semester sem1, Semester sem2, Semester sem8,
            Student sA, Student sB, Student sC, Student sG) throws Exception {
        try (Connection db = DatabaseConnection.getConnection()) {
            db.setAutoCommit(false);
            try {
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM audit_log WHERE table_name IN ('STUDENT_ARREARS','ENROLLMENTS','STUDENTS') AND record_id IN (SELECT arrear_id FROM student_arrears sa JOIN enrollments e ON e.enrollment_id=sa.enrollment_id JOIN students s ON s.student_id=e.student_id WHERE s.register_number LIKE 'LVT%') OR (table_name='ENROLLMENTS' AND record_id IN (SELECT enrollment_id FROM enrollments e JOIN students s ON s.student_id=e.student_id WHERE s.register_number LIKE 'LVT%')) OR (table_name='STUDENTS' AND record_id IN (SELECT student_id FROM students WHERE register_number LIKE 'LVT%'))")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM student_arrears WHERE enrollment_id IN (SELECT enrollment_id FROM enrollments e JOIN students s ON s.student_id=e.student_id WHERE s.register_number LIKE 'LVT%')")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM enrollments WHERE student_id IN (SELECT student_id FROM students WHERE register_number LIKE 'LVT%')")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM students WHERE register_number LIKE 'LVT%'")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM department_subjects WHERE subject_id IN (SELECT subject_id FROM subjects WHERE subject_code LIKE 'LVT%')")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM subjects WHERE subject_code LIKE 'LVT%'")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM sections WHERE department_id IN (SELECT department_id FROM departments WHERE department_code LIKE 'LVT%')")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM batches WHERE admission_year = 2050")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM semesters WHERE academic_year IN ('2050-2051','2053-2054')")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM departments WHERE department_code LIKE 'LVT%'")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = db.prepareStatement("DELETE FROM users WHERE username = 'lvt_live_admin'")) {
                    ps.executeUpdate();
                }
                db.commit();
                System.out.println("[CLEANUP PASS] All synthetic LVT* live integration records removed cleanly.");
            } catch (Exception ex) {
                db.rollback();
                throw ex;
            }
        }
    }

    private static void check(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError("FAILED: " + label);
        }
        passed++;
        System.out.println("  [PASS] " + label);
    }

    private static void expectThrows(Class<? extends Throwable> expected, Runnable action, String label) {
        try {
            action.run();
        } catch (Throwable ex) {
            if (expected.isInstance(ex)) {
                passed++;
                System.out.println("  [PASS] " + label);
                return;
            }
            throw new AssertionError("FAILED (" + label + "): expected " + expected.getSimpleName() + " but got " + ex, ex);
        }
        throw new AssertionError("FAILED (" + label + "): expected " + expected.getSimpleName() + " but nothing was thrown.");
    }
}
