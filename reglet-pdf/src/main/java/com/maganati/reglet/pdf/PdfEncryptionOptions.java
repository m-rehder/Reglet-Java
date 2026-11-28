package com.maganati.reglet.pdf;

import java.util.Objects;

/**
 * PDF encryption (phase AD, AD02): the standard security handler with revision 6 and AES-256-CBC ({@code /CFM /AESV3},
 * ISO 32000-2, 7.6). The document is encrypted with {@link #userPassword()}; {@link #ownerPassword()} may additionally be
 * used to open and administrate it. The file key and every string and stream use random values, so the output is
 * intentionally not deterministic. Encryption and PDF/A are mutually exclusive.
 */
public final class PdfEncryptionOptions implements Cloneable {
    private String userPassword = "";
    private String ownerPassword;
    private PdfPermissions permissions = PdfPermissions.ALL;

    /** Creates options with an empty user password, a random owner password and all permissions. */
    public PdfEncryptionOptions() {}

    /** User password; may be empty (the file can then be opened without a password). */
    public String userPassword() {
        return userPassword;
    }

    /** Returns a copy with {@link #userPassword()} set. */
    public PdfEncryptionOptions withUserPassword(String value) {
        PdfEncryptionOptions copy = copy();
        copy.userPassword = Objects.requireNonNull(value, "userPassword");
        return copy;
    }

    /** Owner password. If it is null or empty, a random one is used, so that the permissions also bind whoever can open the file. */
    public String ownerPassword() {
        return ownerPassword;
    }

    /** Returns a copy with {@link #ownerPassword()} set. */
    public PdfEncryptionOptions withOwnerPassword(String value) {
        PdfEncryptionOptions copy = copy();
        copy.ownerPassword = value;
        return copy;
    }

    /** Permissions for readers that honour them. Default: {@link PdfPermissions#ALL}. */
    public PdfPermissions permissions() {
        return permissions;
    }

    /** Returns a copy with {@link #permissions()} set. */
    public PdfEncryptionOptions withPermissions(PdfPermissions value) {
        PdfEncryptionOptions copy = copy();
        copy.permissions = Objects.requireNonNull(value, "permissions");
        return copy;
    }

    private PdfEncryptionOptions copy() {
        try {
            return (PdfEncryptionOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PdfEncryptionOptions other && userPassword.equals(other.userPassword)
                && Objects.equals(ownerPassword, other.ownerPassword) && permissions.equals(other.permissions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userPassword, ownerPassword, permissions);
    }
}
