package com.educore.ui;

import com.educore.model.Batch;
import com.educore.model.Department;
import com.educore.model.GraduationRequest;
import com.educore.model.PromotionCandidate;
import com.educore.model.Section;
import com.educore.model.SelectivePromotionRequest;
import com.educore.service.BatchService;
import com.educore.service.DepartmentService;
import com.educore.service.PromotionService;
import com.educore.service.SectionService;
import com.educore.ui.AcademicStructurePanels.IdLabel;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntSupplier;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;

/**
 * EDT-safe, administrator-controlled checkbox selective promotion and Semester 8 graduation panel.
 * Captures all filter values on the EDT, clears selections immediately on any filter change,
 * disables promotion while refreshing, guards against double-clicks via MutationGate,
 * discards stale async results, and displays all selected register numbers in a scrollable dialog.
 */
final class SelectivePromotionPanel extends JPanel {
    private final PromotionService promotionService;
    private final DepartmentService departmentService;
    private final BatchService batchService;
    private final SectionService sectionService;
    private final boolean admin;
    private final IntSupplier generation;
    private final Consumer<String> status;
    private final Runnable onDataChanged;
    private final MutationGate gate = new MutationGate();

    private final JComboBox<IdLabel> deptFilter = new JComboBox<>();
    private final JComboBox<IdLabel> batchFilter = new JComboBox<>();
    private final JComboBox<IdLabel> sectionFilter = new JComboBox<>();
    private final JComboBox<String> semFilter = new JComboBox<>(new String[]{"All Sem", "1", "2", "3", "4", "5", "6", "7", "8"});
    private final JTextField yearFilter = new JTextField(9);
    private final JTextField keywordFilter = new JTextField(12);
    private final JComboBox<String> eligibilityFilter = new JComboBox<>(new String[]{"ALL", "ELIGIBLE", "BLOCKED", "GRADUATION_ELIGIBLE"});

    private final JTable table = new JTable();
    private final CandidateTableModel tableModel = new CandidateTableModel();
    private final JButton promoteBtn = new JButton("Promote selected students (0)");
    private final JButton graduateBtn = new JButton("Graduate selected Sem 8 (0)");
    private final JLabel infoLabel = new JLabel("Select eligible students using checkboxes. Blocked students cannot be selected.");
    private boolean loadingCandidates;
    private boolean filterDirty;
    private boolean suppressingFilterEvents;
    private int loadVersion;

    SelectivePromotionPanel(
            PromotionService promotionService,
            DepartmentService departmentService,
            BatchService batchService,
            SectionService sectionService,
            boolean admin,
            IntSupplier generation,
            Consumer<String> status,
            Runnable onDataChanged) {
        super(new BorderLayout(8, 8));
        this.promotionService = promotionService;
        this.departmentService = departmentService;
        this.batchService = batchService;
        this.sectionService = sectionService;
        this.admin = admin;
        this.generation = generation;
        this.status = status;
        this.onDataChanged = onDataChanged;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel filters = new JPanel(new GridLayout(2, 4, 8, 6));
        filters.add(labeled("Department", deptFilter));
        filters.add(labeled("Batch", batchFilter));
        filters.add(labeled("Section", sectionFilter));
        filters.add(labeled("Current Sem", semFilter));
        filters.add(labeled("Academic Year", yearFilter));
        filters.add(labeled("Reg / Name", keywordFilter));
        filters.add(labeled("Eligibility", eligibilityFilter));
        JButton searchBtn = new JButton("Load candidates");
        searchBtn.addActionListener(e -> reloadCandidates());
        JPanel btnWrap = new JPanel(new BorderLayout());
        btnWrap.add(new JLabel(" "), BorderLayout.NORTH);
        btnWrap.add(searchBtn, BorderLayout.CENTER);
        filters.add(btnWrap);

        attachFilterInvalidationListeners();

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton clearSel = new JButton("Clear selection");
        clearSel.addActionListener(e -> { tableModel.clearSelection(); updateButtons(); });
        actions.add(clearSel);
        if (admin) {
            promoteBtn.setEnabled(false);
            promoteBtn.addActionListener(e -> promoteSelected());
            graduateBtn.setEnabled(false);
            graduateBtn.addActionListener(e -> graduateSelected());
            actions.add(promoteBtn);
            actions.add(graduateBtn);
        }
        actions.add(infoLabel);

        JPanel north = new JPanel(new BorderLayout(4, 4));
        north.add(filters, BorderLayout.NORTH);
        north.add(actions, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        table.setModel(tableModel);
        table.setRowHeight(26);
        table.getColumnModel().getColumn(0).setMaxWidth(54);
        tableModel.addTableModelListener(e -> updateButtons());
        add(new JScrollPane(table), BorderLayout.CENTER);
    }

    private void attachFilterInvalidationListeners() {
        Runnable onFilterChanged = () -> {
            if (suppressingFilterEvents) return;
            filterDirty = true;
            tableModel.clearSelection();
            updateButtons();
        };
        deptFilter.addActionListener(e -> onFilterChanged.run());
        batchFilter.addActionListener(e -> onFilterChanged.run());
        sectionFilter.addActionListener(e -> onFilterChanged.run());
        semFilter.addActionListener(e -> onFilterChanged.run());
        eligibilityFilter.addActionListener(e -> onFilterChanged.run());
        DocumentListener docListener = new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { onFilterChanged.run(); }
            @Override public void removeUpdate(DocumentEvent e) { onFilterChanged.run(); }
            @Override public void changedUpdate(DocumentEvent e) { onFilterChanged.run(); }
        };
        yearFilter.getDocument().addDocumentListener(docListener);
        keywordFilter.getDocument().addDocumentListener(docListener);
    }

