package com.educore.model;

import java.time.LocalDate;

public record ArrearClearRequest(
    Long arrearId,
    LocalDate clearedDate,
    String remarks
) {
    public ArrearClearRequest(Long arrearId, String remarks) {
        this(arrearId, LocalDate.now(), remarks);
    }
}
