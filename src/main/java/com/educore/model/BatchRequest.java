package com.educore.model;

public record BatchRequest(
    Integer admissionYear,
    Integer graduationYear,
    String status
) {
    public BatchRequest(Integer admissionYear, Integer graduationYear) {
        this(admissionYear, graduationYear, "ACTIVE");
    }
}
