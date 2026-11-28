package com.maganati.reglet.pdf;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * The validation material for a PAdES baseline B-LT signature (OF-E03): certificates, OCSP responses and CRLs, written as
 * a document security store in an incremental update.
 */
public final class PdfValidationData implements Cloneable {
    private List<X509Certificate> certificates = List.of();
    private List<byte[]> ocspResponses = List.of();
    private List<byte[]> crls = List.of();

    /** Creates empty validation data. */
    public PdfValidationData() {}

    /** The certificates of the chain (including the signer's). */
    public List<X509Certificate> certificates() {
        return certificates;
    }

    /** Returns a copy with {@link #certificates()} set. */
    public PdfValidationData withCertificates(List<X509Certificate> value) {
        PdfValidationData copy = copy();
        copy.certificates = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /** The DER-encoded OCSP responses for the signer's certificate. */
    public List<byte[]> ocspResponses() {
        return ocspResponses;
    }

    /** Returns a copy with {@link #ocspResponses()} set. */
    public PdfValidationData withOcspResponses(List<byte[]> value) {
        PdfValidationData copy = copy();
        copy.ocspResponses = value == null ? List.of() : value.stream().map(byte[]::clone).toList();
        return copy;
    }

    /** The DER-encoded certificate revocation lists. */
    public List<byte[]> crls() {
        return crls;
    }

    /** Returns a copy with {@link #crls()} set. */
    public PdfValidationData withCrls(List<byte[]> value) {
        PdfValidationData copy = copy();
        copy.crls = value == null ? List.of() : value.stream().map(byte[]::clone).toList();
        return copy;
    }

    /** Whether the data holds anything at all. */
    boolean isEmpty() {
        return certificates.isEmpty() && ocspResponses.isEmpty() && crls.isEmpty();
    }

    private PdfValidationData copy() {
        try {
            return (PdfValidationData) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
