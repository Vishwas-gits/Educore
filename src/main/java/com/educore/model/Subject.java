package com.educore.model;

public record Subject(
    Long subjectId,
    String subjectCode,
    String subjectName,
    int credits,
    String status
) {
    public boolean isActive() {
        return "ACTIVE".equalsIgnoreCase(status);
    }

    public String displayLabel() {
        return subjectCode + " - " + subjectName;
    }
}
