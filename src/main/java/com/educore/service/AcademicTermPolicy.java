package com.educore.service;

import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.Semester;
import com.educore.model.Student;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Centralized academic term (ODD/EVEN) and consecutive academic-year progression policy
 * shared across backend services, DAOs, and Swing UI forms.
 *
 * <p>Rules:
 * <ul>
 *   <li>Valid semesters: 1 through 8.</li>
 *   <li>Odd semesters (1, 3, 5, 7) must use term {@code ODD}; even semesters (2, 4, 6, 8) must use {@code EVEN}.</li>
 *   <li>Academic year format: {@code YYYY-YYYY} where {@code endYear == startYear + 1}.</li>
 *   <li>Promotion progression: ODD -> EVEN (1->2, 3->4, 5->6, 7->8) stays in the SAME academic year;
 *       EVEN -> ODD (2->3, 4->5, 6->7) advances to the NEXT consecutive academic year.</li>
 *   <li>Semester 8 is the final semester and cannot be promoted further.</li>
 * </ul>
 */
public final class AcademicTermPolicy {

    public static final int MIN_SEMESTER_NUMBER = 1;
    public static final int MAX_SEMESTER_NUMBER = 8;
    public static final int MAX_ACADEMIC_YEAR_BYTES = 9;
    public static final int MAX_TERM_BYTES = 12;
    public static final String TERM_ODD = "ODD";
    public static final String TERM_EVEN = "EVEN";

    private static final Pattern ACADEMIC_YEAR_PATTERN = Pattern.compile("^(\\d{4})-(\\d{4})$");

    private AcademicTermPolicy() {
    }

    public static int validateSemesterNumber(Integer semesterNumber) {
        if (semesterNumber == null
                || semesterNumber < MIN_SEMESTER_NUMBER
                || semesterNumber > MAX_SEMESTER_NUMBER) {
            throw new ValidationException(
                "Semester number must be between " + MIN_SEMESTER_NUMBER + " and " + MAX_SEMESTER_NUMBER + "."
            );
        }
        return semesterNumber;
    }

    public static String expectedTermForSemester(int semesterNumber) {
        validateSemesterNumber(semesterNumber);
        return (semesterNumber % 2 == 1) ? TERM_ODD : TERM_EVEN;
    }

