package com.maganati.reglet.examples;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * A self-signed certificate for the signature example. A real signature uses a certificate from a trusted authority,
 * loaded from a PKCS#12 file with {@code KeyStore.getInstance("PKCS12")}; the JDK has no public API to create one, so
 * this class writes the few DER structures of an X.509 certificate itself.
 *
 * @param certificate the certificate
 * @param privateKey its private key
 */
public record DemoCertificate(X509Certificate certificate, PrivateKey privateKey) {
    private static final byte[] SHA256_WITH_RSA = sequence(oid(1, 2, 840, 113549, 1, 1, 11), new byte[] {0x05, 0x00});

    /** An RSA certificate for {@code CN=Reglet example}, valid from yesterday for one year, for digital signatures. */
    public static DemoCertificate create() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair pair = generator.generateKeyPair();
            byte[] name = sequence(set(sequence(oid(2, 5, 4, 3), tlv(0x0C, "Reglet example".getBytes(StandardCharsets.UTF_8)))));
            Instant now = Instant.now();
            byte[] validity = sequence(utcTime(now.minus(1, ChronoUnit.DAYS)), utcTime(now.plus(365, ChronoUnit.DAYS)));
            // Key usage (critical): digitalSignature and nonRepudiation.
            byte[] keyUsage = sequence(oid(2, 5, 29, 15), new byte[] {0x01, 0x01, (byte) 0xFF}, tlv(0x04, new byte[] {0x03, 0x02, 0x06, (byte) 0xC0}));
            byte[] serial = tlv(0x02, new BigInteger(63, new SecureRandom()).add(BigInteger.ONE).toByteArray());
            byte[] toBeSigned = sequence(tlv(0xA0, tlv(0x02, new byte[] {2})), serial, SHA256_WITH_RSA, name, validity, name,
                pair.getPublic().getEncoded(), tlv(0xA3, sequence(keyUsage)));

            Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(pair.getPrivate());
            signature.update(toBeSigned);
            byte[] signed = signature.sign();
            byte[] bits = new byte[signed.length + 1]; // a BIT STRING starts with the number of unused bits
            System.arraycopy(signed, 0, bits, 1, signed.length);
            byte[] der = sequence(toBeSigned, SHA256_WITH_RSA, tlv(0x03, bits));
            X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(der));
            return new DemoCertificate(certificate, pair.getPrivate());
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static byte[] tlv(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 0x80) {
            out.write(length);
        } else {
            int bytes = length > 0xFFFF ? 3 : length > 0xFF ? 2 : 1;
            out.write(0x80 | bytes);
            for (int shift = (bytes - 1) * 8; shift >= 0; shift -= 8) {
                out.write(length >> shift);
            }
        }
        out.writeBytes(content);
        return out.toByteArray();
    }

    private static byte[] sequence(byte[]... items) {
        return tlv(0x30, concat(items));
    }

    private static byte[] set(byte[]... items) {
        return tlv(0x31, concat(items));
    }

    private static byte[] concat(byte[]... items) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] item : items) {
            out.writeBytes(item);
        }
        return out.toByteArray();
    }

    private static byte[] oid(int... arcs) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(arcs[0] * 40 + arcs[1]);
        for (int index = 2; index < arcs.length; index++) {
            int arc = arcs[index];
            int groups = 1;
            for (int rest = arc >> 7; rest > 0; rest >>= 7) {
                groups++;
            }
            for (int group = groups - 1; group >= 0; group--) {
                out.write((arc >> (group * 7)) & 0x7F | (group > 0 ? 0x80 : 0));
            }
        }
        return tlv(0x06, out.toByteArray());
    }

    private static byte[] utcTime(Instant instant) {
        String text = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC).format(instant);
        return tlv(0x17, text.getBytes(StandardCharsets.US_ASCII));
    }
}
