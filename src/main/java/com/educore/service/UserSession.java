package com.educore.service;

import com.educore.exception.UnauthenticatedAccessException;
import com.educore.model.User;
import java.util.Objects;
import java.util.Optional;

public final class UserSession {

    private volatile User currentUser;

    public UserSession() {
    }

    // Package-private: only AuthService in com.educore.service may mutate session state.
    void start(User user) {
        this.currentUser = Objects.requireNonNull(user, "Authenticated user is required.");
    }

    // Package-private: only AuthService in com.educore.service may clear session state.
    void clear() {
        this.currentUser = null;
    }

    public boolean isAuthenticated() {
        return currentUser != null;
    }

    public Optional<User> getCurrentUser() {
        return Optional.ofNullable(currentUser);
    }

    public User requireAuthenticatedUser() {
        User user = currentUser;
        if (user == null) {
            throw new UnauthenticatedAccessException("Authentication is required to perform this operation.");
        }
        return user;
    }

    @Override
    public String toString() {
        User user = currentUser;
        return user == null
            ? "UserSession[authenticated=false]"
            : "UserSession[authenticated=true, user=" + user + "]";
    }
}
