package com.educore.model;

public record PromotionCandidate(
    Long studentId,
    String registerNumber,
    String studentName,
    Long departmentId,
    String departmentCode,
    Long sectionId,
    String sectionName,
    Long batchId,
    Integer admissionYear,
    Integer graduationYear,
    String studentStatus,
    Long currentSemesterId,
    Integer currentSemesterNumber,
    String currentAcademicYear,
    String currentTerm,
    int pendingArrearCount,
    PromotionEligibility eligibility,
    String eligibilityReason,
    Long targetSemesterId,
    Integer nextSemesterNumber,
    String nextAcademicYear,
    String nextTerm
) {
    public boolean isSelectableForPromotion() {
        return eligibility != null && eligibility.isSelectable() && targetSemesterId != null;
    }

    public boolean isEligibleForGraduation() {
        return "ACTIVE".equalsIgnoreCase(studentStatus)
            && currentSemesterNumber != null
            && currentSemesterNumber == 8
            && pendingArrearCount == 0;
    }

    public String batchLabel() {
        return (admissionYear != null && graduationYear != null)
            ? admissionYear + "-" + graduationYear
            : "Unassigned";
    }

    public String sectionLabel() {
        return (sectionName != null && !sectionName.isBlank()) ? sectionName : "—";
    }

    public String currentSemesterLabel() {
        return currentSemesterNumber == null ? "None" : "Sem " + currentSemesterNumber;
    }

    public String nextSemesterLabel() {
        return nextSemesterNumber == null ? "—" : "Sem " + nextSemesterNumber;
    }
}
