package com.educore.model;

import java.time.LocalDate;

public record StudentUpdateRequest(
    String studentName,
    String email,
    String phone,
    LocalDate dateOfBirth,
    Long departmentId
) {
}
