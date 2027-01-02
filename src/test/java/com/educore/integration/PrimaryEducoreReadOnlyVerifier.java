package com.educore.integration;

import com.educore.DatabaseConnection;
import com.educore.StudentDao;
import com.educore.dao.ArrearDao;
import com.educore.dao.BatchDao;
import com.educore.dao.DepartmentDao;
import com.educore.dao.DepartmentSubjectDao;
import com.educore.dao.PromotionDao;
import com.educore.dao.ReportDao;
import com.educore.dao.SectionDao;
import com.educore.dao.SubjectDao;
import com.educore.model.DashboardSummary;
import com.educore.model.SectionCapacityReport;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

/**
 * Strictly read-only live Java verification runner for the primary EDUCORE database.
 * Performs ZERO writes and verifies all DAOs, dashboard KPIs, 2,160 students,
 * 36 sections (60/60), 5 departments, 4 batches, 35 subjects, and arrears.
 */
public final class PrimaryEducoreReadOnlyVerifier {

    public static void main(String[] args) throws Exception {
        String schemaUser;
        try (Connection db = DatabaseConnection.getConnection();
             PreparedStatement ps = db.prepareStatement("SELECT USER FROM dual");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            schemaUser = rs.getString(1);
        }
        System.out.println("[READ-ONLY VERIFY] Connected to schema: " + schemaUser);

        check("EDUCORE".equals(schemaUser), "Connected to primary EDUCORE");
        ReportDao reportDao = new ReportDao();
        DashboardSummary summary = reportDao.getDashboardSummary();
        check(summary.totalStudents() == 2160, "totalStudents == 2160 (got " + summary.totalStudents() + ")");
        check(summary.activeStudents() == 2160, "activeStudents == 2160");
        check(summary.departmentCount() == 5, "departmentCount == 5");
        check(summary.batchCount() == 4, "batchCount == 4");
        check(summary.sectionCount() == 36, "sectionCount == 36");
        check(summary.studentsWithPendingArrears() == 104, "distinct studentsWithPendingArrears == 104 (got " + summary.studentsWithPendingArrears() + ")");
        check(summary.totalPendingSubjectArrears() == 113, "totalPendingSubjectArrears == 113 (got " + summary.totalPendingSubjectArrears() + ")");
        check(summary.totalPendingSubjectArrears() > summary.studentsWithPendingArrears(), "distinct arrear student count < total pending subject arrears");

        List<SectionCapacityReport> secReports = reportDao.getSectionCapacityReports(null, null);
        check(secReports.size() == 36, "Section capacity report has 36 sections");
        boolean allExactly60 = secReports.stream().allMatch(s -> s.occupiedSeats() == 60 && s.capacity() == 60 && s.availableSeats() == 0);
        check(allExactly60, "Every single one of the 36 sections has occupied=60, capacity=60, available=0");

        check(new DepartmentDao().findAll().size() == 5, "DepartmentDao.findAll() == 5");
        check(new BatchDao().findAll().size() == 4, "BatchDao.findAll() == 4");
        check(new SectionDao().search(null, null, null).size() == 36, "SectionDao.search() == 36");
        check(new SubjectDao().search(null, null).size() == 35, "SubjectDao.search() == 35");
        check(new DepartmentSubjectDao().search(null, null, null).size() == 55, "DepartmentSubjectDao.search() == 55");
        check(new ArrearDao().search(null, null, null, null, null, null, null).size() == 217, "ArrearDao.search() == 217 total arrears");
        check(new StudentDao().findByRegisterNumber("CSE001").isPresent(), "Original legacy student CSE001 preserved & searchable");
        check(new StudentDao().findByRegisterNumber("ECE001").isPresent(), "Original legacy student ECE001 preserved & searchable");
        var directory = new StudentDao().searchFiltered(null, null, null, null, null, null, null, null);
        check(directory.size() == 2160, "StudentDao.searchFiltered() returns all 2,160 students");
        var eligible = new PromotionDao().findCandidates(null, null, null, null, null, null, "ELIGIBLE");
        var directoryIds = directory.stream().filter(s -> "ELIGIBLE".equals(s.promotionEligibilityLabel()))
            .map(s -> s.studentId()).collect(java.util.stream.Collectors.toSet());
        var promotionIds = eligible.stream().map(c -> c.studentId()).collect(java.util.stream.Collectors.toSet());
        check(eligible.size() > 1400 && eligible.size() == summary.promotionEligibleStudents()
            && promotionIds.size() == eligible.size() && directoryIds.equals(promotionIds),
            "Directory, dashboard and promotion list agree on eligibility");
        check(new PromotionDao().findCandidates(null, null, null, null, null, null, "BLOCKED").size() == 104, "PromotionDao.findCandidates(BLOCKED) == 104 arrear-blocked students");

        System.out.println("\n[ALL PASS] PrimaryEducoreReadOnlyVerifier passed all live checks against " + schemaUser + "!");
    }

    private static void check(boolean cond, String label) {
        if (!cond) throw new AssertionError("FAILED: " + label);
        System.out.println("  [PASS] " + label);
    }
}
