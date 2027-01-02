package com.educore.ui;

import com.educore.model.Batch;
import com.educore.model.BatchRequest;
import com.educore.model.Department;
import com.educore.model.DepartmentSubject;
import com.educore.model.Section;
import com.educore.model.SectionRequest;
import com.educore.model.Subject;
import com.educore.model.SubjectRequest;
import com.educore.service.BatchService;
import com.educore.service.DepartmentService;
import com.educore.service.SectionService;
import com.educore.service.SubjectService;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

/**
 * Modular, EDT-safe Swing panels for Batches, Sections, and Subjects + Curriculum Mapping.
 * All Swing component values are captured on the EDT before background JDBC work,
 * stale responses are discarded via version counters, and logout invalidates all in-flight tasks.
 */
final class AcademicStructurePanels {

    private AcademicStructurePanels() {
    }

    static DefaultTableModel readOnlyModel(String... columns) {
        return new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
    }

    static <T> void runAsync(
            JComponent parent,
            IntSupplier generationSupplier,
            BooleanSupplier stillCurrent,
            Consumer<String> status,
            String message,
            Supplier<T> work,
            Consumer<T> onSuccess) {
        int token = generationSupplier.getAsInt();
        status.accept(message + "...");
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() { return work.get(); }
            @Override protected void done() {
                if (token != generationSupplier.getAsInt() || !stillCurrent.getAsBoolean()) {
                    return;
                }
                try {
                    onSuccess.accept(get());
                    status.accept("Ready");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    status.accept("Cancelled");
                } catch (ExecutionException ex) {
                    Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                    status.accept("Action failed");
                    JOptionPane.showMessageDialog(
                        parent,
                        UiErrorFormatter.friendlyMessage(cause),
                        "EduCore",
                        JOptionPane.ERROR_MESSAGE
                    );
                }
            }
        }.execute();
    }

    static <T> void runMutationAsync(
            JComponent parent,
            IntSupplier generationSupplier,
            MutationGate gate,
            List<JButton> controls,
            Consumer<String> status,
            String message,
            Supplier<T> work,
            Consumer<T> onSuccess) {
        if (!gate.tryBegin()) {
            return;
        }
        int token = generationSupplier.getAsInt();
        controls.forEach(b -> b.setEnabled(false));
        status.accept(message + "...");
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() { return work.get(); }
            @Override protected void done() {
                boolean active = (token == generationSupplier.getAsInt());
                try {
                    if (active) {
                        onSuccess.accept(get());
                        status.accept("Ready");
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    if (active) status.accept("Cancelled");
                } catch (ExecutionException ex) {
                    if (active) {
                        Throwable cause = ex.getCause() == null ? ex : ex.getCause();
                        status.accept("Action failed");
                        JOptionPane.showMessageDialog(
                            parent,
                            UiErrorFormatter.friendlyMessage(cause),
                            "EduCore",
                            JOptionPane.ERROR_MESSAGE
                        );
                    }
                } finally {
                    gate.end();
                    if (active) {
                        controls.forEach(b -> b.setEnabled(true));
                    }
                }
            }
        }.execute();
    }

    // =========================================================================
    // 1. BATCHES PANEL
    // =========================================================================
    static final class BatchesPanel extends JPanel {
        private final BatchService batchService;
        private final IntSupplier generation;
        private final Consumer<String> status;
        private final Runnable onDataChanged;
        private final MutationGate gate = new MutationGate();
        private final List<JButton> mutationButtons = new ArrayList<>();
        private final JTable table = new JTable();
        private final List<Batch> rows = new ArrayList<>();
        private int loadVersion;

        BatchesPanel(BatchService batchService, boolean admin, IntSupplier generation,
                     Consumer<String> status, Runnable onDataChanged) {
            super(new BorderLayout(8, 8));
            this.batchService = batchService;
            this.generation = generation;
            this.status = status;
            this.onDataChanged = onDataChanged;
            setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
            JButton refresh = new JButton("Refresh");
            refresh.addActionListener(e -> reload());
            controls.add(refresh);
            if (admin) {
                JButton add = new JButton("Add batch");
                add.addActionListener(e -> addBatch());
                JButton deactivate = new JButton("Deactivate");
                deactivate.addActionListener(e -> deactivateSelected());
                JButton delete = new JButton("Delete");
                delete.addActionListener(e -> deleteSelected());
                mutationButtons.addAll(List.of(add, deactivate, delete));
                controls.add(add);
                controls.add(deactivate);
                controls.add(delete);
            }
            add(controls, BorderLayout.NORTH);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            add(new JScrollPane(table), BorderLayout.CENTER);
        }

        void reload() {
            int v = ++loadVersion;
            runAsync(this, generation, () -> v == loadVersion, status, "Loading admission batches",
                batchService::findAll, data -> {
                    rows.clear();
                    rows.addAll(data);
                    var model = readOnlyModel("Batch", "Admission Year", "Graduation Year", "Status");
                    for (Batch b : rows) {
                        model.addRow(new Object[]{b.label(), b.admissionYear(), b.graduationYear(), b.status()});
                    }
                    table.setModel(model);
                });
        }

        private void addBatch() {
            JTextField admField = new JTextField("2026");
            JTextField gradField = new JTextField("2030");
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Admission Year (YYYY):")); form.add(admField);
            form.add(new JLabel("Graduation Year (YYYY):")); form.add(gradField);
            if (JOptionPane.showConfirmDialog(this, form, "Add Admission Batch",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                // Capture immutable request on EDT
                BatchRequest req = EdtRequestCapture.capture(() -> new BatchRequest(
                    Integer.parseInt(admField.getText().strip()),
                    Integer.parseInt(gradField.getText().strip()),
                    "ACTIVE"
                ));
                runMutationAsync(this, generation, gate, mutationButtons, status, "Creating batch",
                    () -> batchService.create(req),
                    created -> { reload(); onDataChanged.run(); });
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Enter valid 4-digit years.", "Validation", JOptionPane.WARNING_MESSAGE);
            }
        }

        private void deactivateSelected() {
            int row = table.getSelectedRow();
            if (row < 0 || row >= rows.size()) {
                JOptionPane.showMessageDialog(this, "Select a batch first.");
                return;
            }
            long batchId = rows.get(row).batchId();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Deactivating batch",
                () -> batchService.deactivate(batchId),
                updated -> { reload(); onDataChanged.run(); });
        }

        private void deleteSelected() {
            int row = table.getSelectedRow();
            if (row < 0 || row >= rows.size()) {
                JOptionPane.showMessageDialog(this, "Select a batch first.");
                return;
            }
            Batch selected = rows.get(row);
            if (JOptionPane.showConfirmDialog(this, "Delete batch " + selected.label() + "?",
                    "Confirm Delete", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            long batchId = selected.batchId();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Deleting batch",
                () -> { batchService.delete(batchId); return null; },
                ignored -> { reload(); onDataChanged.run(); });
        }
    }

    // =========================================================================
    // 2. SECTIONS PANEL
    // =========================================================================
    static final class SectionsPanel extends JPanel {
        private final SectionService sectionService;
        private final DepartmentService departmentService;
        private final BatchService batchService;
        private final IntSupplier generation;
        private final Consumer<String> status;
        private final Runnable onDataChanged;
        private final MutationGate gate = new MutationGate();
        private final List<JButton> mutationButtons = new ArrayList<>();
        private final JComboBox<IdLabel> deptFilter = new JComboBox<>();
        private final JComboBox<IdLabel> batchFilter = new JComboBox<>();
        private final JTable table = new JTable();
        private final List<Section> rows = new ArrayList<>();
        private List<Department> deptList = List.of();
        private List<Batch> batchList = List.of();
        private int loadVersion;

        SectionsPanel(
                SectionService sectionService,
                DepartmentService departmentService,
                BatchService batchService,
                boolean admin,
                IntSupplier generation,
                Consumer<String> status,
                Runnable onDataChanged) {
            super(new BorderLayout(8, 8));
            this.sectionService = sectionService;
            this.departmentService = departmentService;
            this.batchService = batchService;
            this.generation = generation;
            this.status = status;
            this.onDataChanged = onDataChanged;
            setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
            top.add(new JLabel("Dept:")); top.add(deptFilter);
            top.add(new JLabel("Batch:")); top.add(batchFilter);
            JButton filterBtn = new JButton("Filter");
            filterBtn.addActionListener(e -> reloadSections());
            top.add(filterBtn);
            if (admin) {
                JButton add = new JButton("Add section");
                add.addActionListener(e -> addSection());
                JButton edit = new JButton("Edit capacity");
                edit.addActionListener(e -> editCapacity());
                JButton deactivate = new JButton("Deactivate");
                deactivate.addActionListener(e -> deactivateSelected());
                JButton delete = new JButton("Delete");
                delete.addActionListener(e -> deleteSelected());
                mutationButtons.addAll(List.of(add, edit, deactivate, delete));
                top.add(add);
                top.add(edit);
                top.add(deactivate);
                top.add(delete);
            }
            add(top, BorderLayout.NORTH);
            table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            add(new JScrollPane(table), BorderLayout.CENTER);
        }

        void reload() {
            // Capture filter selections on EDT before background work
            Long dId = selectedId(deptFilter);
            Long bId = selectedId(batchFilter);
            int v = ++loadVersion;
            runAsync(this, generation, () -> v == loadVersion, status, "Loading sections", () -> {
                List<Department> ds = departmentService.listDepartments();
                List<Batch> bs = batchService.findAll();
                List<Section> ss = sectionService.search(dId, bId, null);
                return new Object[]{ds, bs, ss};
            }, arr -> {
                @SuppressWarnings("unchecked") List<Department> ds = (List<Department>) arr[0];
                @SuppressWarnings("unchecked") List<Batch> bs = (List<Batch>) arr[1];
                @SuppressWarnings("unchecked") List<Section> ss = (List<Section>) arr[2];
                deptList = ds;
                batchList = bs;
                refreshCombo(deptFilter, "All departments", ds.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode())).toList());
                refreshCombo(batchFilter, "All batches", bs.stream().map(b -> new IdLabel(b.batchId(), b.label())).toList());
                populateTable(ss);
            });
        }

        private void reloadSections() {
            Long dId = selectedId(deptFilter);
            Long bId = selectedId(batchFilter);
            int v = ++loadVersion;
            runAsync(this, generation, () -> v == loadVersion, status, "Filtering sections",
                () -> sectionService.search(dId, bId, null), this::populateTable);
        }

        private void populateTable(List<Section> data) {
            rows.clear();
            rows.addAll(data);
            var model = readOnlyModel("Section", "Department", "Batch", "Occupied", "Capacity", "Available", "Status");
            for (Section s : rows) {
                model.addRow(new Object[]{
                    s.departmentCode() + "-" + s.sectionName(),
                    s.departmentName(),
                    s.batchLabel(),
                    s.occupiedSeats(),
                    s.capacity(),
                    s.availableSeats(),
                    s.status()
                });
            }
            table.setModel(model);
        }

        private void addSection() {
            if (deptList.isEmpty() || batchList.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Create departments and batches first.");
                return;
            }
            JComboBox<IdLabel> deptBox = new JComboBox<>(deptList.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode() + " - " + d.departmentName())).toArray(IdLabel[]::new));
            JComboBox<IdLabel> batchBox = new JComboBox<>(batchList.stream().map(b -> new IdLabel(b.batchId(), b.label())).toArray(IdLabel[]::new));
            JTextField nameField = new JTextField("A");
            JTextField capField = new JTextField("60");
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Department:")); form.add(deptBox);
            form.add(new JLabel("Admission Batch:")); form.add(batchBox);
            form.add(new JLabel("Section Name (A, B, C...):")); form.add(nameField);
            form.add(new JLabel("Max Capacity (1-60):")); form.add(capField);
            if (JOptionPane.showConfirmDialog(this, form, "Add Section",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                // Capture immutable request on EDT
                SectionRequest req = EdtRequestCapture.capture(() -> {
                    IdLabel d = (IdLabel) deptBox.getSelectedItem();
                    IdLabel b = (IdLabel) batchBox.getSelectedItem();
                    int cap = Integer.parseInt(capField.getText().strip());
                    return new SectionRequest(d.id(), b.id(), nameField.getText().strip(), cap, "ACTIVE");
                });
                runMutationAsync(this, generation, gate, mutationButtons, status, "Creating section",
                    () -> sectionService.create(req),
                    created -> { reloadSections(); onDataChanged.run(); });
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Capacity must be a valid integer (1-60).");
            }
        }

        private void editCapacity() {
            int row = table.getSelectedRow();
            if (row < 0 || row >= rows.size()) {
                JOptionPane.showMessageDialog(this, "Select a section first.");
                return;
            }
            Section s = rows.get(row);
            String input = JOptionPane.showInputDialog(this, "New capacity for " + s.displayLabel() + " (occupied: " + s.occupiedSeats() + ", max 60):", s.capacity());
            if (input == null) return;
            try {
                int cap = Integer.parseInt(input.strip());
                SectionRequest req = new SectionRequest(s.departmentId(), s.batchId(), s.sectionName(), cap, s.status());
                long sectionId = s.sectionId();
                runMutationAsync(this, generation, gate, mutationButtons, status, "Updating section",
                    () -> sectionService.update(sectionId, req),
                    updated -> { reloadSections(); onDataChanged.run(); });
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Enter a valid number between 1 and 60.");
            }
        }

        private void deactivateSelected() {
            int row = table.getSelectedRow();
            if (row < 0 || row >= rows.size()) {
                JOptionPane.showMessageDialog(this, "Select a section first.");
                return;
            }
            long sectionId = rows.get(row).sectionId();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Deactivating section",
                () -> sectionService.deactivate(sectionId),
                updated -> { reloadSections(); onDataChanged.run(); });
        }

        private void deleteSelected() {
            int row = table.getSelectedRow();
            if (row < 0 || row >= rows.size()) {
                JOptionPane.showMessageDialog(this, "Select a section first.");
                return;
            }
            Section s = rows.get(row);
            if (JOptionPane.showConfirmDialog(this, "Delete section " + s.displayLabel() + "?",
                    "Confirm Delete", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            long sectionId = s.sectionId();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Deleting section",
                () -> { sectionService.delete(sectionId); return null; },
                ignored -> { reloadSections(); onDataChanged.run(); });
        }
    }

    // =========================================================================
    // 3. SUBJECTS & CURRICULUM MAPPING PANEL
    // =========================================================================
    static final class SubjectsPanel extends JPanel {
        private final SubjectService subjectService;
        private final DepartmentService departmentService;
        private final IntSupplier generation;
        private final Consumer<String> status;
        private final MutationGate gate = new MutationGate();
        private final List<JButton> mutationButtons = new ArrayList<>();
        private final JTextField keywordField = new JTextField(14);
        private final JComboBox<IdLabel> deptFilter = new JComboBox<>();
        private final JComboBox<String> semFilter = new JComboBox<>(new String[]{"All Semesters", "1", "2", "3", "4", "5", "6", "7", "8"});
        private final JTable subjectTable = new JTable();
        private final JTable mappingTable = new JTable();
        private final List<Subject> subjectRows = new ArrayList<>();
        private final List<DepartmentSubject> mappingRows = new ArrayList<>();
        private List<Department> deptList = List.of();
        private int loadVersion;

        SubjectsPanel(SubjectService subjectService, DepartmentService departmentService,
                      boolean admin, IntSupplier generation, Consumer<String> status) {
            super(new BorderLayout(8, 8));
            this.subjectService = subjectService;
            this.departmentService = departmentService;
            this.generation = generation;
            this.status = status;
            setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

            JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
            top.add(new JLabel("Search:")); top.add(keywordField);
            top.add(new JLabel("Dept:")); top.add(deptFilter);
            top.add(new JLabel("Sem:")); top.add(semFilter);
            JButton searchBtn = new JButton("Search");
            searchBtn.addActionListener(e -> reload());
            top.add(searchBtn);
            if (admin) {
                JButton addSubj = new JButton("Add subject");
                addSubj.addActionListener(e -> addSubject());
                JButton editSubj = new JButton("Edit subject");
                editSubj.addActionListener(e -> editSubject());
                JButton mapSubj = new JButton("Map to Dept/Sem");
                mapSubj.addActionListener(e -> mapSubject());
                JButton removeMap = new JButton("Remove mapping");
                removeMap.addActionListener(e -> removeMapping());
                mutationButtons.addAll(List.of(addSubj, editSubj, mapSubj, removeMap));
                top.add(addSubj);
                top.add(editSubj);
                top.add(mapSubj);
                top.add(removeMap);
            }
            add(top, BorderLayout.NORTH);

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
            split.setResizeWeight(0.45);
            JPanel left = new ManagementStyle.Card(8);
            left.add(new JLabel("Subject Catalog"), BorderLayout.NORTH);
            left.add(new JScrollPane(subjectTable), BorderLayout.CENTER);
            JPanel right = new ManagementStyle.Card(8);
            right.add(new JLabel("Department-Semester Curriculum Mappings"), BorderLayout.NORTH);
            right.add(new JScrollPane(mappingTable), BorderLayout.CENTER);
            split.setLeftComponent(left);
            split.setRightComponent(right);
            add(split, BorderLayout.CENTER);
        }

        void reload() {
            // Capture all filter inputs on EDT before background work
            String kw = keywordField.getText();
            Long dId = selectedId(deptFilter);
            Integer sem = semFilter.getSelectedIndex() == 0 ? null : Integer.parseInt((String) semFilter.getSelectedItem());
            int v = ++loadVersion;
            runAsync(this, generation, () -> v == loadVersion, status, "Loading subjects and curriculum", () -> {
                List<Department> ds = departmentService.listDepartments();
                List<Subject> subs = subjectService.searchSubjects(kw, null);
                List<DepartmentSubject> maps = subjectService.searchMappings(dId, sem, null);
                return new Object[]{ds, subs, maps};
            }, arr -> {
                @SuppressWarnings("unchecked") List<Department> ds = (List<Department>) arr[0];
                @SuppressWarnings("unchecked") List<Subject> subs = (List<Subject>) arr[1];
                @SuppressWarnings("unchecked") List<DepartmentSubject> maps = (List<DepartmentSubject>) arr[2];
                deptList = ds;
                refreshCombo(deptFilter, "All departments", ds.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode())).toList());
                subjectRows.clear();
                subjectRows.addAll(subs);
                var sm = readOnlyModel("Code", "Subject Name", "Credits", "Status");
                for (Subject s : subjectRows) {
                    sm.addRow(new Object[]{s.subjectCode(), s.subjectName(), s.credits(), s.status()});
                }
                subjectTable.setModel(sm);

                mappingRows.clear();
                mappingRows.addAll(maps);
                var mm = readOnlyModel("Dept", "Sem", "Code", "Subject Name", "Status");
                for (DepartmentSubject m : mappingRows) {
                    mm.addRow(new Object[]{m.departmentCode(), "Sem " + m.semesterNumber(), m.subjectCode(), m.subjectName(), m.status()});
                }
                mappingTable.setModel(mm);
            });
        }

        private void addSubject() {
            JTextField code = new JTextField();
            JTextField name = new JTextField();
            JTextField credits = new JTextField("3");
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Subject Code:")); form.add(code);
            form.add(new JLabel("Subject Name:")); form.add(name);
            form.add(new JLabel("Credits (1-10):")); form.add(credits);
            if (JOptionPane.showConfirmDialog(this, form, "Add Subject",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                // Capture immutable request on EDT before background work
                SubjectRequest req = EdtRequestCapture.capture(() -> new SubjectRequest(
                    code.getText().strip(), name.getText().strip(), Integer.parseInt(credits.getText().strip()), "ACTIVE"
                ));
                runMutationAsync(this, generation, gate, mutationButtons, status, "Creating subject",
                    () -> subjectService.createSubject(req),
                    created -> reload());
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Credits must be a valid integer (1-10).");
            }
        }

        private void editSubject() {
            int row = subjectTable.getSelectedRow();
            if (row < 0 || row >= subjectRows.size()) {
                JOptionPane.showMessageDialog(this, "Select a subject in the left table first.");
                return;
            }
            Subject s = subjectRows.get(row);
            JTextField code = new JTextField(s.subjectCode());
            JTextField name = new JTextField(s.subjectName());
            JTextField credits = new JTextField(Integer.toString(s.credits()));
            JComboBox<String> st = new JComboBox<>(new String[]{"ACTIVE", "INACTIVE"});
            st.setSelectedItem(s.status());
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Subject Code:")); form.add(code);
            form.add(new JLabel("Subject Name:")); form.add(name);
            form.add(new JLabel("Credits:")); form.add(credits);
            form.add(new JLabel("Status:")); form.add(st);
            if (JOptionPane.showConfirmDialog(this, form, "Edit Subject",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            try {
                // Capture immutable request on EDT before background work (no Swing reads in doInBackground)
                SubjectRequest req = EdtRequestCapture.capture(() -> new SubjectRequest(
                    code.getText().strip(),
                    name.getText().strip(),
                    Integer.parseInt(credits.getText().strip()),
                    (String) st.getSelectedItem()
                ));
                long subjectId = s.subjectId();
                runMutationAsync(this, generation, gate, mutationButtons, status, "Updating subject",
                    () -> subjectService.updateSubject(subjectId, req),
                    updated -> reload());
            } catch (NumberFormatException ex) {
                JOptionPane.showMessageDialog(this, "Credits must be a valid integer (1-10).");
            }
        }

        private void mapSubject() {
            if (deptList.isEmpty() || subjectRows.isEmpty()) {
                JOptionPane.showMessageDialog(this, "Add departments and subjects first.");
                return;
            }
            JComboBox<IdLabel> dBox = new JComboBox<>(deptList.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode() + " - " + d.departmentName())).toArray(IdLabel[]::new));
            JComboBox<IdLabel> sBox = new JComboBox<>(subjectRows.stream().map(s -> new IdLabel(s.subjectId(), s.displayLabel())).toArray(IdLabel[]::new));
            JComboBox<Integer> semBox = new JComboBox<>(new Integer[]{1, 2, 3, 4, 5, 6, 7, 8});
            JPanel form = new JPanel(new GridLayout(0, 2, 8, 8));
            form.add(new JLabel("Department:")); form.add(dBox);
            form.add(new JLabel("Subject:")); form.add(sBox);
            form.add(new JLabel("Semester (1-8):")); form.add(semBox);
            if (JOptionPane.showConfirmDialog(this, form, "Assign Subject to Curriculum",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
                return;
            }
            // Capture immutable IDs on EDT
            long deptId = ((IdLabel) dBox.getSelectedItem()).id();
            long subjId = ((IdLabel) sBox.getSelectedItem()).id();
            int semNum = (Integer) semBox.getSelectedItem();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Mapping subject",
                () -> subjectService.assignSubjectToDepartment(deptId, subjId, semNum),
                mapped -> reload());
        }

        private void removeMapping() {
            int row = mappingTable.getSelectedRow();
            if (row < 0 || row >= mappingRows.size()) {
                JOptionPane.showMessageDialog(this, "Select a curriculum mapping in the right table first.");
                return;
            }
            DepartmentSubject m = mappingRows.get(row);
            if (JOptionPane.showConfirmDialog(this, "Remove " + m.subjectCode() + " from " + m.departmentCode() + " Sem " + m.semesterNumber() + "?",
                    "Confirm Remove", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) {
                return;
            }
            long mappingId = m.departmentSubjectId();
            runMutationAsync(this, generation, gate, mutationButtons, status, "Removing mapping",
                () -> { subjectService.removeMapping(mappingId); return null; },
                ignored -> reload());
        }
    }

    static Long selectedId(JComboBox<IdLabel> box) {
        IdLabel item = (IdLabel) box.getSelectedItem();
        return item == null ? null : item.id();
    }

    static void refreshCombo(JComboBox<IdLabel> box, String allLabel, List<IdLabel> items) {
        Long prev = selectedId(box);
        box.removeAllItems();
        box.addItem(new IdLabel(null, allLabel));
        for (IdLabel item : items) {
            box.addItem(item);
        }
        if (prev != null) {
            for (int i = 1; i < box.getItemCount(); i++) {
                if (prev.equals(box.getItemAt(i).id())) {
                    box.setSelectedIndex(i);
                    break;
                }
            }
        }
    }

    record IdLabel(Long id, String label) {
        @Override public String toString() { return label; }
    }
}
