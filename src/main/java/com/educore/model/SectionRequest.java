package com.educore.model;

public record SectionRequest(
    Long departmentId,
    Long batchId,
    String sectionName,
    Integer capacity,
    String status
) {
    public SectionRequest(Long departmentId, Long batchId, String sectionName, Integer capacity) {
        this(departmentId, batchId, sectionName, capacity, "ACTIVE");
    }
}
