package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.format.DateTimeFormatter;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Signatures, timestamps and encryption across .NET (tools/port/dotnet-ref/pdf/crypto.cs.example). */
class PdfCryptoTest {
    private static final String TST_INFO_OID = "1.2.840.113549.1.9.16.1.4";
    private static X509Certificate certificate;
    private static PrivateKey key;

    private static void loadKey() throws IOException, GeneralSecurityException {
        certificate = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(PdfWriterTest.resource("cert.der")));
        key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(PdfWriterTest.resource("key.der")));
    }

    /** A test time-stamp authority like the one in crypto.cs.example: the request's imprint at 2026-11-28T12:00Z, signed with the test key. */
    static byte[] respond(byte[] request) {
        try {
            List<DerNode> imprint = DerNode.parse(request, 0, request.length).children().get(1).children();
            byte[] tstInfo = PdfDer.sequence(PdfDer.integer(1), PdfDer.oid("1.2.3.4"), PdfDer.sequence(imprint.get(0).raw(), imprint.get(1).raw()), PdfDer.integer(7),
                    PdfDer.tlv(0x18, "20261128120000Z".getBytes(StandardCharsets.US_ASCII)));
            byte[] attributes = PdfDer.concat(List.of(
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.3"), PdfDer.setOf(List.of(PdfDer.oid(TST_INFO_OID)))),
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.9.4"), PdfDer.setOf(List.of(PdfDer.octetString(MessageDigest.getInstance("SHA-256").digest(tstInfo)))))));
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(key);
            rsa.update(PdfDer.tlv(0x31, attributes));
            byte[] sha256 = PdfDer.sequence(PdfDer.oid(PdfCms.SHA256_OID), PdfDer.nullValue());
            DerNode tbs = DerNode.parse(certificate.getEncoded(), 0, certificate.getEncoded().length).children().get(0);
            List<DerNode> fields = tbs.children();
            int offset = fields.get(0).tag() == 0xA0 ? 1 : 0;
            byte[] issuerAndSerial = PdfDer.sequence(fields.get(offset + 2).raw(), fields.get(offset).raw());
            byte[] signer = PdfDer.sequence(PdfDer.integer(1), issuerAndSerial, sha256, PdfDer.context(0, true, attributes),
                    PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.1.11"), PdfDer.nullValue()), PdfDer.octetString(rsa.sign()));
            byte[] signedData = PdfDer.sequence(PdfDer.integer(3), PdfDer.setOf(List.of(sha256)),
                    PdfDer.sequence(PdfDer.oid(TST_INFO_OID), PdfDer.context(0, true, PdfDer.octetString(tstInfo))), PdfDer.context(0, true, certificate.getEncoded()),
                    PdfDer.setOf(List.of(signer)));
            byte[] token = PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.7.2"), PdfDer.context(0, true, signedData));
            return PdfDer.sequence(PdfDer.sequence(PdfDer.integer(0)), token);
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String bool(Boolean value) {
        return value == null ? "" : value ? "True" : "False";
    }

    static String print(String name, byte[] pdf) throws IOException {
        StringBuilder text = new StringBuilder();
        for (PdfSignatureInfo s : PdfSignatureReader.read(pdf, PdfSignatureReadOptions.DEFAULT.withTrustedRoots(List.of(certificate)))) {
            text.append(name).append(" field=").append(s.fieldName()).append(" sub=").append(s.subFilter()).append(" ts=").append(bool(s.isDocumentTimestamp()))
                    .append(" valid=").append(bool(s.isValid())).append(" trusted=").append(bool(s.isTrusted())).append(" whole=").append(bool(s.coversWholeFile()))
                    .append(" name=").append(s.signerName() == null ? "" : s.signerName()).append(" reason=").append(s.reason() == null ? "" : s.reason())
                    .append(" time=").append(s.timestampTime() == null ? "" : PdfAWriter.roundTrip(s.timestampTime())).append(" problems=")
                    .append(String.join(" | ", s.problems())).append(" chain=").append(String.join(" | ", s.chainProblems())).append('\n');
        }
        return text.toString();
    }

    private static byte[] write(PdfWriteOptions options) throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle("Signiert"), List.of(new Section(List.of(new Paragraph(new TextRun("Signiertes Dokument"))))));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, output, options);
        return output.toByteArray();
    }

    @Test
    void readsDotNetSignatures() throws Exception {
        loadKey();
        StringBuilder text = new StringBuilder();
        for (String name : List.of("signed-net.pdf", "signed-pades-net.pdf", "timestamp-net.pdf")) {
            text.append(print(name, PdfWriterTest.resource(name)));
        }
        assertEquals(new String(PdfWriterTest.resource("crypto.net.txt"), StandardCharsets.UTF_8), text.toString());
        assertEquals("Signiertes Dokument", new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(PdfWriterTest.resource("enc-net.pdf")),
                PdfReadOptions.DEFAULT.withPassword("geheim")).get(0).strip());
    }

    @Test
    void writesSignaturesDotNetAccepts() throws Exception {
        loadKey();
        PdfSignatureOptions signature = new PdfSignatureOptions(certificate, key).withName("Maik").withReason("Test").withLocation("Berlin");
        byte[] signed = write(PdfWriteOptions.DEFAULT.withSignature(signature));
        byte[] pades = write(PdfWriteOptions.DEFAULT.withSignature(new PdfSignatureOptions(certificate, key).withName("Maik").withPades(true)
                .withTimestamp(new PdfTimestampOptions().withResponder(PdfCryptoTest::respond))
                .withLongTermValidation(new PdfValidationData().withCertificates(List.of(certificate)))));
        ByteArrayOutputStream stamped = new ByteArrayOutputStream();
        PdfDocumentTimestamp.add(new ByteArrayInputStream(pades), stamped, new PdfTimestampOptions().withResponder(PdfCryptoTest::respond));
        // The Java files must read exactly like the .NET ones (only the names differ).
        String own = print("signed-net.pdf", signed) + print("signed-pades-net.pdf", pades) + print("timestamp-net.pdf", stamped.toByteArray());
        assertEquals(new String(PdfWriterTest.resource("crypto.net.txt"), StandardCharsets.UTF_8), own);
        Files.write(Path.of("target", "signed-java.pdf"), signed);
        Files.write(Path.of("target", "signed-pades-java.pdf"), pades);
        Files.write(Path.of("target", "timestamp-java.pdf"), stamped.toByteArray());
        Files.write(Path.of("target", "enc-java.pdf"), write(PdfWriteOptions.DEFAULT.withEncryption(new PdfEncryptionOptions().withUserPassword("geheim"))));

        // One changed byte inside the signed range breaks the signature.
        byte[] tampered = signed.clone();
        int at = new String(tampered, StandardCharsets.ISO_8859_1).indexOf("/Title");
        tampered[at + 1] = 'X';
        PdfSignatureInfo broken = PdfSignatureReader.read(tampered).get(0);
        assertTrue(!broken.isValid() && broken.problems().contains("PDF signature: the document was changed after signing (the digest does not match the signed bytes)."),
                broken.problems().toString());
        assertTrue(PdfSignatureReader.read(PdfWriterTest.resource("pdf-sample.net.pdf")).isEmpty());
        assertEquals(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(PdfSignatureReader.parseDate("D:20261128120000+01'30'")), "2026-11-28T12:00:00+01:30");
    }
}
