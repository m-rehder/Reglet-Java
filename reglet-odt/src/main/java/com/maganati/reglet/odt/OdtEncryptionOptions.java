package com.maganati.reglet.odt;

import java.util.Objects;

/**
 * ODF 1.3 package encryption (OF-E05). The package is encrypted per file entry with AES-256-CBC and a key derived from
 * the password (SHA-256 start key, PBKDF2-HMAC-SHA1); the manifest carries the parameters and a checksum. The
 * {@code mimetype} entry and the manifest itself stay unencrypted. Random salts and initialization vectors make the
 * output intentionally not deterministic; the password is never stored in the package.
 */
public final class OdtEncryptionOptions implements Cloneable {
    private final String password;
    private int iterationCount = 100000;

    /**
     * Creates the options with the password that protects the document.
     *
     * @throws IllegalArgumentException the password is empty
     */
    public OdtEncryptionOptions(String password) {
        Objects.requireNonNull(password, "password");
        if (password.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string. (Parameter 'password')");
        }
        this.password = password;
    }

    /** The password that opens the document. */
    public String password() {
        return password;
    }

    /** The number of PBKDF2 iterations. The default is 100000; a higher value makes guessing the password slower. */
    public int iterationCount() {
        return iterationCount;
    }

    /**
     * Returns a copy with {@link #iterationCount()} set.
     *
     * @throws IllegalArgumentException the value is not between 1 and 1,000,000
     */
    public OdtEncryptionOptions withIterationCount(int value) {
        if (value < 1 || value > OdtEncryption.MAX_ITERATIONS) {
            throw new IllegalArgumentException("The iteration count must be between 1 and 1,000,000.");
        }
        OdtEncryptionOptions copy = copy();
        copy.iterationCount = value;
        return copy;
    }

    private OdtEncryptionOptions copy() {
        try {
            return (OdtEncryptionOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof OdtEncryptionOptions other && password.equals(other.password) && iterationCount == other.iterationCount;
    }

    @Override
    public int hashCode() {
        return Objects.hash(password, iterationCount);
    }
}
