package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfCrypto;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Builds a detached CMS SignedData (RFC 5652): signed attributes with content type, signing time and message digest,
 * signature RSA with SHA-256 (PKCS#1 v1.5).
 */
final class PdfCms {
    private static final String SIGNED_DATA_OID = "1.2.840.113549.1.7.2";
    private static final String DATA_OID = "1.2.840.113549.1.7.1";
    static final String SHA256_OID = "2.16.840.1.101.3.4.2.1";
    private static final String RSA_OID = "1.2.840.113549.1.1.1";
    private static final String CONTENT_TYPE_OID = "1.2.840.113549.1.9.3";
    private static final String SIGNING_TIME_OID = "1.2.840.113549.1.9.5";
    private static final String MESSAGE_DIGEST_OID = "1.2.840.113549.1.9.4";
    private static final String SIGNING_CERTIFICATE_V2_OID = "1.2.840.113549.1.9.16.2.47";

    private PdfCms() {}

    /**
     * Signs the content and returns the DER of the ContentInfo with the SignedData. With {@code pades} the signed
     * attributes carry the "signing certificate v2" (RFC 5035) and no signing time; with a timestamp its token over the
     * signature value is embedded as an unsigned attribute (B-T).
     */
    static byte[] signDetached(byte[] content, X509Certificate certificate, PrivateKey privateKey, Instant signingTime, boolean pades,
            List<X509Certificate> additionalCertificates, PdfTimestampOptions timestamp) {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(certificate, "certificate");
        if (privateKey == null || !"RSA".equalsIgnoreCase(privateKey.getAlgorithm())) {
            throw new IllegalStateException("The certificate has no RSA private key for the signature.");
        }
        byte[] digest = PdfCrypto.sha256(content);
        byte[] contentTypeAttribute = PdfDer.sequence(PdfDer.oid(CONTENT_TYPE_OID), PdfDer.setOf(List.of(PdfDer.oid(DATA_OID))));
        byte[] signingTimeAttribute = PdfDer.sequence(PdfDer.oid(SIGNING_TIME_OID), PdfDer.setOf(List.of(PdfDer.utcTime(signingTime))));
        byte[] messageDigestAttribute = PdfDer.sequence(PdfDer.oid(MESSAGE_DIGEST_OID), PdfDer.setOf(List.of(PdfDer.octetString(digest))));
        // PAdES (ETSI EN 319 142-1, 5.2.1): no signing-time attribute; the claimed time is /M of the signature dictionary.
        List<byte[]> attributes = new ArrayList<>(pades ? List.of(contentTypeAttribute, messageDigestAttribute)
                : List.of(contentTypeAttribute, signingTimeAttribute, messageDigestAttribute));
        if (pades) {
            attributes.add(signingCertificateV2Attribute(certificate));
        }
        // The signature is computed over the DER of the attributes as a SET OF (tag 0x31).
        byte[] signedAttributes = PdfDer.setOf(attributes);
        byte[] signature;
        try {
            Signature signer = Signature.getInstance("SHA256withRSA");
            signer.initSign(privateKey);
            signer.update(signedAttributes);
            signature = signer.sign();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("The signature could not be computed: " + exception.getMessage(), exception);
        }
        byte[] issuerAndSerial = PdfDer.sequence(certificate.getIssuerX500Principal().getEncoded(), serialInteger(certificate));

        // OF-E03: the timestamp token covers the signature value and becomes an unsigned attribute.
        List<byte[]> unsignedAttributes = new ArrayList<>();
        if (timestamp != null) {
            byte[] request = PdfTimestamp.buildRequest(signature, timestamp.policy());
            unsignedAttributes.add(PdfTimestamp.timestampAttribute(PdfTimestamp.readToken(timestamp.request(request))));
        }
        List<byte[]> signerElements = new ArrayList<>(List.of(PdfDer.integer(1), issuerAndSerial, PdfDer.sequence(PdfDer.oid(SHA256_OID), PdfDer.nullValue()),
                PdfDer.context(0, true, PdfDer.contentOf(signedAttributes)), PdfDer.sequence(PdfDer.oid(RSA_OID), PdfDer.nullValue()),
                PdfDer.octetString(signature)));
        if (!unsignedAttributes.isEmpty()) {
            signerElements.add(PdfDer.context(1, true, PdfDer.concat(unsignedAttributes)));
        }
        byte[] signerInfo = PdfDer.sequence(signerElements.toArray(byte[][]::new));

        List<byte[]> certificates = new ArrayList<>();
        certificates.add(encoded(certificate));
        if (additionalCertificates != null) {
            additionalCertificates.forEach(extra -> certificates.add(encoded(extra)));
        }
        byte[] signedData = PdfDer.sequence(PdfDer.integer(1), PdfDer.setOf(List.of(PdfDer.sequence(PdfDer.oid(SHA256_OID), PdfDer.nullValue()))),
                // Detached: the encapsulated content carries only the type.
                PdfDer.sequence(PdfDer.oid(DATA_OID)),
                // The certificates: the signer and the chain, so a validator can build the path.
                PdfDer.context(0, true, PdfDer.concat(certificates)), PdfDer.setOf(List.of(signerInfo)));
        return PdfDer.sequence(PdfDer.oid(SIGNED_DATA_OID), PdfDer.context(0, true, signedData));
    }

    static byte[] encoded(X509Certificate certificate) {
        try {
            return certificate.getEncoded();
        } catch (CertificateEncodingException exception) {
            throw new IllegalStateException("The certificate cannot be encoded.", exception);
        }
    }

    /** The "signing certificate v2" attribute (RFC 5035) with the hash of the certificate. */
    private static byte[] signingCertificateV2Attribute(X509Certificate certificate) {
        byte[] certId = PdfDer.sequence(PdfDer.sequence(PdfDer.oid(SHA256_OID)), PdfDer.octetString(PdfCrypto.sha256(encoded(certificate))));
        byte[] signingCertificate = PdfDer.sequence(PdfDer.sequence(certId));
        return PdfDer.sequence(PdfDer.oid(SIGNING_CERTIFICATE_V2_OID), PdfDer.setOf(List.of(signingCertificate)));
    }

    private static byte[] serialInteger(X509Certificate certificate) {
        BigInteger serial = certificate.getSerialNumber();
        if (serial.signum() < 0) {
            throw new IllegalStateException("A negative serial number cannot be signed.");
        }
        return PdfDer.tlv(0x02, serial.toByteArray());
    }
}
