package com.educore.model;

public record DashboardSummary(
    long totalStudents,
    long activeStudents,
    long departmentCount,
    long batchCount,
    long sectionCount,
    long studentsWithPendingArrears,
    long totalPendingSubjectArrears,
    long promotionEligibleStudents,
    long graduatedStudents
) {
}
