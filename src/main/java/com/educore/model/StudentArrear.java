package com.educore.model;

import java.time.LocalDate;

public record StudentArrear(
    Long arrearId,
    Long enrollmentId,
    Long studentId,
    String registerNumber,
    String studentName,
    Long departmentId,
    String departmentCode,
    String sectionName,
    Integer admissionYear,
    Integer graduationYear,
    int semesterNumber,
    String academicYear,
    String term,
    Long departmentSubjectId,
    Long subjectId,
    String subjectCode,
    String subjectName,
    String arrearStatus,
    LocalDate reportedDate,
    LocalDate clearedDate,
    Long reportedBy,
    String reportedByUsername,
    Long clearedBy,
    String clearedByUsername,
    String remarks
) {
    public boolean isPending() {
        return "PENDING".equalsIgnoreCase(arrearStatus);
    }

    public boolean isCleared() {
        return "CLEARED".equalsIgnoreCase(arrearStatus);
    }

    public String batchLabel() {
        return (admissionYear != null && graduationYear != null)
            ? admissionYear + "-" + graduationYear
            : "Unassigned";
    }

    public String sectionLabel() {
        return (sectionName != null && !sectionName.isBlank())
            ? departmentCode + "-" + sectionName
            : "Unassigned";
    }
}
