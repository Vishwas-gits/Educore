package com.educore.model;

public record DepartmentArrearReport(
    Long departmentId,
    String departmentCode,
    String departmentName,
    long studentsWithPendingArrears,
    long totalPendingArrears
) {
}
