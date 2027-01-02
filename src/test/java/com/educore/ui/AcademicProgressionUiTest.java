package com.educore.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import com.educore.model.Semester;
import com.educore.service.AcademicTermPolicy;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class AcademicProgressionUiTest {

    private static final LocalDateTime ENROLLED_AT = LocalDateTime.of(2027, 1, 2, 10, 0);

    @Test
    void automaticallyDerivesOddAndEvenTermsForAllEightSemesters() {
        for (int sem = 1; sem <= 8; sem++) {
            String expected = (sem % 2 == 1) ? "ODD" : "EVEN";
            assertEquals(expected, EduCoreManagementPanel.deriveTermForSemester(sem));
        }
    }

    @Test
    void filtersEligiblePromotionTargetsByCurrentEnrollmentAndBatch() {
        Semester sem1_26 = new Semester(1L, 1, "2026-2027", "ODD");
        Semester sem2_26 = new Semester(2L, 2, "2026-2027", "EVEN");
        Semester sem3_26 = new Semester(3L, 3, "2026-2027", "ODD");
        Semester sem4_26 = new Semester(4L, 4, "2026-2027", "EVEN");
        Semester sem3_27 = new Semester(5L, 3, "2027-2028", "ODD");
        Semester sem4_27 = new Semester(6L, 4, "2027-2028", "EVEN");
        List<Semester> all = List.of(sem1_26, sem2_26, sem3_26, sem4_26, sem3_27, sem4_27);

        // ODD -> EVEN stays in same academic year
        Enrollment activeSem3 = new Enrollment(10L, 100L, 3L, ENROLLED_AT, EnrollmentStatus.ACTIVE, 3, "2026-2027", "ODD");
        assertEquals(List.of(sem4_26), EduCoreManagementPanel.eligiblePromotionTargets(activeSem3, all));

        // EVEN -> ODD advances to next academic year
        Enrollment activeSem2 = new Enrollment(11L, 101L, 2L, ENROLLED_AT, EnrollmentStatus.ACTIVE, 2, "2026-2027", "EVEN");
        assertEquals(List.of(sem3_27), EduCoreManagementPanel.eligiblePromotionTargets(activeSem2, all));

        // Missing target semester produces empty list and clear explanatory description
        Enrollment activeSem4 = new Enrollment(12L, 102L, 4L, ENROLLED_AT, EnrollmentStatus.ACTIVE, 4, "2026-2027", "EVEN");
        assertTrue(EduCoreManagementPanel.eligiblePromotionTargets(activeSem4, all).isEmpty());
        assertEquals("Semester 5 (2027-2028 ODD)", AcademicTermPolicy.describeExpectedPromotionTarget(activeSem4));

        // Semester 8 produces empty list and final-semester message
        Enrollment activeSem8 = new Enrollment(13L, 103L, 8L, ENROLLED_AT, EnrollmentStatus.ACTIVE, 8, "2029-2030", "EVEN");
        assertTrue(EduCoreManagementPanel.eligiblePromotionTargets(activeSem8, all).isEmpty());
        assertTrue(AcademicTermPolicy.describeExpectedPromotionTarget(activeSem8).contains("final semester"));
    }

    @Test
    void studentSearchDistinguishesNoMatchesFromOneAndMany() {
        assertTrue(EduCoreManagementPanel.resultSummary(0).contains("No matching students found"));
        assertEquals("1 student", EduCoreManagementPanel.resultSummary(1));
        assertEquals("14 students", EduCoreManagementPanel.resultSummary(14));
    }
}
