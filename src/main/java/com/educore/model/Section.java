package com.educore.model;

public record Section(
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
    int occupiedSeats,
    int availableSeats
) {
    public String batchLabel() {
        return admissionYear + "-" + graduationYear;
    }

    public String displayLabel() {
        return departmentCode + "-" + sectionName + " (" + batchLabel() + ")";
    }

    public String capacitySummary() {
        return occupiedSeats + "/" + capacity + " (" + availableSeats + " available)";
    }

    public boolean isActive() {
        return "ACTIVE".equalsIgnoreCase(status);
    }

    public boolean isFull() {
        return availableSeats <= 0;
    }
}
