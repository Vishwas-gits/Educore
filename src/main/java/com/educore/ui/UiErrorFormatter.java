package com.educore.ui;

import com.educore.exception.AuthenticationException;
import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.ResourceNotFoundException;
import com.educore.exception.UnauthenticatedAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;

public final class UiErrorFormatter {
    private UiErrorFormatter() {
    }

    public static String friendlyMessage(Throwable error) {
        if (error == null) {
            return "An unexpected error occurred.";
        }
        if (error instanceof AuthenticationException
                || error instanceof UnauthenticatedAccessException) {
            return "Your session is not authenticated. Sign in again.";
        }
        if (error instanceof UnauthorizedAccessException) {
            return "You do not have permission to perform this operation.";
        }
        if (error instanceof ValidationException) {
            return firstLine(error.getMessage(), "Please review the entered information.");
        }
        if (error instanceof ConflictException) {
            return firstLine(error.getMessage(), "The operation conflicts with existing records.");
        }
        if (error instanceof ResourceNotFoundException) {
            return firstLine(error.getMessage(), "The requested record could not be found.");
        }
        if (error instanceof DataAccessException) {
            return firstLine(error.getMessage(), "The database operation could not be completed.");
        }
        return firstLine(error.getMessage(), "An unexpected error occurred.");
    }

    private static String firstLine(String message, String fallback) {
        if (message == null || message.isBlank()) {
            return fallback;
        }
        return message.strip().split("\\R", 2)[0];
    }
}
