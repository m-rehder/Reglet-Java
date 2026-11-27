package com.maganati.reglet.docx;

import java.util.Objects;

/**
 * The ECMA-376 agile encryption of a DOCX (OF-E01). The package is encrypted with AES-256-CBC and a password-derived
 * key (SHA-512, iterated); the result is a compound file that Word and LibreOffice open with the password.
 */
public final class DocxEncryptionOptions implements Cloneable {
    private final String password;
    private int spinCount = 100000;

    /**
     * Creates the options with the password that protects the document.
     *
     * @throws IllegalArgumentException the password is empty
     */
    public DocxEncryptionOptions(String password) {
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

    /** The number of hash iterations of the key derivation. Default is 100000, the value Word writes. */
    public int spinCount() {
        return spinCount;
    }

    /**
     * Returns a copy with {@link #spinCount()} set.
     *
     * @throws IllegalArgumentException the value is negative or above 10,000,000
     */
    public DocxEncryptionOptions withSpinCount(int value) {
        if (value < 0 || value > DocxAgileEncryption.MAX_SPIN_COUNT) {
            throw new IllegalArgumentException("The spin count must be between 0 and 10,000,000 (MS-OFFCRYPTO).");
        }
        DocxEncryptionOptions copy = copy();
        copy.spinCount = value;
        return copy;
    }

    private DocxEncryptionOptions copy() {
        try {
            return (DocxEncryptionOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DocxEncryptionOptions other && password.equals(other.password) && spinCount == other.spinCount;
    }

    @Override
    public int hashCode() {
        return Objects.hash(password, spinCount);
    }
}
