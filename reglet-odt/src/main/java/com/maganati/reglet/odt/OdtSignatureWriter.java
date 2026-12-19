package com.maganati.reglet.odt;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.XmlCanonicalizer;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlException;
import com.maganati.reglet.internal.xml.XmlParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipOutputStream;

/**
 * Adds an ODF 1.3 digital signature to a finished ODT package (OF-E05): one XML signature over every file in the
 * package, stored in {@code META-INF/documentsignatures.xml}. XML parts are canonicalized (C14N) and SHA-256
 * digested; binary and encrypted parts are digested as raw octets. The signature file itself is not signed and stays
 * unencrypted.
 */
final class OdtSignatureWriter {
    static final String SIGNATURE_PART_NAME = "META-INF/documentsignatures.xml";

    static final XNamespace DS = XNamespace.get("http://www.w3.org/2000/09/xmldsig#");
    static final XNamespace DSIG = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:digitalsignature:1.0");
    private static final XNamespace MANIFEST = XNamespace.get(OdtNamespaces.MANIFEST);

    static final String CANONICALIZATION = "http://www.w3.org/TR/2001/REC-xml-c14n-20010315";
    private static final String SIGNATURE_METHOD = "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256";
    private static final String DIGEST_METHOD = "http://www.w3.org/2001/04/xmlenc#sha256";

    private OdtSignatureWriter() {}

    private record PackageEntry(String name, byte[] data, boolean compressed) {}

    /**
     * Signs the package and returns the signed package; the input is not modified.
     *
     * @throws IllegalStateException the key cannot sign
     */
    static byte[] sign(byte[] packageBytes, OdtSignatureOptions options) throws IOException {
        Objects.requireNonNull(packageBytes, "package");
        Objects.requireNonNull(options, "options");
        Cancellation.check();

        List<PackageEntry> entries = readEntries(new ZipReader(packageBytes));
        Set<String> encrypted = encryptedParts(entries);
        PackageEntry existingSignature = entries.stream().filter(entry -> entry.name().equals(SIGNATURE_PART_NAME)).findFirst().orElse(null);
        XElement signatures;
        if (existingSignature == null) {
            // No dsig:version, as LibreOffice writes it: its prefix would be in scope of the signature, and LibreOffice
            // verifies the signature element rebuilt without the declarations of the root, so it found the signature invalid.
            signatures = new XElement(DSIG.name("document-signatures"));
        } else {
            signatures = XmlParser.parse(new String(existingSignature.data(), StandardCharsets.UTF_8), false, true).root();
            if (signatures == null) {
                throw new DocumentValidationException("The ODF signature part has no root element.");
            }
        }

        List<XElement> references = new ArrayList<>();
        for (PackageEntry entry : entries) {
            if (entry.name().equals(SIGNATURE_PART_NAME)) {
                continue;
            }

            byte[] data = entry.data();
            boolean canonical = false;
            if (!encrypted.contains(entry.name()) && entry.name().toLowerCase(Locale.ROOT).endsWith(".xml")) {
                byte[] canonicalData = tryCanonicalize(data);
                if (canonicalData != null) {
                    canonical = true;
                    data = canonicalData;
                }
            }
            references.add(reference(entry.name(), sha256(data), canonical));
        }

        XElement signedInfo = new XElement(DS.name("SignedInfo"),
                new XElement(DS.name("CanonicalizationMethod"), new XAttribute(XName.of("Algorithm"), CANONICALIZATION)),
                new XElement(DS.name("SignatureMethod"), new XAttribute(XName.of("Algorithm"), SIGNATURE_METHOD)),
                references.toArray());
        XElement x509Data = new XElement(DS.name("X509Data"), new XElement(DS.name("X509Certificate"), base64(options.certificate())));
        for (X509Certificate certificate : options.additionalCertificates()) {
            x509Data.add(new XElement(DS.name("X509Certificate"), base64(certificate)));
        }
        XElement keyInfo = new XElement(DS.name("KeyInfo"), x509Data);

        // The SignedInfo is signed in the namespace context of the parsed signature file. Building, serializing and
        // re-parsing first makes the in-scope namespace declarations explicit, so a verifier that parses the written
        // file and canonicalizes the same element obtains the exact bytes that were signed.
        String id = nextId(signatures);
        signatures.add(new XElement(DS.name("Signature"), new XAttribute(XName.of("Id"), id), signedInfo,
                new XElement(DS.name("SignatureValue")), keyInfo));
        // XDocument.ToString leaves the declaration out.
        String unsigned = new XDocument(signatures).toString();
        XDocument parsed = XDocument.parse(unsigned, true);
        XElement parsedSignature = null;
        for (XElement element : parsed.root().elements(DS.name("Signature"))) {
            if (id.equals(element.attributeValue(XName.of("Id")))) {
                parsedSignature = element;
            }
        }
        XElement parsedSignedInfo = parsedSignature.element(DS.name("SignedInfo"));
        if (parsedSignedInfo == null) {
            throw new DocumentValidationException("The ODF signature has no SignedInfo.");
        }
        byte[] signedBytes = XmlCanonicalizer.canonicalize(parsedSignedInfo);
        byte[] signature;
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(options.privateKey());
            rsa.update(signedBytes);
            signature = rsa.sign();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("The signature certificate has no RSA private key.", exception);
        }
        parsedSignature.element(DS.name("SignatureValue")).setValue(Base64.getEncoder().encodeToString(signature));

