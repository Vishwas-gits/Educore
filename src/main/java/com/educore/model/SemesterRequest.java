package com.educore.model;

public record SemesterRequest(
    Integer semesterNumber,
    String academicYear,
    String term
) {
}
