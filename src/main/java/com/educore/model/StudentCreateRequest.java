package com.educore.model;

import java.time.LocalDate;

public record StudentCreateRequest(
    String registerNumber,
    String studentName,
    String email,
    String phone,
    LocalDate dateOfBirth,
    Long departmentId
) {
}