        return writePackage(entries, parsed.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static String base64(X509Certificate certificate) {
        try {
            return Base64.getEncoder().encodeToString(certificate.getEncoded());
        } catch (CertificateEncodingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static byte[] writePackage(List<PackageEntry> entries, byte[] signature) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream target = new ZipOutputStream(output)) {
            for (PackageEntry entry : entries) {
                if (entry.name().equals("mimetype")) {
                    OdtZip.write(target, entry.name(), entry.data(), false);
                    break;
                }
            }

            for (PackageEntry entry : entries) {
                if (entry.name().equals("mimetype") || entry.name().equals(SIGNATURE_PART_NAME)) {
                    continue;
                }
                OdtZip.write(target, entry.name(), entry.data(), entry.compressed());
            }

            OdtZip.write(target, SIGNATURE_PART_NAME, signature, true);
        }
        return output.toByteArray();
    }

    private static List<PackageEntry> readEntries(ZipReader archive) throws IOException {
        List<PackageEntry> entries = new ArrayList<>(archive.entries().size());
        for (ZipReader.Entry entry : archive.entries()) {
            byte[] data;
            try (InputStream stream = entry.open()) {
                data = stream.readAllBytes();
            }
            entries.add(new PackageEntry(entry.fullName(), data, entry.compressedLength() < entry.length()));
        }
        return entries;
    }

    private static Set<String> encryptedParts(List<PackageEntry> entries) {
        Set<String> result = new HashSet<>();
        PackageEntry manifest = entries.stream().filter(entry -> entry.name().equals("META-INF/manifest.xml")).findFirst().orElse(null);
        if (manifest == null) {
            return result;
        }
        try {
            XDocument document = XmlParser.parse(new String(manifest.data(), StandardCharsets.UTF_8), false, true);
            for (XElement entry : document.descendants(MANIFEST.name("file-entry"))) {
                String name = entry.attributeValue(MANIFEST.name("full-path"));
                if (name != null && entry.element(MANIFEST.name("encryption-data")) != null) {
                    result.add(name);
                }
            }
        } catch (XmlException exception) {
            // A malformed manifest is not a reason to refuse signing; the parts are signed raw.
        }
        return result;
    }

    private static byte[] tryCanonicalize(byte[] data) {
        try {
            XElement root = XmlParser.parse(new String(data, StandardCharsets.UTF_8), false, true).root();
            return root == null ? null : XmlCanonicalizer.canonicalize(root);
        } catch (XmlException exception) {
            return null;
        }
    }

    private static XElement reference(String name, byte[] digest, boolean canonical) {
        XElement reference = new XElement(DS.name("Reference"), new XAttribute(XName.of("URI"), name),
                new XElement(DS.name("DigestMethod"), new XAttribute(XName.of("Algorithm"), DIGEST_METHOD)),
                new XElement(DS.name("DigestValue"), Base64.getEncoder().encodeToString(digest)));
        if (canonical) {
            reference.addFirst(new XElement(DS.name("Transforms"),
                    new XElement(DS.name("Transform"), new XAttribute(XName.of("Algorithm"), CANONICALIZATION))));
        }
        return reference;
    }

    private static String nextId(XElement signatures) {
        Set<String> ids = new HashSet<>();
        for (XElement signature : signatures.elements(DS.name("Signature"))) {
            String id = signature.attributeValue(XName.of("Id"));
            if (id != null) {
                ids.add(id);
            }
        }
        int index = 1;
        while (ids.contains(String.format("ID%06d", index))) {
            index++;
        }
        return String.format("ID%06d", index);
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
