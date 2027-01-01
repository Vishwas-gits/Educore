package com.educore.model;

public record SemesterStudentCount(
    Long semesterId,
    Integer semesterNumber,
    String academicYear,
    String term,
    long activeStudentCount
) {
}
