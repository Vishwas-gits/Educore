package com.educore.ui;

import com.educore.model.Batch;
import com.educore.model.DashboardSummary;
import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.Section;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.SemesterStudentCount;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import com.educore.service.AcademicTermPolicy;
import com.educore.service.ArrearService;
import com.educore.service.BatchService;
import com.educore.service.DepartmentService;
import com.educore.service.EnrollmentService;
import com.educore.service.PromotionService;
import com.educore.service.ReportService;
import com.educore.service.SectionService;
import com.educore.service.SemesterService;
import com.educore.service.StudentService;
import com.educore.service.SubjectService;
import com.educore.service.UserSession;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import javax.swing.table.AbstractTableModel;

public final class EduCoreManagementPanel extends JPanel {
    private final UserSession session;
    private final StudentService students;
    private final DepartmentService departments;
    private final SemesterService semesters;
    private final EnrollmentService enrollments;
    private final PromotionService promotions;
    private final ReportService reports;
    private final BatchService batches;
    private final SectionService sections;
    private final SubjectService subjects;
    private final ArrearService arrears;
    private final AtomicInteger generation = new AtomicInteger();
    private final List<Student> studentRows = new ArrayList<>();
    private final List<Department> departmentRows = new ArrayList<>();
    private final List<Semester> semesterRows = new ArrayList<>();
    private final List<Batch> batchRows = new ArrayList<>();
    private final List<Section> sectionRows = new ArrayList<>();
    private final List<Enrollment> enrollmentRows = new ArrayList<>();
    private final JTextField studentSearch = new JTextField();
    private final JComboBox<DepartmentOption> departmentFilter = new JComboBox<>();
    private final JComboBox<SemesterOption> semesterFilter = new JComboBox<>();
    private final JComboBox<AcademicStructurePanels.IdLabel> studentBatchFilter = new JComboBox<>();
    private final JComboBox<AcademicStructurePanels.IdLabel> studentSectionFilter = new JComboBox<>();
    private final JComboBox<String> studentStatusFilter = new JComboBox<>(new String[]{"All status", "ACTIVE", "INACTIVE", "GRADUATED"});
    private final JComboBox<String> studentArrearFilter = new JComboBox<>(new String[]{"All arrears", "HAS_ARREARS", "NO_ARREARS"});
    private final JLabel studentResults = new JLabel(" ");
    private int searchVersion;
    private int reportVersion;
    private final JTable studentTable = new JTable();
    private final JTable departmentTable = new JTable();
    private final JTable semesterTable = new JTable();
    private final JTable enrollmentTable = new JTable();
    private final ManagementDashboard dashboard = new ManagementDashboard(this::loadReports);
    private final JLabel status = new JLabel("Ready");
    private final boolean admin;
    private final MutationGate mutationGate = new MutationGate();
    private final List<JButton> mutationControls = new ArrayList<>();
    private final AcademicStructurePanels.BatchesPanel batchesPanel;
    private final AcademicStructurePanels.SectionsPanel sectionsPanel;
    private final AcademicStructurePanels.SubjectsPanel subjectsPanel;
    private final ArrearManagementPanel arrearsPanel;
    private final SelectivePromotionPanel promotionPanel;
    private final AcademicReportsPanel reportsPanel;
    private final CardLayout screenCards = new CardLayout();
    private final JPanel screenHost = new JPanel(screenCards);

