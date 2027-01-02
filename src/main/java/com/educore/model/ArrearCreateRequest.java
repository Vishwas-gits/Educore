package com.educore.model;

import java.time.LocalDate;

public record ArrearCreateRequest(
    Long enrollmentId,
    Long departmentSubjectId,
    LocalDate reportedDate,
    String remarks
) {
    public ArrearCreateRequest(Long enrollmentId, Long departmentSubjectId, String remarks) {
        this(enrollmentId, departmentSubjectId, LocalDate.now(), remarks);
    }
}
