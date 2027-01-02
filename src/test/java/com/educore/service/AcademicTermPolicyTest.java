package com.educore.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.educore.exception.ValidationException;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentStatus;
import com.educore.model.Semester;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class AcademicTermPolicyTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2027, 1, 2, 10, 0);

    @Test
    void mapsAllEightSemestersToCorrectOddOrEvenTerm() {
        assertEquals("ODD", AcademicTermPolicy.expectedTermForSemester(1));
        assertEquals("EVEN", AcademicTermPolicy.expectedTermForSemester(2));
        assertEquals("ODD", AcademicTermPolicy.expectedTermForSemester(3));
        assertEquals("EVEN", AcademicTermPolicy.expectedTermForSemester(4));
        assertEquals("ODD", AcademicTermPolicy.expectedTermForSemester(5));
        assertEquals("EVEN", AcademicTermPolicy.expectedTermForSemester(6));
        assertEquals("ODD", AcademicTermPolicy.expectedTermForSemester(7));
        assertEquals("EVEN", AcademicTermPolicy.expectedTermForSemester(8));
    }

    @Test
    void rejectsInvalidSemesterNumbersAndMismatchedTerms() {
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateSemesterNumber(null));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateSemesterNumber(0));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateSemesterNumber(-1));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateSemesterNumber(9));

        // All 8 mismatched parity combinations must be rejected
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(1, "EVEN"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(2, "ODD"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(3, "EVEN"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(4, "ODD"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(5, "EVEN"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(6, "ODD"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(7, "EVEN"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateTermForSemester(8, "ODD"));

        // Arbitrary or blank terms rejected
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.normalizeTerm(null));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.normalizeTerm("   "));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.normalizeTerm("SUMMER"));
    }

    @Test
    void rejectsInvalidAndNonConsecutiveAcademicYears() {
        assertEquals("2026-2027", AcademicTermPolicy.validateAcademicYear("  2026-2027  "));

        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear(null));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("  "));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("2026/2027"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("26-27"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("2026-2026"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("2026-2029"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("2027-2026"));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.validateAcademicYear("2026-20270"));
    }

    @Test
    void enforcesFullEightSemesterAcademicYearProgressionAndRejectsSemester8() {
        // Full 8-semester progression for a student starting in 2026-2027
        assertEquals("2026-2027", AcademicTermPolicy.nextAcademicYearForPromotion(1, "2026-2027")); // 1 -> 2 same year
        assertEquals("2027-2028", AcademicTermPolicy.nextAcademicYearForPromotion(2, "2026-2027")); // 2 -> 3 next year
        assertEquals("2027-2028", AcademicTermPolicy.nextAcademicYearForPromotion(3, "2027-2028")); // 3 -> 4 same year
        assertEquals("2028-2029", AcademicTermPolicy.nextAcademicYearForPromotion(4, "2027-2028")); // 4 -> 5 next year
        assertEquals("2028-2029", AcademicTermPolicy.nextAcademicYearForPromotion(5, "2028-2029")); // 5 -> 6 same year
        assertEquals("2029-2030", AcademicTermPolicy.nextAcademicYearForPromotion(6, "2028-2029")); // 6 -> 7 next year
        assertEquals("2029-2030", AcademicTermPolicy.nextAcademicYearForPromotion(7, "2029-2030")); // 7 -> 8 same year

        // Semester 8 cannot be promoted further
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.nextSemesterNumberForPromotion(8));
        assertThrows(ValidationException.class, () -> AcademicTermPolicy.nextAcademicYearForPromotion(8, "2029-2030"));
    }

    @Test
    void supportsMultipleBatchesAndRejectsWrongYearSkippingAndBackwardTargets() {
        Semester sem2_2025 = new Semester(1L, 2, "2025-2026", "EVEN");
        Semester sem3_2026 = new Semester(2L, 3, "2026-2027", "ODD");
        Semester sem4_2026 = new Semester(3L, 4, "2026-2027", "EVEN");
        Semester sem3_2027 = new Semester(4L, 3, "2027-2028", "ODD");
        Semester sem4_2027 = new Semester(5L, 4, "2027-2028", "EVEN");
        Semester sem5_2027 = new Semester(6L, 5, "2027-2028", "ODD");
        List<Semester> catalog = List.of(sem2_2025, sem3_2026, sem4_2026, sem3_2027, sem4_2027, sem5_2027);

        // Batch A student in Sem 2 (2025-2026 EVEN) -> eligible ONLY for Sem 3 (2026-2027 ODD)
        Enrollment batchA = new Enrollment(10L, 100L, 1L, NOW, EnrollmentStatus.ACTIVE, 2, "2025-2026", "EVEN");
        assertEquals(List.of(sem3_2026), AcademicTermPolicy.filterEligiblePromotionTargets(batchA, catalog));

        // Batch B student in Sem 2 (2026-2027 EVEN) -> eligible ONLY for Sem 3 (2027-2028 ODD)
        Enrollment batchB = new Enrollment(11L, 101L, 99L, NOW, EnrollmentStatus.ACTIVE, 2, "2026-2027", "EVEN");
        assertEquals(List.of(sem3_2027), AcademicTermPolicy.filterEligiblePromotionTargets(batchB, catalog));

        // Student in Sem 3 (2026-2027 ODD) -> eligible ONLY for Sem 4 (2026-2027 EVEN), rejects 2027-2028 EVEN, Sem 2, Sem 5
        Enrollment sem3Student = new Enrollment(12L, 102L, 2L, NOW, EnrollmentStatus.ACTIVE, 3, "2026-2027", "ODD");
        assertEquals(List.of(sem4_2026), AcademicTermPolicy.filterEligiblePromotionTargets(sem3Student, catalog));
        assertFalse(AcademicTermPolicy.isEligiblePromotionTarget(sem3Student, sem4_2027)); // wrong year
        assertFalse(AcademicTermPolicy.isEligiblePromotionTarget(sem3Student, sem2_2025)); // backward
        assertFalse(AcademicTermPolicy.isEligiblePromotionTarget(sem3Student, sem5_2027)); // skip

        // Semester 8 student -> empty eligible list
        Enrollment sem8Student = new Enrollment(13L, 103L, 88L, NOW, EnrollmentStatus.ACTIVE, 8, "2029-2030", "EVEN");
        assertTrue(AcademicTermPolicy.filterEligiblePromotionTargets(sem8Student, catalog).isEmpty());
    }

    @Test
    void migrationScriptContainsRequiredSafetyGuardsIdempotencyAndDmlBeforeDdlOrder() throws IOException {
        Path migrationPath = Path.of("database", "migrations", "06_academic_term_correction.sql");
        assertTrue(Files.exists(migrationPath), "Migration script must exist.");

        String sql = Files.readString(migrationPath);
        String upper = sql.toUpperCase();

        // Backup & recovery instructions, pre/post verification, idempotent constraint checks
        assertTrue(sql.contains("expdp"));
        assertTrue(sql.contains("impdp"));
        assertTrue(upper.contains("PRE-MIGRATION SNAPSHOT"));
        assertTrue(upper.contains("POST-MIGRATION COUNTS"));
        assertTrue(upper.contains("CHK_SEMESTERS_TERM_PARITY"));
        assertTrue(upper.contains("CHK_SEMESTERS_ACADEMIC_YEAR"));
        assertTrue(upper.contains("FROM USER_CONSTRAINTS"));

        // DML COMMIT must occur BEFORE ALTER TABLE DDL (Oracle implicit commit safety)
        int dmlCommitPos = upper.indexOf("COMMIT;");
        int firstAlterPos = upper.indexOf("ALTER TABLE SEMESTERS ADD CONSTRAINT");
        assertTrue(dmlCommitPos > 0 && firstAlterPos > dmlCommitPos,
            "DML COMMIT must occur before ALTER TABLE DDL.");

        // Never drops/truncates tables or disables constraints
        assertFalse(upper.contains("DROP TABLE"));
        assertFalse(upper.contains("TRUNCATE TABLE"));
        assertFalse(upper.contains("DISABLE CONSTRAINT"));

        // Task 06.6.2.1 safety requirements:
        // 1. Future promotion target creation for all active semesters < 8
        assertTrue(upper.contains("S.SEMESTER_NUMBER < 8"));
        assertTrue(upper.contains("CREATED_FUTURE_TARGETS"));
        assertTrue(upper.contains("V_MISSING_TARGET_CNT"));

        // 2. Complete multi-semester historical consistency check & ambiguous history abort
        assertTrue(upper.contains("ORDERED_HIST"));
        assertTrue(upper.contains("-20093"));
        assertTrue(upper.contains("-20095"));

        // 3. Explicit pre-commit integrity assertions before COMMIT
        assertTrue(upper.contains("V_POST_STUDENTS <> V_PRE_STUDENTS"));
        assertTrue(upper.contains("V_POST_ENROLLMENTS <> V_PRE_ENROLLMENTS"));
        assertTrue(upper.contains("V_POST_USERS <> V_PRE_USERS"));
        assertTrue(upper.contains("V_POST_AUDIT <> V_PRE_AUDIT"));
        assertTrue(upper.contains("-20096"));
        assertTrue(upper.contains("-20097"));

        // 4. Backup & recovery safety: no inline password, no reuse_dumpfiles=y, no destructive replace default,
        //    timestamped dumpfile, and isolated REMAP_SCHEMA restore
        assertFalse(sql.contains("EDUCORE/<password>"));
        assertFalse(sql.toLowerCase().contains("reuse_dumpfiles=y"));
        assertFalse(sql.toLowerCase().contains("table_exists_action=replace"));
        assertTrue(sql.contains("Get-Date -Format"));
        assertTrue(sql.contains("remap_schema=EDUCORE:EDUCORE_VERIFY"));

        // 5. Task 06.6.2.2 strict chronological progression & record-level preservation checks
        assertTrue(upper.contains("ORDER BY E.ENROLLMENT_DATE ASC, E.ENROLLMENT_ID ASC"));
        assertTrue(upper.contains("SEMESTER_NUMBER <> PREV_SEM + 1"));
        assertTrue(upper.contains("PREV_STATUS = 'ACTIVE'"));
        assertTrue(upper.contains("STANDARD_HASH("));
        assertTrue(upper.contains("V_ALLOWED_REMAPS"));
        assertTrue(upper.contains("V_STU_SNAP"));
        assertTrue(upper.contains("V_ENR_SNAP"));
        assertTrue(upper.contains("V_USR_SNAP"));
        assertTrue(upper.contains("V_AUD_SNAP"));
        assertFalse(upper.contains("DBMS_OUTPUT.PUT_LINE(U.PASSWORD_HASH"));
    }

    @Test
    void separatesFreshSeedVerificationFromExistingMigratedSchemaVerification() throws IOException {
        // Fresh-install seed verification still exists and is NOT weakened
        Path freshSeedVerify = Path.of("database", "tests", "01_verify_seed.sql");
        assertTrue(Files.exists(freshSeedVerify));
        String freshSql = Files.readString(freshSeedVerify);
        assertTrue(freshSql.contains("ECE must be 0"));

        // Dedicated migrated-schema verification script handles 101+ students (including ECE001) without hardcoded 100/0
        Path migratedVerify = Path.of("database", "tests", "05_verify_migrated_schema.sql");
        assertTrue(Files.exists(migratedVerify));
        String migratedSql = Files.readString(migratedVerify);
        assertFalse(migratedSql.contains("ECE must be 0"));
        assertTrue(migratedSql.contains("ORDER BY e.enrollment_date ASC, e.enrollment_id ASC"));
        assertTrue(migratedSql.contains("semester_number <> prev_sem + 1"));
        assertTrue(migratedSql.contains("ECE001"));
        assertTrue(migratedSql.contains("missing_promotion_targets"));
    }

    @Test
    void ece001InSemester2Of20262027ProgressesToSemester3Of20272028OddAndSqlPromotionTestsAlign() throws IOException {
        // Explicit ECE001 scenario: Sem 2 (2026-2027 EVEN) -> Sem 3 (2027-2028 ODD)
        Enrollment ece001Active = new Enrollment(
            501L, 101L, 2L, NOW, EnrollmentStatus.ACTIVE, 2, "2026-2027", "EVEN"
        );
        Semester sameYearSem3 = new Semester(3L, 3, "2026-2027", "ODD");
        Semester nextYearSem3 = new Semester(11L, 3, "2027-2028", "ODD");

        assertFalse(AcademicTermPolicy.isEligiblePromotionTarget(ece001Active, sameYearSem3));
        assertTrue(AcademicTermPolicy.isEligiblePromotionTarget(ece001Active, nextYearSem3));
        assertEquals(
            List.of(nextYearSem3),
            AcademicTermPolicy.filterEligiblePromotionTargets(ece001Active, List.of(sameYearSem3, nextYearSem3))
        );

        // Verify SQL promotion test suite aligns with updated ODD/EVEN terms and ORA-20010 checks
        Path promoTests = Path.of("database", "tests", "04_promotion_tests.sql");
        assertTrue(Files.exists(promoTests));
        String promoSql = Files.readString(promoTests);
        assertTrue(promoSql.contains("semester_number = 2 AND academic_year = '2026-2027' AND term = 'EVEN'"));
        assertTrue(promoSql.contains("semester_number = 4 AND academic_year = '2026-2027' AND term = 'EVEN'"));
        assertTrue(promoSql.contains("semester_number = 3 AND academic_year = '2027-2028' AND term = 'ODD'"));
        assertTrue(promoSql.contains("SQLCODE = -20010"));
    }
}