    public EduCoreManagementPanel(UserSession session) {
        this.session = session;
        this.students = new StudentService(session);
        this.departments = new DepartmentService(session);
        this.semesters = new SemesterService(session);
        this.enrollments = new EnrollmentService(session);
        this.promotions = new PromotionService(session);
        this.reports = new ReportService(session);
        this.batches = new BatchService(session);
        this.sections = new SectionService(session);
        this.subjects = new SubjectService(session);
        this.arrears = new ArrearService(session);
        this.admin = UiPermissions.canManage(session);

        Runnable refreshAll = () -> { loadReferences(); loadReports(); searchStudents(); };
        this.batchesPanel = new AcademicStructurePanels.BatchesPanel(batches, admin, generation::get, this::setStatus, refreshAll);
        this.sectionsPanel = new AcademicStructurePanels.SectionsPanel(sections, departments, batches, admin, generation::get, this::setStatus, refreshAll);
        this.subjectsPanel = new AcademicStructurePanels.SubjectsPanel(subjects, departments, admin, generation::get, this::setStatus);
        this.arrearsPanel = new ArrearManagementPanel(arrears, students, enrollments, departments, batches, sections, subjects, admin, generation::get, this::setStatus, refreshAll);
        this.promotionPanel = new SelectivePromotionPanel(promotions, departments, batches, sections, admin, generation::get, this::setStatus, refreshAll);
        this.reportsPanel = new AcademicReportsPanel(reports, arrears, promotions, students, enrollments, generation::get, this::setStatus);

        setLayout(new BorderLayout(10, 0));
        setBorder(BorderFactory.createEmptyBorder(0, 14, 8, 14));
        add(header(), BorderLayout.NORTH);

        screenHost.add(dashboard, "Dashboard");
        screenHost.add(studentPanel(), "Students");
        screenHost.add(departmentPanel(), "Departments");
        screenHost.add(batchesPanel, "Batches");
        screenHost.add(sectionsPanel, "Sections");
        screenHost.add(semesterPanel(), "Semesters");
        screenHost.add(subjectsPanel, "Subjects");
        screenHost.add(enrollmentPanel(), "Enrollment");
        screenHost.add(arrearsPanel, "Arrears");
        screenHost.add(promotionPanel, "Promotion");
        screenHost.add(reportsPanel, "Reports");

        add(sidebarNav(), BorderLayout.WEST);
        add(screenHost, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        applyTheme(false);
        loadReferences();
        loadReports();
        searchStudents();
    }

    private JComponent sidebarNav() {
        JPanel nav = new ManagementStyle.Card(8);
        nav.setLayout(new GridLayout(11, 1, 0, 5));
        nav.setPreferredSize(new Dimension(164, 480));
        String[] screens = {
            "Dashboard", "Students", "Departments", "Batches", "Sections",
            "Semesters", "Subjects", "Enrollment", "Arrears", "Promotion", "Reports"
        };
        for (String name : screens) {
            JButton btn = new JButton(name);
            btn.putClientProperty("sidebarNav", Boolean.TRUE);
            btn.setHorizontalAlignment(javax.swing.SwingConstants.LEFT);
            btn.addActionListener(e -> {
                screenCards.show(screenHost, name);
                switch (name) {
                    case "Dashboard" -> loadReports();
                    case "Batches" -> batchesPanel.reload();
                    case "Sections" -> sectionsPanel.reload();
                    case "Subjects" -> subjectsPanel.reload();
                    case "Arrears" -> arrearsPanel.reload();
                    case "Promotion" -> promotionPanel.reload();
                    case "Reports" -> reportsPanel.reload();
                    default -> {}
                }
            });
            nav.add(btn);
        }
        return nav;
    }

    public void invalidatePendingResults() {
        generation.incrementAndGet();
    }

    private JComponent header() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createEmptyBorder(12, 0, 12, 0));
        JLabel title = new JLabel("EduCore  /  Administration");
        title.putClientProperty("style", "title");
        panel.add(title, BorderLayout.WEST);
        JLabel roleLabel = new JLabel(admin ? "Administrator" : "Viewer");
        roleLabel.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 8));
        panel.add(roleLabel, BorderLayout.EAST);
        return panel;
    }

    void applyTheme(boolean dark) {
        new ManagementStyle(dark).apply(this);
        revalidate();
        repaint();
    }

    private JPanel studentPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel filters = new JPanel(new GridLayout(2, 4, 8, 6));
        filters.add(filterField("Name/register", studentSearch));
        filters.add(filterField("Department", departmentFilter));
        filters.add(filterField("Batch", studentBatchFilter));
        filters.add(filterField("Section", studentSectionFilter));
        filters.add(filterField("Semester", semesterFilter));
        filters.add(filterField("Status", studentStatusFilter));
        filters.add(filterField("Arrears", studentArrearFilter));
        filters.add(new JPanel());
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 3));
        studentSearch.addActionListener(event -> searchStudents());
        JButton search = new JButton("Search");
        search.addActionListener(event -> searchStudents());
        controls.add(search);
        if (admin) {
            JButton add = new JButton("Add");
            add.addActionListener(event -> addStudent());
            JButton edit = new JButton("Edit");
            edit.addActionListener(event -> editStudent());
            JButton deactivate = new JButton("Deactivate");
            deactivate.addActionListener(event -> deactivateStudent());
            JButton delete = new JButton("Delete");
            delete.addActionListener(event -> deleteStudent());
            JButton assignSec = new JButton("Assign section (legacy)");
            assignSec.addActionListener(event -> assignLegacySection());
            registerMutationControls(add, edit, deactivate, delete, assignSec);
            controls.add(add);
            controls.add(edit);
            controls.add(deactivate);
            controls.add(delete);
            controls.add(assignSec);
        }
        JPanel toolbar = new JPanel(new BorderLayout(8, 6));
        toolbar.add(filters, BorderLayout.NORTH);
        toolbar.add(controls, BorderLayout.CENTER);
        toolbar.add(studentResults, BorderLayout.SOUTH);
        panel.add(toolbar, BorderLayout.NORTH);
        studentTable.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
        panel.add(new JScrollPane(studentTable), BorderLayout.CENTER);
        return panel;
    }

    private static JPanel filterField(String title, JComponent input) {
        JPanel field = new JPanel(new BorderLayout(0, 4));
        JLabel label = new JLabel(title);
        label.setLabelFor(input);
        field.add(label, BorderLayout.NORTH);
        field.add(input, BorderLayout.CENTER);
        return field;
    }

    private JPanel departmentPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        if (admin) {
            JButton add = new JButton("Add department");
            add.addActionListener(event -> addDepartment());
            JButton edit = new JButton("Edit department");
            edit.addActionListener(event -> editDepartment());
            JButton delete = new JButton("Delete department");
            delete.addActionListener(event -> deleteDepartment());
            registerMutationControls(add, edit, delete);
            controls.add(add);
            controls.add(edit);
            controls.add(delete);
        }
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(departmentTable), BorderLayout.CENTER);
        return panel;
    }

    private JPanel semesterPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        if (admin) {
            JButton add = new JButton("Add semester");
            add.addActionListener(event -> addSemester());
            JButton edit = new JButton("Edit semester");
            edit.addActionListener(event -> editSemester());
            JButton delete = new JButton("Delete semester");
            delete.addActionListener(event -> deleteSemester());
            registerMutationControls(add, edit, delete);
            controls.add(add);
            controls.add(edit);
            controls.add(delete);
        }
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(semesterTable), BorderLayout.CENTER);
        return panel;
    }

    private JPanel enrollmentPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        if (admin) {
            JButton enroll = new JButton("Enroll student");
            enroll.addActionListener(event -> enrollStudent());
            JButton promote = new JButton("Promote student");
            promote.addActionListener(event -> promoteStudent());
            JButton history = new JButton("Academic history");
            history.addActionListener(event -> showHistory());
            registerMutationControls(enroll, promote);
            controls.add(enroll);
            controls.add(promote);
            controls.add(history);
        }
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(enrollmentTable), BorderLayout.CENTER);
        return panel;
    }

    private void loadReferences() {
        run("Loading academic references", () -> {
            List<Department> ds = departments.listDepartments();
            List<Semester> ss = semesters.listSemesters();
            List<Batch> bs = batches.findAll();
            List<Section> secs = sections.findAll();
            return new ReferenceData(ds, ss, bs, secs);
        }, data -> {
            departmentRows.clear();
            departmentRows.addAll(data.departments);
            semesterRows.clear();
            semesterRows.addAll(data.semesters);
            batchRows.clear();
            batchRows.addAll(data.batches);
            sectionRows.clear();
            sectionRows.addAll(data.sections);
            Long previousDepartment = selectedDepartmentId();
            Long previousSemester = selectedSemesterId();
            departmentFilter.removeAllItems();
            departmentFilter.addItem(DepartmentOption.ALL);
            departmentRows.forEach(d -> departmentFilter.addItem(new DepartmentOption(d)));
            semesterFilter.removeAllItems();
            semesterFilter.addItem(SemesterOption.ALL);
            semesterRows.forEach(s -> semesterFilter.addItem(new SemesterOption(s)));
            AcademicStructurePanels.refreshCombo(studentBatchFilter, "All batches",
                batchRows.stream().map(b -> new AcademicStructurePanels.IdLabel(b.batchId(), b.label())).toList());
            AcademicStructurePanels.refreshCombo(studentSectionFilter, "All sections",
                sectionRows.stream().map(s -> new AcademicStructurePanels.IdLabel(s.sectionId(), s.displayLabel())).toList());
            for (int i = 1; i < departmentFilter.getItemCount(); i++) {
                if (departmentFilter.getItemAt(i).id.equals(previousDepartment)) departmentFilter.setSelectedIndex(i);
            }
            for (int i = 1; i < semesterFilter.getItemCount(); i++) {
                if (semesterFilter.getItemAt(i).id.equals(previousSemester)) semesterFilter.setSelectedIndex(i);
            }
            if (previousDepartment != null || previousSemester != null) searchStudents();
            departmentTable.setModel(new DepartmentTableModel(departmentRows));
            semesterTable.setModel(new SemesterTableModel(semesterRows));
        });
    }

    private void loadReports() {
        int version = ++reportVersion;
        run(() -> version == reportVersion, "Loading dashboard reports", () -> {
            List<DepartmentStudentCount> dc = reports.getDepartmentStudentCounts();
            List<SemesterStudentCount> sc = reports.getCurrentSemesterStudentCounts();
            DashboardSummary summary = reports.getDashboardSummary();
            return new ReportData(dc, sc, summary);
        }, data -> {
            dashboard.updateReports(data.departments, data.semesters);
            dashboard.updateSummary(data.summary);
        });
    }

    private void searchStudents() {
        Long departmentId = selectedDepartmentId();
        Long semesterId = selectedSemesterId();
        Long batchId = AcademicStructurePanels.selectedId(studentBatchFilter);
        Long sectionId = AcademicStructurePanels.selectedId(studentSectionFilter);
        String st = studentStatusFilter.getSelectedIndex() == 0 ? null : (String) studentStatusFilter.getSelectedItem();
        String arr = studentArrearFilter.getSelectedIndex() == 0 ? null : (String) studentArrearFilter.getSelectedItem();
        String keyword = studentSearch.getText();
        int version = ++searchVersion;
        studentResults.setText(" ");
        studentRows.clear();
        studentTable.setModel(new StudentTableModel(studentRows));
        run(() -> version == searchVersion, "Searching students",
                () -> students.searchFiltered(keyword, departmentId, batchId, sectionId, null, semesterId, st, arr), data -> {
            studentRows.addAll(data);
            studentTable.setModel(new StudentTableModel(studentRows));
            studentResults.setText(resultSummary(data.size()));
        });
    }

    static String resultSummary(int count) {
        if (count == 0) return "No matching students found. Try another name or clear the filters.";
        return count == 1 ? "1 student" : count + " students";
    }

    private Long selectedDepartmentId() {
        DepartmentOption option = (DepartmentOption) departmentFilter.getSelectedItem();
        return option == null ? null : option.id;
    }

    private Long selectedSemesterId() {
        SemesterOption option = (SemesterOption) semesterFilter.getSelectedItem();
        return option == null ? null : option.id;
    }

    private void studentChanged(String message) {
        searchStudents();
        loadReports();
        showInfo(message);
    }

    private void addStudent() {
        StudentForm form = StudentForm.create(departmentRows, batchRows, sectionRows);
        if (!form.showDialog(this, "Add student")) return;
        StudentCreateRequest request;
        try {
            request = EdtRequestCapture.capture(form::createRequest);
        } catch (RuntimeException ex) {
            showError(ex);
            return;
        }
        runMutation("Adding student", () -> students.createStudent(request), ignored -> {
            loadReferences();
            studentChanged("Student added.");
        });
    }

    private void assignLegacySection() {
        Student selected = selectedStudent();
        if (selected == null) return;
        if (selected.sectionId() != null) {
            showInfo(selected.studentName() + " already has permanent section " + selected.sectionLabel() + ".");
            return;
        }
        List<Section> compatible = sectionRows.stream()
            .filter(s -> selected.departmentId().equals(s.departmentId()) && s.isActive() && !s.isFull())
            .toList();
        if (compatible.isEmpty()) {
            showInfo("No active section with available seats exists for department " + selected.departmentCode() + ".");
            return;
        }
        JComboBox<AcademicStructurePanels.IdLabel> secBox = new JComboBox<>(
            compatible.stream()
                .map(s -> new AcademicStructurePanels.IdLabel(s.sectionId(), s.displayLabel() + " — " + s.capacitySummary()))
                .toArray(AcademicStructurePanels.IdLabel[]::new)
        );
        JPanel p = new JPanel(new GridLayout(0, 1, 6, 6));
        p.add(new JLabel("One-time permanent section allocation for " + selected.registerNumber() + " (" + selected.studentName() + "):"));
        p.add(secBox);
        if (JOptionPane.showConfirmDialog(this, p, "Assign Legacy Student Section",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            return;
        }
        Long chosenSecId = AcademicStructurePanels.selectedId(secBox);
        long studentId = selected.studentId();
        runMutation("Assigning section", () -> students.assignSectionToLegacyStudent(studentId, chosenSecId), ignored -> {
            loadReferences();
            studentChanged("Permanent section assigned.");
        });
    }

    private void editStudent() {
        Student selected = selectedStudent();
        if (selected == null) return;
        StudentForm form = StudentForm.edit(selected, departmentRows);
        if (!form.showDialog(this, "Edit student")) return;
        StudentUpdateRequest request;
        try {
            request = EdtRequestCapture.capture(form::updateRequest);
        } catch (RuntimeException ex) {
            showError(ex);
            return;
        }
        runMutation("Updating student", () -> students.updateStudent(selected.studentId(), request), ignored -> {
            studentChanged("Student updated.");
        });
    }

    private void deactivateStudent() {
        Student selected = selectedStudent();
        if (selected == null) return;
        if (!confirm("Deactivate " + selected.studentName() + "?")) return;
        runMutation("Deactivating student", () -> students.deactivateStudent(selected.studentId()), ignored -> {
            studentChanged("Student deactivated.");
        });
    }

    private void deleteStudent() {
        Student selected = selectedStudent();
        if (selected == null) return;
        if (!confirm("Permanently delete " + selected.studentName() + "? Academic history protection is enforced by the backend.")) return;
        runMutation("Deleting student", () -> {
            students.deleteStudent(selected.studentId());
            return null;
        }, ignored -> {
            studentChanged("Student deleted.");
        });
    }

    private void addDepartment() {
        DepartmentForm form = DepartmentForm.create();
        if (!form.showDialog(this, "Add department")) return;
        DepartmentRequest request = EdtRequestCapture.capture(form::request);
        runMutation("Adding department", () -> departments.createDepartment(request), ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void editDepartment() {
        Department selected = selectedDepartment();
        if (selected == null) return;
        DepartmentForm form = DepartmentForm.edit(selected);
        if (!form.showDialog(this, "Edit department")) return;
        DepartmentRequest request = EdtRequestCapture.capture(form::request);
        runMutation("Updating department", () -> departments.updateDepartment(selected.departmentId(), request), ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void deleteDepartment() {
        Department selected = selectedDepartment();
        if (selected == null || !confirm("Delete department " + selected.departmentName() + "?")) return;
        runMutation("Deleting department", () -> {
            departments.deleteDepartment(selected.departmentId());
            return null;
        }, ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void addSemester() {
        SemesterForm form = SemesterForm.create();
        if (!form.showDialog(this, "Add semester")) return;
        SemesterRequest request;
        try {
            request = EdtRequestCapture.capture(form::request);
        } catch (RuntimeException ex) {
            showError(ex);
            return;
        }
        runMutation("Adding semester", () -> semesters.createSemester(request), ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void editSemester() {
        Semester selected = selectedSemester();
        if (selected == null) return;
        SemesterForm form = SemesterForm.edit(selected);
        if (!form.showDialog(this, "Edit semester")) return;
        SemesterRequest request;
        try {
            request = EdtRequestCapture.capture(form::request);
        } catch (RuntimeException ex) {
            showError(ex);
            return;
        }
        runMutation("Updating semester", () -> semesters.updateSemester(selected.semesterId(), request), ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void deleteSemester() {
        Semester selected = selectedSemester();
        if (selected == null || !confirm("Delete selected semester?")) return;
        runMutation("Deleting semester", () -> {
            semesters.deleteSemester(selected.semesterId());
            return null;
        }, ignored -> {
            loadReferences();
            loadReports();
        });
    }

    private void enrollStudent() {
        Student student = selectedStudent();
        if (student == null) return;
        List<Semester> compatible = AcademicTermPolicy.filterEligibleInitialEnrollments(student, semesterRows);
        if (compatible.isEmpty()) {
            showInfo("No compatible initial enrollment semester is configured for " + student.registerNumber()
                + " (batch " + student.batchLabel() + "). Add a matching semester first.");
            return;
        }
        Semester semester = chooseSemester("Select compatible semester", compatible);
        if (semester == null) return;
        runMutation("Enrolling student", () ->
            enrollments.createActiveEnrollment(new EnrollmentCreateRequest(student.studentId(), semester.semesterId())),
            ignored -> {
                showInfo("Student enrolled.");
                searchStudents();
                loadReports();
            });
    }

    private void promoteStudent() {
        Student student = selectedStudent();
        if (student == null) return;
        run("Checking promotion eligibility", () -> enrollments.findActiveEnrollmentByStudentId(student.studentId()),
            activeOpt -> {
                if (activeOpt.isEmpty()) {
                    showInfo(student.studentName() + " has no active enrollment to promote.");
                    return;
                }
                Enrollment active = activeOpt.get();
                if (active.semesterNumber() != null
                        && active.semesterNumber() >= AcademicTermPolicy.MAX_SEMESTER_NUMBER) {
                    showInfo(AcademicTermPolicy.describeExpectedPromotionTarget(active));
                    return;
                }
                List<Semester> eligibleTargets = eligiblePromotionTargets(active, semesterRows);
                if (eligibleTargets.isEmpty()) {
                    showInfo(
                        "No eligible promotion target semester is configured.\n"
                            + "Current enrollment: Semester " + active.semesterNumber()
                            + " (" + active.academicYear() + " " + active.term() + ")\n"
                            + "Expected next semester: " + AcademicTermPolicy.describeExpectedPromotionTarget(active)
                            + "\nPlease add that semester in the Semesters tab first."
                    );
                    return;
                }
                Semester target = chooseSemester("Select eligible target semester", eligibleTargets);
                if (target == null) return;
                String prompt = "Promote " + student.studentName()
                    + " from Semester " + active.semesterNumber()
                    + " (" + active.academicYear() + " " + active.term() + ")"
                    + " to Semester " + target.semesterNumber()
                    + " (" + target.academicYear() + " " + target.term() + ")?";
                if (!confirm(prompt)) return;
                runMutation("Promoting student",
                    () -> promotions.promoteStudent(student.studentId(), target.semesterId()),
                    ignored -> {
                        showInfo("Student promoted.");
                        searchStudents();
                        loadReports();
                    });
            });
    }

    static String deriveTermForSemester(int semesterNumber) {
        return AcademicTermPolicy.expectedTermForSemester(semesterNumber);
    }

    static List<Semester> eligiblePromotionTargets(Enrollment activeEnrollment, List<Semester> availableSemesters) {
        return AcademicTermPolicy.filterEligiblePromotionTargets(activeEnrollment, availableSemesters);
    }

    private void showHistory() {
        Student student = selectedStudent();
        if (student == null) return;
        run("Loading academic history", () -> enrollments.listEnrollmentHistoryByStudentId(student.studentId()), data -> {
            enrollmentRows.clear();
            enrollmentRows.addAll(data);
            enrollmentTable.setModel(new EnrollmentTableModel(enrollmentRows));
            setStatus("Academic history loaded for " + student.studentName());
        });
    }

    private Student selectedStudent() {
        int row = studentTable.getSelectedRow();
        if (row < 0) {
            showInfo("Select a student first.");
            return null;
        }
        return studentRows.get(row);
    }

    private Department selectedDepartment() {
        int row = departmentTable.getSelectedRow();
        if (row < 0) {
            showInfo("Select a department first.");
            return null;
        }
        return departmentRows.get(row);
    }

    private Semester selectedSemester() {
        int row = semesterTable.getSelectedRow();
        if (row < 0) {
            showInfo("Select a semester first.");
            return null;
        }
        return semesterRows.get(row);
    }

    private Semester chooseSemester(String title, List<Semester> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            showInfo("No semesters are available.");
            return null;
        }
        SemesterOption[] options = candidates.stream()
            .map(SemesterOption::new)
            .toArray(SemesterOption[]::new);
        Object value = JOptionPane.showInputDialog(this, "Semester", title,
            JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (value instanceof SemesterOption chosen && chosen.id != null) {
            return candidates.stream()
                .filter(s -> chosen.id.equals(s.semesterId()))
                .findFirst()
                .orElse(null);
        }
        return null;
    }

    private <T> void run(String message, SupplierWithException<T> operation, java.util.function.Consumer<T> success) {
        run(() -> true, message, operation, success);
    }

    private <T> void run(java.util.function.BooleanSupplier current, String message,
                         SupplierWithException<T> operation, java.util.function.Consumer<T> success) {
        int token = generation.get();
        setStatus(message + "...");
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception {
                return operation.get();
            }
            @Override protected void done() {
                if (token != generation.get() || !current.getAsBoolean()) return;
                try {
                    success.accept(get());
                    setStatus("Ready");
                } catch (java.util.concurrent.CancellationException ex) {
                    setStatus("Cancelled");
                } catch (java.util.concurrent.ExecutionException ex) {
                    showError(ex.getCause());
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    setStatus("Interrupted");
                }
            }
        }.execute();
    }

    private <T> void runMutation(String message, SupplierWithException<T> operation,
                                  java.util.function.Consumer<T> success) {
        if (!mutationGate.tryBegin()) {
            setStatus("An operation is already in progress.");
            return;
        }
        int token = generation.get();
        setMutationControlsEnabled(false);
        setStatus(message + "...");
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception {
                return operation.get();
            }
            @Override protected void done() {
                boolean current = token == generation.get();
                if (current) {
                    try {
                        success.accept(get());
                        setStatus("Ready");
                    } catch (java.util.concurrent.CancellationException ex) {
                        setStatus("Cancelled");
                    } catch (java.util.concurrent.ExecutionException ex) {
                        showError(ex.getCause());
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        setStatus("Interrupted");
                    } finally {
                        mutationGate.end();
                        setMutationControlsEnabled(true);
                    }
                } else {
                    mutationGate.end();
                }
            }
        }.execute();
    }

    private void registerMutationControls(JButton... controls) {
        mutationControls.addAll(List.of(controls));
    }

    private void setMutationControlsEnabled(boolean enabled) {
        for (JButton control : mutationControls) {
            control.setEnabled(enabled);
        }
    }

    private void setStatus(String text) {
        status.setText(text);
    }

    private void showError(Throwable error) {
        setStatus("Operation failed");
        String message = UiErrorFormatter.friendlyMessage(error);
        JOptionPane.showMessageDialog(this, message,
            "EduCore", JOptionPane.ERROR_MESSAGE);
    }

    private void showInfo(String message) {
        JOptionPane.showMessageDialog(this, message, "EduCore", JOptionPane.INFORMATION_MESSAGE);
    }

    private boolean confirm(String message) {
        return JOptionPane.showConfirmDialog(this, message, "Confirm", JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE) == JOptionPane.YES_OPTION;
    }

    @FunctionalInterface
    private interface SupplierWithException<T> {
        T get() throws Exception;
    }

    private record ReferenceData(
            List<Department> departments,
            List<Semester> semesters,
            List<Batch> batches,
            List<Section> sections) {
    }

    private record ReportData(
            List<DepartmentStudentCount> departments,
            List<SemesterStudentCount> semesters,
            DashboardSummary summary) {
    }

    private record DepartmentOption(Long id, String label) {
        private static final DepartmentOption ALL = new DepartmentOption(null, "All departments");
        private DepartmentOption(Department department) {
            this(department.departmentId(), department.departmentCode() + " - " + department.departmentName());
        }
        @Override public String toString() {
            return label;
        }
    }

    private record SemesterOption(Long id, String label) {
        private static final SemesterOption ALL = new SemesterOption(null, "All semesters");
        private SemesterOption(Semester semester) {
            this(semester.semesterId(),
                "Semester " + semester.semesterNumber() + " | " + semester.academicYear() + " | " + semester.term());
        }
        @Override public String toString() {
            return label;
        }
    }

    private static final class StudentTableModel extends AbstractTableModel {
        private final String[] columns = {
            "Register no.", "Name", "Dept", "Section", "Batch", "Year", "Semester", "Arrears", "Status", "Eligibility"
        };
        private final List<Student> rows;
        private StudentTableModel(List<Student> rows) {
            this.rows = rows;
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            Student s = rows.get(row);
            return switch (column) {
                case 0 -> s.registerNumber();
                case 1 -> s.studentName();
                case 2 -> s.departmentCode();
                case 3 -> s.sectionLabel();
                case 4 -> s.batchLabel();
                case 5 -> s.yearOfStudyLabel();
                case 6 -> s.currentSemesterLabel();
                case 7 -> Integer.toString(s.pendingArrearCount());
                case 8 -> s.status();
                default -> s.promotionEligibilityLabel();
            };
        }
    }

    private static final class DepartmentTableModel extends AbstractTableModel {
        private final String[] columns = {"Code", "Name"};
        private final List<Department> rows;
        private DepartmentTableModel(List<Department> rows) {
            this.rows = rows;
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            Department d = rows.get(row);
            return column == 0 ? d.departmentCode() : d.departmentName();
        }
    }

    private static final class SemesterTableModel extends AbstractTableModel {
        private final String[] columns = {"Number", "Academic year", "Term"};
        private final List<Semester> rows;
        private SemesterTableModel(List<Semester> rows) {
            this.rows = rows;
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            Semester s = rows.get(row);
            return switch (column) {
                case 0 -> s.semesterNumber();
                case 1 -> s.academicYear();
                default -> s.term();
            };
        }
    }

    private static final class EnrollmentTableModel extends AbstractTableModel {
        private final String[] columns = {"Semester", "Year", "Term", "Status", "Date"};
        private final List<Enrollment> rows;
        private EnrollmentTableModel(List<Enrollment> rows) {
            this.rows = rows;
        }
        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) { return columns[column]; }
        @Override public Object getValueAt(int row, int column) {
            Enrollment e = rows.get(row);
            return switch (column) {
                case 0 -> e.semesterNumber();
                case 1 -> e.academicYear();
                case 2 -> e.term();
                case 3 -> e.status();
                default -> e.enrollmentDate();
            };
        }
    }

    private static final class StudentForm {
        private final JTextField register = new JTextField();
        private final JTextField name = new JTextField();
        private final JTextField email = new JTextField();
        private final JTextField phone = new JTextField();
        private final JTextField dateOfBirth = new JTextField();
        private final JComboBox<DepartmentOption> department = new JComboBox<>();
        private final JComboBox<AcademicStructurePanels.IdLabel> batchBox = new JComboBox<>();
        private final JComboBox<AcademicStructurePanels.IdLabel> sectionBox = new JComboBox<>();
        private final List<Section> allSections;
        private final boolean editing;

        private StudentForm(Student student, List<Department> departments, List<Batch> batches, List<Section> sections, boolean editing) {
            this.editing = editing;
            this.allSections = sections == null ? List.of() : sections;
            if (student != null) {
                register.setText(student.registerNumber());
                name.setText(student.studentName());
                email.setText(student.email());
                phone.setText(student.phone());
                dateOfBirth.setText(student.dateOfBirth() == null ? "" : student.dateOfBirth().toString());
            }
            register.setEnabled(!editing);
            departments.forEach(d -> department.addItem(new DepartmentOption(d)));
            if (batches != null) {
                batches.stream().filter(Batch::isActive)
                    .forEach(b -> batchBox.addItem(new AcademicStructurePanels.IdLabel(b.batchId(), b.label())));
            }
            if (student != null) {
                for (int i = 0; i < department.getItemCount(); i++) {
                    if (department.getItemAt(i).id.equals(student.departmentId())) {
                        department.setSelectedIndex(i);
                        break;
                    }
                }
                if (student.sectionId() != null) {
                    department.setEnabled(false);
                }
            }
            department.addActionListener(e -> syncCompatibleSections());
            batchBox.addActionListener(e -> syncCompatibleSections());
            syncCompatibleSections();
        }

        private void syncCompatibleSections() {
            sectionBox.removeAllItems();
            DepartmentOption dept = (DepartmentOption) department.getSelectedItem();
            Long bId = AcademicStructurePanels.selectedId(batchBox);
            if (dept == null || dept.id == null || bId == null) return;
            for (Section s : allSections) {
                if (dept.id.equals(s.departmentId()) && bId.equals(s.batchId()) && s.isActive() && !s.isFull()) {
                    sectionBox.addItem(new AcademicStructurePanels.IdLabel(
                        s.sectionId(), s.sectionName() + " — " + s.capacitySummary()
                    ));
                }
            }
            if (sectionBox.getItemCount() == 0) {
                sectionBox.addItem(new AcademicStructurePanels.IdLabel(null, "No available active section"));
            }
        }

        static StudentForm create(List<Department> departments, List<Batch> batches, List<Section> sections) {
            return new StudentForm(null, departments, batches, sections, false);
        }

        static StudentForm edit(Student student, List<Department> departments) {
            return new StudentForm(student, departments, List.of(), List.of(), true);
        }

        boolean showDialog(Component parent, String title) {
            JPanel panel = formPanel();
            return JOptionPane.showConfirmDialog(parent, panel, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION;
        }

        JPanel formPanel() {
            JPanel panel = new JPanel(new GridBagLayout());
            GridBagConstraints c = new GridBagConstraints();
            c.insets = new Insets(4, 4, 4, 4);
            c.fill = GridBagConstraints.HORIZONTAL;
            c.weightx = 1;
            addRow(panel, c, 0, "Register number", register);
            addRow(panel, c, 1, "Name", name);
            addRow(panel, c, 2, "Email", email);
            addRow(panel, c, 3, "Phone", phone);
            addRow(panel, c, 4, "Date of birth (YYYY-MM-DD)", dateOfBirth);
            addRow(panel, c, 5, "Department", department);
            if (!editing) {
                addRow(panel, c, 6, "Admission Batch (required)", batchBox);
                addRow(panel, c, 7, "Section (required, permanent)", sectionBox);
            }
            return panel;
        }

        StudentCreateRequest createRequest() {
            DepartmentOption option = (DepartmentOption) department.getSelectedItem();
            Long bId = AcademicStructurePanels.selectedId(batchBox);
            Long secId = AcademicStructurePanels.selectedId(sectionBox);
            if (bId == null) {
                throw new com.educore.exception.ValidationException("An active admission batch must be selected.");
            }
            if (secId == null) {
                throw new com.educore.exception.ValidationException("A compatible active section with available seats is required.");
            }
            return new StudentCreateRequest(register.getText().strip(), name.getText().strip(),
                emptyToNull(email.getText()), emptyToNull(phone.getText()), parseDate(), option.id, secId, bId);
        }

        StudentUpdateRequest updateRequest() {
            DepartmentOption option = (DepartmentOption) department.getSelectedItem();
            return new StudentUpdateRequest(name.getText().strip(), emptyToNull(email.getText()),
                emptyToNull(phone.getText()), parseDate(), option.id);
        }

        private LocalDate parseDate() {
            String value = dateOfBirth.getText().strip();
            return value.isEmpty() ? null : LocalDate.parse(value);
        }

        private static String emptyToNull(String value) {
            String result = value.strip();
            return result.isEmpty() ? null : result;
        }

        private static void addRow(JPanel panel, GridBagConstraints c, int row, String label, JComponent field) {
            c.gridx = 0;
            c.gridy = row;
            panel.add(new JLabel(label), c);
            c.gridx = 1;
            panel.add(field, c);
        }
    }

    private static final class DepartmentForm {
        private String code;
        private String name;
        private DepartmentForm(String code, String name) {
            this.code = code;
            this.name = name;
        }
        static DepartmentForm create() {
            return new DepartmentForm("", "");
        }
        static DepartmentForm edit(Department department) {
            return new DepartmentForm(department.departmentCode(), department.departmentName());
        }
        boolean showDialog(Component parent, String title) {
            JTextField codeField = new JTextField(code);
            JTextField nameField = new JTextField(name);
            JPanel panel = new JPanel(new GridBagLayout());
            GridBagConstraints c = new GridBagConstraints();
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(4, 4, 4, 4);
            c.gridx = 0;
            c.gridy = 0;
            panel.add(new JLabel("Code"), c);
            c.gridx = 1;
            panel.add(codeField, c);
            c.gridx = 0;
            c.gridy = 1;
            panel.add(new JLabel("Name"), c);
            c.gridx = 1;
            panel.add(nameField, c);
            if (JOptionPane.showConfirmDialog(parent, panel, title, JOptionPane.OK_CANCEL_OPTION)
                != JOptionPane.OK_OPTION) return false;
            code = codeField.getText().strip();
            name = nameField.getText().strip();
            return true;
        }
        DepartmentRequest request() {
            return new DepartmentRequest(code, name);
        }
    }

    private static final class SemesterForm {
        private static final Integer[] SEMESTER_NUMBERS = {1, 2, 3, 4, 5, 6, 7, 8};
        private Integer number;
        private String year;
        private String term;

        private SemesterForm(Integer number, String year, String term) {
            this.number = number == null ? 1 : number;
            this.year = year;
            this.term = term == null || term.isBlank()
                ? deriveTermForSemester(this.number)
                : term;
        }

        static SemesterForm create() {
            return new SemesterForm(1, "", deriveTermForSemester(1));
        }

        static SemesterForm edit(Semester semester) {
            int semNum = semester.semesterNumber();
            return new SemesterForm(semNum, semester.academicYear(), deriveTermForSemester(semNum));
        }

        boolean showDialog(Component parent, String title) {
            JComboBox<Integer> numberBox = new JComboBox<>(SEMESTER_NUMBERS);
            numberBox.setSelectedItem(number);
            JTextField yearField = new JTextField(year, 12);
            JTextField termField = new JTextField(deriveTermForSemester(number), 8);
            termField.setEditable(false);
            termField.setFocusable(false);

            numberBox.addActionListener(e -> {
                Integer selected = (Integer) numberBox.getSelectedItem();
                if (selected != null) {
                    termField.setText(deriveTermForSemester(selected));
                }
            });

            JPanel panel = new JPanel(new GridBagLayout());
            GridBagConstraints c = new GridBagConstraints();
            c.fill = GridBagConstraints.HORIZONTAL;
            c.insets = new Insets(4, 4, 4, 4);
            int row = 0;
            addFormRow(panel, c, row++, "Semester number (1-8)", numberBox);
            addFormRow(panel, c, row++, "Academic year (YYYY-YYYY)", yearField);
            addFormRow(panel, c, row, "Term (auto-derived)", termField);

            if (JOptionPane.showConfirmDialog(parent, panel, title, JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return false;
            }
            Integer selected = (Integer) numberBox.getSelectedItem();
            number = selected == null ? 1 : selected;
            year = yearField.getText().strip();
            term = deriveTermForSemester(number);
            return true;
        }

        SemesterRequest request() {
            return new SemesterRequest(number, year, term);
        }

        private static void addFormRow(JPanel panel, GridBagConstraints c, int row, String label, JComponent field) {
            c.gridx = 0;
            c.gridy = row;
            panel.add(new JLabel(label), c);
            c.gridx = 1;
            panel.add(field, c);
        }
    }
}
