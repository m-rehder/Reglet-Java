package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxEncryptionOptions;
import com.maganati.reglet.docx.DocxSignatureInfo;
import com.maganati.reglet.docx.DocxSignatureOptions;
import com.maganati.reglet.docx.DocxSignatureReadOptions;
import com.maganati.reglet.docx.DocxSignatureReader;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.internal.XmlCanonicalizer;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Port of DocxSignatureChecks (OF-E02): the OPC signature of a DOCX and its verification. The C# checks create fresh
 * certificates; here the signer is the shared test certificate and the others come from {@code docx-signers.p12}
 * (aliases {@code second}, {@code stranger}, {@code ec}; password {@code reglet-test}, valid for 100 years).
 */
class DocxSignatureTest {
    private static final XNamespace DS = XNamespace.get("http://www.w3.org/2000/09/xmldsig#");
    private static final KeyStore SIGNERS = load();

    private static KeyStore load() {
        try {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(new ByteArrayInputStream(Internals.resource("docx-signers.p12")), "reglet-test".toCharArray());
            return store;
        } catch (IOException | java.security.GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static X509Certificate certificate(String alias) {
        try {
            return (X509Certificate) SIGNERS.getCertificate(alias);
        } catch (java.security.KeyStoreException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static PrivateKey key(String alias) {
        try {
            return (PrivateKey) SIGNERS.getKey(alias, "reglet-test".toCharArray());
        } catch (java.security.GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static DocxSignatureOptions signer() {
        return new DocxSignatureOptions(Internals.certificate(), Internals.key());
    }

    private static PortableDocument document() {
        return PortableDocument.create().paragraph("Signed content").paragraph("Second paragraph").build();
    }

    private static byte[] write(DocxWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            new DocxDocumentWriter().write(document(), buffer, options);
            return buffer.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static byte[] signed() {
        return write(new DocxWriteOptions().withSignature(signer()));
    }

    private static List<DocxSignatureInfo> read(byte[] pkg) throws IOException {
        return DocxSignatureReader.read(pkg);
    }

    private static DocxSignatureInfo single(List<DocxSignatureInfo> signatures) {
        assertEquals(1, signatures.size());
        return signatures.get(0);
    }

    private static byte[] replaceEntry(byte[] pkg, String name, UnaryOperator<String> replace) {
        List<Packages.Entry> entries = new ArrayList<>();
        for (Packages.Entry entry : Packages.entries(pkg)) {
            entries.add(entry.name().equals(name)
                    ? new Packages.Entry(name, replace.apply(new String(entry.data(), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8)) : entry);
        }
        return Packages.zip(entries);
    }

    private static String sig1(UnaryOperator<XElement> change, String xml) {
        XElement root = XDocument.parse(xml).root();
        change.apply(root);
        return root.toString();
    }

    @Test
    void signsAndVerifies() throws IOException {
        byte[] signed = signed();
        DocxSignatureInfo signature = single(read(signed));
        assertTrue(signature.isValid(), String.join(" | ", signature.problems()));
        assertEquals(Internals.certificate().getSubjectX500Principal().getName(), signature.subject());
        assertTrue(signature.signedParts().contains("word/document.xml"), String.join(", ", signature.signedParts()));
        assertTrue(signature.signedParts().size() > 1);
        // The signed package is still a DOCX.
        Paragraph first = (Paragraph) new DocxDocumentReader().read(new ByteArrayInputStream(signed)).document().sections().get(0).blocks().get(0);
        assertEquals("Signed content", first.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).findFirst().orElseThrow().text());
    }

    @Test
    void writesTheSignatureParts() {
        byte[] signed = signed();
        assertTrue(Packages.hasPart(signed, "_xmlsignatures/origin.sigs") && Packages.hasPart(signed, "_xmlsignatures/sig1.xml"));
        String origin = Packages.readText(signed, "_xmlsignatures/_rels/origin.sigs.rels");
        assertTrue(origin.contains("digital-signature/signature") && origin.contains("Target=\"sig1.xml\""), origin);
        String contentTypes = Packages.readText(signed, "[Content_Types].xml");
        assertTrue(contentTypes.contains("application/vnd.openxmlformats-package.digital-signature-origin"));
        assertTrue(contentTypes.contains("digital-signature-xmlsignature+xml"));
        assertTrue(Packages.readText(signed, "_rels/.rels").contains("digital-signature/origin"));
        String signature = Packages.readText(signed, "_xmlsignatures/sig1.xml");
        assertTrue(signature.contains("Id=\"idPackageSignature\"") && signature.contains("idSignedProperties"));
        assertTrue(signature.contains("SignatureTime") && signature.contains("rsa-sha256"));
    }

    /** A changed part makes the signature invalid. */
    @Test
    void detectsAModifiedPart() throws IOException {
        byte[] tampered = replaceEntry(signed(), "word/document.xml", text -> text.replace("Signed content", "Changed content"));
        DocxSignatureInfo signature = single(read(tampered));
        assertFalse(signature.isValid());
        assertTrue(signature.problems().stream().anyMatch(problem -> problem.contains("word/document.xml")), String.join(" | ", signature.problems()));
    }

    /**
     * An OPC signature as Word writes it: SignedInfo references the package object, whose manifest names the part
     * digests. The reader checked only the object, so a changed document.xml still read as valid with no signed part.
     */
    @Test
    void doesNotTrustAnUncheckedManifest() throws Exception {
        byte[] plain = write(new DocxWriteOptions());
        byte[] documentXml = Packages.readPart(plain, "word/document.xml");
        XElement packageObject = new XElement(DS.name("Object"), new XAttribute(XName.of("Id"), "idPackageObject"),
                new XElement(DS.name("Manifest"), new XElement(DS.name("Reference"),
                        new XAttribute(XName.of("URI"), "/word/document.xml?ContentType=application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
                        new XElement(DS.name("DigestMethod"), sha256()), new XElement(DS.name("DigestValue"), base64(digest(documentXml))))));
        XElement signedInfo = new XElement(DS.name("SignedInfo"),
                new XElement(DS.name("CanonicalizationMethod"), new XAttribute(XName.of("Algorithm"), "http://www.w3.org/TR/2001/REC-xml-c14n-20010315")),
                new XElement(DS.name("SignatureMethod"), new XAttribute(XName.of("Algorithm"), "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256")),
                new XElement(DS.name("Reference"), new XAttribute(XName.of("URI"), "#idPackageObject"), new XAttribute(XName.of("Type"), "http://www.w3.org/2000/09/xmldsig#Object"),
                        new XElement(DS.name("DigestMethod"), sha256()),
                        new XElement(DS.name("DigestValue"), base64(digest(XmlCanonicalizer.canonicalize(packageObject))))));
        Signature rsa = Signature.getInstance("SHA256withRSA");
        rsa.initSign(Internals.key());
        rsa.update(XmlCanonicalizer.canonicalize(signedInfo));
        XElement signature = new XElement(DS.name("Signature"), new XAttribute(XName.of("Id"), "idPackageSignature"), signedInfo,
                new XElement(DS.name("SignatureValue"), base64(rsa.sign())),
                new XElement(DS.name("KeyInfo"), new XElement(DS.name("X509Data"), new XElement(DS.name("X509Certificate"), base64(Internals.certificate().getEncoded())))),
                packageObject);
        List<Packages.Entry> entries = new ArrayList<>(Packages.entries(plain));
        entries.add(new Packages.Entry("_xmlsignatures/sig1.xml", signature.toString().getBytes(StandardCharsets.UTF_8)));

        byte[] tampered = replaceEntry(Packages.zip(entries), "word/document.xml", text -> text.replace("Signed content", "Changed content"));
        DocxSignatureInfo info = single(read(tampered));
        assertFalse(info.isValid(), String.join(" | ", info.problems()));
        assertTrue(info.problems().stream().anyMatch(problem -> problem.contains("manifest")), "the problem names the unchecked manifest");
    }

    /** A changed signature value makes the signature invalid. */
    @Test
    void detectsAModifiedSignature() throws IOException {
        byte[] tampered = replaceEntry(signed(), "_xmlsignatures/sig1.xml", xml -> sig1(root -> {
            root.element(DS.name("SignatureValue")).setValue(base64(new byte[256]));
            return root;
        }, xml));
        DocxSignatureInfo signature = single(read(tampered));
        assertFalse(signature.isValid());
        assertTrue(signature.problems().stream().anyMatch(problem -> problem.contains("does not match SignedInfo")), String.join(" | ", signature.problems()));
    }

    @Test
    void rejectsNonRsaCertificates() throws IOException {
        byte[] forged = replaceEntry(signed(), "_xmlsignatures/sig1.xml", xml -> sig1(root -> {
            root.descendants(DS.name("X509Certificate")).get(0).setValue(base64(encoded(certificate("ec"))));
            return root;
        }, xml));
        DocxSignatureInfo result = single(read(forged));
        assertTrue(!result.isValid() && result.problems().stream().anyMatch(problem -> problem.contains("RSA")),
                "A non-RSA certificate must not bypass signature verification.");
    }

    /**
     * The central directory claims 150 MB per entry. The C# check also hands in a stream whose Length claims 513 MB; a
     * Java stream has no length, so the reader reads it up to the limit, and that half is left out (256 MB in memory).
     */
    @Test
    void rejectsOversizedPackageEntries() {
        byte[] pkg = Packages.zip("first", "\0", "second", "\0");
        ByteBuffer buffer = ByteBuffer.wrap(pkg).order(ByteOrder.LITTLE_ENDIAN);
        int entries = 0;
        for (int index = 0; index < pkg.length - 46; index++) {
            if (buffer.getInt(index) == 0x02014b50) {
                buffer.putInt(index + 24, 150 * 1024 * 1024);
                entries++;
            }
        }
        assertEquals(2, entries, "Both central directory entries were changed.");
        assertThrows(DocumentValidationException.class, () -> read(pkg));
    }

    /** Only the named parts are signed; the others stay unprotected. */
    @Test
    void signsSelectedParts() throws IOException {
        byte[] signed = write(new DocxWriteOptions().withSignature(signer().withParts(List.of("/docProps/core.xml"))));
        DocxSignatureInfo signature = single(read(signed));
        assertTrue(signature.isValid(), String.join(" | ", signature.problems()));
        assertEquals(List.of("docProps/core.xml"), signature.signedParts());
        // A change outside the signed part does not affect this signature.
        byte[] tampered = replaceEntry(signed, "word/document.xml", text -> text.replace("Second", "Third"));
        assertTrue(single(read(tampered)).isValid());
    }

    @Test
    void readsNoSignatureOfAPlainDocument() throws IOException {
        assertTrue(read(write(new DocxWriteOptions())).isEmpty());
    }

    /** The signature is added before the package is encrypted. */
    @Test
    void combinesWithEncryption() throws IOException {
        byte[] encrypted = write(new DocxWriteOptions().withSignature(signer()).withEncryption(new DocxEncryptionOptions("Secret123").withSpinCount(100)));
        byte[] decrypted = (byte[]) Internals.call("com.maganati.reglet.docx.DocxAgileEncryption", "decrypt", encrypted, "Secret123");
        assertTrue(encrypted.length > 0 && decrypted.length > 0);
        DocxSignatureInfo signature = single(read(decrypted));
        assertTrue(signature.isValid(), String.join(" | ", signature.problems()));

        // .NET 2198646: the reader decrypts with the password itself; without it an encrypted package is refused, not read as damaged.
        DocxSignatureInfo withPassword = single(DocxSignatureReader.read(encrypted, new DocxSignatureReadOptions().withPassword("Secret123")));
        assertTrue(withPassword.isValid(), "the signature of an encrypted package is read with its password: " + String.join(" | ", withPassword.problems()));
        assertThrows(DocumentValidationException.class, () -> DocxSignatureReader.read(encrypted));
    }

    /**
     * C# rejects a certificate without a private key with InvalidOperationException. In Java the key is a constructor
     * argument: null is rejected at once, and a key that cannot sign with RSA fails when the package is signed.
     */
    @Test
    void rejectsInvalidOptions() {
        assertThrows(NullPointerException.class, () -> new DocxSignatureOptions(Internals.certificate(), null));
        assertThrows(IllegalStateException.class, () -> write(new DocxWriteOptions().withSignature(new DocxSignatureOptions(Internals.certificate(), key("ec")))));
        // An unknown part name is rejected.
        assertThrows(DocumentValidationException.class, () -> write(new DocxWriteOptions().withSignature(signer().withParts(List.of("/word/gibtsnicht.xml")))));
    }

    /** The canonical form is a fixpoint and renders each namespace once. */
    @Test
    void canonicalizesStably() {
        XElement element = new XElement(DS.name("SignedInfo"), new XElement(DS.name("SignatureMethod"), new XAttribute(XName.of("Algorithm"), "b")),
                new XElement(DS.name("Reference"), new XAttribute(XName.of("URI"), "a"), new XElement(DS.name("DigestValue"), "x")));
        String canonical = new String(XmlCanonicalizer.canonicalize(element), StandardCharsets.UTF_8);
        assertTrue(canonical.startsWith("<SignedInfo xmlns=\"http://www.w3.org/2000/09/xmldsig#\">"), canonical);
        assertFalse(canonical.contains("SignatureMethod xmlns="), canonical);
        assertFalse(canonical.contains("/>"), "Empty elements are expanded.");
        assertEquals(canonical, new String(XmlCanonicalizer.canonicalize(XElement.parse(canonical)), StandardCharsets.UTF_8), "fixpoint");
    }

    /** A second signature is added next to the first one, which stays valid. */
    @Test
    void keepsAnEarlierSignatureValid() throws IOException {
        byte[] signed = signed();
        assertTrue(single(read(signed)).isValid());
        // Signing the already signed package again (as an application would to countersign it).
        byte[] twice = (byte[]) Internals.call("com.maganati.reglet.docx.DocxSignatureWriter", "sign", signed,
                new DocxSignatureOptions(certificate("second"), key("second")));
        List<DocxSignatureInfo> signatures = read(twice);
        assertEquals(2, signatures.size());
        assertTrue(signatures.stream().allMatch(DocxSignatureInfo::isValid), signatures.stream().flatMap(signature -> signature.problems().stream()).toList().toString());
        assertTrue(Packages.hasPart(twice, "_xmlsignatures/sig1.xml") && Packages.hasPart(twice, "_xmlsignatures/sig2.xml"));
        String relationships = Packages.readText(twice, "_xmlsignatures/_rels/origin.sigs.rels");
        assertEquals(2, relationships.split("digital-signature/signature", -1).length - 1, "Both parts are related.");
        // The package plumbing is not signed, so a later signature does not invalidate the first.
        assertFalse(signatures.get(0).signedParts().contains("[Content_Types].xml"));
    }

    /**
     * A carried certificate in KeyInfo that is not Base64: the chain check caught only cryptographic errors, so the
     * format error failed the whole read instead of leaving that certificate out.
     */
    @Test
    void ignoresAnUnreadableCarriedCertificate() throws IOException {
        byte[] damaged = replaceEntry(signed(), "_xmlsignatures/sig1.xml", text -> {
            int end = text.indexOf("</X509Certificate>") + "</X509Certificate>".length();
            int prefix = text.lastIndexOf('<', text.indexOf("X509Certificate>")) + 1;
            String tag = text.substring(prefix, text.indexOf("X509Certificate>", prefix));
            return text.substring(0, end) + "<" + tag + "X509Certificate>not Base64!</" + tag + "X509Certificate>" + text.substring(end);
        });
        DocxSignatureInfo info = single(DocxSignatureReader.read(damaged, new DocxSignatureReadOptions().withTrustedRoots(List.of(Internals.certificate()))));
        assertEquals(Boolean.TRUE, info.isTrusted(), String.join(" | ", info.chainProblems()));
    }

    /** The certificate chain is evaluated against the trusted roots of the read options. */
    @Test
    void evaluatesTheChain() throws IOException {
        byte[] signed = signed();
        assertNull(single(read(signed)).isTrusted(), "Without trusted roots the chain is not judged.");
        DocxSignatureInfo trusted = single(DocxSignatureReader.read(signed, new DocxSignatureReadOptions().withTrustedRoots(List.of(Internals.certificate()))));
        assertEquals(Boolean.TRUE, trusted.isTrusted(), String.join(" | ", trusted.chainProblems()));
        assertTrue(trusted.isValid());
        DocxSignatureInfo rejected = single(DocxSignatureReader.read(signed, new DocxSignatureReadOptions().withTrustedRoots(List.of(certificate("stranger")))));
        assertEquals(Boolean.FALSE, rejected.isTrusted(), "An unrelated root does not trust the certificate.");
        assertFalse(rejected.chainProblems().isEmpty());
        assertTrue(rejected.isValid(), "The cryptographic signature stays valid.");
    }

    /**
     * OF-E04 (optional): an independent XMLDSig stack checks the canonical form, the signature value and the digests.
     * Set REGLET_XMLDSIG to a Python interpreter with lxml and cryptography.
     */
    @Test
    void validatesWithLxmlWhenConfigured(@TempDir Path folder) throws Exception {
        String python = System.getenv("REGLET_XMLDSIG");
        Assumptions.assumeTrue(python != null && Files.isRegularFile(Path.of(python)), "REGLET_XMLDSIG is not set");
        Path path = Files.write(folder.resolve("signed.docx"), signed());
        String script = String.join("\n",
                "import base64, hashlib, sys, zipfile",
                "from lxml import etree",
                "from cryptography import x509",
                "from cryptography.hazmat.primitives import hashes",
                "from cryptography.hazmat.primitives.asymmetric import padding",
                "DS = 'http://www.w3.org/2000/09/xmldsig#'",
                "z = zipfile.ZipFile(sys.argv[1])",
                "raw = z.read('_xmlsignatures/sig1.xml').decode()",
                "def slice_out(tag):",
                "    start = raw.index('<' + tag); end = raw.index('</' + tag + '>') + len('</' + tag + '>')",
                "    return raw[start:end]",
                "stored = slice_out('SignedInfo')",
                "c14n = etree.tostring(etree.fromstring(stored.encode()), method='c14n')",
                "assert c14n.decode() == stored, 'SignedInfo is not canonical'",
                "sig = etree.fromstring(raw.encode())",
                "cert = x509.load_der_x509_certificate(base64.b64decode(sig.find(f'{{{DS}}}KeyInfo/{{{DS}}}X509Data/{{{DS}}}X509Certificate').text))",
                "cert.public_key().verify(base64.b64decode(sig.find(f'{{{DS}}}SignatureValue').text), c14n, padding.PKCS1v15(), hashes.SHA256())",
                "obj = slice_out('Object')",
                "c14n_obj = etree.tostring(etree.fromstring(obj.encode()), method='c14n')",
                "digest = [r for r in sig.findall(f'{{{DS}}}SignedInfo/{{{DS}}}Reference') if r.get('URI') == '#idSignedProperties'][0]",
                "assert hashlib.sha256(c14n_obj).digest() == base64.b64decode(digest.find(f'{{{DS}}}DigestValue').text), 'properties digest'",
                "for ref in sig.findall(f'{{{DS}}}SignedInfo/{{{DS}}}Reference'):",
                "    uri = ref.get('URI')",
                "    if uri.startswith('#') or uri.startswith('_xmlsignatures'):",
                "        continue",
                "    data = z.read(uri.lstrip('/'))",
                "    assert hashlib.sha256(data).digest() == base64.b64decode(ref.find(f'{{{DS}}}DigestValue').text), uri");
        Process process = new ProcessBuilder(python, "-c", script, path.toString()).start();
        String errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), "The independent XMLDSig check failed: " + errors);
    }

    private static XAttribute sha256() {
        return new XAttribute(XName.of("Algorithm"), "http://www.w3.org/2001/04/xmlenc#sha256");
    }

    private static byte[] digest(byte[] data) throws java.security.NoSuchAlgorithmException {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    private static byte[] encoded(X509Certificate certificate) {
        try {
            return certificate.getEncoded();
        } catch (java.security.cert.CertificateEncodingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String base64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }
}
