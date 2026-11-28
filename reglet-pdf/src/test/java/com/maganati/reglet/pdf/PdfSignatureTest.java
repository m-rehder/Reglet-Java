package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PdfSignatureChecks: the structure of a signed PDF and its CMS, checked by hand. */
class PdfSignatureTest {
    private static PortableDocument document(String text) {
        return new PortableDocument(new DocumentMetadata().withTitle("Signed"), new Section(new Paragraph(new TextRun(text))));
    }

    private static byte[] write(PortableDocument document, PdfWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, options);
        return buffer.toByteArray();
    }

    private static String latin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static long[] byteRange(String text) {
        int open = text.indexOf('[', text.indexOf("/ByteRange"));
        return Arrays.stream(text.substring(open + 1, text.indexOf(']', open)).trim().split(" +")).mapToLong(Long::parseLong).toArray();
    }

    private static String contents(String text) {
        Matcher match = Pattern.compile("/Contents *<([0-9A-Fa-f]*)>").matcher(text);
        assertTrue(match.find(), "the signature value is written");
        return match.group(1);
    }

    private static byte[] signedData(byte[] bytes, long[] range) {
        byte[] signed = new byte[(int) (range[1] + bytes.length - range[2])];
        System.arraycopy(bytes, 0, signed, 0, (int) range[1]);
        System.arraycopy(bytes, (int) range[2], signed, (int) range[1], (int) (bytes.length - range[2]));
        return signed;
    }

    /** A DER node: the tag, its content and the whole encoding. */
    private record Tlv(int tag, byte[] value, byte[] raw) {}

    private static Tlv read(byte[] data, int[] index) {
        int start = index[0];
        int tag = data[index[0]++] & 0xFF;
        int first = data[index[0]++] & 0xFF;
        int length = first;
        if (first >= 0x80) {
            length = 0;
            for (int count = first & 0x7F; count > 0; count--) {
                length = (length << 8) | (data[index[0]++] & 0xFF);
            }
        }
        byte[] value = Arrays.copyOfRange(data, index[0], index[0] + length);
        index[0] += length;
        return new Tlv(tag, value, Arrays.copyOfRange(data, start, index[0]));
    }

    /** The children of the first SignerInfo. */
    private static Tlv[] signerInfo(byte[] cms) {
        Tlv contentInfo = read(cms, new int[1]);
        int[] inner = new int[1];
        read(contentInfo.value(), inner);
        Tlv holder = read(contentInfo.value(), inner);
        Tlv data = read(holder.value(), new int[1]);
        int[] position = new int[1];
        for (int skip = 0; skip < 4; skip++) {
            read(data.value(), position);
        }
        Tlv info = read(read(data.value(), position).value(), new int[1]);
        int[] at = new int[1];
        Tlv[] children = new Tlv[6];
        for (int index = 0; index < 6; index++) {
            children[index] = read(info.value(), at);
        }
        return children;
    }

    private static String oid(byte[] content) {
        StringBuilder text = new StringBuilder().append((content[0] & 0xFF) / 40).append('.').append((content[0] & 0xFF) % 40);
        long value = 0;
        for (int index = 1; index < content.length; index++) {
            value = (value << 7) | (content[index] & 0x7F);
            if ((content[index] & 0x80) == 0) {
                text.append('.').append(value);
                value = 0;
            }
        }
        return text.toString();
    }

    private static Map<String, byte[]> attributes(byte[] content) {
        Map<String, byte[]> result = new HashMap<>();
        int[] index = new int[1];
        while (index[0] < content.length) {
            Tlv attribute = read(content, index);
            int[] position = new int[1];
            Tlv id = read(attribute.value(), position);
            Tlv values = read(attribute.value(), position);
            result.put(oid(id.value()), read(values.value(), new int[1]).value());
        }
        return result;
    }

    private static void verifyCms(byte[] cms, byte[] signed, X509Certificate certificate) throws GeneralSecurityException {
        Tlv[] info = signerInfo(cms);
        byte[] signedAttributes = info[3].raw().clone();
        signedAttributes[0] = 0x31; // signed as a SET OF: the tag of the implicit [0] is replaced
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(signed), attributes(info[3].value()).get("1.2.840.113549.1.9.4"), "the message digest matches");
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initVerify(certificate.getPublicKey());
        rsa.update(signedAttributes);
        assertTrue(rsa.verify(info[5].value()), "the signature verifies with the public key");
    }

    private static void requireXrefPointsAtObjects(String text) {
        String[] lines = text.substring(text.lastIndexOf("\nxref\n") + 6).split("\n");
        int count = Integer.parseInt(lines[0].split(" ")[1]);
        for (int number = 1; number < count; number++) {
            String entry = lines[number + 1];
            if (entry.charAt(17) == 'n') {
                int offset = Integer.parseInt(entry.substring(0, 10));
                assertTrue(text.startsWith(number + " 0 obj", offset), "xref entry " + number + " points at its object");
            }
        }
    }

    @Test
    void signsDocument() throws Exception {
        TestCertificates.Signer signer = TestCertificates.create("Reglet Test");
        byte[] bytes = write(document("The content of the signed document."), PdfWriteOptions.DEFAULT.withSignature(
                new PdfSignatureOptions(signer.certificate(), signer.key()).withName("Tester").withReason("Automated test")));
        String text = latin(bytes);
        assertTrue(text.contains("/ByteRange") && text.contains("/Contents") && text.contains("Adobe.PPKLite") && text.contains("/Prop_Build <</App <</Name /Reglet"));
        long[] range = byteRange(text);
        assertTrue(range.length == 4 && range[0] == 0 && range[3] + range[2] == bytes.length);
        assertTrue(bytes[(int) range[1]] == '<' && bytes[(int) range[2] - 1] == '>', "the gap is the whole hex string including < and >");
        assertTrue(text.contains("/SigFlags 3"));
        requireXrefPointsAtObjects(text);
        Matcher field = Pattern.compile("/Fields \\[(\\d+ 0 R) ?\\]").matcher(text);
        assertTrue(field.find() && Pattern.compile("/Annots \\[[^\\]]*\\b" + field.group(1)).matcher(text).find(), "the widget is in the Annots of the first page");
        String hex = contents(text);
        verifyCms(HexFormat.of().parseHex(hex), signedData(bytes, range), signer.certificate());
        assertFalse(hex.replace("0", "").isEmpty());
        assertTrue(String.join(" ", new PdfDocumentReader().readPageTexts(new java.io.ByteArrayInputStream(bytes))).contains("The content of the signed document."));
    }

    @Test
    void signsPadesDocument() throws Exception {
        TestCertificates.Signer signer = TestCertificates.create("Reglet PAdES");
        byte[] bytes = write(document("PAdES content."), PdfWriteOptions.DEFAULT.withSignature(new PdfSignatureOptions(signer.certificate(), signer.key()).withPades(true)));
        String text = latin(bytes);
        assertTrue(text.contains("ETSI.CAdES.detached") && text.indexOf("/DSS") > 0 && text.indexOf("/DSS") < text.indexOf("/Type /DSS"));
        byte[] cms = HexFormat.of().parseHex(contents(text));
        verifyCms(cms, signedData(bytes, byteRange(text)), signer.certificate());
        Map<String, byte[]> attributes = attributes(signerInfo(cms)[3].value());
        assertTrue(attributes.containsKey("1.2.840.113549.1.9.16.2.47"), "the signing certificate attribute (RFC 5035)");
        assertFalse(attributes.containsKey("1.2.840.113549.1.9.5"), "a PAdES signature has no signing time attribute");
    }

    @Test
    void embedsCertificateChain() throws Exception {
        Instant now = Instant.now();
        TestCertificates.Signer ca = TestCertificates.create("Reglet Test CA", now.minusSeconds(86_400), now.plusSeconds(2 * 86_400));
        TestCertificates.Signer leaf = TestCertificates.create("Reglet Test Signer", now.minusSeconds(86_400), now.plusSeconds(86_400), ca);
        byte[] bytes = write(document("Signed content."), PdfWriteOptions.DEFAULT.withSignature(new PdfSignatureOptions(leaf.certificate(), leaf.key()).withPades(true)
                .withAdditionalCertificates(List.of(ca.certificate()))));
        String text = latin(bytes);
        String cms = contents(text).toUpperCase();
        assertTrue(cms.contains(HexFormat.of().withUpperCase().formatHex(ca.certificate().getEncoded())), "the CMS carries the CA certificate");
        assertTrue(Pattern.compile("/Certs \\[\\d+ 0 R \\d+ 0 R ?\\]").matcher(text).find(), "the DSS lists the signer and the CA certificate");
    }

    @Test
    void rejectsInvalidOptions() {
        TestCertificates.Signer signer = TestCertificates.create("Reglet Test");
        PdfSignatureOptions options = new PdfSignatureOptions(signer.certificate(), signer.key());
        assertThrows(IllegalArgumentException.class, () -> options.withReservedSize(0));
        assertThrows(IllegalArgumentException.class, () -> options.withReservedSize(Integer.MAX_VALUE));
        // C# rejects a certificate without private key when writing; the Java options take the key separately and need it.
        assertThrows(NullPointerException.class, () -> new PdfSignatureOptions(signer.certificate(), null));
        assertThrows(IllegalArgumentException.class, () -> write(document("Text"), PdfWriteOptions.DEFAULT.withSignature(options)
                .withEncryption(new PdfEncryptionOptions().withUserPassword("secret"))), "a signed document must not be encrypted");
        assertEquals(8192, options.reservedSize());
    }
}
