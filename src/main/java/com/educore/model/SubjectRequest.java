package com.educore.model;

public record SubjectRequest(
    String subjectCode,
    String subjectName,
    Integer credits,
    String status
) {
    public SubjectRequest(String subjectCode, String subjectName, Integer credits) {
        this(subjectCode, subjectName, credits, "ACTIVE");
    }
}
