package com.maganati.reglet.pdf;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Objects;

/**
 * The options of a digital signature (phase BJ, BJ02): the document is signed with the RSA private key of the signer;
 * the signature is a detached CMS SignedData (RFC 5652). With {@link #pades()} it follows the PAdES baseline B-B. Java
 * keeps the certificate and its private key apart (C# {@code X509Certificate2} holds both).
 */
public final class PdfSignatureOptions implements Cloneable {
    private static final int MAX_RESERVED_SIZE = 1024 * 1024;

    private final X509Certificate certificate;
    private final PrivateKey privateKey;
    private String name;
    private String reason;
    private String location;
    private int reservedSize = 8192;
    private List<X509Certificate> additionalCertificates = List.of();
    private boolean pades;
    private PdfValidationData longTermValidation;
    private PdfTimestampOptions timestamp;

    /** Creates the options with the certificate of the signer and its RSA private key. */
    public PdfSignatureOptions(X509Certificate certificate, PrivateKey privateKey) {
        this.certificate = Objects.requireNonNull(certificate, "certificate");
        this.privateKey = Objects.requireNonNull(privateKey, "privateKey");
    }

    /** The certificate of the signer. */
    public X509Certificate certificate() {
        return certificate;
    }

    /** The private key of the signer (it must be an RSA key). */
    public PrivateKey privateKey() {
        return privateKey;
    }

    /** The name of the signer. */
    public String name() {
        return name;
    }

    /** Returns a copy with {@link #name()} set. */
    public PdfSignatureOptions withName(String value) {
        PdfSignatureOptions copy = copy();
        copy.name = value;
        return copy;
    }

    /** The reason of the signature. */
    public String reason() {
        return reason;
    }

    /** Returns a copy with {@link #reason()} set. */
    public PdfSignatureOptions withReason(String value) {
        PdfSignatureOptions copy = copy();
        copy.reason = value;
        return copy;
    }

    /** The place of the signature. */
    public String location() {
        return location;
    }

    /** Returns a copy with {@link #location()} set. */
    public PdfSignatureOptions withLocation(String value) {
        PdfSignatureOptions copy = copy();
        copy.location = value;
        return copy;
    }

    /** The reserved size of the signature in bytes (default 8192, at most 1 MiB). */
    public int reservedSize() {
        return reservedSize;
    }

    /**
     * Returns a copy with {@link #reservedSize()} set.
     *
     * @throws IllegalArgumentException the size is not between 1 and 1 MiB
     */
    public PdfSignatureOptions withReservedSize(int value) {
        if (value <= 0 || value > MAX_RESERVED_SIZE) {
            throw new IllegalArgumentException("The reserved size must be between 1 and " + MAX_RESERVED_SIZE + ": " + value);
        }
        PdfSignatureOptions copy = copy();
        copy.reservedSize = value;
        return copy;
    }

    /** Further certificates of the chain that are embedded with the signature. */
    public List<X509Certificate> additionalCertificates() {
        return additionalCertificates;
    }

    /** Returns a copy with {@link #additionalCertificates()} set. */
    public PdfSignatureOptions withAdditionalCertificates(List<X509Certificate> value) {
        PdfSignatureOptions copy = copy();
        copy.additionalCertificates = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /** Whether the signature follows the PAdES baseline (ETSI EN 319 142-1, B-B). */
    public boolean pades() {
        return pades;
    }

    /** Returns a copy with {@link #pades()} set. */
    public PdfSignatureOptions withPades(boolean value) {
        PdfSignatureOptions copy = copy();
        copy.pades = value;
        return copy;
    }

    /** Optional validation material (OF-E03) for a B-LT signature; requires {@link #pades()}. */
    public PdfValidationData longTermValidation() {
        return longTermValidation;
    }

    /** Returns a copy with {@link #longTermValidation()} set. */
    public PdfSignatureOptions withLongTermValidation(PdfValidationData value) {
        PdfSignatureOptions copy = copy();
        copy.longTermValidation = value;
        return copy;
    }

    /** Optional time-stamp authority (OF-E03): a PAdES baseline B-T signature. */
    public PdfTimestampOptions timestamp() {
        return timestamp;
    }

    /** Returns a copy with {@link #timestamp()} set. */
    public PdfSignatureOptions withTimestamp(PdfTimestampOptions value) {
        PdfSignatureOptions copy = copy();
        copy.timestamp = value;
        return copy;
    }

    private PdfSignatureOptions copy() {
        try {
            return (PdfSignatureOptions) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
