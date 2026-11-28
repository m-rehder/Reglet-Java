package com.maganati.reglet.pdf;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.List;

/** C#'s CertificateRequest.CreateSelfSigned: a self-signed RSA CA certificate built with PdfDer (the JDK has no public builder). */
final class TestCertificates {
    record Signer(X509Certificate certificate, PrivateKey key) {}

    private static final byte[] SHA256_RSA = PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.1.11"), PdfDer.nullValue());
    private static long serial = System.nanoTime();

    private TestCertificates() {}

    static Signer create(String commonName, Instant notBefore, Instant notAfter) {
        return create(commonName, notBefore, notAfter, null);
    }

    /** A certificate issued by {@code issuer} (null: self-signed, a CA). */
    static Signer create(String commonName, Instant notBefore, Instant notAfter, Signer issuer) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            byte[] name = PdfDer.sequence(PdfDer.setOf(List.of(PdfDer.sequence(PdfDer.oid("2.5.4.3"), PdfDer.utf8String(commonName)))));
            byte[] keyId = MessageDigest.getInstance("SHA-1").digest(pair.getPublic().getEncoded());
            byte[] extensions = PdfDer.sequence(
                    PdfDer.sequence(PdfDer.oid("2.5.29.19"), PdfDer.tlv(0x01, new byte[] {(byte) 0xFF}), PdfDer.octetString(PdfDer.sequence(PdfDer.tlv(0x01, new byte[] {(byte) 0xFF})))),
                    PdfDer.sequence(PdfDer.oid("2.5.29.14"), PdfDer.octetString(PdfDer.octetString(keyId))));
            byte[] issuerName = issuer == null ? name : issuer.certificate().getSubjectX500Principal().getEncoded();
            byte[] tbs = PdfDer.sequence(PdfDer.context(0, true, PdfDer.integer(2)), PdfDer.tlv(0x02, BigInteger.valueOf(serial++).toByteArray()), SHA256_RSA, issuerName,
                    PdfDer.sequence(PdfDer.utcTime(notBefore), PdfDer.utcTime(notAfter)), name, pair.getPublic().getEncoded(), PdfDer.context(3, true, extensions));
            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(issuer == null ? pair.getPrivate() : issuer.key());
            signature.update(tbs);
            byte[] bits = signature.sign();
            byte[] bitString = new byte[bits.length + 1];
            System.arraycopy(bits, 0, bitString, 1, bits.length);
            byte[] der = PdfDer.sequence(tbs, SHA256_RSA, PdfDer.tlv(0x03, bitString));
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
            return new Signer(certificate, pair.getPrivate());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** Valid from yesterday for 30 days. */
    static Signer create(String commonName) {
        Instant now = Instant.now();
        return create(commonName, now.minusSeconds(86_400), now.plusSeconds(30L * 86_400));
    }
}
