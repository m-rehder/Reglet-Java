package com.maganati.reglet.docx;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;

/**
 * The password hash of a protected DOCX document (phase AD, AD03). The hash follows ISO/IEC 29500-1, 17.15.1.29: the
 * password is hashed with a random salt and {@code spinCount} iterations; Word 2013 and newer understand it.
 */
final class DocxPasswordHash {
    /** The number of iterations (the value Word 2013 writes). */
    static final int SPIN_COUNT = 100_000;

    /** The hash algorithm (as named in {@code w:algorithmName}). */
    static final String ALGORITHM_NAME = "SHA-512";

    private static final SecureRandom RANDOM = new SecureRandom();

    private DocxPasswordHash() {}

    /** The hash value and the salt of a password, both base64 encoded. */
    record Result(String hashValue, String saltValue) {}

    /** Computes the hash value of a password with the given random salt (16 bytes). */
    static Result compute(String password, byte[] salt) {
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(salt, "salt");
        byte[] hash = hash(password, salt, SPIN_COUNT);
        return new Result(Base64.getEncoder().encodeToString(hash), Base64.getEncoder().encodeToString(salt));
    }

    /** Computes the hash value of a password with a given salt. */
    static byte[] hash(String password, byte[] salt, int spinCount) {
        Objects.requireNonNull(password, "password");
        Objects.requireNonNull(salt, "salt");
        if (spinCount <= 0) {
            throw new IllegalArgumentException("spinCount must be positive.");
        }

        // The password is hashed as UTF-16LE (as in Word).
        byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_16LE);
        MessageDigest sha = sha512();
        sha.update(salt);
        sha.update(passwordBytes);
        byte[] hash = sha.digest();
        byte[] iteration = new byte[4];
        for (int round = 0; round < spinCount; round++) {
            iteration[0] = (byte) (round & 0xFF);
            iteration[1] = (byte) ((round >> 8) & 0xFF);
            iteration[2] = (byte) ((round >> 16) & 0xFF);
            iteration[3] = (byte) ((round >> 24) & 0xFF);
            sha.update(hash);
            sha.update(iteration);
            hash = sha.digest();
        }
        return hash;
    }

    /** Generates a random salt of 16 bytes. */
    static byte[] createSalt() {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        return salt;
    }

    static MessageDigest sha512() {
        try {
            return MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
