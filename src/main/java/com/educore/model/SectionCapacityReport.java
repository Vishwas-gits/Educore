package com.educore.model;

public record SectionCapacityReport(
    Long sectionId,
    Long departmentId,
    String departmentCode,
    String departmentName,
    Long batchId,
    int admissionYear,
    int graduationYear,
    String sectionName,
    int capacity,
    String status,
    long occupiedSeats,
    long availableSeats
) {
    public String batchLabel() {
        return admissionYear + "-" + graduationYear;
    }

    public String sectionLabel() {
        return departmentCode + "-" + sectionName;
    }
}
