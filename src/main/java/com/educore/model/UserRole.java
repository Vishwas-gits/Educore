package com.educore.model;

import java.util.Locale;

public enum UserRole {
    ADMIN,
    STAFF;

    public static UserRole fromDatabaseValue(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("User role is required.");
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "ADMIN" -> ADMIN;
            case "STAFF" -> STAFF;
            default -> throw new IllegalArgumentException("Unsupported user role: " + normalized);
        };
    }
}
