package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PdfLongTermSignatureChecks: the DSS of PAdES B-LT and the document timestamp of B-LTA. */
class PdfLongTermSignatureTest {
    private static PortableDocument document() {
        return new PortableDocument(new DocumentMetadata().withTitle("Long term"), new Section(new Paragraph(new TextRun("Content with long-term validation."))));
    }

    private static PdfTimestampOptions authority() {
        byte[] token = PdfDer.sequence(PdfDer.oid("1.2.840.113549.1.7.2"), PdfDer.concat(List.of("LongTerm-Token".getBytes(StandardCharsets.US_ASCII))));
        return new PdfTimestampOptions().withResponder(request -> PdfDer.sequence(PdfDer.sequence(PdfDer.integer(0)), token));
    }

    private static byte[] write(PortableDocument document, PdfWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, options);
        return buffer.toByteArray();
    }

    private static byte[] sign(PdfSignatureOptions signature) throws IOException {
        return write(document(), PdfWriteOptions.DEFAULT.withSignature(signature));
    }

    private static PdfSignatureOptions pades(TestCertificates.Signer signer, PdfValidationData validation) {
        return new PdfSignatureOptions(signer.certificate(), signer.key()).withPades(true).withTimestamp(authority()).withLongTermValidation(validation);
    }

    private static String latin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static int count(String text, String value) {
        return text.split(Pattern.quote(value), -1).length - 1;
    }

    @Test
    void writesTheValidationStore() throws IOException {
        TestCertificates.Signer signer = TestCertificates.create("Long-term signer");
        TestCertificates.Signer authority = TestCertificates.create("Long-term CA");
        String text = latin(sign(pades(signer, new PdfValidationData().withCertificates(List.of(signer.certificate(), authority.certificate()))
                .withOcspResponses(List.of(new byte[] {0x30, 0x03, 0x0A, 0x01, 0x00})).withCrls(List.of(new byte[] {0x30, 0x03, 0x0A, 0x01, 0x01})))));
        for (String expected : List.of("/Type /DSS", "/VRI", "/OCSPs", "/CRLs", "/Cert [", "/Prev ")) {
            assertTrue(text.contains(expected), expected);
        }
        assertEquals(2, count(text, "%%EOF"), "the store is a second revision");
        assertEquals(0, count(text, "/Type /EmbeddedFile"));
        assertTrue(count(text, "stream\n") >= 2);
    }

    @Test
    void keysTheVriByTheSignature() throws IOException, NoSuchAlgorithmException {
        TestCertificates.Signer signer = TestCertificates.create("VRI Signer");
        String text = latin(sign(pades(signer, new PdfValidationData().withCertificates(List.of(signer.certificate(), TestCertificates.create("VRI CA").certificate())))));
        Matcher contents = Pattern.compile("/Contents <([0-9A-Fa-f]+)>").matcher(text);
        assertTrue(contents.find());
        byte[] padded = HexFormat.of().parseHex(contents.group(1));
        int count = padded[1] & 0x7F;
        long length = (padded[1] & 0x80) == 0 ? 2 + padded[1] : 2 + count + new java.math.BigInteger(1, Arrays.copyOfRange(padded, 2, 2 + count)).longValue();
        assertTrue(length > 0 && length < padded.length, "the length of the CMS is readable");
        String key = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-1").digest(Arrays.copyOf(padded, (int) length)));
        assertTrue(text.contains("/" + key), "the VRI key is the SHA-1 of the signature contents: " + key);
    }

    @Test
    void keepsTheSignedRevision() throws IOException {
        TestCertificates.Signer signer = TestCertificates.create("Keep Signer");
        TestCertificates.Signer authority = TestCertificates.create("Keep CA");
        // The signature carries the clock's second (/M); a pair signed across a second boundary is signed again.
        byte[] signed = null;
        byte[] withStore = null;
        boolean same = false;
        for (int attempt = 0; attempt < 3 && !same; attempt++) {
            signed = sign(pades(signer, null));
            withStore = sign(pades(signer, new PdfValidationData().withCertificates(List.of(signer.certificate(), authority.certificate()))));
            int end = latin(signed).indexOf("%%EOF") + "%%EOF".length();
            same = Arrays.equals(Arrays.copyOf(withStore, end), Arrays.copyOf(signed, end));
        }
        assertTrue(same, "the signed revision is not changed by the update");
        assertFalse(new PdfDocumentReader().read(new ByteArrayInputStream(withStore)).document().sections().isEmpty());
        ByteArrayOutputStream extracted = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(withStore), 1, 1, extracted);
        assertTrue(extracted.size() > 0);

        // The copies break the signature: it is left out (with the DSS), not kept for viewers to report as tampered with (.NET ceba156).
        ByteArrayOutputStream merged = new ByteArrayOutputStream();
        PdfPageOperations.merge(List.of(new ByteArrayInputStream(withStore), new ByteArrayInputStream(withStore)), merged);
        ByteArrayOutputStream rewritten = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(withStore), rewritten);
        for (ByteArrayOutputStream copy : List.of(extracted, merged, rewritten)) {
            byte[] bytes = copy.toByteArray();
            assertEquals(0, PdfSignatureReader.read(bytes).size(), "no broken signature is left");
            assertFalse(new String(bytes, StandardCharsets.ISO_8859_1).contains("/DSS"), "no DSS is left");
            assertFalse(new PdfDocumentReader().read(new ByteArrayInputStream(bytes)).document().sections().isEmpty(), "the copy is readable");
        }
    }

    @Test
    void requiresPades() {
        TestCertificates.Signer signer = TestCertificates.create("No Pades");
        assertThrows(IllegalArgumentException.class, () -> sign(new PdfSignatureOptions(signer.certificate(), signer.key())
                .withLongTermValidation(new PdfValidationData().withCertificates(List.of(signer.certificate())))));
    }

    @Test
    void appendsADocumentTimestamp() throws IOException {
        TestCertificates.Signer signer = TestCertificates.create("Timestamp Signer");
        byte[] signed = sign(new PdfSignatureOptions(signer.certificate(), signer.key()).withPades(true));
        assertEquals(1, count(latin(signed), "%%EOF"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfDocumentTimestamp.add(new ByteArrayInputStream(signed), output, authority());
        byte[] stamped = output.toByteArray();
        String text = latin(stamped);
        for (String expected : List.of("/Type /DocTimeStamp", "/SubFilter /ETSI.RFC3161", "/ByteRange", "/AcroForm", "(Timestamp1)")) {
            assertTrue(text.contains(expected), expected);
        }
        assertEquals(2, count(text, "%%EOF"));
        assertTrue(text.toUpperCase().contains(HexFormat.of().withUpperCase().formatHex("LongTerm-Token".getBytes(StandardCharsets.US_ASCII))), "the token is embedded");
        Matcher range = Pattern.compile("/ByteRange \\[0 (\\d+) (\\d+) (\\d+)\\]").matcher(text.substring(text.indexOf("/Type /DocTimeStamp")));
        assertTrue(range.find());
        long first = Long.parseLong(range.group(1));
        long second = Long.parseLong(range.group(2));
        long third = Long.parseLong(range.group(3));
        assertTrue(first < second);
        assertEquals(stamped.length, second + third, "the byte range ends at the file end");
        assertFalse(new PdfDocumentReader().read(new ByteArrayInputStream(stamped)).document().sections().isEmpty());
    }

    @Test
    void rejectsAnEncryptedFile() throws IOException {
        byte[] encrypted = write(document(), PdfWriteOptions.DEFAULT.withEncryption(new PdfEncryptionOptions().withUserPassword("secret")));
        assertThrows(DocumentValidationException.class, () -> PdfDocumentTimestamp.add(new ByteArrayInputStream(encrypted), new ByteArrayOutputStream(), authority()));
    }
}
