package com.educore.model;

public record DepartmentStudentCount(
    Long departmentId,
    String departmentCode,
    String departmentName,
    long studentCount
) {
}
