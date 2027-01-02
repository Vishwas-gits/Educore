package com.educore.model;

import java.util.List;

public record GraduationResult(
    int graduatedCount,
    List<Long> graduatedStudentIds
) {
}
