package com.educore.model;

import java.time.LocalDate;

public record StudentCreateRequest(
    String registerNumber,
    String studentName,
    String email,
    String phone,
    LocalDate dateOfBirth,
    Long departmentId,
    Long sectionId
) {
    public StudentCreateRequest(
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            Long departmentId) {
        this(registerNumber, studentName, email, phone, dateOfBirth, departmentId, null);
    }
}
