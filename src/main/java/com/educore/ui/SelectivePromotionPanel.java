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
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;

/** Administrator-controlled checkbox selective promotion and Semester 8 graduation panel. */
final class SelectivePromotionPanel extends JPanel {
    private final PromotionService promotionService;
    private final DepartmentService departmentService;
    private final BatchService batchService;
    private final SectionService sectionService;
    private final boolean admin;
    private final Consumer<String> status;
    private final Runnable onDataChanged;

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

    SelectivePromotionPanel(
            PromotionService promotionService,
            DepartmentService departmentService,
            BatchService batchService,
            SectionService sectionService,
            boolean admin,
            Consumer<String> status,
            Runnable onDataChanged) {
        super(new BorderLayout(8, 8));
        this.promotionService = promotionService;
        this.departmentService = departmentService;
        this.batchService = batchService;
        this.sectionService = sectionService;
        this.admin = admin;
        this.status = status;
        this.onDataChanged = onDataChanged;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel filters = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        filters.add(new JLabel("Dept:")); filters.add(deptFilter);
        filters.add(new JLabel("Batch:")); filters.add(batchFilter);
        filters.add(new JLabel("Sec:")); filters.add(sectionFilter);
        filters.add(new JLabel("Sem:")); filters.add(semFilter);
        filters.add(new JLabel("Year:")); filters.add(yearFilter);
        filters.add(new JLabel("Search:")); filters.add(keywordFilter);
        filters.add(new JLabel("Eligibility:")); filters.add(eligibilityFilter);
        JButton searchBtn = new JButton("Load candidates");
        searchBtn.addActionListener(e -> reloadCandidates());
        filters.add(searchBtn);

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

    void reload() {
        AcademicStructurePanels.runAsync(this, status, "Loading promotion filters", () -> {
            List<Department> ds = departmentService.listDepartments();
            List<Batch> bs = batchService.findAll();
            List<Section> secs = sectionService.findAll();
            List<PromotionCandidate> cands = queryCandidates();
            return new Object[]{ds, bs, secs, cands};
        }, arr -> {
            @SuppressWarnings("unchecked") List<Department> ds = (List<Department>) arr[0];
            @SuppressWarnings("unchecked") List<Batch> bs = (List<Batch>) arr[1];
            @SuppressWarnings("unchecked") List<Section> secs = (List<Section>) arr[2];
            @SuppressWarnings("unchecked") List<PromotionCandidate> cands = (List<PromotionCandidate>) arr[3];
            AcademicStructurePanels.refreshCombo(deptFilter, "All Depts", ds.stream().map(d -> new IdLabel(d.departmentId(), d.departmentCode())).toList());
            AcademicStructurePanels.refreshCombo(batchFilter, "All Batches", bs.stream().map(b -> new IdLabel(b.batchId(), b.label())).toList());
            AcademicStructurePanels.refreshCombo(sectionFilter, "All Sections", secs.stream().map(s -> new IdLabel(s.sectionId(), s.displayLabel())).toList());
            tableModel.setCandidates(cands);
            updateButtons();
        });
    }

    void reloadCandidates() {
        AcademicStructurePanels.runAsync(this, status, "Loading promotion candidates", this::queryCandidates, cands -> {
            tableModel.setCandidates(cands);
            updateButtons();
        });
    }

    private List<PromotionCandidate> queryCandidates() {
        Long dId = AcademicStructurePanels.selectedId(deptFilter);
        Long bId = AcademicStructurePanels.selectedId(batchFilter);
        Long sId = AcademicStructurePanels.selectedId(sectionFilter);
        Integer sem = semFilter.getSelectedIndex() == 0 ? null : Integer.parseInt((String) semFilter.getSelectedItem());
        String year = yearFilter.getText() == null ? null : yearFilter.getText().strip();
        if (year != null && year.isBlank()) year = null;
        String kw = keywordFilter.getText();
        String elig = (String) eligibilityFilter.getSelectedItem();
        return promotionService.findCandidates(dId, bId, sId, sem, year, kw, elig);
    }

    private void updateButtons() {
        List<PromotionCandidate> selectedPromo = tableModel.selectedForPromotion();
        List<PromotionCandidate> selectedGrad = tableModel.selectedForGraduation();
        promoteBtn.setText("Promote selected students (" + selectedPromo.size() + ")");
        promoteBtn.setEnabled(admin && !selectedPromo.isEmpty());
        graduateBtn.setText("Graduate selected Sem 8 (" + selectedGrad.size() + ")");
        graduateBtn.setEnabled(admin && !selectedGrad.isEmpty());
        infoLabel.setText(tableModel.getRowCount() + " candidate(s) loaded | "
            + selectedPromo.size() + " selected for promotion | "
            + selectedGrad.size() + " selected for graduation");
    }

    private void promoteSelected() {
        List<PromotionCandidate> selected = tableModel.selectedForPromotion();
        if (selected.isEmpty()) return;

        // Verify all selected students share the same target semester for one atomic batch promotion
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
        String regList = selected.stream().map(PromotionCandidate::registerNumber).limit(15)
            .reduce((a, b) -> a + ", " + b).orElse("")
            + (selected.size() > 15 ? " ... (+" + (selected.size() - 15) + " more)" : "");

        String confirmMsg = String.format(
            "Confirm Selective Semester Promotion:%n%n"
            + "Selected students: %d%n"
            + "Transition: Sem %d (%s %s) -> Sem %d (%s %s)%n"
            + "Register Numbers: %s%n%n"
            + "This executes in ONE atomic transaction (rolls back completely if any student fails).",
            selected.size(),
            sample.currentSemesterNumber(), sample.currentAcademicYear(), sample.currentTerm(),
            sample.nextSemesterNumber(), sample.nextAcademicYear(), sample.nextTerm(),
            regList
        );
        if (JOptionPane.showConfirmDialog(this, confirmMsg, "Confirm Selective Promotion",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }

        List<Long> ids = selected.stream().map(PromotionCandidate::studentId).toList();
        AcademicStructurePanels.runAsync(this, status, "Promoting selected students",
            () -> promotionService.promoteSelectedStudents(new SelectivePromotionRequest(ids, targetSemId)),
            result -> {
                JOptionPane.showMessageDialog(this,
                    "Successfully promoted " + result.promotedCount() + " student(s).",
                    "Promotion Complete", JOptionPane.INFORMATION_MESSAGE);
                reloadCandidates();
                onDataChanged.run();
            });
    }

    private void graduateSelected() {
        List<PromotionCandidate> selected = tableModel.selectedForGraduation();
        if (selected.isEmpty()) return;

        String regList = selected.stream().map(PromotionCandidate::registerNumber).limit(15)
            .reduce((a, b) -> a + ", " + b).orElse("")
            + (selected.size() > 15 ? " ... (+" + (selected.size() - 15) + " more)" : "");

        String confirmMsg = String.format(
            "Confirm Final-Year Graduation:%n%n"
            + "Selected Semester 8 students: %d%n"
            + "Register Numbers: %s%n%n"
            + "Semester 8 enrollments will be marked COMPLETED and student status set to GRADUATED.",
            selected.size(), regList
        );
        if (JOptionPane.showConfirmDialog(this, confirmMsg, "Confirm Graduation",
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.YES_OPTION) {
            return;
        }

        List<Long> ids = selected.stream().map(PromotionCandidate::studentId).toList();
        AcademicStructurePanels.runAsync(this, status, "Graduating selected students",
            () -> promotionService.graduateSelectedStudents(new GraduationRequest(ids)),
            result -> {
                JOptionPane.showMessageDialog(this,
                    "Successfully graduated " + result.graduatedCount() + " student(s).",
                    "Graduation Complete", JOptionPane.INFORMATION_MESSAGE);
                reloadCandidates();
                onDataChanged.run();
            });
    }

    static final class CandidateTableModel extends AbstractTableModel {
        private static final String[] COLUMNS = {
            "Select", "Reg No", "Student Name", "Dept", "Sec", "Batch",
            "Current Sem", "Pending Arrears", "Eligibility", "Next Sem", "Next Acad Year"
        };
        private final List<PromotionCandidate> rows = new ArrayList<>();
        private final Set<Long> selectedIds = new LinkedHashSet<>();

        void setCandidates(List<PromotionCandidate> candidates) {
            rows.clear();
            rows.addAll(candidates);
            selectedIds.clear();
            fireTableDataChanged();
        }

        void clearSelection() {
            selectedIds.clear();
            fireTableDataChanged();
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
            if (col != 0 || row < 0 || row >= rows.size()) return false;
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
            if (col != 0 || row < 0 || row >= rows.size()) return;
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
