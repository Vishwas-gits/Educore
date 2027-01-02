package com.educore.ui;

import static org.junit.jupiter.api.Assertions.*;

import com.educore.model.DashboardSummary;
import com.educore.model.PromotionCandidate;
import com.educore.model.PromotionEligibility;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;

class AcademicManagementUiTest {

    private static JLabel findMetric(Container root, String name) {
        for (Component child : root.getComponents()) {
            if (child instanceof JLabel label
                    && name.equals(label.getAccessibleContext().getAccessibleName())
                    && "metric".equals(label.getClientProperty("style"))) {
                return label;
            }
            if (child instanceof Container nested) {
                JLabel found = findMetric(nested, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    void dashboardSeparatesDistinctArrearStudentsFromTotalPendingArrears() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            ManagementDashboard dashboard = new ManagementDashboard(() -> {});
            dashboard.updateSummary(new DashboardSummary(2160, 2150, 5, 4, 36, 108, 117, 1530, 10));
            assertEquals("2160", findMetric(dashboard, "Total students").getText());
            assertEquals("2150", findMetric(dashboard, "Active students").getText());
            assertEquals("5", findMetric(dashboard, "Departments").getText());
            assertEquals("4", findMetric(dashboard, "Admission batches").getText());
            assertEquals("36", findMetric(dashboard, "Sections").getText());
            assertEquals("108", findMetric(dashboard, "Students w/ arrears").getText());
            assertEquals("117", findMetric(dashboard, "Pending arrears").getText());
            assertEquals("1530", findMetric(dashboard, "Promotion-eligible").getText());
            assertEquals("10", findMetric(dashboard, "Graduated students").getText());
        });
    }

    @Test
    void selectivePromotionTableDisablesCheckboxesForBlockedStudentsAndAllowsEligible() {
        PromotionCandidate eligible = new PromotionCandidate(
            1L, "26CSEA001", "Vishwajith", 1L, "CSE", 1L, "A", 1L, 2026, 2030, "ACTIVE",
            2L, 2, "2026-2027", "EVEN", 0, PromotionEligibility.ELIGIBLE, "Eligible",
            3L, 3, "2027-2028", "ODD"
        );
        PromotionCandidate blockedArrear = new PromotionCandidate(
            2L, "26CSEA002", "Vijay", 1L, "CSE", 1L, "A", 1L, 2026, 2030, "ACTIVE",
            2L, 2, "2026-2027", "EVEN", 2, PromotionEligibility.BLOCKED_PENDING_ARREARS, "Blocked by 2 arrears",
            null, null, null, null
        );
        PromotionCandidate sem8Grad = new PromotionCandidate(
            3L, "23CSEA001", "Senior", 1L, "CSE", 4L, "A", 4L, 2023, 2027, "ACTIVE",
            8L, 8, "2026-2027", "EVEN", 0, PromotionEligibility.BLOCKED_FINAL_SEMESTER, "Eligible for graduation",
            null, null, null, null
        );

        var model = new SelectivePromotionPanel.CandidateTableModel();
        model.setCandidates(List.of(eligible, blockedArrear, sem8Grad));

        // Nothing selected by default
        assertTrue(model.selectedForPromotion().isEmpty());
        assertTrue(model.selectedForGraduation().isEmpty());

        // Checkbox editability rules
        assertTrue(model.isCellEditable(0, 0));   // Eligible for promotion
        assertFalse(model.isCellEditable(1, 0));  // Blocked by pending arrears
        assertTrue(model.isCellEditable(2, 0));   // Eligible for Sem 8 graduation
        assertFalse(model.isCellEditable(0, 1));  // Non-checkbox columns read-only

        // Attempting to select blocked row has no effect
        model.setValueAt(Boolean.TRUE, 1, 0);
        assertEquals(Boolean.FALSE, model.getValueAt(1, 0));
        assertTrue(model.selectedForPromotion().isEmpty());

        // Selecting eligible row works
        model.setValueAt(Boolean.TRUE, 0, 0);
        assertEquals(1, model.selectedForPromotion().size());
        assertEquals(1L, model.selectedForPromotion().get(0).studentId());

        // Selecting Sem 8 row populates graduation selection
        model.setValueAt(Boolean.TRUE, 2, 0);
        assertEquals(1, model.selectedForGraduation().size());
        assertEquals(3L, model.selectedForGraduation().get(0).studentId());

        // Reloading candidates clears previous selections
        model.setCandidates(List.of(eligible));
        assertTrue(model.selectedForPromotion().isEmpty());
        assertTrue(model.selectedForGraduation().isEmpty());

        // Selection disabled during refresh
        model.setSelectionEnabled(false);
        assertFalse(model.isCellEditable(0, 0));
        model.setValueAt(Boolean.TRUE, 0, 0);
        assertTrue(model.selectedForPromotion().isEmpty());
    }

    @Test
    void studentDirectoryRecordStoresSeparateAcademicFieldsWithoutConcatenation() {
        EduCoreFrontend.Student display = new EduCoreFrontend.Student(
            "26CSEA001", "Vishwajith", "CSE", "Semester 2", null, null, "ACTIVE",
            "CSE-A", "2026-2030", "1st Year", "2026-2027", "EVEN", "0", "ELIGIBLE"
        );
        assertEquals("CSE", display.dept());
        assertEquals("CSE-A", display.section());
        assertEquals("2026-2030", display.batch());
        assertEquals("1st Year", display.yearOfStudy());
        assertEquals("Semester 2", display.semester());
        assertEquals("2026-2027", display.academicYear());
        assertEquals("EVEN", display.term());
        assertEquals("0", display.pendingArrears());
        assertEquals("ELIGIBLE", display.eligibility());
    }
}
