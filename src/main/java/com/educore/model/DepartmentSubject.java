package com.educore.model;

public record DepartmentSubject(
    Long departmentSubjectId,
    Long departmentId,
    String departmentCode,
    String departmentName,
    Long subjectId,
    String subjectCode,
    String subjectName,
    int credits,
    int semesterNumber,
    String status
) {
    public String displayLabel() {
        return subjectCode + " - " + subjectName + " (Sem " + semesterNumber + ")";
    }
}
