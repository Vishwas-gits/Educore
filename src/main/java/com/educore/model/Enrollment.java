package com.educore.model;

import java.time.LocalDateTime;

public record Enrollment(
    Long enrollmentId,
    Long studentId,
    Long semesterId,
    LocalDateTime enrollmentDate,
    EnrollmentStatus status,
    Integer semesterNumber,
    String academicYear,
    String term
) {
}
