package com.maganati.reglet.pdf;

import java.security.cert.X509Certificate;
import java.util.List;

/** The settings for reading the signatures of a PDF. */
public final class PdfSignatureReadOptions implements Cloneable {
    /** Default options: signatures are verified, the certificate chain is not evaluated. */
    public static final PdfSignatureReadOptions DEFAULT = new PdfSignatureReadOptions();

    private String password;
    private List<X509Certificate> trustedRoots = List.of();
    private boolean checkRevocation;

    /** Creates options with default values. */
    public PdfSignatureReadOptions() {}

    /** The password of an encrypted PDF. */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public PdfSignatureReadOptions withPassword(String value) {
        PdfSignatureReadOptions copy = copy();
        copy.password = value;
        return copy;
    }

    /** The trusted roots; without them a certificate is not judged trusted ({@link PdfSignatureInfo#isTrusted()} is null). */
    public List<X509Certificate> trustedRoots() {
        return trustedRoots;
    }

    /** Returns a copy with {@link #trustedRoots()} set. */
    public PdfSignatureReadOptions withTrustedRoots(List<X509Certificate> value) {
        PdfSignatureReadOptions copy = copy();
        copy.trustedRoots = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /** Whether the chain check asks for revocation online (C# {@code X509RevocationMode.Online}); off by default. */
    public boolean checkRevocation() {
        return checkRevocation;
    }

    /** Returns a copy with {@link #checkRevocation()} set. */
    public PdfSignatureReadOptions withCheckRevocation(boolean value) {
        PdfSignatureReadOptions copy = copy();
        copy.checkRevocation = value;
        return copy;
    }

    private PdfSignatureReadOptions copy() {
        try {
            return (PdfSignatureReadOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
