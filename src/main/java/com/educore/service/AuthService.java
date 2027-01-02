package com.educore.service;

import com.educore.dao.UserDao;
import com.educore.exception.AuthenticationException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ValidationException;
import com.educore.model.User;
import com.educore.model.UserCredentials;
import com.educore.security.PasswordHasher;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public final class AuthService {

    public static final int MAX_USERNAME_LENGTH = 60;
    public static final int MIN_NEW_PASSWORD_LENGTH = 8;
    public static final int MAX_PASSWORD_LENGTH = 128;

    private static final String INVALID_CREDENTIALS_MESSAGE = "Invalid username or password.";

    private final UserDao userDao;
    private final PasswordHasher passwordHasher;
    private final UserSession userSession;

    public AuthService() {
        this(new UserDao(), new PasswordHasher(), new UserSession());
    }

    public AuthService(UserSession userSession) {
        this(new UserDao(), new PasswordHasher(), userSession);
    }

    public AuthService(UserDao userDao, PasswordHasher passwordHasher, UserSession userSession) {
        this.userDao = Objects.requireNonNull(userDao, "UserDao is required.");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "PasswordHasher is required.");
        this.userSession = Objects.requireNonNull(userSession, "UserSession is required.");
    }

    public String normalizeUsername(String username) {
        if (username == null || username.isBlank()) {
            throw new ValidationException("Username is required.");
        }
        String normalized = username.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > MAX_USERNAME_LENGTH) {
            throw new ValidationException(
                "Username must not exceed " + MAX_USERNAME_LENGTH + " characters."
            );
        }
        return normalized;
    }

    public void validateLoginPassword(char[] password) {
        if (password == null || password.length == 0 || isAllWhitespace(password)) {
            throw new ValidationException("Password is required.");
        }
        if (password.length > MAX_PASSWORD_LENGTH) {
            throw new ValidationException(
                "Password must not exceed " + MAX_PASSWORD_LENGTH + " characters."
            );
        }
    }

    public void validateNewPassword(char[] password) {
        validateLoginPassword(password);
        if (password.length < MIN_NEW_PASSWORD_LENGTH) {
            throw new ValidationException(
                "Password must be at least " + MIN_NEW_PASSWORD_LENGTH + " characters."
            );
        }
    }

    public User login(String username, char[] password) {
        // Clear any existing session first so a failed re-login never retains unintended access.
        userSession.clear();

        String normalizedUsername = normalizeUsername(username);
        validateLoginPassword(password);

        char[] passwordCopy = Arrays.copyOf(password, password.length);
        try {
            Optional<UserCredentials> stored;
            try {
                stored = userDao.findByUsername(normalizedUsername);
            } catch (SQLException ex) {
                throw translateSqlException(ex);
            }

            if (stored.isEmpty()) {
                throw new AuthenticationException(INVALID_CREDENTIALS_MESSAGE);
            }

            UserCredentials credentials = stored.get();
            if (!passwordHasher.verify(passwordCopy, credentials.getPasswordHash())) {
                throw new AuthenticationException(INVALID_CREDENTIALS_MESSAGE);
            }

            User authenticatedUser = credentials.getUser();
            userSession.start(authenticatedUser);
            return authenticatedUser;
        } finally {
            PasswordHasher.clear(passwordCopy);
        }
    }

    public void logout() {
        userSession.clear();
    }

    public boolean isAuthenticated() {
        return userSession.isAuthenticated();
    }

    public Optional<User> getCurrentUser() {
        return userSession.getCurrentUser();
    }

    public User requireAuthenticatedUser() {
        return userSession.requireAuthenticatedUser();
    }

    public UserSession getSession() {
        return userSession;
    }

    private static boolean isAllWhitespace(char[] chars) {
        for (char c : chars) {
            if (!Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    static DataAccessException translateSqlException(SQLException ex) {
        int errorCode = ex.getErrorCode();
        String message = switch (errorCode) {
            case 1017 -> "Database authentication failed. Check Oracle credentials.";
            case 12514, 12541, 17002 -> "Unable to connect to the Oracle database. Check database availability.";
            default -> "Authentication could not be completed due to a database error.";
        };
        return new DataAccessException(message, errorCode, ex);
    }
}
