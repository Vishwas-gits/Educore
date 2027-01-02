package com.educore.model;

import java.util.List;

public record PromotionResult(
    int promotedCount,
    List<Enrollment> promotedEnrollments
) {
}
