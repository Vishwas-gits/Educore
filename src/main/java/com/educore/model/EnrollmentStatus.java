package com.educore.model;

import java.util.Locale;

public enum EnrollmentStatus {
    ACTIVE,
    COMPLETED,
    WITHDRAWN;

    public static EnrollmentStatus fromDatabaseValue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Enrollment status is required.");
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ACTIVE" -> ACTIVE;
            case "COMPLETED" -> COMPLETED;
            case "WITHDRAWN" -> WITHDRAWN;
            default -> throw new IllegalArgumentException("Unsupported enrollment status: " + normalized);
        };
    }
}
