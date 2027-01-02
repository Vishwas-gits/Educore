package com.educore.model;

public record SubjectArrearReport(
    Long subjectId,
    String subjectCode,
    String subjectName,
    long pendingArrearCount,
    long clearedArrearCount
) {
}
