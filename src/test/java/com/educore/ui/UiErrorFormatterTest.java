package com.educore.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.educore.exception.ConflictException;
import com.educore.exception.DataAccessException;
import com.educore.exception.UnauthorizedAccessException;
import com.educore.exception.ValidationException;
import org.junit.jupiter.api.Test;

class UiErrorFormatterTest {
    @Test
    void formatsPermissionAndValidationErrorsForUsers() {
        assertEquals("You do not have permission to perform this operation.",
            UiErrorFormatter.friendlyMessage(new UnauthorizedAccessException("denied")));
        assertEquals("Register number is required.",
            UiErrorFormatter.friendlyMessage(new ValidationException("Register number is required.")));
    }

    @Test
    void formatsConflictAndDatabaseErrorsWithoutStackDetails() {
        assertEquals("A student already exists.",
            UiErrorFormatter.friendlyMessage(new ConflictException("A student already exists.")));
        assertEquals("Database unavailable.",
            UiErrorFormatter.friendlyMessage(new DataAccessException("Database unavailable.", 17002,
                new RuntimeException("internal"))));
    }

    @Test
    void usesSafeFallbackForMissingErrors() {
        assertEquals("An unexpected error occurred.", UiErrorFormatter.friendlyMessage(null));
    }
}
