package com.educore.service;

import com.educore.dao.ReportDao;
import com.educore.exception.DataAccessException;
import com.educore.model.BatchStudentCount;
import com.educore.model.DashboardSummary;
import com.educore.model.DepartmentArrearReport;
import com.educore.model.DepartmentStudentCount;
import com.educore.model.SectionCapacityReport;
import com.educore.model.SemesterStudentCount;
import com.educore.model.SubjectArrearReport;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;

public final class ReportService {

    private final ReportDao reportDao;
    private final UserSession userSession;

    public ReportService(UserSession userSession) {
        this(new ReportDao(), userSession);
    }

    public ReportService(ReportDao reportDao, UserSession userSession) {
        this.reportDao = Objects.requireNonNull(reportDao, "ReportDao is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public List<DepartmentStudentCount> getDepartmentStudentCounts() {
        return executeReportRead(reportDao::getDepartmentStudentCounts);
    }

    public List<SemesterStudentCount> getCurrentSemesterStudentCounts() {
        return executeReportRead(reportDao::getCurrentSemesterStudentCounts);
    }

    public DashboardSummary getDashboardSummary() {
        return executeReportRead(reportDao::getDashboardSummary);
    }

    public List<BatchStudentCount> getBatchStudentCounts() {
        return executeReportRead(reportDao::getBatchStudentCounts);
    }

    public List<SectionCapacityReport> getSectionCapacityReports(Long departmentId, Long batchId) {
        return executeReportRead(() -> reportDao.getSectionCapacityReports(departmentId, batchId));
    }

    public List<DepartmentArrearReport> getDepartmentArrearReports() {
        return executeReportRead(reportDao::getDepartmentArrearReports);
    }

    public List<SubjectArrearReport> getSubjectArrearReports() {
        return executeReportRead(reportDao::getSubjectArrearReports);
    }

    private <T> T executeReportRead(SqlReportSupplier<T> supplier) {
        userSession.requireAuthenticatedUser();
        try {
            return supplier.get();
        } catch (SQLException ex) {
            throw translateSqlException(ex);
        }
    }

    static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Report database operation failed. Check Oracle connection and schema.";
        };
        return new DataAccessException(message, errorCode, ex);
    }

    @FunctionalInterface
    private interface SqlReportSupplier<T> {
        T get() throws SQLException;
    }
}
