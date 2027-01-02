package com.educore.model;

import java.util.List;

public record SelectivePromotionRequest(
    List<Long> studentIds,
    Long targetSemesterId
) {
}
