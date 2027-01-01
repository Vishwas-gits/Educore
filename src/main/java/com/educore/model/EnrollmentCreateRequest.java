package com.educore.model;

public record EnrollmentCreateRequest(
    Long studentId,
    Long semesterId
) {
}
