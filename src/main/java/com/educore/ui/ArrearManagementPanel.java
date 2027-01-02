package com.educore.ui;

import com.educore.model.ArrearClearRequest;
import com.educore.model.ArrearCreateRequest;
import com.educore.model.Batch;
import com.educore.model.Department;
import com.educore.model.DepartmentSubject;
import com.educore.model.Enrollment;
import com.educore.model.Section;
import com.educore.model.Student;
import com.educore.model.StudentArrear;
import com.educore.model.Subject;
import com.educore.service.ArrearService;
import com.educore.service.BatchService;
import com.educore.service.DepartmentService;
import com.educore.service.EnrollmentService;
import com.educore.service.SectionService;
import com.educore.service.StudentService;
import com.educore.service.SubjectService;
import com.educore.ui.AcademicStructurePanels.IdLabel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import javax.swing.*;

/**
 * EDT-safe subject-wise arrear management panel with full filters
 * (department, batch, section, semester, subject, arrear status).
 */
final class ArrearManagementPanel extends JPanel {
    private final ArrearService arrearService;
    private final StudentService studentService;
    private final EnrollmentService enrollmentService;
    private final DepartmentService departmentService;
    private final BatchService batchService;
    private final SectionService sectionService;
    private final SubjectService subjectService;
    private final IntSupplier generation;
    private final Consumer<String> status;
    private final Runnable onDataChanged;
    private final MutationGate gate = new MutationGate();
    private final List<JButton> mutationButtons = new ArrayList<>();

    private final JComboBox<IdLabel> deptFilter = new JComboBox<>();
    private final JComboBox<IdLabel> batchFilter = new JComboBox<>();
    private final JComboBox<IdLabel> sectionFilter = new JComboBox<>();
    private final JComboBox<String> semFilter = new JComboBox<>(new String[]{"All Sem", "1", "2", "3", "4", "5", "6", "7", "8"});
    private final JComboBox<IdLabel> subjectFilter = new JComboBox<>();
    private final JComboBox<String> statusFilter = new JComboBox<>(new String[]{"All Status", "PENDING", "CLEARED"});
    private final JLabel summaryLabel = new JLabel(" ");
    private final JTable table = new JTable();
    private final List<StudentArrear> rows = new ArrayList<>();
    private int loadVersion;

