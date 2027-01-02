package com.educore.ui;

import com.educore.model.Department;
import com.educore.model.DepartmentRequest;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.Enrollment;
import com.educore.model.EnrollmentCreateRequest;
import com.educore.model.Semester;
import com.educore.model.SemesterRequest;
import com.educore.model.SemesterStudentCount;
import com.educore.model.Student;
import com.educore.model.StudentCreateRequest;
import com.educore.model.StudentUpdateRequest;
import com.educore.service.AcademicTermPolicy;
import com.educore.service.DepartmentService;
import com.educore.service.EnrollmentService;
import com.educore.service.PromotionService;
import com.educore.service.ReportService;
import com.educore.service.SemesterService;
import com.educore.service.StudentService;
import com.educore.service.UserSession;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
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
import javax.swing.JTextArea;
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
    private final AtomicInteger generation = new AtomicInteger();
    private final List<Student> studentRows = new ArrayList<>();
    private final List<Department> departmentRows = new ArrayList<>();
    private final List<Semester> semesterRows = new ArrayList<>();
    private final List<Enrollment> enrollmentRows = new ArrayList<>();
    private final JTextField studentSearch = new JTextField();
    private final JComboBox<DepartmentOption> departmentFilter = new JComboBox<>();
    private final JComboBox<SemesterOption> semesterFilter = new JComboBox<>();
    private final JLabel studentResults = new JLabel(" ");
    private int searchVersion;
    private int reportVersion;
    private final JTable studentTable = new JTable();
    private final JTable departmentTable = new JTable();
    private final JTable semesterTable = new JTable();
    private final JTable enrollmentTable = new JTable();
    private final JTextArea dashboard = new JTextArea();
    private final JLabel status = new JLabel("Ready");
    private final boolean admin;
    private final MutationGate mutationGate = new MutationGate();
    private final List<JButton> mutationControls = new ArrayList<>();

    public EduCoreManagementPanel(UserSession session) {
        this.session = session;
        this.students = new StudentService(session);
        this.departments = new DepartmentService(session);
        this.semesters = new SemesterService(session);
        this.enrollments = new EnrollmentService(session);
        this.promotions = new PromotionService(session);
        this.reports = new ReportService(session);
        this.admin = UiPermissions.canManage(session);
        setLayout(new BorderLayout());
        setBackground(new Color(246, 247, 252));
        add(header(), BorderLayout.NORTH);
        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Dashboard", dashboardPanel());
        tabs.addTab("Students", studentPanel());
        tabs.addTab("Departments", departmentPanel());
        tabs.addTab("Semesters", semesterPanel());
        tabs.addTab("Enrollment", enrollmentPanel());
        add(tabs, BorderLayout.CENTER);
        add(status, BorderLayout.SOUTH);
        loadReferences();
        loadReports();
        searchStudents();
    }

    public void invalidatePendingResults() {
        generation.incrementAndGet();
    }

    private JComponent header() {
        JPanel panel = new JPanel(new BorderLayout());
        panel.setBackground(new Color(37, 87, 223));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 18, 12, 18));
        JLabel title = new JLabel("EduCore | Administration");
        title.setForeground(Color.WHITE);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 20f));
        panel.add(title, BorderLayout.WEST);
        JLabel role = new JLabel(admin ? "Administrator" : "Viewer");
        role.setForeground(Color.WHITE);
        panel.add(role, BorderLayout.EAST);
        return panel;
    }

    private JPanel dashboardPanel() {
        JPanel panel = new JPanel(new BorderLayout(12, 12));
        panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));
        dashboard.setEditable(false);
        dashboard.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        dashboard.setBorder(BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(new Color(225, 229, 239)),
            BorderFactory.createEmptyBorder(16, 16, 16, 16)));
        panel.add(new JScrollPane(dashboard), BorderLayout.CENTER);
        JButton refresh = new JButton("Refresh reports");
        refresh.addActionListener(event -> loadReports());
        panel.add(refresh, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel studentPanel() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        JPanel filters = new JPanel(new GridLayout(1, 3, 12, 0));
        filters.add(filterField("Name/register", studentSearch));
        filters.add(filterField("Department", departmentFilter));
        filters.add(filterField("Semester", semesterFilter));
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
            registerMutationControls(add, edit, deactivate, delete);
            controls.add(add);
            controls.add(edit);
            controls.add(deactivate);
            controls.add(delete);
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
        run("Loading departments and semesters", () -> {
            List<Department> ds = departments.listDepartments();
            List<Semester> ss = semesters.listSemesters();
            return new ReferenceData(ds, ss);
        }, data -> {
            departmentRows.clear();
            departmentRows.addAll(data.departments);
            semesterRows.clear();
            semesterRows.addAll(data.semesters);
            Long previousDepartment = selectedDepartmentId();
            Long previousSemester = selectedSemesterId();
            departmentFilter.removeAllItems();
            departmentFilter.addItem(DepartmentOption.ALL);
            departmentRows.forEach(d -> departmentFilter.addItem(new DepartmentOption(d)));
            semesterFilter.removeAllItems();
            semesterFilter.addItem(SemesterOption.ALL);
            semesterRows.forEach(s -> semesterFilter.addItem(new SemesterOption(s)));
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
            return new ReportData(dc, sc);
        }, data -> {
            StringBuilder out = new StringBuilder("DEPARTMENT STUDENT COUNTS\n");
            for (DepartmentStudentCount item : data.departments) {
                out.append(item.departmentCode()).append(" | ").append(item.departmentName())
                    .append(" | ").append(item.studentCount()).append('\n');
            }
            out.append("\nSEMESTER ACTIVE STUDENT COUNTS\n");
            for (SemesterStudentCount item : data.semesters) {
                out.append("Semester ").append(item.semesterNumber()).append(" | ")
                    .append(item.academicYear()).append(" | ").append(item.term())
                    .append(" | ").append(item.activeStudentCount()).append('\n');
            }
            dashboard.setText(out.toString());
        });
    }

    private void searchStudents() {
        Long departmentId = selectedDepartmentId();
        Long semesterId = selectedSemesterId();
        String keyword = studentSearch.getText();
        int version = ++searchVersion;
        studentResults.setText(" ");
        studentRows.clear();
        studentTable.setModel(new StudentTableModel(studentRows));
        run(() -> version == searchVersion, "Searching students",
                () -> students.searchBySemesterId(keyword, departmentId, semesterId), data -> {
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
        StudentForm form = StudentForm.create(departmentRows);
        if (!form.showDialog(this, "Add student")) return;
        StudentCreateRequest request;
        try {
            request = EdtRequestCapture.capture(form::createRequest);
        } catch (RuntimeException ex) {
            showError(ex);
            return;
        }
        runMutation("Adding student", () -> students.createStudent(request), ignored -> {
            studentChanged("Student added.");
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
        Semester semester = chooseSemester("Select semester", semesterRows);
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

    private record ReferenceData(List<Department> departments, List<Semester> semesters) {
    }

    private record ReportData(List<DepartmentStudentCount> departments,
                              List<SemesterStudentCount> semesters) {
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
        private final String[] columns = {"Register no.", "Name", "Department", "Semester", "Status"};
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
                case 3 -> s.currentSemesterLabel();
                default -> s.status();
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
        private final boolean editing;

        private StudentForm(Student student, List<Department> departments, boolean editing) {
            this.editing = editing;
            if (student != null) {
                register.setText(student.registerNumber());
                name.setText(student.studentName());
                email.setText(student.email());
                phone.setText(student.phone());
                dateOfBirth.setText(student.dateOfBirth() == null ? "" : student.dateOfBirth().toString());
            }
            register.setEnabled(!editing);
            departments.forEach(d -> department.addItem(new DepartmentOption(d)));
            if (student != null) {
                for (int i = 0; i < department.getItemCount(); i++) {
                    if (department.getItemAt(i).id.equals(student.departmentId())) {
                        department.setSelectedIndex(i);
                        break;
                    }
                }
            }
        }

        static StudentForm create(List<Department> departments) {
            return new StudentForm(null, departments, false);
        }

        static StudentForm edit(Student student, List<Department> departments) {
            return new StudentForm(student, departments, true);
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
            return panel;
        }

        StudentCreateRequest createRequest() {
            DepartmentOption option = (DepartmentOption) department.getSelectedItem();
            return new StudentCreateRequest(register.getText().strip(), name.getText().strip(),
                emptyToNull(email.getText()), emptyToNull(phone.getText()), parseDate(), option.id);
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
