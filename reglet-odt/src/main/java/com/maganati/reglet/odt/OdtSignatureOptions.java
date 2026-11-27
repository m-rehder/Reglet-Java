package com.maganati.reglet.odt;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Objects;

/**
 * The digital signature of an ODT package (OF-E05): an XML signature (XMLDSig, RSA/SHA-256) over every file of the
 * package, stored in {@code META-INF/documentsignatures.xml}. Java keeps the certificate and its private key apart
 * (C# {@code X509Certificate2} holds both).
 */
public final class OdtSignatureOptions implements Cloneable {
    private final X509Certificate certificate;
    private final PrivateKey privateKey;
    private List<X509Certificate> additionalCertificates = List.of();

    /**
     * Creates the options with the certificate of the signer and its RSA private key.
     *
     * @throws NullPointerException the certificate or the key is null
     */
    public OdtSignatureOptions(X509Certificate certificate, PrivateKey privateKey) {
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
    public OdtSignatureOptions withAdditionalCertificates(List<X509Certificate> value) {
        OdtSignatureOptions copy = copy();
        copy.additionalCertificates = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    private OdtSignatureOptions copy() {
        try {
            return (OdtSignatureOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
