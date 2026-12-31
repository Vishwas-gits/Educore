package com.educore.model;

import java.util.Objects;

public final class UserCredentials {

    private final User user;
    private final String passwordHash;

    public UserCredentials(User user, String passwordHash) {
        this.user = Objects.requireNonNull(user, "User is required.");
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Password hash is required.");
        }
        this.passwordHash = passwordHash;
    }

    public User getUser() {
        return user;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    @Override
    public String toString() {
        return "UserCredentials[user=" + user + ", passwordHash=[REDACTED]]";
    }
}