    ArrearManagementPanel(
            ArrearService arrearService,
            StudentService studentService,
            EnrollmentService enrollmentService,
            DepartmentService departmentService,
            BatchService batchService,
            SectionService sectionService,
            SubjectService subjectService,
            boolean admin,
            IntSupplier generation,
            Consumer<String> status,
            Runnable onDataChanged) {
        super(new BorderLayout(8, 8));
        this.arrearService = arrearService;
        this.studentService = studentService;
        this.enrollmentService = enrollmentService;
        this.departmentService = departmentService;
        this.batchService = batchService;
        this.sectionService = sectionService;
        this.subjectService = subjectService;
        this.generation = generation;
        this.status = status;
        this.onDataChanged = onDataChanged;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel filters = new JPanel(new GridLayout(2, 4, 8, 6));
        filters.add(labeled("Department", deptFilter));
        filters.add(labeled("Batch", batchFilter));
        filters.add(labeled("Section", sectionFilter));
        filters.add(labeled("Semester", semFilter));
        filters.add(labeled("Subject", subjectFilter));
        filters.add(labeled("Status", statusFilter));
        JButton searchBtn = new JButton("Filter arrears");
        searchBtn.addActionListener(e -> reloadArrears());
        JPanel btnWrap = new JPanel(new BorderLayout());
        btnWrap.add(new JLabel(" "), BorderLayout.NORTH);
        btnWrap.add(searchBtn, BorderLayout.CENTER);
        filters.add(btnWrap);
        filters.add(new JPanel());

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        if (admin) {
            JButton addBtn = new JButton("Add pending arrear");
            addBtn.addActionListener(e -> addArrearDialog());
            JButton clearBtn = new JButton("Mark arrear cleared");
            clearBtn.addActionListener(e -> clearSelectedArrear());
            mutationButtons.addAll(List.of(addBtn, clearBtn));
            actions.add(addBtn);
            actions.add(clearBtn);
        }
        actions.add(summaryLabel);

        JPanel north = new JPanel(new BorderLayout(4, 4));
        north.add(filters, BorderLayout.NORTH);
        north.add(actions, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        add(new JScrollPane(table), BorderLayout.CENTER);
    }

    private ArrearFilter captureFilterOnEdt() {
        return EdtRequestCapture.capture(() -> new ArrearFilter(
            AcademicStructurePanels.selectedId(deptFilter),
            AcademicStructurePanels.selectedId(batchFilter),
            AcademicStructurePanels.selectedId(sectionFilter),
            semFilter.getSelectedIndex() == 0 ? null : Integer.parseInt((String) semFilter.getSelectedItem()),
            AcademicStructurePanels.selectedId(subjectFilter),
            statusFilter.getSelectedIndex() == 0 ? null : (String) statusFilter.getSelectedItem()
        ));
    }

    void reload() {
        ArrearFilter filter = captureFilterOnEdt();
        int v = ++loadVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == loadVersion, status, "Loading arrear filters", () -> {
            List<Department> ds = departmentService.listDepartments();
            List<Batch> bs = batchService.findAll();
            List<Section> secs = sectionService.findAll();
            List<Subject> subs = subjectService.searchSubjects(null, null);
            List<StudentArrear> arrears = arrearService.search(
                null, filter.deptId(), filter.batchId(), filter.sectionId(),
                filter.semesterNumber(), filter.subjectId(), filter.status()
            );
            return new Object[]{ds, bs, secs, subs, arrears};
        }, arr -> {
            @SuppressWarnings("unchecked") List<Department> ds = (List<Department>) arr[0];
            @SuppressWarnings("unchecked") List<Batch> bs = (List<Batch>) arr[1];
            @SuppressWarnings("unchecked") List<Section> secs = (List<Section>) arr[2];
            @SuppressWarnings("unchecked") List<Subject> subs = (List<Subject>) arr[3];
            @SuppressWarnings("unchecked") List<StudentArrear> arrears = (List<StudentArrear>) arr[4];
            AcademicStructurePanels.refreshCombo(deptFilter, "All Depts", ds.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode())).toList());
            AcademicStructurePanels.refreshCombo(batchFilter, "All Batches", bs.stream().map(b -> new IdLabel(b.batchId(), b.label())).toList());
            AcademicStructurePanels.refreshCombo(sectionFilter, "All Sections", secs.stream().map(s -> new IdLabel(s.sectionId(), s.displayLabel())).toList());
            AcademicStructurePanels.refreshCombo(subjectFilter, "All Subjects", subs.stream().map(s -> new IdLabel(s.subjectId(), s.displayLabel())).toList());
            populateTable(arrears);
        });
    }

    private void reloadArrears() {
        ArrearFilter filter = captureFilterOnEdt();
        int v = ++loadVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == loadVersion, status, "Filtering arrears",
            () -> arrearService.search(
                null, filter.deptId(), filter.batchId(), filter.sectionId(),
                filter.semesterNumber(), filter.subjectId(), filter.status()
            ),
            this::populateTable);
    }

    private void populateTable(List<StudentArrear> data) {
        rows.clear();
        rows.addAll(data);
        var model = AcademicStructurePanels.readOnlyModel(
            "Reg No", "Student", "Dept/Sec", "Sem", "Academic Year", "Subject", "Status", "Reported", "Cleared", "Remarks"
        );
        long pending = 0;
        for (StudentArrear a : rows) {
            if (a.isPending()) pending++;
            model.addRow(new Object[]{
                a.registerNumber(),
                a.studentName(),
                a.sectionLabel(),
                "Sem " + a.semesterNumber(),
                a.academicYear(),
                a.subjectCode() + " - " + a.subjectName(),
                a.arrearStatus(),
                a.reportedDate(),
                a.clearedDate() == null ? "—" : a.clearedDate(),
                a.remarks() == null ? "" : a.remarks()
            });
        }
        table.setModel(model);
        summaryLabel.setText("Showing " + rows.size() + " arrear record(s) (" + pending + " pending)");
    }

    private void addArrearDialog() {
        String regInput = JOptionPane.showInputDialog(this, "Enter student register number:");
        if (regInput == null || regInput.isBlank()) return;
        String normalizedReg = regInput.strip();
        int v = ++loadVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == loadVersion, status, "Looking up student enrollments", () -> {
            Student student = studentService.findByRegisterNumber(normalizedReg)
                .orElseThrow(() -> new IllegalArgumentException("Student not found for register number: " + normalizedReg));
            List<Enrollment> enrollments = enrollmentService.listEnrollmentHistoryByStudentId(student.studentId());
            if (enrollments.isEmpty()) {
                throw new IllegalStateException("Student has no enrollment records.");
            }
            List<DepartmentSubject> mappings = subjectService.searchMappings(student.departmentId(), null, "ACTIVE");
            return new Object[]{student, enrollments, mappings};
        }, arr -> {
            Student student = (Student) arr[0];
            @SuppressWarnings("unchecked") List<Enrollment> enrollments = (List<Enrollment>) arr[1];
            @SuppressWarnings("unchecked") List<DepartmentSubject> mappings = (List<DepartmentSubject>) arr[2];

            JComboBox<IdLabel> enrBox = new JComboBox<>();
            for (Enrollment e : enrollments) {
                enrBox.addItem(new IdLabel(e.enrollmentId(),
                    "Sem " + e.semesterNumber() + " (" + e.academicYear() + " " + e.term() + ") - " + e.status()));
            }
            JComboBox<IdLabel> subjBox = new JComboBox<>();
            Runnable syncSubjects = () -> {
                subjBox.removeAllItems();
                int idx = enrBox.getSelectedIndex();
                if (idx >= 0 && idx < enrollments.size()) {
                    int semNum = enrollments.get(idx).semesterNumber();
                    for (DepartmentSubject ds : mappings) {
                        if (ds.semesterNumber() == semNum) {
                            subjBox.addItem(new IdLabel(ds.departmentSubjectId(), ds.displayLabel()));
                        }
                    }
                }
            };
            enrBox.addActionListener(e -> syncSubjects.run());
            syncSubjects.run();

            JTextField remarksField = new JTextField();
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Student:")); form.add(new JLabel(student.registerNumber() + " - " + student.studentName()));
            form.add(new JLabel("Enrollment:")); form.add(enrBox);
            form.add(new JLabel("Subject:")); form.add(subjBox);
            form.add(new JLabel("Remarks:")); form.add(remarksField);

            if (JOptionPane.showConfirmDialog(this, form, "Record Pending Arrear",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            IdLabel selEnr = (IdLabel) enrBox.getSelectedItem();
            IdLabel selSubj = (IdLabel) subjBox.getSelectedItem();
            if (selEnr == null || selSubj == null) {
                JOptionPane.showMessageDialog(this, "No matching active curriculum subject found for that semester.");
                return;
            }
            // Capture immutable request on EDT before background execution
            ArrearCreateRequest req = EdtRequestCapture.capture(() ->
                new ArrearCreateRequest(selEnr.id(), selSubj.id(), LocalDate.now(), remarksField.getText())
            );
            AcademicStructurePanels.runMutationAsync(this, generation, gate, mutationButtons, status, "Recording arrear",
                () -> arrearService.addArrear(req),
                created -> { reloadArrears(); onDataChanged.run(); });
        });
    }

    private void clearSelectedArrear() {
        int row = table.getSelectedRow();
        if (row < 0 || row >= rows.size()) {
            JOptionPane.showMessageDialog(this, "Select a pending arrear record first.");
            return;
        }
        StudentArrear selected = rows.get(row);
        if (!selected.isPending()) {
            JOptionPane.showMessageDialog(this, "This arrear is already cleared.");
            return;
        }
        String remarks = JOptionPane.showInputDialog(this,
            "Mark arrear cleared for " + selected.registerNumber() + " — " + selected.subjectCode() + "?\nOptional clearance remarks:",
            "Cleared in supplementary exam");
        if (remarks == null) return;
        ArrearClearRequest req = new ArrearClearRequest(selected.arrearId(), LocalDate.now(), remarks);
        AcademicStructurePanels.runMutationAsync(this, generation, gate, mutationButtons, status, "Clearing arrear",
            () -> arrearService.clearArrear(req),
            cleared -> { reloadArrears(); onDataChanged.run(); });
    }

    private static JPanel labeled(String title, JComponent field) {
        JPanel p = new JPanel(new BorderLayout(0, 2));
        p.add(new JLabel(title), BorderLayout.NORTH);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    private record ArrearFilter(
        Long deptId,
        Long batchId,
        Long sectionId,
        Integer semesterNumber,
        Long subjectId,
        String status
    ) {}
}
