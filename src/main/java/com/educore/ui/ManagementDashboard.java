package com.educore.ui;

import com.educore.model.DashboardSummary;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.SemesterStudentCount;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.util.List;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

/** Read-only presentation of dynamic academic KPIs and core report tables. */
final class ManagementDashboard extends JPanel {
    private final JLabel students = new JLabel("...");
    private final JLabel activeStudents = new JLabel("...");
    private final JLabel active = new JLabel("...");
    private final JLabel departments = new JLabel("...");
    private final JLabel batches = new JLabel("...");
    private final JLabel sections = new JLabel("...");
    private final JLabel arrearStudents = new JLabel("...");
    private final JLabel pendingArrears = new JLabel("...");
    private final JLabel promoEligible = new JLabel("...");
    private final JLabel graduated = new JLabel("...");
    private final JTable departmentTable = new JTable();
    private final JTable semesterTable = new JTable();

    ManagementDashboard(Runnable refresh) {
        super(new BorderLayout(12, 12));
        setBorder(BorderFactory.createEmptyBorder(12, 0, 0, 0));

        JPanel metrics = new JPanel(new GridLayout(2, 5, 10, 10));
        metrics.add(metric("Total students", students));
        metrics.add(metric("Active students", activeStudents));
        metrics.add(metric("Active enrollments", active));
        metrics.add(metric("Departments", departments));
        metrics.add(metric("Admission batches", batches));
        metrics.add(metric("Sections", sections));
        metrics.add(metric("Students w/ arrears", arrearStudents));
        metrics.add(metric("Pending arrears", pendingArrears));
        metrics.add(metric("Promotion-eligible", promoEligible));
        metrics.add(metric("Graduated students", graduated));
        add(metrics, BorderLayout.NORTH);

        JPanel reports = new JPanel(new GridLayout(1, 2, 14, 0));
        reports.add(section("Students by department", departmentTable));
        reports.add(section("Active enrollments by semester", semesterTable));
        add(reports, BorderLayout.CENTER);

        JButton button = new JButton("Refresh reports");
        button.addActionListener(event -> refresh.run());
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(button, BorderLayout.EAST);
        add(footer, BorderLayout.SOUTH);
    }

    private static JPanel metric(String title, JLabel value) {
        JPanel card = new ManagementStyle.Card(10);
        value.putClientProperty("style", "metric");
        value.getAccessibleContext().setAccessibleName(title);
        card.add(new JLabel(title), BorderLayout.NORTH);
        card.add(value);
        return card;
    }

    private static JPanel section(String title, JTable table) {
        JPanel card = new ManagementStyle.Card(12);
        JLabel heading = new JLabel(title);
        heading.putClientProperty("style", "heading");
        card.add(heading, BorderLayout.NORTH);
        table.getAccessibleContext().setAccessibleName(title);
        table.setRowSelectionAllowed(false);
        card.add(new JScrollPane(table));
        return card;
    }

    private static DefaultTableModel model(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
    }

    void updateReports(List<DepartmentStudentCount> dept, List<SemesterStudentCount> terms) {
        var byDepartment = model("Code", "Department", "Students");
        for (var d : dept) {
            byDepartment.addRow(new Object[]{d.departmentCode(), d.departmentName(), d.studentCount()});
        }
        var bySemester = model("Semester", "Academic year", "Term", "Active");
        for (var s : terms) {
            bySemester.addRow(new Object[]{s.semesterNumber(), s.academicYear(), s.term(), s.activeStudentCount()});
        }
        students.setText(Long.toString(dept.stream().mapToLong(DepartmentStudentCount::studentCount).sum()));
        active.setText(Long.toString(terms.stream().mapToLong(SemesterStudentCount::activeStudentCount).sum()));
        departments.setText(Integer.toString(dept.size()));
        departmentTable.setModel(byDepartment);
        semesterTable.setModel(bySemester);
        departmentTable.getColumnModel().getColumn(1).setPreferredWidth(260);
        semesterTable.getColumnModel().getColumn(1).setPreferredWidth(110);
        for (JTable table : List.of(departmentTable, semesterTable)) {
            table.getTableHeader().setReorderingAllowed(false);
        }
    }

    void updateSummary(DashboardSummary summary) {
        if (summary == null) {
            return;
        }
        students.setText(Long.toString(summary.totalStudents()));
        activeStudents.setText(Long.toString(summary.activeStudents()));
        departments.setText(Long.toString(summary.departmentCount()));
        batches.setText(Long.toString(summary.batchCount()));
        sections.setText(Long.toString(summary.sectionCount()));
        arrearStudents.setText(Long.toString(summary.studentsWithPendingArrears()));
        pendingArrears.setText(Long.toString(summary.totalPendingSubjectArrears()));
        promoEligible.setText(Long.toString(summary.promotionEligibleStudents()));
        graduated.setText(Long.toString(summary.graduatedStudents()));
    }
}
