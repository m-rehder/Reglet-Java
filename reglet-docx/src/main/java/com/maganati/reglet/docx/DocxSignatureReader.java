package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.CertificateChain;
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
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads and verifies the digital signatures of a DOCX package (OF-E02): the signature parts
 * ({@code _xmlsignatures/sig*.xml}), their XML signature over the parts of the package and the signed properties.
 */
public final class DocxSignatureReader {
    private static final XNamespace DS = DocxSignatureWriter.DS;

    private DocxSignatureReader() {}

    /**
     * Reads the signatures of a package. A package without a signature yields an empty list; a signature that does
     * not verify is returned with {@link DocxSignatureInfo#isValid()} false and the reasons in
     * {@link DocxSignatureInfo#problems()}. Input and total decompressed package data are subject to the reader limits.
     */
    public static List<DocxSignatureInfo> read(InputStream input) throws IOException {
        return read(input, DocxSignatureReadOptions.DEFAULT);
    }

    /** Reads the signatures and also evaluates the certificate chain against the trusted roots of {@code options}. */
    public static List<DocxSignatureInfo> read(InputStream input, DocxSignatureReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(options, "options");
        return readCore(ReaderGuard.readAllBounded(input, "DOCX signature"), options);
    }

    /** Reads the signatures of a package from its bytes. */
    public static List<DocxSignatureInfo> read(byte[] pkg) throws IOException {
        return readCore(pkg, DocxSignatureReadOptions.DEFAULT);
    }

    /** Reads the signatures and evaluates the certificate chain. */
    public static List<DocxSignatureInfo> read(byte[] pkg, DocxSignatureReadOptions options) throws IOException {
        Objects.requireNonNull(options, "options");
        return readCore(pkg, options);
    }

    private static List<DocxSignatureInfo> readCore(byte[] pkg, DocxSignatureReadOptions options) throws IOException {
        Objects.requireNonNull(pkg, "package");
        // A damaged package fails like in the document readers, not with a ZIP exception.
        return ReaderGuard.run("DOCX", () -> readPackage(pkg, options));
    }

    private static List<DocxSignatureInfo> readPackage(byte[] pkg, DocxSignatureReadOptions options) throws IOException {
        // An encrypted DOCX is a compound file; its signatures are in the package inside it.
        if (DocxAgileEncryption.isEncrypted(pkg)) {
            if (options.password() == null || options.password().isEmpty()) {
                throw new DocumentValidationException("The DOCX is encrypted; a password is required.");
            }
            pkg = DocxAgileEncryption.decrypt(pkg, options.password());
        }
        Map<String, byte[]> parts = ReaderGuard.readPackageParts(pkg, "DOCX signature");

        List<DocxSignatureInfo> result = new ArrayList<>();
        for (Map.Entry<String, byte[]> part : parts.entrySet()) {
            String name = part.getKey();
            if (!name.startsWith(DocxSignatureWriter.FOLDER) || !name.endsWith(".xml")) {
                continue;
            }
            result.add(verify(name, part.getValue(), parts, options));
        }
        return result;
    }

    private static DocxSignatureInfo verify(String partName, byte[] data, Map<String, byte[]> parts, DocxSignatureReadOptions options) {
        List<String> problems = new ArrayList<>();
        List<String> signedParts = new ArrayList<>();

        XDocument document;
        try {
            document = ReaderGuard.parseXml(new String(data, StandardCharsets.UTF_8));
        } catch (XmlException exception) {
            return DocxSignatureInfo.failed(partName + ": not well-formed XML (" + exception.getMessage() + ").");
        }

        XElement signature = document.root();
        if (signature == null || !signature.name().equals(DS.name("Signature"))) {
            return DocxSignatureInfo.failed(partName + ": the part holds no ds:Signature.");
        }

        XElement signedInfo = signature.element(DS.name("SignedInfo"));
        XElement signatureValueElement = signature.element(DS.name("SignatureValue"));
        String signatureValue = signatureValueElement != null ? signatureValueElement.value() : null;
        if (signedInfo == null || signatureValue == null || signatureValue.isEmpty()) {
            return DocxSignatureInfo.failed(partName + ": SignedInfo or SignatureValue is missing.");
        }

        X509Certificate certificate = readCertificate(signature, problems);

        // The signature over the canonical form of SignedInfo.
        if (certificate != null) {
            PublicKey publicKey = certificate.getPublicKey();
            if ("RSA".equals(publicKey.getAlgorithm())) {
                byte[] value = decodeBase64(signatureValue);
                if (value == null) {
                    problems.add(partName + ": the signature value is not Base64.");
                } else {
                    try {
                        Signature rsa = Signature.getInstance("SHA256withRSA");
                        rsa.initVerify(publicKey);
                        rsa.update(XmlCanonicalizer.canonicalize(signedInfo));
                        if (!rsa.verify(value)) {
                            problems.add(partName + ": the signature value does not match SignedInfo.");
                        }
                    } catch (GeneralSecurityException exception) {
                        problems.add(partName + ": the signature value does not match SignedInfo.");
                    }
                }
            } else {
                problems.add(partName + ": the certificate does not have an RSA public key.");
            }
        }

        // The digests of the references: a part of the package or the signed properties.
        for (XElement reference : signedInfo.elements(DS.name("Reference"))) {
            String uri = reference.attributeValue(XName.of("URI"));
            XElement digestElement = reference.element(DS.name("DigestValue"));
            String digest = digestElement != null ? digestElement.value() : null;
            if (uri == null || digest == null || digest.isEmpty()) {
                problems.add(partName + ": a reference has no URI or no digest.");
                continue;
            }

            if (uri.startsWith("#")) {
                verifySignedProperties(signature, uri, digest, problems, partName);
                continue;
            }

            String name = uri.startsWith("/") ? uri.substring(1) : uri;
            byte[] content = parts.get(name);
            if (content == null) {
                problems.add(partName + ": the signed part '" + uri + "' does not exist.");
                continue;
            }

            signedParts.add(name);
            if (!digestMatches(content, digest)) {
                problems.add(partName + ": the digest of '" + uri + "' does not match the content.");
            }
        }

        // A signature that covers no part of the package proves nothing about the document.
        if (signedParts.isEmpty()) {
            problems.add(partName + ": the signature covers no part of the package.");
        }

        // The chain: only with trusted roots; the certificates of KeyInfo build the path.
        Boolean trusted = null;
        List<String> chainProblems = new ArrayList<>();
        if (certificate != null && !options.trustedRoots().isEmpty()) {
            trusted = checkChain(certificate, signature, options, chainProblems);
        }

        return new DocxSignatureInfo(certificate, signedParts, problems.isEmpty(), trusted, chainProblems, problems);
    }

