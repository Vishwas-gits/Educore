package com.educore.model;

public record Semester(
    Long semesterId,
    Integer semesterNumber,
    String academicYear,
    String term
) {
}
