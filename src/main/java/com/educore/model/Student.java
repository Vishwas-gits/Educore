package com.educore.model;

import java.time.LocalDate;

public record Student(
    Long studentId,
    String registerNumber,
    String studentName,
    String email,
    String phone,
    LocalDate dateOfBirth,
    Long departmentId,
    String departmentCode,
    String departmentName,
    String status,
    Integer currentSemesterNumber
) {
    public String currentSemesterLabel() {
        return currentSemesterNumber == null
            ? "No active semester"
            : "Semester " + currentSemesterNumber;
    }
}
