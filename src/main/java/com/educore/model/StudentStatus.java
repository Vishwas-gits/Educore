package com.educore.model;

import java.util.Locale;

public enum StudentStatus {
    ACTIVE,
    INACTIVE,
    GRADUATED;

    public static StudentStatus fromDatabaseValue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Student status is required.");
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ACTIVE" -> ACTIVE;
            case "INACTIVE" -> INACTIVE;
            case "GRADUATED" -> GRADUATED;
            default -> throw new IllegalArgumentException("Unsupported student status: " + normalized);
        };
    }
}