    private static List<XElement> x509Elements(XElement signature) {
        XElement keyInfo = signature.element(DS.name("KeyInfo"));
        XElement x509Data = keyInfo != null ? keyInfo.element(DS.name("X509Data")) : null;
        return x509Data != null ? x509Data.elements(DS.name("X509Certificate")) : List.of();
    }

    /** Builds the certificate chain against the trusted roots of the read options. */
    private static boolean checkChain(X509Certificate certificate, XElement signature, DocxSignatureReadOptions options, List<String> problems) {
        // The certificates of KeyInfo are the intermediate CAs the signature carries; an unreadable one is left out.
        List<X509Certificate> carried = new ArrayList<>();
        for (XElement element : x509Elements(signature)) {
            String encoded = element.value();
            if (encoded.isEmpty()) {
                continue;
            }
            byte[] bytes = decodeBase64(encoded);
            if (bytes == null) {
                continue;
            }
            try {
                carried.add(load(bytes));
            } catch (CertificateException exception) {
                // left out, as in .NET
            }
        }

        return CertificateChain.check(certificate, carried, options.trustedRoots(), options.checkRevocation(), null, problems);
    }

    /** The signed properties of the signature object (#idSignedProperties). */
    private static void verifySignedProperties(XElement signature, String uri, String digest, List<String> problems, String partName) {
        String id = uri.substring(1);
        XElement target = null;
        for (XElement element : signature.descendants()) {
            if (id.equals(element.attributeValue(XName.of("Id")))) {
                target = element;
                break;
            }
        }
        if (target == null) {
            problems.add(partName + ": the signed properties '" + uri + "' are missing.");
            return;
        }

        // An OPC signature as Word writes it lists the parts in a manifest inside the signed object; only the manifest
        // itself is checked here, not the parts it names, so such a signature must not count as valid.
        boolean manifest = false;
        for (XElement element : target.descendants(DS.name("Manifest"))) {
            manifest |= !element.elements(DS.name("Reference")).isEmpty();
        }
        if (manifest) {
            problems.add(partName + ": the parts listed in the manifest of '" + uri + "' cannot be verified (OPC signature with a manifest, as Word writes it).");
        }

        if (!digestMatches(XmlCanonicalizer.canonicalize(target), digest)) {
            problems.add(partName + ": the digest of the signed properties does not match.");
        }
    }

    private static boolean digestMatches(byte[] content, String digest) {
        return Base64.getEncoder().encodeToString(DocxSignatureWriter.sha256(content)).equals(digest.strip());
    }

    /** {@code Convert.FromBase64String}: white space is ignored, anything else that is not Base64 fails (null). */
    private static byte[] decodeBase64(String text) {
        try {
            return Base64.getDecoder().decode(text.replaceAll("[ \\t\\r\\n]", ""));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static X509Certificate load(byte[] bytes) throws CertificateException {
        return (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(bytes));
    }

    private static X509Certificate readCertificate(XElement signature, List<String> problems) {
        List<XElement> elements = x509Elements(signature);
        String encoded = elements.isEmpty() ? null : elements.get(0).value();
        if (encoded == null || encoded.isEmpty()) {
            problems.add("The signature carries no certificate.");
            return null;
        }

        byte[] bytes = decodeBase64(encoded);
        if (bytes == null) {
            problems.add("The certificate of the signature is not Base64.");
            return null;
        }
        try {
            return load(bytes);
        } catch (CertificateException | ClassCastException exception) {
            problems.add("The certificate of the signature is not valid X.509.");
            return null;
        }
    }
}
