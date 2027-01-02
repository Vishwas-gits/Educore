package com.educore.model;

public record BatchStudentCount(
    Long batchId,
    int admissionYear,
    int graduationYear,
    String status,
    long studentCount
) {
    public String batchLabel() {
        return admissionYear + "-" + graduationYear;
    }
}