    private CandidateFilter captureFilterOnEdt() {
        return EdtRequestCapture.capture(() -> {
            String year = yearFilter.getText() == null ? null : yearFilter.getText().strip();
            if (year != null && year.isBlank()) year = null;
            return new CandidateFilter(
                AcademicStructurePanels.selectedId(deptFilter),
                AcademicStructurePanels.selectedId(batchFilter),
                AcademicStructurePanels.selectedId(sectionFilter),
                semFilter.getSelectedIndex() == 0 ? null : Integer.parseInt((String) semFilter.getSelectedItem()),
                year,
                keywordFilter.getText(),
                (String) eligibilityFilter.getSelectedItem()
            );
        });
    }

    void reload() {
        CandidateFilter filter = captureFilterOnEdt();
        beginCandidateLoad();
        int v = ++loadVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == loadVersion, status, "Loading promotion filters", () -> {
            List<Department> ds = departmentService.listDepartments();
            List<Batch> bs = batchService.findAll();
            List<Section> secs = sectionService.findAll();
            List<PromotionCandidate> cands = promotionService.findCandidates(
                filter.deptId(), filter.batchId(), filter.sectionId(),
                filter.semesterNumber(), filter.academicYear(), filter.keyword(), filter.eligibility()
            );
            return new Object[]{ds, bs, secs, cands};
        }, arr -> {
            @SuppressWarnings("unchecked") List<Department> ds = (List<Department>) arr[0];
            @SuppressWarnings("unchecked") List<Batch> bs = (List<Batch>) arr[1];
            @SuppressWarnings("unchecked") List<Section> secs = (List<Section>) arr[2];
            @SuppressWarnings("unchecked") List<PromotionCandidate> cands = (List<PromotionCandidate>) arr[3];
            suppressingFilterEvents = true;
            try {
                AcademicStructurePanels.refreshCombo(deptFilter, "All Depts", ds.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode())).toList());
                AcademicStructurePanels.refreshCombo(batchFilter, "All Batches", bs.stream().map(b -> new IdLabel(b.batchId(), b.label())).toList());
                AcademicStructurePanels.refreshCombo(sectionFilter, "All Sections", secs.stream().map(s -> new IdLabel(s.sectionId(), s.displayLabel())).toList());
            } finally {
                suppressingFilterEvents = false;
            }
            finishCandidateLoad(cands);
        });
    }

    void reloadCandidates() {
        CandidateFilter filter = captureFilterOnEdt();
        beginCandidateLoad();
        int v = ++loadVersion;
        AcademicStructurePanels.runAsync(this, generation, () -> v == loadVersion, status, "Loading promotion candidates",
            () -> promotionService.findCandidates(
                filter.deptId(), filter.batchId(), filter.sectionId(),
                filter.semesterNumber(), filter.academicYear(), filter.keyword(), filter.eligibility()
            ),
            this::finishCandidateLoad);
    }

    private void beginCandidateLoad() {
        loadingCandidates = true;
        filterDirty = false;
        tableModel.clearSelection();
        tableModel.setSelectionEnabled(false);
        promoteBtn.setEnabled(false);
        graduateBtn.setEnabled(false);
        infoLabel.setText("Refreshing candidate list...");
    }

    private void finishCandidateLoad(List<PromotionCandidate> cands) {
        loadingCandidates = false;
        filterDirty = false;
        tableModel.setSelectionEnabled(true);
        tableModel.setCandidates(cands);
        updateButtons();
    }

    private void updateButtons() {
        List<PromotionCandidate> selectedPromo = tableModel.selectedForPromotion();
        List<PromotionCandidate> selectedGrad = tableModel.selectedForGraduation();
        promoteBtn.setText("Promote selected students (" + selectedPromo.size() + ")");
        graduateBtn.setText("Graduate selected Sem 8 (" + selectedGrad.size() + ")");
        boolean canAct = admin && !loadingCandidates && !filterDirty && !gate.isInProgress();
        promoteBtn.setEnabled(canAct && !selectedPromo.isEmpty());
        graduateBtn.setEnabled(canAct && !selectedGrad.isEmpty());
        if (loadingCandidates) {
            infoLabel.setText("Refreshing candidate list...");
        } else if (filterDirty) {
            infoLabel.setText("Filters changed — click 'Load candidates' before selecting students.");
        } else {
            infoLabel.setText(tableModel.getRowCount() + " candidate(s) loaded | "
                + selectedPromo.size() + " selected for promotion | "
                + selectedGrad.size() + " selected for graduation");
        }
    }

    private void promoteSelected() {
        if (loadingCandidates || filterDirty) return;
        List<PromotionCandidate> selected = tableModel.selectedForPromotion();
        if (selected.isEmpty()) return;

        Long targetSemId = selected.get(0).targetSemesterId();
        for (PromotionCandidate c : selected) {
            if (!Objects.equals(targetSemId, c.targetSemesterId())) {
                JOptionPane.showMessageDialog(this,
                    "All students in a single selective promotion batch must share the same target semester.\n"
                    + "Filter by Current Semester and Academic Year before selecting.",
                    "Mixed Target Semesters", JOptionPane.WARNING_MESSAGE);
                return;
            }
        }

        PromotionCandidate sample = selected.get(0);
        String header = String.format(
            "Confirm Selective Semester Promotion:%n"
            + "Selected students: %d%n"
            + "Transition: Sem %d (%s %s) -> Sem %d (%s %s)%n"
            + "Executes in ONE atomic transaction (rolls back completely if any student fails).",
            selected.size(),
            sample.currentSemesterNumber(), sample.currentAcademicYear(), sample.currentTerm(),
            sample.nextSemesterNumber(), sample.nextAcademicYear(), sample.nextTerm()
        );
        if (!showScrollableConfirmation("Confirm Selective Promotion", header, selected)) {
            return;
        }

        List<Long> ids = selected.stream().map(PromotionCandidate::studentId).toList();
        SelectivePromotionRequest req = new SelectivePromotionRequest(ids, targetSemId);
        AcademicStructurePanels.runMutationAsync(this, generation, gate, List.of(promoteBtn, graduateBtn),
            status, "Promoting selected students",
            () -> promotionService.promoteSelectedStudents(req),
            result -> {
                JOptionPane.showMessageDialog(this,
                    "Successfully promoted " + result.promotedCount() + " student(s) to Semester "
                        + sample.nextSemesterNumber() + " (" + sample.nextAcademicYear() + " " + sample.nextTerm() + ").",
                    "Promotion Complete", JOptionPane.INFORMATION_MESSAGE);
                reloadCandidates();
                onDataChanged.run();
            });
    }

    private void graduateSelected() {
        if (loadingCandidates || filterDirty) return;
        List<PromotionCandidate> selected = tableModel.selectedForGraduation();
        if (selected.isEmpty()) return;

        String header = String.format(
            "Confirm Final-Year Graduation:%n"
            + "Selected Semester 8 students: %d%n"
            + "Semester 8 enrollments will be marked COMPLETED and student status set to GRADUATED.",
            selected.size()
        );
        if (!showScrollableConfirmation("Confirm Graduation", header, selected)) {
            return;
        }

        List<Long> ids = selected.stream().map(PromotionCandidate::studentId).toList();
        GraduationRequest req = new GraduationRequest(ids);
        AcademicStructurePanels.runMutationAsync(this, generation, gate, List.of(promoteBtn, graduateBtn),
            status, "Graduating selected students",
            () -> promotionService.graduateSelectedStudents(req),
            result -> {
                JOptionPane.showMessageDialog(this,
                    "Successfully graduated " + result.graduatedCount() + " Semester 8 student(s).",
                    "Graduation Complete", JOptionPane.INFORMATION_MESSAGE);
                reloadCandidates();
                onDataChanged.run();
            });
    }

    /** Displays ALL selected student identifiers in a scrollable text area (never truncates). */
    private boolean showScrollableConfirmation(String title, String header, List<PromotionCandidate> selected) {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        JTextArea headerArea = new JTextArea(header);
        headerArea.setEditable(false);
        headerArea.setOpaque(false);
        panel.add(headerArea, BorderLayout.NORTH);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < selected.size(); i++) {
            PromotionCandidate c = selected.get(i);
            sb.append(i + 1).append(". ").append(c.registerNumber())
              .append(" — ").append(c.studentName())
              .append(" (").append(c.departmentCode()).append("-").append(c.sectionLabel()).append(")\n");
        }
        JTextArea listArea = new JTextArea(sb.toString());
        listArea.setEditable(false);
        JScrollPane scroll = new JScrollPane(listArea);
        scroll.setPreferredSize(new Dimension(460, Math.min(260, Math.max(90, selected.size() * 20))));
        panel.add(scroll, BorderLayout.CENTER);

        return JOptionPane.showConfirmDialog(this, panel, title,
            JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    private static JPanel labeled(String title, JComponent field) {
        JPanel p = new JPanel(new BorderLayout(0, 2));
        p.add(new JLabel(title), BorderLayout.NORTH);
        p.add(field, BorderLayout.CENTER);
        return p;
    }

    private record CandidateFilter(
        Long deptId,
        Long batchId,
        Long sectionId,
        Integer semesterNumber,
        String academicYear,
        String keyword,
        String eligibility
    ) {}

    static final class CandidateTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {
            "Select", "Reg No", "Student Name", "Dept", "Sec", "Batch",
            "Current Sem", "Pending Arrears", "Eligibility", "Next Sem", "Next Acad Year"
        };
        private final List<PromotionCandidate> rows = new ArrayList<>();
        private final Set<Long> selectedIds = new LinkedHashSet<>();
        private boolean selectionEnabled = true;

        void setSelectionEnabled(boolean enabled) {
            this.selectionEnabled = enabled;
        }

        void setCandidates(List<PromotionCandidate> candidates) {
            rows.clear();
            rows.addAll(candidates);
            selectedIds.clear();
            fireTableDataChanged();
        }

        void clearSelection() {
            if (!selectedIds.isEmpty()) {
                selectedIds.clear();
                fireTableDataChanged();
            }
        }

        List<PromotionCandidate> selectedForPromotion() {
            return rows.stream()
                .filter(c -> selectedIds.contains(c.studentId()) && c.isSelectableForPromotion())
                .toList();
        }

        List<PromotionCandidate> selectedForGraduation() {
            return rows.stream()
                .filter(c -> selectedIds.contains(c.studentId()) && c.isEligibleForGraduation())
                .toList();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return COLUMNS.length; }
        @Override public String getColumnName(int col) { return COLUMNS[col]; }

        @Override public Class<?> getColumnClass(int col) {
            return col == 0 ? Boolean.class : String.class;
        }

        @Override public boolean isCellEditable(int row, int col) {
            if (!selectionEnabled || col != 0 || row < 0 || row >= rows.size()) return false;
            PromotionCandidate c = rows.get(row);
            return c.isSelectableForPromotion() || c.isEligibleForGraduation();
        }

        @Override public Object getValueAt(int row, int col) {
            PromotionCandidate c = rows.get(row);
            return switch (col) {
                case 0 -> selectedIds.contains(c.studentId());
                case 1 -> c.registerNumber();
                case 2 -> c.studentName();
                case 3 -> c.departmentCode();
                case 4 -> c.sectionLabel();
                case 5 -> c.batchLabel();
                case 6 -> c.currentSemesterLabel();
                case 7 -> Integer.toString(c.pendingArrearCount());
                case 8 -> c.eligibility().label();
                case 9 -> c.nextSemesterLabel();
                case 10 -> c.nextAcademicYear() == null ? "—" : c.nextAcademicYear();
                default -> "";
            };
        }

        @Override public void setValueAt(Object value, int row, int col) {
            if (!selectionEnabled || col != 0 || row < 0 || row >= rows.size()) return;
            PromotionCandidate c = rows.get(row);
            if (!c.isSelectableForPromotion() && !c.isEligibleForGraduation()) return;
            if (Boolean.TRUE.equals(value)) {
                selectedIds.add(c.studentId());
            } else {
                selectedIds.remove(c.studentId());
            }
            fireTableCellUpdated(row, col);
        }
    }
}
