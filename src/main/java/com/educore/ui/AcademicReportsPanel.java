package com.educore.ui;

import com.educore.model.BatchStudentCount;
import com.educore.model.DepartmentArrearReport;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.Enrollment;
import com.educore.model.PromotionCandidate;
import com.educore.model.SectionCapacityReport;
import com.educore.model.SemesterStudentCount;
import com.educore.model.Student;
import com.educore.model.StudentArrear;
import com.educore.model.SubjectArrearReport;
import com.educore.service.ArrearService;
import com.educore.service.EnrollmentService;
import com.educore.service.PromotionService;
import com.educore.service.ReportService;
import com.educore.service.StudentService;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

/** EDT-safe reports viewer covering all 12 database-backed academic reports. */
final class AcademicReportsPanel extends JPanel {
    private static final String[] REPORT_TYPES = {
        "1. Department-wise Student Count",
        "2. Batch-wise Student Count",
        "3. Section-wise Student Count & Capacity",
        "4. Semester-wise Active Enrollments",
        "5. Department-wise Arrear Summary",
        "6. Subject-wise Arrear Count",
        "7. Cleared Arrear History",
        "8. Promotion-Eligible Students",
        "9. Promotion-Blocked Students",
        "10. Graduated Students",
        "11. Student Academic History (by Reg No)"
    };

    private final ReportService reportService;
    private final ArrearService arrearService;
    private final PromotionService promotionService;
    private final StudentService studentService;
    private final EnrollmentService enrollmentService;
    private final IntSupplier generation;
    private final Consumer<String> status;

    private final JComboBox<String> reportSelector = new JComboBox<>(REPORT_TYPES);
    private final JTextField regNoField = new JTextField(14);
    private final JLabel regNoLabel = new JLabel("Reg No:");
    private final JLabel countLabel = new JLabel(" ");
    private final JTable table = new JTable();
    private int reportVersion;

    AcademicReportsPanel(
            ReportService reportService,
            ArrearService arrearService,
            PromotionService promotionService,
            StudentService studentService,
            EnrollmentService enrollmentService,
            IntSupplier generation,
            Consumer<String> status) {
        super(new BorderLayout(8, 8));
        this.reportService = reportService;
        this.arrearService = arrearService;
        this.promotionService = promotionService;
        this.studentService = studentService;
        this.enrollmentService = enrollmentService;
        this.generation = generation;
        this.status = status;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        top.add(new JLabel("Report:"));
        top.add(reportSelector);
        regNoLabel.setVisible(false);
        regNoField.setVisible(false);
        top.add(regNoLabel);
        top.add(regNoField);
        JButton runBtn = new JButton("Run report");
        runBtn.addActionListener(e -> reload());
        top.add(runBtn);
        top.add(countLabel);
        reportSelector.addActionListener(e -> {
            boolean historyMode = reportSelector.getSelectedIndex() == 10;
            regNoLabel.setVisible(historyMode);
            regNoField.setVisible(historyMode);
            top.revalidate();
            if (!historyMode) reload();
        });
        add(top, BorderLayout.NORTH);

        table.setRowSelectionAllowed(true);
        add(new JScrollPane(table), BorderLayout.CENTER);
    }

