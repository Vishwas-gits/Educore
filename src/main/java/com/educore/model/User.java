package com.educore.model;

import java.util.Objects;

public record User(Long userId, String username, UserRole role) {

    public User {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("User ID must be a positive number.");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username is required.");
        }
        Objects.requireNonNull(role, "User role is required.");
        username = username.strip();
    }
}
