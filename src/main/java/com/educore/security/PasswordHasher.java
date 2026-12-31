package com.educore.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public final class PasswordHasher {

    public static final String FORMAT_VERSION = "v1";
    public static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    public static final int DEFAULT_ITERATIONS = 600_000;
    public static final int MIN_ITERATIONS = 100_000;
    public static final int MAX_ITERATIONS = 5_000_000;
    public static final int SALT_LENGTH_BYTES = 16;
    public static final int KEY_LENGTH_BITS = 256;
    public static final int MAX_ENCODED_HASH_LENGTH = 255;

    private static final String DELIMITER = "$";
    private static final int EXPECTED_PARTS = 5;

    private final int iterations;
    private final SecureRandom secureRandom;

    public PasswordHasher() {
        this(DEFAULT_ITERATIONS, new SecureRandom());
    }

    public PasswordHasher(int iterations) {
        this(iterations, new SecureRandom());
    }

    PasswordHasher(int iterations, SecureRandom secureRandom) {
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException(
                "Iterations must be between " + MIN_ITERATIONS + " and " + MAX_ITERATIONS + "."
            );
        }
        if (secureRandom == null) {
            throw new IllegalArgumentException("SecureRandom is required.");
        }
        this.iterations = iterations;
        this.secureRandom = secureRandom;
    }

    public int getIterations() {
        return iterations;
    }

    public String hash(char[] password) {
        if (password == null || password.length == 0) {
            throw new IllegalArgumentException("Password is required.");
        }

        byte[] salt = new byte[SALT_LENGTH_BYTES];
        secureRandom.nextBytes(salt);
        byte[] derived = null;

        try {
            derived = deriveKey(password, salt, iterations, KEY_LENGTH_BITS);
            String encodedSalt = Base64.getEncoder().encodeToString(salt);
            String encodedHash = Base64.getEncoder().encodeToString(derived);
            String formatted = String.join(
                DELIMITER,
                FORMAT_VERSION,
                ALGORITHM,
                Integer.toString(iterations),
                encodedSalt,
                encodedHash
            );
            if (formatted.length() > MAX_ENCODED_HASH_LENGTH) {
                throw new IllegalStateException("Encoded password hash exceeds schema column limit.");
            }
            return formatted;
        } finally {
            clearBytes(salt);
            clearBytes(derived);
        }
    }

    public boolean verify(char[] password, String encodedHash) {
        if (password == null || password.length == 0 || encodedHash == null || encodedHash.isBlank()) {
            return false;
        }
        if (encodedHash.length() > MAX_ENCODED_HASH_LENGTH) {
            return false;
        }

        String[] parts = encodedHash.split("\\$", -1);
        if (parts.length != EXPECTED_PARTS) {
            return false;
        }

        String version = parts[0];
        String algorithm = parts[1];
        if (!FORMAT_VERSION.equals(version) || !ALGORITHM.equals(algorithm)) {
            return false;
        }

        int parsedIterations;
        try {
            parsedIterations = Integer.parseInt(parts[2]);
        } catch (NumberFormatException ex) {
            return false;
        }
        if (parsedIterations < MIN_ITERATIONS || parsedIterations > MAX_ITERATIONS) {
            return false;
        }

        byte[] salt = null;
        byte[] expectedHash = null;
        byte[] actualHash = null;
        try {
            salt = Base64.getDecoder().decode(parts[3]);
            expectedHash = Base64.getDecoder().decode(parts[4]);
            if (salt.length < SALT_LENGTH_BYTES || expectedHash.length != KEY_LENGTH_BITS / 8) {
                return false;
            }
            actualHash = deriveKey(password, salt, parsedIterations, expectedHash.length * 8);
            return MessageDigest.isEqual(expectedHash, actualHash);
        } catch (IllegalArgumentException ex) {
            return false;
        } finally {
            clearBytes(salt);
            clearBytes(expectedHash);
            clearBytes(actualHash);
        }
    }

    public static void clear(char[] password) {
        if (password != null) {
            Arrays.fill(password, '\0');
        }
    }

    private static byte[] deriveKey(char[] password, byte[] salt, int iterations, int keyLengthBits) {
        char[] passwordCopy = Arrays.copyOf(password, password.length);
        PBEKeySpec spec = new PBEKeySpec(passwordCopy, salt, iterations, keyLengthBits);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance(ALGORITHM);
            return factory.generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("PBKDF2 password hashing failed.", ex);
        } finally {
            spec.clearPassword();
            clear(passwordCopy);
        }
    }

    private static void clearBytes(byte[] bytes) {
        if (bytes != null) {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
