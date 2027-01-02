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
    Integer currentSemesterNumber,
    Long sectionId,
    String sectionName,
    Long batchId,
    Integer admissionYear,
    Integer graduationYear,
    String currentAcademicYear,
    String currentTerm,
    int pendingArrearCount,
    boolean promotionTargetAvailable
) {
    public Student(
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
            Integer currentSemesterNumber) {
        this(
            studentId, registerNumber, studentName, email, phone, dateOfBirth,
            departmentId, departmentCode, departmentName, status, currentSemesterNumber,
            null, null, null, null, null, null, null, 0, false
        );
    }

    public String currentSemesterLabel() {
        return currentSemesterNumber == null
            ? "No active semester"
            : "Semester " + currentSemesterNumber;
    }

    public String batchLabel() {
        if (admissionYear == null || graduationYear == null) {
            return "Unassigned";
        }
        return admissionYear + "-" + graduationYear;
    }

    public String sectionLabel() {
        if (sectionName == null || sectionName.isBlank()) {
            return "Unassigned";
        }
        return departmentCode != null ? departmentCode + "-" + sectionName : sectionName;
    }

    public String yearOfStudyLabel() {
        if ("GRADUATED".equalsIgnoreCase(status)) {
            return "Graduated";
        }
        if (currentSemesterNumber == null || currentSemesterNumber < 1) {
            return "—";
        }
        int year = ((currentSemesterNumber - 1) / 2) + 1;
        return switch (year) {
            case 1 -> "1st Year";
            case 2 -> "2nd Year";
            case 3 -> "3rd Year";
            case 4 -> "4th Year";
            default -> "Year " + year;
        };
    }

    public String promotionEligibilityLabel() {
        if ("GRADUATED".equalsIgnoreCase(status)) {
            return "GRADUATED";
        }
        if (!"ACTIVE".equalsIgnoreCase(status)) {
            return "BLOCKED (INACTIVE)";
        }
        if (currentSemesterNumber == null) {
            return "BLOCKED (NO ACTIVE ENROLLMENT)";
        }
        if (pendingArrearCount > 0) {
            return "BLOCKED (" + pendingArrearCount + " ARREAR" + (pendingArrearCount == 1 ? "" : "S") + ")";
        }
        if (currentSemesterNumber >= 8) {
            return "ELIGIBLE FOR GRADUATION";
        }
        return promotionTargetAvailable ? "ELIGIBLE" : "BLOCKED (MISSING TARGET SEMESTER)";
    }
}
