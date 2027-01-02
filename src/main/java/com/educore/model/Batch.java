package com.educore.model;

public record Batch(
    Long batchId,
    int admissionYear,
    int graduationYear,
    String status
) {
    public String label() {
        return admissionYear + "-" + graduationYear;
    }

    public boolean isActive() {
        return "ACTIVE".equalsIgnoreCase(status);
    }
}
