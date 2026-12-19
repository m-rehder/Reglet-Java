package com.maganati.reglet.odt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PortableDocument;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * ODF package encryption and signatures across .NET and Java: files .NET encrypted and signed
 * ({@code tools/port/dotnet-ref/odt/crypto.cs.example}) open and verify here; the files Java makes are written to
 * {@code target/} for the reverse check.
 */
class OdtCryptoTest {
    private static final String[] CONTENT_PARTS = {"content.xml", "styles.xml", "meta.xml", "settings.xml", "Pictures/image1.png"};

    private static PortableDocument sample() throws IOException {
        return new OdtDocumentReader().read(new ByteArrayInputStream(OdtReaderTest.resource("read-sample.odt"))).document();
    }

    private static Map<String, String> parts(byte[] odt) throws IOException {
        Map<String, String> parts = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(odt))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null;) {
                parts.put(entry.getName(), java.util.Base64.getEncoder().encodeToString(zip.readAllBytes()));
            }
        }
        return parts;
    }

    /** The parts two decrypted packages share: both are regenerated from the same model, by .NET and by Java. */
    private static void assertSameContent(byte[] expected, byte[] actual) throws IOException {
        Map<String, String> plain = parts(expected);
        Map<String, String> decrypted = parts(actual);
        for (String part : CONTENT_PARTS) {
            assertEquals(plain.get(part), decrypted.get(part), part);
        }
    }

    private static byte[] pristine(PortableDocument document) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(document, output);
        return output.toByteArray();
    }

    @Test
    void encryptionRoundTripsWithDotNet() throws Exception {
        PortableDocument fromNet = new OdtDocumentReader().read(new ByteArrayInputStream(OdtReaderTest.resource("enc-net.odt")),
                OdtReadOptions.DEFAULT.withPassword("geheim")).document();
        assertThrows(DocumentValidationException.class, () -> new OdtDocumentReader().read(
                new ByteArrayInputStream(OdtReaderTest.resource("enc-net.odt")), OdtReadOptions.DEFAULT.withPassword("falsch")));
        assertThrows(DocumentValidationException.class, () -> new OdtDocumentReader().read(new ByteArrayInputStream(OdtReaderTest.resource("enc-net.odt"))));

        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(sample(), encrypted, OdtWriteOptions.DEFAULT.withEncryption(new OdtEncryptionOptions("geheim").withIterationCount(1000)));
        PortableDocument back = new OdtDocumentReader().read(new ByteArrayInputStream(encrypted.toByteArray()), OdtReadOptions.DEFAULT.withPassword("geheim")).document();
        assertSameContent(pristine(fromNet), pristine(back));
        Files.write(Path.of("target", "enc-java.odt"), encrypted.toByteArray());
    }

    /** A read document keeps its foreign parts; signing it parses them within the depth limit (a part nested 100,000 deep was parsed without one). */
    @Test
    void signsAReadDocumentWithADeeplyNestedPart() throws Exception {
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(OdtReaderTest.resource("cert.der")));
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(OdtReaderTest.resource("key.der")));
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(sample(), plain);
        ByteArrayOutputStream withDeepPart = new ByteArrayOutputStream();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new ByteArrayInputStream(plain.toByteArray()));
                java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(withDeepPart)) {
            for (java.util.zip.ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                java.util.zip.ZipEntry copy = new java.util.zip.ZipEntry(entry.getName());
                if (entry.getMethod() == java.util.zip.ZipEntry.STORED) {
                    byte[] data = in.readAllBytes();
                    copy.setMethod(java.util.zip.ZipEntry.STORED);
                    copy.setSize(data.length);
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    crc.update(data);
                    copy.setCrc(crc.getValue());
                    out.putNextEntry(copy);
                    out.write(data);
                } else {
                    out.putNextEntry(copy);
                    in.transferTo(out);
                }
                out.closeEntry();
            }
            out.putNextEntry(new java.util.zip.ZipEntry("deep.xml"));
            out.write(("<a>".repeat(100_000) + "</a>".repeat(100_000)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
            // At the limit the part is still canonicalized.
            out.putNextEntry(new java.util.zip.ZipEntry("edge.xml"));
            out.write(("<a>".repeat(1025) + "</a>".repeat(1025)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.closeEntry();
        }
        PortableDocument read = new OdtDocumentReader().read(new ByteArrayInputStream(withDeepPart.toByteArray())).document();
        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(read, signed, OdtWriteOptions.DEFAULT.withSignature(new OdtSignatureOptions(certificate, key)));
        List<OdtSignatureInfo> signatures = OdtSignatureReader.read(signed.toByteArray());
        assertEquals(1, signatures.size());
        assertTrue(signatures.get(0).signedParts().containsAll(List.of("deep.xml", "edge.xml")), signatures.get(0).signedParts().toString());
        assertTrue(signatures.get(0).isValid(), signatures.get(0).problems().toString());
    }

    @Test
    void signaturesVerifyAcrossDotNet() throws Exception {
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(OdtReaderTest.resource("cert.der")));
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(OdtReaderTest.resource("key.der")));

        for (String name : new String[] {"signed-net.odt", "signed-enc-net.odt"}) {
            List<OdtSignatureInfo> fromNet = OdtSignatureReader.read(OdtReaderTest.resource(name));
            assertEquals(1, fromNet.size(), name);
            assertTrue(fromNet.get(0).isValid(), name + ": " + fromNet.get(0).problems());
        }
        PortableDocument signedEncrypted = new OdtDocumentReader().read(new ByteArrayInputStream(OdtReaderTest.resource("signed-enc-net.odt")),
                OdtReadOptions.DEFAULT.withPassword("geheim")).document();

        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(sample(), signed, OdtWriteOptions.DEFAULT.withSignature(new OdtSignatureOptions(certificate, key)));
        List<OdtSignatureInfo> own = OdtSignatureReader.read(signed.toByteArray());
        // LibreOffice verifies the signature element rebuilt without the declarations of the root: a prefix declared there
        // (dsig:version) changed the canonical SignedInfo, and LibreOffice reported the signature as invalid (.NET fca217b).
        String signatureFile = new String(java.util.Base64.getDecoder().decode(parts(signed.toByteArray()).get("META-INF/documentsignatures.xml")), StandardCharsets.UTF_8);
        java.util.regex.Matcher root = java.util.regex.Pattern.compile("<(?![?!])[^>]*>").matcher(signatureFile);
        assertTrue(root.find());
        assertTrue(root.group().matches("<document-signatures xmlns=\"[^\"]*\">"), "the signature file declares nothing but its namespace on the root: " + root.group());
        assertEquals(1, own.size());
        assertTrue(own.get(0).isValid(), own.get(0).problems().toString());
        assertEquals(OdtSignatureReader.read(OdtReaderTest.resource("signed-net.odt")).get(0).signedParts(), own.get(0).signedParts());
        Files.write(Path.of("target", "signed-java.odt"), signed.toByteArray());

        ByteArrayOutputStream both = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(sample(), both, OdtWriteOptions.DEFAULT.withSignature(new OdtSignatureOptions(certificate, key))
                .withEncryption(new OdtEncryptionOptions("geheim").withIterationCount(1000)));
        assertTrue(OdtSignatureReader.read(both.toByteArray()).get(0).isValid());
        PortableDocument bothBack = new OdtDocumentReader().read(new ByteArrayInputStream(both.toByteArray()), OdtReadOptions.DEFAULT.withPassword("geheim")).document();
        assertTrue(!signedEncrypted.sections().get(0).blocks().isEmpty());
        assertSameContent(pristine(new OdtDocumentReader().read(new ByteArrayInputStream(OdtReaderTest.resource("enc-net.odt")),
                OdtReadOptions.DEFAULT.withPassword("geheim")).document()), pristine(bothBack));
        Files.write(Path.of("target", "signed-enc-java.odt"), both.toByteArray());

        // A changed part breaks the signature; a package without one has none.
        List<OdtSignatureInfo> tampered = OdtSignatureReader.read(replacePart(signed.toByteArray(), "content.xml", "Zweiter", "Dritter"));
        assertEquals(1, tampered.size());
        assertTrue(!tampered.get(0).isValid() && tampered.get(0).problems().contains("The digest of 'content.xml' is not valid."),
                tampered.get(0).problems().toString());
        assertTrue(OdtSignatureReader.read(OdtReaderTest.resource("read-sample.odt")).isEmpty());
    }

    private static byte[] replacePart(byte[] odt, String part, String from, String to) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(odt)); ZipOutputStream out = new ZipOutputStream(output)) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                byte[] data = in.readAllBytes();
                if (entry.getName().equals(part)) {
                    data = new String(data, StandardCharsets.UTF_8).replace(from, to).getBytes(StandardCharsets.UTF_8);
                }
                out.putNextEntry(new ZipEntry(entry.getName()));
                out.write(data);
                out.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