    void reload() {
        // Capture UI inputs on EDT before background work
        int idx = reportSelector.getSelectedIndex();
        String regNo = regNoField.getText() == null ? "" : regNoField.getText().strip();
        if (idx == 10 && regNo.isEmpty()) {
            countLabel.setText("Enter a register number and click 'Run report'.");
            table.setModel(AcademicStructurePanels.readOnlyModel("Semester", "Academic Year", "Term", "Status", "Enrollment Date"));
            return;
        }
        int v = ++reportVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == reportVersion, status, "Running report",
            () -> buildReport(idx, regNo), model -> {
                table.setModel(model);
                countLabel.setText(model.getRowCount() + " row(s)");
            });
    }

    private DefaultTableModel buildReport(int index, String regNo) {
        return switch (index) {
            case 0 -> {
                var m = AcademicStructurePanels.readOnlyModel("Dept Code", "Department Name", "Student Count");
                for (DepartmentStudentCount r : reportService.getDepartmentStudentCounts()) {
                    m.addRow(new Object[]{r.departmentCode(), r.departmentName(), r.studentCount()});
                }
                yield m;
            }
            case 1 -> {
                var m = AcademicStructurePanels.readOnlyModel("Batch", "Admission Year", "Graduation Year", "Status", "Students");
                for (BatchStudentCount r : reportService.getBatchStudentCounts()) {
                    m.addRow(new Object[]{r.batchLabel(), r.admissionYear(), r.graduationYear(), r.status(), r.studentCount()});
                }
                yield m;
            }
            case 2 -> {
                var m = AcademicStructurePanels.readOnlyModel("Section", "Department", "Batch", "Students (Occupied)", "Capacity", "Available Seats", "Status");
                for (SectionCapacityReport r : reportService.getSectionCapacityReports(null, null)) {
                    m.addRow(new Object[]{r.sectionLabel(), r.departmentName(), r.batchLabel(), r.occupiedSeats(), r.capacity(), r.availableSeats(), r.status()});
                }
                yield m;
            }
            case 3 -> {
                var m = AcademicStructurePanels.readOnlyModel("Semester", "Academic Year", "Term", "Active Students");
                for (SemesterStudentCount r : reportService.getCurrentSemesterStudentCounts()) {
                    m.addRow(new Object[]{"Sem " + r.semesterNumber(), r.academicYear(), r.term(), r.activeStudentCount()});
                }
                yield m;
            }
            case 4 -> {
                var m = AcademicStructurePanels.readOnlyModel("Dept Code", "Department Name", "Students w/ Pending Arrears", "Total Pending Arrears");
                for (DepartmentArrearReport r : reportService.getDepartmentArrearReports()) {
                    m.addRow(new Object[]{r.departmentCode(), r.departmentName(), r.studentsWithPendingArrears(), r.totalPendingArrears()});
                }
                yield m;
            }
            case 5 -> {
                var m = AcademicStructurePanels.readOnlyModel("Subject Code", "Subject Name", "Pending Arrears", "Cleared Arrears");
                for (SubjectArrearReport r : reportService.getSubjectArrearReports()) {
                    m.addRow(new Object[]{r.subjectCode(), r.subjectName(), r.pendingArrearCount(), r.clearedArrearCount()});
                }
                yield m;
            }
            case 6 -> {
                var m = AcademicStructurePanels.readOnlyModel("Reg No", "Student", "Dept/Sec", "Sem", "Subject", "Reported", "Cleared", "Cleared By");
                for (StudentArrear a : arrearService.search(null, null, null, null, null, null, "CLEARED")) {
                    m.addRow(new Object[]{a.registerNumber(), a.studentName(), a.sectionLabel(), "Sem " + a.semesterNumber(), a.subjectCode() + " - " + a.subjectName(), a.reportedDate(), a.clearedDate(), a.clearedByUsername()});
                }
                yield m;
            }
            case 7 -> {
                var m = AcademicStructurePanels.readOnlyModel("Reg No", "Student", "Dept", "Sec", "Batch", "Current Sem", "Next Sem", "Next Year");
                for (PromotionCandidate c : promotionService.findCandidates(null, null, null, null, null, null, "ELIGIBLE")) {
                    m.addRow(new Object[]{c.registerNumber(), c.studentName(), c.departmentCode(), c.sectionLabel(), c.batchLabel(), c.currentSemesterLabel(), c.nextSemesterLabel(), c.nextAcademicYear()});
                }
                yield m;
            }
            case 8 -> {
                var m = AcademicStructurePanels.readOnlyModel("Reg No", "Student", "Dept", "Sec", "Current Sem", "Pending Arrears", "Blocked Reason");
                for (PromotionCandidate c : promotionService.findCandidates(null, null, null, null, null, null, "BLOCKED")) {
                    m.addRow(new Object[]{c.registerNumber(), c.studentName(), c.departmentCode(), c.sectionLabel(), c.currentSemesterLabel(), c.pendingArrearCount(), c.eligibilityReason()});
                }
                yield m;
            }
            case 9 -> {
                var m = AcademicStructurePanels.readOnlyModel("Reg No", "Student Name", "Dept", "Section", "Batch", "Email", "Status");
                List<Student> grads = studentService.searchFiltered(null, null, null, null, null, null, "GRADUATED", null);
                for (Student s : grads) {
                    m.addRow(new Object[]{s.registerNumber(), s.studentName(), s.departmentCode(), s.sectionLabel(), s.batchLabel(), s.email(), s.status()});
                }
                yield m;
            }
            default -> {
                var m = AcademicStructurePanels.readOnlyModel("Reg No", "Student", "Semester", "Academic Year", "Term", "Status", "Enrollment Date");
                Student stu = studentService.findByRegisterNumber(regNo)
                    .orElseThrow(() -> new IllegalArgumentException("No student found for register number: " + regNo));
                for (Enrollment e : enrollmentService.listEnrollmentHistoryByStudentId(stu.studentId())) {
                    m.addRow(new Object[]{stu.registerNumber(), stu.studentName(), "Sem " + e.semesterNumber(), e.academicYear(), e.term(), e.status(), e.enrollmentDate()});
                }
                yield m;
            }
        };
    }
}
