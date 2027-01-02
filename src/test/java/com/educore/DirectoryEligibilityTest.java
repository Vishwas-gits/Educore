package com.educore;

import com.educore.model.Student;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class DirectoryEligibilityTest {
    private Student student(int semester, int pending, boolean target) {
        return new Student(1L, "S1", "Student", null, null, null, 1L, "CSE", "CSE",
            "ACTIVE", semester, 1L, "A", 1L, 2026, 2030, semester == 8 ? "2029-2030" : "2026-2027",
            "EVEN", pending, target);
    }

    @Test void missingTargetBlocksPromotion() {
        assertEquals("BLOCKED (MISSING TARGET SEMESTER)", student(2, 0, false).promotionEligibilityLabel());
        assertEquals("ELIGIBLE", student(2, 0, true).promotionEligibilityLabel());
    }

    @Test void graduationNeedsNoTargetButRequiresClearedArrears() {
        assertEquals("ELIGIBLE FOR GRADUATION", student(8, 0, false).promotionEligibilityLabel());
        assertEquals("BLOCKED (1 ARREAR)", student(8, 1, false).promotionEligibilityLabel());
        assertEquals("BLOCKED (2 ARREARS)", student(2, 2, true).promotionEligibilityLabel());
    }
}
