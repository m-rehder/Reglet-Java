package com.maganati.reglet.docx;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Objects;

/**
 * The digital signature of a DOCX package (OF-E02): an OPC signature part with an XML signature (XMLDSig) over the
 * parts of the package. Java keeps the certificate and its private key apart (C# {@code X509Certificate2} holds both).
 */
public final class DocxSignatureOptions implements Cloneable {
    private final X509Certificate certificate;
    private final PrivateKey privateKey;
    private List<X509Certificate> additionalCertificates = List.of();
    private List<String> parts;

    /**
     * Creates the options with the certificate of the signer and its RSA private key.
     *
     * @throws NullPointerException the certificate or the key is null
     */
    public DocxSignatureOptions(X509Certificate certificate, PrivateKey privateKey) {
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

    /** Further certificates of the chain that are embedded in the signature. */
    public List<X509Certificate> additionalCertificates() {
        return additionalCertificates;
    }

    /** Returns a copy with {@link #additionalCertificates()} set. */
    public DocxSignatureOptions withAdditionalCertificates(List<X509Certificate> value) {
        DocxSignatureOptions copy = copy();
        copy.additionalCertificates = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /**
     * The parts to sign; null signs every part of the package except the signature parts. A part name is written with a
     * leading slash ({@code /word/document.xml}).
     */
    public List<String> parts() {
        return parts;
    }

    /** Returns a copy with {@link #parts()} set. */
    public DocxSignatureOptions withParts(List<String> value) {
        DocxSignatureOptions copy = copy();
        copy.parts = value == null ? null : List.copyOf(value);
        return copy;
    }

    private DocxSignatureOptions copy() {
        try {
            return (DocxSignatureOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
