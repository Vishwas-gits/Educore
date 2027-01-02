package com.educore.model;

import java.time.LocalDate;

public record StudentCreateRequest(
    String registerNumber,
    String studentName,
    String email,
    String phone,
    LocalDate dateOfBirth,
    Long departmentId,
    Long sectionId,
    Long batchId
) {
    public StudentCreateRequest(
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            Long departmentId,
            Long sectionId) {
        this(registerNumber, studentName, email, phone, dateOfBirth, departmentId, sectionId, null);
    }

    public StudentCreateRequest(
            String registerNumber,
            String studentName,
            String email,
            String phone,
            LocalDate dateOfBirth,
            Long departmentId) {
        this(registerNumber, studentName, email, phone, dateOfBirth, departmentId, null, null);
    }
}
