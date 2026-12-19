package com.maganati.reglet.docx;

import java.security.cert.X509Certificate;
import java.util.List;

/** The trust settings for reading a DOCX signature (OF-E02). */
public final class DocxSignatureReadOptions implements Cloneable {
    /** Default options: the signature is verified, the certificate chain is not evaluated. */
    public static final DocxSignatureReadOptions DEFAULT = new DocxSignatureReadOptions();

    private List<X509Certificate> trustedRoots = List.of();
    private boolean checkRevocation;
    private String password;

    /** Creates options with default values. */
    public DocxSignatureReadOptions() {}

    /**
     * The trusted root certificates. Without them the cryptographic signature is checked, but a certificate is not
     * judged trusted; with them the chain is built against exactly these roots.
     */
    public List<X509Certificate> trustedRoots() {
        return trustedRoots;
    }

    /** Returns a copy with {@link #trustedRoots()} set. */
    public DocxSignatureReadOptions withTrustedRoots(List<X509Certificate> value) {
        DocxSignatureReadOptions copy = copy();
        copy.trustedRoots = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /**
     * Whether the chain check asks for revocation (C# {@code X509RevocationMode.Online}). Off by default, because the
     * library never calls the network; a caller that turns it on accepts the network access.
     */
    public boolean checkRevocation() {
        return checkRevocation;
    }

    /** Returns a copy with {@link #checkRevocation()} set. */
    public DocxSignatureReadOptions withCheckRevocation(boolean value) {
        DocxSignatureReadOptions copy = copy();
        copy.checkRevocation = value;
        return copy;
    }

    /**
     * The password of an encrypted DOCX (as Word writes it, Agile Encryption): its signatures are read from the decrypted
     * package. Null for a package that is not encrypted; an encrypted one without it is refused.
     */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public DocxSignatureReadOptions withPassword(String value) {
        DocxSignatureReadOptions copy = copy();
        copy.password = value;
        return copy;
    }

    private DocxSignatureReadOptions copy() {
        try {
            return (DocxSignatureReadOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
