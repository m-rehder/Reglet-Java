package com.maganati.reglet.odt;

import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.XmlCanonicalizer;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads and verifies the digital signatures of an ODT package (OF-E05): the XML signature in
 * {@code META-INF/documentsignatures.xml} over every file of the package. Binary and encrypted parts are verified as raw
 * octets; XML parts with a C14N transform are canonicalized first. Certificate chain and trust are the caller's
 * responsibility.
 */
public final class OdtSignatureReader {
    private static final XNamespace DS = OdtSignatureWriter.DS;

    private OdtSignatureReader() {}

    /**
     * Reads the signatures of a package. A package without a signature yields an empty list; a signature that does not
     * verify is returned with {@link OdtSignatureInfo#isValid()} false and the reasons in
     * {@link OdtSignatureInfo#problems()}. The stream stays open.
     */
    public static List<OdtSignatureInfo> read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        return readCore(ReaderGuard.readAllBounded(input, "ODT signature"));
    }

    /** Reads the signatures of a package from its bytes. */
    public static List<OdtSignatureInfo> read(byte[] packageBytes) throws IOException {
        Objects.requireNonNull(packageBytes, "package");
        return readCore(packageBytes);
    }

    // A damaged package fails like in the document readers, not with a ZIP exception.
    private static List<OdtSignatureInfo> readCore(byte[] packageBytes) throws IOException {
        return ReaderGuard.run("ODT", () -> readPackage(packageBytes));
    }

    private static List<OdtSignatureInfo> readPackage(byte[] packageBytes) throws IOException {
        Map<String, byte[]> parts = ReaderGuard.readPackageParts(packageBytes, "ODT signature");
        byte[] signatureFile = parts.get(OdtSignatureWriter.SIGNATURE_PART_NAME);
        if (signatureFile == null) {
            return List.of();
        }

        XDocument document;
        try {
            document = ReaderGuard.parseXml(new String(signatureFile, StandardCharsets.UTF_8));
        } catch (XmlException exception) {
            return List.of(new OdtSignatureInfo(null, List.of(), false, List.of("The signature part is not well-formed XML: " + exception.getMessage())));
        }

        List<OdtSignatureInfo> result = new ArrayList<>();
        for (XElement signature : document.descendants(DS.name("Signature"))) {
            result.add(verify(signature, parts));
        }
        return result;
    }

    private static OdtSignatureInfo verify(XElement signature, Map<String, byte[]> parts) {
        List<String> problems = new ArrayList<>();
        List<String> signedParts = new ArrayList<>();
        X509Certificate certificate = readCertificate(signature, problems);
        XElement signedInfo = signature.element(DS.name("SignedInfo"));
        XElement valueElement = signature.element(DS.name("SignatureValue"));
        String signatureValue = valueElement != null ? valueElement.value() : null;
        if (signedInfo == null || signatureValue == null || signatureValue.isEmpty()) {
            problems.add("The signature has no SignedInfo or SignatureValue.");
            return new OdtSignatureInfo(certificate, List.of(), false, problems);
        }

        PublicKey publicKey = certificate != null ? certificate.getPublicKey() : null;
        if (publicKey == null || !"RSA".equals(publicKey.getAlgorithm())) {
            problems.add("The signature has no RSA certificate.");
        } else {
            byte[] value = decodeBase64(signatureValue);
            if (value == null) {
                problems.add("The SignatureValue is not valid base64.");
            } else {
                try {
                    Signature rsa = Signature.getInstance("SHA256withRSA");
                    rsa.initVerify(publicKey);
                    rsa.update(XmlCanonicalizer.canonicalize(signedInfo));
                    if (!rsa.verify(value)) {
                        problems.add("The SignedInfo signature is not valid.");
                    }
                } catch (GeneralSecurityException exception) {
                    problems.add("The signature could not be verified: " + exception.getMessage());
                }
            }
        }

        for (XElement reference : signedInfo.elements(DS.name("Reference"))) {
            String uri = reference.attributeValue(XName.of("URI"));
            if (uri == null || uri.isEmpty() || uri.startsWith("#")) {
                problems.add("The reference '" + (uri != null ? uri : "") + "' is not supported.");
                continue;
            }

            signedParts.add(uri);
            byte[] data = parts.get(uri);
            if (data == null) {
                problems.add("The signed part '" + uri + "' is missing.");
                continue;
            }

            boolean canonical = false;
            for (XElement transforms : reference.elements(DS.name("Transforms"))) {
                for (XElement transform : transforms.elements(DS.name("Transform"))) {
                    canonical |= OdtSignatureWriter.CANONICALIZATION.equals(transform.attributeValue(XName.of("Algorithm")));
                }
            }
            if (canonical) {
                try {
                    XElement root = ReaderGuard.parseXml(new String(data, StandardCharsets.UTF_8)).root();
                    data = root == null ? data : XmlCanonicalizer.canonicalize(root);
                } catch (XmlException exception) {
                    problems.add("The signed part '" + uri + "' is not well-formed XML.");
                    continue;
                }
            }

            XElement digest = reference.element(DS.name("DigestValue"));
            String expected = digest != null ? digest.value() : null;
            if (expected == null || !expected.equals(Base64.getEncoder().encodeToString(OdtSignatureWriter.sha256(data)))) {
                problems.add("The digest of '" + uri + "' is not valid.");
            }
        }

        return new OdtSignatureInfo(certificate, signedParts, problems.isEmpty(), problems);
    }

    /** {@code Convert.FromBase64String}: white space is ignored; null when the text is not Base64. */
    private static byte[] decodeBase64(String text) {
        try {
            return Base64.getDecoder().decode(text.replaceAll("[ \\t\\r\\n]", ""));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static X509Certificate readCertificate(XElement signature, List<String> problems) {
        List<XElement> elements = signature.descendants(DS.name("X509Certificate"));
        String value = elements.isEmpty() ? null : elements.get(0).value();
        if (value == null || value.isEmpty()) {
            return null;
        }
        byte[] bytes = decodeBase64(value);
        if (bytes == null) {
            problems.add("The X509 certificate is not valid: the value is not Base64.");
            return null;
        }
        try {
            return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(bytes));
        } catch (GeneralSecurityException exception) {
            problems.add("The X509 certificate is not valid: " + exception.getMessage());
            return null;
        }
    }
}