    public static String validateAcademicYear(String academicYear) {
        if (academicYear == null || academicYear.isBlank()) {
            throw new ValidationException("Academic year is required.");
        }
        String normalized = academicYear.strip();
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_ACADEMIC_YEAR_BYTES) {
            throw new ValidationException(
                "Academic year must use YYYY-YYYY format (max " + MAX_ACADEMIC_YEAR_BYTES + " characters)."
            );
        }
        Matcher matcher = ACADEMIC_YEAR_PATTERN.matcher(normalized);
        if (!matcher.matches()) {
            throw new ValidationException("Academic year must use YYYY-YYYY format (e.g., 2026-2027).");
        }
        int startYear = Integer.parseInt(matcher.group(1));
        int endYear = Integer.parseInt(matcher.group(2));
        if (endYear != startYear + 1) {
            throw new ValidationException(
                "Academic year must span consecutive years (e.g., 2026-2027)."
            );
        }
        return normalized;
    }

    public static String normalizeTerm(String term) {
        if (term == null || term.isBlank()) {
            throw new ValidationException("Term is required.");
        }
        String normalized = term.strip().toUpperCase(Locale.ROOT);
        if (normalized.getBytes(StandardCharsets.UTF_8).length > MAX_TERM_BYTES) {
            throw new ValidationException("Term must not exceed " + MAX_TERM_BYTES + " bytes.");
        }
        if (!TERM_ODD.equals(normalized) && !TERM_EVEN.equals(normalized)) {
            throw new ValidationException("Term must be either ODD or EVEN.");
        }
        return normalized;
    }

    public static String validateTermForSemester(Integer semesterNumber, String term) {
        int validSemester = validateSemesterNumber(semesterNumber);
        String normalizedTerm = normalizeTerm(term);
        String expectedTerm = expectedTermForSemester(validSemester);
        if (!expectedTerm.equals(normalizedTerm)) {
            throw new ValidationException(
                "Semester " + validSemester + " must use " + expectedTerm + " term (got " + normalizedTerm + ")."
            );
        }
        return normalizedTerm;
    }

    public static int nextSemesterNumberForPromotion(Integer currentSemesterNumber) {
        int current = validateSemesterNumber(currentSemesterNumber);
        if (current >= MAX_SEMESTER_NUMBER) {
            throw new ValidationException(
                "Semester " + MAX_SEMESTER_NUMBER + " is the final semester and cannot be promoted further."
            );
        }
        return current + 1;
    }

    public static String nextAcademicYearForPromotion(Integer currentSemesterNumber, String currentAcademicYear) {
        int current = validateSemesterNumber(currentSemesterNumber);
        if (current >= MAX_SEMESTER_NUMBER) {
            throw new ValidationException(
                "Semester " + MAX_SEMESTER_NUMBER + " is the final semester and cannot be promoted further."
            );
        }
        String validYear = validateAcademicYear(currentAcademicYear);
        if (current % 2 == 1) {
            // ODD -> EVEN (1->2, 3->4, 5->6, 7->8): same academic year
            return validYear;
        }
        // EVEN -> ODD (2->3, 4->5, 6->7): next consecutive academic year
        int startYear = Integer.parseInt(validYear.substring(0, 4));
        return (startYear + 1) + "-" + (startYear + 2);
    }

    public static boolean isEligiblePromotionTarget(Enrollment currentActiveEnrollment, Semester candidate) {
        if (currentActiveEnrollment == null || candidate == null) {
            return false;
        }
        Integer currNum = currentActiveEnrollment.semesterNumber();
        Integer candNum = candidate.semesterNumber();
        if (currNum == null || candNum == null || currNum < MIN_SEMESTER_NUMBER || currNum >= MAX_SEMESTER_NUMBER) {
            return false;
        }
        try {
            int expectedNum = nextSemesterNumberForPromotion(currNum);
            String expectedYear = nextAcademicYearForPromotion(currNum, currentActiveEnrollment.academicYear());
            String expectedTerm = expectedTermForSemester(expectedNum);
            String candYear = validateAcademicYear(candidate.academicYear());
            String candTerm = normalizeTerm(candidate.term());
            return candNum == expectedNum
                && expectedYear.equals(candYear)
                && expectedTerm.equals(candTerm);
        } catch (ValidationException ex) {
            return false;
        }
    }

    public static List<Semester> filterEligiblePromotionTargets(
            Enrollment currentActiveEnrollment, List<Semester> availableSemesters) {
        if (currentActiveEnrollment == null || availableSemesters == null || availableSemesters.isEmpty()) {
            return List.of();
        }
        return availableSemesters.stream()
            .filter(candidate -> isEligiblePromotionTarget(currentActiveEnrollment, candidate))
            .toList();
    }

    public static String describeExpectedPromotionTarget(Enrollment currentActiveEnrollment) {
        if (currentActiveEnrollment == null || currentActiveEnrollment.semesterNumber() == null) {
            return "Student has no active enrollment to promote.";
        }
        int curr = currentActiveEnrollment.semesterNumber();
        if (curr >= MAX_SEMESTER_NUMBER) {
            return "Student is already in the final semester (Semester 8) and cannot be promoted further.";
        }
        int nextNum = nextSemesterNumberForPromotion(curr);
        String nextYear = nextAcademicYearForPromotion(curr, currentActiveEnrollment.academicYear());
        String nextTerm = expectedTermForSemester(nextNum);
        return "Semester " + nextNum + " (" + nextYear + " " + nextTerm + ")";
    }

    /**
     * Computes the standard academic year for a given admission batch and semester number.
     * Example for 2026-2030 batch: Sem 1-2 -> 2026-2027, Sem 3-4 -> 2027-2028,
     * Sem 5-6 -> 2028-2029, Sem 7-8 -> 2029-2030.
     */
    public static String expectedAcademicYearForBatchAndSemester(int admissionYear, int semesterNumber) {
        validateSemesterNumber(semesterNumber);
        int yearOffset = (semesterNumber - 1) / 2;
        int startYear = admissionYear + yearOffset;
        return startYear + "-" + (startYear + 1);
    }

    /**
     * Rejects any academic year whose start year precedes the student's admission batch year.
     */
    public static void validateAcademicYearNotBeforeAdmission(int admissionYear, String academicYear) {
        String validYear = validateAcademicYear(academicYear);
        int startYear = Integer.parseInt(validYear.substring(0, 4));
        if (startYear < admissionYear) {
            throw new ValidationException(
                "Academic year " + validYear + " cannot precede student admission batch year " + admissionYear + "."
            );
        }
    }

    /**
     * Validates an initial enrollment against the student's admission batch schedule.
     * Delayed progression (when arrear-blocked students remain in a semester before later
     * promoting sequentially) is preserved without skipping semesters; initial enrollment
     * must strictly match the cohort's academic schedule for the target semester.
     */
    public static void validateInitialEnrollmentForBatch(
            int admissionYear,
            int graduationYear,
            int semesterNumber,
            String academicYear,
            String term) {
        validateTermForSemester(semesterNumber, term);
        validateAcademicYearNotBeforeAdmission(admissionYear, academicYear);
        String expectedYear = expectedAcademicYearForBatchAndSemester(admissionYear, semesterNumber);
        String validYear = validateAcademicYear(academicYear);
        if (!expectedYear.equals(validYear)) {
            throw new ValidationException(
                "Initial enrollment for Semester " + semesterNumber + " in batch "
                + admissionYear + "-" + graduationYear + " requires academic year " + expectedYear
                + " (got " + validYear + ")."
            );
        }
    }

    public static boolean isEligibleInitialEnrollment(Student student, Semester candidate) {
        if (candidate == null || candidate.semesterNumber() == null) {
            return false;
        }
        try {
            validateTermForSemester(candidate.semesterNumber(), candidate.term());
            validateAcademicYear(candidate.academicYear());
            if (student != null && student.admissionYear() != null && student.graduationYear() != null) {
                validateInitialEnrollmentForBatch(
                    student.admissionYear(),
                    student.graduationYear(),
                    candidate.semesterNumber(),
                    candidate.academicYear(),
                    candidate.term()
                );
            }
            return true;
        } catch (ValidationException ex) {
            return false;
        }
    }

    public static List<Semester> filterEligibleInitialEnrollments(Student student, List<Semester> availableSemesters) {
        if (availableSemesters == null || availableSemesters.isEmpty()) {
            return List.of();
        }
        return availableSemesters.stream()
            .filter(candidate -> isEligibleInitialEnrollment(student, candidate))
            .toList();
    }
}
