package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Port of PdfTimestampChecks (OF-E03): the PAdES B-T timestamp, with a stub time-stamp authority. */
class PdfTimestampTest {
    private static PdfSignatureOptions signature(UnaryOperator<byte[]> responder) throws Exception {
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(PdfWriterTest.resource("cert.der")));
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(PdfWriterTest.resource("key.der")));
        return new PdfSignatureOptions(certificate, key).withPades(true).withTimestamp(new PdfTimestampOptions().withResponder(responder));
    }

    private static PortableDocument document() {
        return new PortableDocument(new DocumentMetadata().withTitle("Timestamp"), new Section(new Paragraph(new TextRun("Content with a timestamp."))));
    }

    /** A granted response with a placeholder token, or a refusal. */
    private static byte[] response(boolean granted) {
        byte[] info = PdfDer.sequence(PdfDer.integer(granted ? 0 : 2));
        if (!granted) {
            return PdfDer.sequence(info);
        }
        byte[] token = PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.7.2"), PdfDer.concat(List.of("Stub-Token".getBytes(StandardCharsets.US_ASCII))));
        return PdfDer.sequence(info, token);
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        for (int index = 0; index + needle.length <= haystack.length; index++) {
            if (java.util.Arrays.equals(haystack, index, index + needle.length, needle, 0, needle.length)) {
                return index;
            }
        }
        return -1;
    }

    private static byte[] write(PdfSignatureOptions signature) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document(), buffer, PdfWriteOptions.DEFAULT.withSignature(signature));
        return buffer.toByteArray();
    }

    @Test
    void buildsTheRequest() throws Exception {
        byte[] value = new byte[256];
        new SecureRandom().nextBytes(value);
        byte[] request = PdfTimestamp.buildRequest(value, "1.2.3.4.1");
        assertEquals(0x30, request[0], "the request is a SEQUENCE");
        assertTrue(indexOf(request, MessageDigest.getInstance("SHA-256").digest(value)) > 0, "the request carries the hash of the signature value");
        assertTrue(indexOf(request, PdfDer.oid("1.2.3.4.1")) > 0, "the policy is part of the request");
    }

    @Test
    void embedsTheToken() throws Exception {
        List<byte[]> seen = new ArrayList<>();
        String latin = new String(write(signature(request -> {
            seen.add(request);
            return response(true);
        })), StandardCharsets.ISO_8859_1).toUpperCase(java.util.Locale.ROOT);
        assertEquals(1, seen.size(), "the authority is asked once");
        assertTrue(latin.contains("/SUBFILTER /ETSI.CADES.DETACHED") && latin.contains("/BYTERANGE"));
        assertTrue(latin.contains(HexFormat.of().withUpperCase().formatHex(PdfDer.oid("1.2.840.113549.1.9.16.2.14"))), "the timestamp attribute is embedded");
        assertTrue(latin.contains(HexFormat.of().withUpperCase().formatHex("Stub-Token".getBytes(StandardCharsets.US_ASCII))), "the token of the authority is embedded");
    }

    @Test
    void rejectsRefusedAndInvalidResponses() throws Exception {
        PdfSignatureOptions refused = signature(request -> response(false));
        assertThrows(DocumentValidationException.class, () -> write(refused));
        PdfSignatureOptions invalid = signature(request -> new byte[] {1, 2, 3});
        assertThrows(DocumentValidationException.class, () -> write(invalid));
        assertThrows(IllegalStateException.class, () -> new PdfTimestampOptions().request(new byte[0]), "a timestamp needs a transport");
    }
}
