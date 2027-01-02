package com.educore.ui;

import static org.junit.jupiter.api.Assertions.*;

import com.educore.model.DepartmentStudentCount;
import com.educore.model.SemesterStudentCount;
import java.awt.Component;
import java.awt.Container;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import org.junit.jupiter.api.Test;

class ManagementDashboardTest {
    private static <T extends Component> T find(Container root, Class<T> type, String name) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && name.equals(child.getAccessibleContext().getAccessibleName())
                    && (!(child instanceof JLabel label) || "metric".equals(label.getClientProperty("style")))) {
                return type.cast(child);
            }
            if (child instanceof Container nested) {
                T found = find(nested, type, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    void reportsKeepEmptyDepartmentsAndSeparateAcademicYears() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var dashboard = new ManagementDashboard(() -> {});
            dashboard.updateReports(List.of(new DepartmentStudentCount(1L, "CSE", "Computing", 8),
                new DepartmentStudentCount(2L, "ECE", "Electronics", 0)),
                List.of(new SemesterStudentCount(1L, 3, "2026-2027", "ODD", 4),
                        new SemesterStudentCount(2L, 3, "2027-2028", "ODD", 2)));
            assertEquals("8", find(dashboard, JLabel.class, "Total students").getText());
            assertEquals("6", find(dashboard, JLabel.class, "Active enrollments").getText());
            assertEquals("2", find(dashboard, JLabel.class, "Departments").getText());
            assertEquals(0L, find(dashboard, JTable.class, "Students by department").getValueAt(1, 2));
            JTable terms = find(dashboard, JTable.class, "Active enrollments by semester");
            assertEquals("2027-2028", terms.getValueAt(1, 1));
            assertFalse(terms.isCellEditable(1, 1));
            dashboard.updateReports(List.of(), List.of());
            assertEquals(0, terms.getRowCount());
            assertEquals("0", find(dashboard, JLabel.class, "Active enrollments").getText());
        });
    }

    @Test
    void changingThemesKeepsRefreshHandlerAndSelection() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var refreshed = new AtomicInteger();
            var tabs = new JTabbedPane();
            tabs.addTab("Students", new JPanel());
            tabs.addTab("Dashboard", new ManagementDashboard(refreshed::incrementAndGet));
            tabs.setSelectedIndex(1);
            new ManagementStyle(false).apply(tabs);
            var light = tabs.getBackground();
            new ManagementStyle(true).apply(tabs);
            assertNotEquals(light, tabs.getBackground());
            assertEquals(1, tabs.getSelectedIndex());
            find(tabs, JButton.class, "Refresh reports").doClick();
            assertEquals(1, refreshed.get());
        });
    }
}
