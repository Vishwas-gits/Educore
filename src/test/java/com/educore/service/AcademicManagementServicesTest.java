package com.educore.service;

import static org.junit.jupiter.api.Assertions.*;

import com.educore.dao.ArrearDao;
import com.educore.dao.BatchDao;
import com.educore.dao.DepartmentSubjectDao;
import com.educore.dao.PromotionDao;
import com.educore.dao.ReportDao;
import com.educore.dao.SectionDao;
import com.educore.dao.SubjectDao;
import com.educore.exception.ConflictException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.ArrearClearRequest;
import com.educore.model.ArrearCreateRequest;
import com.educore.model.Batch;
import com.educore.model.BatchRequest;
import com.educore.model.DashboardSummary;
import com.educore.model.GraduationRequest;
import com.educore.model.SectionRequest;
import com.educore.model.SelectivePromotionRequest;
import com.educore.model.SubjectRequest;
import com.educore.model.User;
import com.educore.model.UserRole;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AcademicManagementServicesTest {

    private static UserSession adminSession() {
        UserSession s = new UserSession();
        s.start(new User(1L, "admin", UserRole.ADMIN));
        return s;
    }

    private static UserSession staffSession() {
        UserSession s = new UserSession();
        s.start(new User(2L, "staff", UserRole.STAFF));
        return s;
    }

    @Test
    void batchServiceValidatesDurationAndEnforcesAdminAuth() {
        BatchService adminSvc = new BatchService(new BatchDao(), adminSession());
        BatchRequest valid = adminSvc.validateRequest(new BatchRequest(2026, 2030, "active"));
        assertEquals(2026, valid.admissionYear());
        assertEquals(2030, valid.graduationYear());
        assertEquals("ACTIVE", valid.status());

        assertThrows(ValidationException.class, () -> adminSvc.validateRequest(new BatchRequest(2026, 2029, "ACTIVE")));
        assertThrows(ValidationException.class, () -> adminSvc.validateRequest(new BatchRequest(1999, 2003, "ACTIVE")));
        assertThrows(ValidationException.class, () -> adminSvc.validateRequest(new BatchRequest(2026, 2030, "CLOSED")));

        BatchService staffSvc = new BatchService(new BatchDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.create(new BatchRequest(2026, 2030)));
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.delete(1L));

        BatchService unauthSvc = new BatchService(new BatchDao(), new UserSession());
        assertThrows(UnauthenticatedAccessException.class, unauthSvc::findAll);
    }

    @Test
    void sectionServiceValidatesCapacityAndAuthorization() {
        SectionService adminSvc = new SectionService(new SectionDao(), adminSession());
        assertThrows(ValidationException.class, () -> adminSvc.create(new SectionRequest(1L, 1L, "A", 61)));
        assertThrows(ValidationException.class, () -> adminSvc.create(new SectionRequest(1L, 1L, "A", 0)));
        assertThrows(ValidationException.class, () -> adminSvc.create(new SectionRequest(1L, 1L, "   ", 60)));
        assertThrows(ValidationException.class, () -> adminSvc.create(new SectionRequest(null, 1L, "A", 60)));

        SectionService staffSvc = new SectionService(new SectionDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.create(new SectionRequest(1L, 1L, "A", 60)));
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.deactivate(1L));

        assertInstanceOf(ConflictException.class,
            SectionService.translateSqlException("fail", new SQLException("cap", "72000", 20024)));
        assertInstanceOf(ConflictException.class,
            SectionService.translateSqlException("fail", new SQLException("ref", "72000", 20025)));
    }

    @Test
    void subjectServiceValidatesCodeCreditsSemesterAndAuthorization() {
        SubjectService adminSvc = new SubjectService(new SubjectDao(), new DepartmentSubjectDao(), adminSession());
        assertThrows(ValidationException.class, () -> adminSvc.createSubject(new SubjectRequest("", "DBMS", 4)));
        assertThrows(ValidationException.class, () -> adminSvc.createSubject(new SubjectRequest("CS101", "   ", 4)));
        assertThrows(ValidationException.class, () -> adminSvc.createSubject(new SubjectRequest("CS101", "DBMS", 0)));
        assertThrows(ValidationException.class, () -> adminSvc.createSubject(new SubjectRequest("CS101", "DBMS", 11)));
        assertThrows(ValidationException.class, () -> adminSvc.assignSubjectToDepartment(1L, 1L, 9));
        assertThrows(ValidationException.class, () -> adminSvc.assignSubjectToDepartment(1L, 1L, 0));

        SubjectService staffSvc = new SubjectService(new SubjectDao(), new DepartmentSubjectDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.createSubject(new SubjectRequest("CS101", "DBMS", 4)));
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.assignSubjectToDepartment(1L, 1L, 3));
    }

    @Test
    void arrearServiceValidatesAuthRemarksAndErrorCodes() {
        ArrearService staffSvc = new ArrearService(new ArrearDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class,
            () -> staffSvc.addArrear(new ArrearCreateRequest(1L, 1L, LocalDate.now(), "test")));
        assertThrows(UnauthorizedAccessException.class,
            () -> staffSvc.clearArrear(new ArrearClearRequest(1L, LocalDate.now(), "cleared")));

        ArrearService adminSvc = new ArrearService(new ArrearDao(), adminSession());
        assertThrows(ValidationException.class, () -> adminSvc.addArrear(null));
        assertThrows(ValidationException.class, () -> adminSvc.clearArrear(null));
        assertThrows(ValidationException.class, () -> adminSvc.findByStudent(-1L));

        assertInstanceOf(ConflictException.class,
            ArrearService.translateSqlException("fail", new SQLException("immutable", "72000", 20032)));
        assertInstanceOf(ValidationException.class,
            ArrearService.translateSqlException("fail", new SQLException("dept", "72000", 20034)));
        assertInstanceOf(ValidationException.class,
            ArrearService.translateSqlException("fail", new SQLException("sem", "72000", 20035)));
    }

    @Test
    void promotionAndGraduationEnforceAuthDuplicateSelectionAndErrorTranslation() {
        PromotionService staffSvc = new PromotionService(new PromotionDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class,
            () -> staffSvc.promoteSelectedStudents(new SelectivePromotionRequest(List.of(1L), 2L)));
        assertThrows(UnauthorizedAccessException.class,
            () -> staffSvc.graduateStudent(1L));
        assertThrows(UnauthorizedAccessException.class,
            () -> staffSvc.graduateSelectedStudents(new GraduationRequest(List.of(1L))));

        PromotionService adminSvc = new PromotionService(new PromotionDao(), adminSession());
        assertThrows(ValidationException.class,
            () -> adminSvc.promoteSelectedStudents(new SelectivePromotionRequest(List.of(10L, 10L), 2L)));
        assertThrows(ValidationException.class,
            () -> adminSvc.promoteSelectedStudents(new SelectivePromotionRequest(List.of(), 2L)));
        assertThrows(ValidationException.class,
            () -> adminSvc.graduateSelectedStudents(new GraduationRequest(List.of(5L, 5L))));

        assertInstanceOf(ConflictException.class,
            PromotionService.translatePromotionSqlException(new SQLException("pending arrears", "72000", 20011)));
        assertInstanceOf(ConflictException.class,
            PromotionService.translatePromotionSqlException(new SQLException("already graduated", "72000", 20012)));
        assertInstanceOf(ConflictException.class,
            PromotionService.translatePromotionSqlException(new SQLException("not sem 8", "72000", 20013)));
    }

    @Test
    void reportServiceRequiresAuthAndReturnsDashboardSummary() {
        ReportService unauth = new ReportService(new ReportDao(), new UserSession());
        assertThrows(UnauthenticatedAccessException.class, unauth::getDashboardSummary);
        assertThrows(UnauthenticatedAccessException.class, unauth::getBatchStudentCounts);
        assertThrows(UnauthenticatedAccessException.class, () -> unauth.getSectionCapacityReports(null, null));
        assertThrows(UnauthenticatedAccessException.class, unauth::getDepartmentArrearReports);
        assertThrows(UnauthenticatedAccessException.class, unauth::getSubjectArrearReports);

        DashboardSummary summary = new DashboardSummary(2160, 2160, 5, 4, 36, 108, 117, 1539, 0);
        assertEquals(108, summary.studentsWithPendingArrears());
        assertEquals(117, summary.totalPendingSubjectArrears());
        assertTrue(summary.totalPendingSubjectArrears() > summary.studentsWithPendingArrears());
    }

    @Test
    void batchRecordFormatsLabelCorrectly() {
        Batch b = new Batch(1L, 2026, 2030, "ACTIVE");
        assertEquals("2026-2030", b.label());
        assertTrue(b.isActive());
    }

    @Test
    void mandatorySectionAssignmentRejectsNullOrInvalidSectionId() {
        StudentService adminSvc = new StudentService(new com.educore.StudentDao(), adminSession());
        assertThrows(ValidationException.class, () -> adminSvc.validateCreateRequest(
            new com.educore.model.StudentCreateRequest("26CSEA001", "Test", "t@edu.org", null, null, 1L)
        ));
        assertThrows(ValidationException.class, () -> adminSvc.validateCreateRequest(
            new com.educore.model.StudentCreateRequest("26CSEA001", "Test", "t@edu.org", null, null, 1L, 0L)
        ));
        assertThrows(ValidationException.class, () -> adminSvc.validateCreateRequest(
            new com.educore.model.StudentCreateRequest("26CSEA001", "Test", "t@edu.org", null, null, 1L, 10L, -1L)
        ));

        StudentService staffSvc = new StudentService(new com.educore.StudentDao(), staffSession());
        assertThrows(UnauthorizedAccessException.class, () -> staffSvc.assignSectionToLegacyStudent(1L, 10L));
    }

    @Test
    void batchAndSemesterConsistencyEnforcesFourYearSchedule() {
        // 2026-2030 batch schedule
        assertEquals("2026-2027", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 1));
        assertEquals("2026-2027", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 2));
        assertEquals("2027-2028", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 3));
        assertEquals("2027-2028", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 4));
        assertEquals("2028-2029", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 5));
        assertEquals("2028-2029", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 6));
        assertEquals("2029-2030", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 7));
        assertEquals("2029-2030", AcademicTermPolicy.expectedAcademicYearForBatchAndSemester(2026, 8));

        // Academic year before admission rejected
        assertThrows(ValidationException.class, () ->
            AcademicTermPolicy.validateAcademicYearNotBeforeAdmission(2026, "2025-2026"));

        // Valid initial enrollment passes; mismatched year rejected
        assertDoesNotThrow(() -> AcademicTermPolicy.validateInitialEnrollmentForBatch(2026, 2030, 1, "2026-2027", "ODD"));
        assertThrows(ValidationException.class, () ->
            AcademicTermPolicy.validateInitialEnrollmentForBatch(2026, 2030, 1, "2027-2028", "ODD"));
        assertThrows(ValidationException.class, () ->
            AcademicTermPolicy.validateInitialEnrollmentForBatch(2026, 2030, 3, "2026-2027", "ODD"));

        // Filtering eligible initial enrollments for 2026-2030 student
        com.educore.model.Student batch2026 = new com.educore.model.Student(
            1L, "26CSEA001", "Nila", "n@edu.org", null, null, 1L, "CSE", "CSE", "ACTIVE", null,
            10L, "A", 1L, 2026, 2030, null, null, 0, false
        );
        com.educore.model.Semester s1Good = new com.educore.model.Semester(1L, 1, "2026-2027", "ODD");
        com.educore.model.Semester s1PreAdm = new com.educore.model.Semester(2L, 1, "2025-2026", "ODD");
        com.educore.model.Semester s3WrongYr = new com.educore.model.Semester(3L, 3, "2026-2027", "ODD");
        List<com.educore.model.Semester> eligible = AcademicTermPolicy.filterEligibleInitialEnrollments(
            batch2026, List.of(s1Good, s1PreAdm, s3WrongYr)
        );
        assertEquals(List.of(s1Good), eligible);
    }
}
