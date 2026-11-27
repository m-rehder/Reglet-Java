package com.maganati.reglet.docx;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.PortableDocument;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Agile encryption and OPC signatures across .NET and Java: files .NET encrypted and signed ({@code ref5}) open and verify
 * here; the files Java makes are written to {@code target/} for the reverse check with {@code ref5}.
 */
class DocxCryptoTest {
    private static PortableDocument sample() throws IOException {
        return new DocxDocumentReader().read(new ByteArrayInputStream(DocxReaderTest.resource("sample.docx"))).document();
    }

    private static byte[] pristine(PortableDocument document) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(document, output);
        return output.toByteArray();
    }

    @Test
    void encryptionRoundTripsWithDotNet() throws Exception {
        byte[] sample = DocxReaderTest.resource("sample.docx");
        PortableDocument fromNet = new DocxDocumentReader().read(new ByteArrayInputStream(DocxReaderTest.resource("enc-net.docx")),
                DocxReadOptions.DEFAULT.withPassword("geheim")).document();
        assertArrayEquals(sample, pristine(fromNet));
        assertThrows(DocumentValidationException.class, () -> new DocxDocumentReader().read(
                new ByteArrayInputStream(DocxReaderTest.resource("enc-net.docx")), DocxReadOptions.DEFAULT.withPassword("falsch")));

        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(sample(), encrypted, DocxWriteOptions.DEFAULT.withEncryption(new DocxEncryptionOptions("geheim").withSpinCount(1000)));
        PortableDocument back = new DocxDocumentReader().read(new ByteArrayInputStream(encrypted.toByteArray()), DocxReadOptions.DEFAULT.withPassword("geheim")).document();
        assertArrayEquals(sample, pristine(back));
        Files.write(Path.of("target", "enc-java.docx"), encrypted.toByteArray());
    }

    @Test
    void signaturesVerifyAcrossDotNet() throws Exception {
        X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(DocxReaderTest.resource("cert.der")));
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(DocxReaderTest.resource("key.der")));
        DocxSignatureReadOptions trust = DocxSignatureReadOptions.DEFAULT.withTrustedRoots(List.of(certificate));

        List<DocxSignatureInfo> fromNet = DocxSignatureReader.read(DocxReaderTest.resource("signed-net.docx"), trust);
        assertEquals(1, fromNet.size());
        assertTrue(fromNet.get(0).isValid(), fromNet.get(0).problems().toString());
        assertEquals(Boolean.TRUE, fromNet.get(0).isTrusted(), fromNet.get(0).chainProblems().toString());

        ByteArrayOutputStream signed = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(sample(), signed, DocxWriteOptions.DEFAULT.withSignature(new DocxSignatureOptions(certificate, key)));
        List<DocxSignatureInfo> own = DocxSignatureReader.read(signed.toByteArray(), trust);
        assertEquals(1, own.size());
        assertTrue(own.get(0).isValid(), own.get(0).problems().toString());
        assertEquals(fromNet.get(0).signedParts(), own.get(0).signedParts());
        Files.write(Path.of("target", "signed-java.docx"), signed.toByteArray());

        // A changed part breaks the signature; a package without one has none.
        List<DocxSignatureInfo> tampered = DocxSignatureReader.read(replacePart(signed.toByteArray(), "word/document.xml", "Zweiter Abschnitt", "Dritter Abschnitt"));
        assertEquals(1, tampered.size());
        assertTrue(!tampered.get(0).isValid() && tampered.get(0).problems().stream().anyMatch(problem -> problem.contains("/word/document.xml")),
                tampered.get(0).problems().toString());
        assertTrue(DocxSignatureReader.read(DocxReaderTest.resource("sample.docx")).isEmpty());
    }

    private static byte[] replacePart(byte[] docx, String part, String from, String to) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(docx)); ZipOutputStream out = new ZipOutputStream(output)) {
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
