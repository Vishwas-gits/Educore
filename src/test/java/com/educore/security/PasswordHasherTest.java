package com.educore.security;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    // Lower valid work factor for fast unit tests; default 600,000 is also verified explicitly below.
    private final PasswordHasher fastHasher = new PasswordHasher(PasswordHasher.MIN_ITERATIONS);

    @Test
    void defaultHasherUsesOwaspRecommendedIterationsAndFitsSchemaColumn() {
        PasswordHasher defaultHasher = new PasswordHasher();
        assertEquals(600_000, defaultHasher.getIterations());

        char[] secret = "Campus#2026!".toCharArray();
        String encoded = defaultHasher.hash(secret);

        assertTrue(encoded.startsWith("v1$PBKDF2WithHmacSHA256$600000$"));
        assertTrue(encoded.length() <= PasswordHasher.MAX_ENCODED_HASH_LENGTH);
        assertFalse(encoded.contains("Campus#2026!"));
        assertTrue(defaultHasher.verify(secret, encoded));
    }

    @Test
    void verifiesMatchingPasswordAndRejectsIncorrectPassword() {
        char[] correct = "SecurePass!99".toCharArray();
        char[] wrong = "SecurePass!98".toCharArray();

        String encoded = fastHasher.hash(correct);

        assertTrue(fastHasher.verify(correct, encoded));
        assertFalse(fastHasher.verify(wrong, encoded));
    }

    @Test
    void generatesUniqueSaltsAndHashesForIdenticalPasswords() {
        char[] password = "SamePassword#1".toCharArray();

        String first = fastHasher.hash(password);
        String second = fastHasher.hash(password);

        assertNotEquals(first, second);
        assertNotEquals(first.split("\\$")[3], second.split("\\$")[3]);
        assertTrue(fastHasher.verify(password, first));
        assertTrue(fastHasher.verify(password, second));
    }

    @Test
    void rejectsMalformedOrTamperedStoredHashesSafely() {
        char[] password = "ValidPassword1!".toCharArray();

        assertFalse(fastHasher.verify(password, null));
        assertFalse(fastHasher.verify(password, ""));
        assertFalse(fastHasher.verify(password, "   "));
        assertFalse(fastHasher.verify(password, "plaintext-password"));
        assertFalse(fastHasher.verify(password, "v2$PBKDF2WithHmacSHA256$100000$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$SHA256$100000$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$notanumber$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$1000$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$-5$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$100000$not*base64$also*bad"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$100000$AAAA$BBBB"));
        assertFalse(fastHasher.verify(password, "v1$PBKDF2WithHmacSHA256$100000$AAAA$BBBB$EXTRA"));
        assertFalse(fastHasher.verify(null, fastHasher.hash(password)));
        assertFalse(fastHasher.verify(new char[0], fastHasher.hash(password)));
    }

    @Test
    void rejectsNullEmptyPasswordAndInvalidIterationBounds() {
        assertThrows(IllegalArgumentException.class, () -> fastHasher.hash(null));
        assertThrows(IllegalArgumentException.class, () -> fastHasher.hash(new char[0]));
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(10_000));
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(10_000_000));
    }

    @Test
    void clearOverwritesPasswordCharactersWithNullChar() {
        char[] secret = "TemporarySecret".toCharArray();
        PasswordHasher.clear(secret);
        assertArrayEquals(new char[secret.length], secret);
        PasswordHasher.clear(null);
    }
}
