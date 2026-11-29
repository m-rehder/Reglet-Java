package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.OpcNamespaces;
import com.maganati.reglet.internal.XmlCanonicalizer;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XmlParser;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.Signature;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Adds an OPC digital signature to a finished DOCX package (OF-E02, ECMA-376 Part 2 §10.2): the signature origin
 * part, one signature part with an XML signature (XMLDSig, RSA/SHA-256) over the parts of the package and the
 * relationships and content types that connect them.
 */
final class DocxSignatureWriter {
    /** The folder of the signature parts (ECMA-376 Part 2, 10.1.1). */
    static final String FOLDER = "_xmlsignatures/";

    /** The part name of the signature origin. */
    static final String ORIGIN_PART = FOLDER + "origin.sigs";

    /** The part name of the relationships of the signature origin. */
    static final String ORIGIN_RELATIONSHIPS_PART = FOLDER + "_rels/origin.sigs.rels";

    static final String ORIGIN_CONTENT_TYPE = "application/vnd.openxmlformats-package.digital-signature-origin";
    static final String SIGNATURE_CONTENT_TYPE = "application/vnd.openxmlformats-package.digital-signature-xmlsignature+xml";
    static final String ORIGIN_RELATIONSHIP = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin";
    static final String SIGNATURE_RELATIONSHIP = "http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/signature";

    /** The XMLDSig namespace. */
    static final XNamespace DS = XNamespace.get("http://www.w3.org/2000/09/xmldsig#");

    private static final String CANONICALIZATION_ALGORITHM = "http://www.w3.org/TR/2001/REC-xml-c14n-20010315";
    private static final String SIGNATURE_METHOD = "http://www.w3.org/2001/04/xmldsig-more#rsa-sha256";
    private static final String DIGEST_METHOD = "http://www.w3.org/2001/04/xmlenc#sha256";
    private static final String DECLARATION = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>";

    private DocxSignatureWriter() {}

    private record Part(String name, byte[] data) {}

    /**
     * Signs the package and returns the signed package. The input is not modified.
     *
     * @throws IllegalStateException the key cannot sign with RSA/SHA-256
     */
    static byte[] sign(byte[] pkg, DocxSignatureOptions options) {
        Objects.requireNonNull(pkg, "package");
        Objects.requireNonNull(options, "options");
        Cancellation.check();

        // A second signature goes next to the existing ones, so an earlier signature keeps its value and stays valid.
        List<Part> entries = readEntries(pkg);
        int index = nextIndex(entries);
        String signaturePartName = signaturePart(index);

        // The content types and the package relationships gain the signature entries first, so their digests cover
        // what the signed package holds.
        List<Part> updated = new ArrayList<>(entries.size());
        for (Part entry : entries) {
            updated.add(switch (entry.name()) {
                case "[Content_Types].xml" -> new Part(entry.name(), contentTypes(entry.data(), signaturePartName));
                case "_rels/.rels" -> new Part(entry.name(), rootRelationships(entry.data()));
                case ORIGIN_RELATIONSHIPS_PART -> new Part(entry.name(), originRelationships(entry.data(), index));
                default -> entry;
            });
        }
        entries = updated;
        List<Part> partsToSign = selectParts(entries, options);

        // The references: one per signed part (raw part bytes, no transform) and the signed properties.
        XElement signedInfo = new XElement(DS.name("SignedInfo"),
                new XElement(DS.name("CanonicalizationMethod"), new XAttribute(XName.of("Algorithm"), CANONICALIZATION_ALGORITHM)),
                new XElement(DS.name("SignatureMethod"), new XAttribute(XName.of("Algorithm"), SIGNATURE_METHOD)));
        for (Part part : partsToSign) {
            // A reference names the part with a leading slash (ECMA-376 Part 2, 10.2.1.1).
            signedInfo.add(reference("/" + part.name(), null, sha256(part.data())));
        }

        XElement properties = signedProperties(OffsetDateTime.now());
        byte[] propertiesBytes = XmlCanonicalizer.canonicalize(properties);
        signedInfo.add(reference("#idSignedProperties", SIGNATURE_RELATIONSHIP, sha256(propertiesBytes)));

        // The signed bytes are the canonical form of SignedInfo; the file stores exactly that.
        byte[] signedBytes = XmlCanonicalizer.canonicalize(signedInfo);
        byte[] signature;
        try {
            Signature rsa = Signature.getInstance("SHA256withRSA");
            rsa.initSign(options.privateKey());
            rsa.update(signedBytes);
            signature = rsa.sign();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("The signature key cannot sign with RSA/SHA-256: " + exception.getMessage(), exception);
        }

        XElement x509Data = new XElement(DS.name("X509Data"), new XElement(DS.name("X509Certificate"), base64(encoded(options.certificate()))));
        for (X509Certificate certificate : options.additionalCertificates()) {
            x509Data.add(new XElement(DS.name("X509Certificate"), base64(encoded(certificate))));
        }
        XElement keyInfo = new XElement(DS.name("KeyInfo"), x509Data);

        // The signed subtrees are written as the exact bytes that were signed and digested (WriteRaw).
        byte[] signatureXml = signaturePartXml(base64(signature), keyInfo, signedBytes, propertiesBytes);

        return writePackage(entries, signaturePartName, signatureXml, index);
    }

    private static byte[] encoded(X509Certificate certificate) {
        try {
            return certificate.getEncoded();
        } catch (CertificateEncodingException exception) {
            throw new IllegalStateException("The signature certificate cannot be encoded.", exception);
        }
    }

    private static String base64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** The index of the signature part this run writes. */
    private static int nextIndex(List<Part> entries) {
        int index = 1;
        while (true) {
            String name = signaturePart(index);
            if (entries.stream().noneMatch(entry -> entry.name().equals(name))) {
                return index;
            }
            index++;
        }
    }

    /** Writes the signature part with the canonical subtrees as raw bytes. */
    private static byte[] signaturePartXml(String signatureValue, XElement keyInfo, byte[] signedInfo, byte[] properties) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (XmlWriter writer = new XmlWriter(buffer, false)) {
            writer.writeStartDocument(true);
            writer.writeStartElement("Signature", DS.uri());
            writer.writeAttributeString("Id", "idPackageSignature");
            writer.writeRaw(new String(signedInfo, StandardCharsets.UTF_8));
            writer.writeElementString("SignatureValue", DS.uri(), signatureValue);
            keyInfo.writeTo(writer);
            writer.writeRaw(new String(properties, StandardCharsets.UTF_8));
            writer.writeEndElement();
            writer.writeEndDocument();
        }
        return buffer.toByteArray();
    }

    /** The parts the signature covers: every part except the signature parts. */
    private static List<Part> selectParts(List<Part> entries, DocxSignatureOptions options) {
        List<String> requested = options.parts();
        if (requested != null && !requested.isEmpty()) {
            List<Part> result = new ArrayList<>(requested.size());
            for (String name : requested) {
                String normalized = name.startsWith("/") ? name : "/" + name;
                Part entry = entries.stream().filter(candidate -> candidate.name().equals(normalized.substring(1))).findFirst().orElse(null);
                if (entry == null) {
                    throw new DocumentValidationException("The part '" + name + "' to sign does not exist in the package.");
                }
                result.add(entry);
            }
            return result;
        }

        // The package plumbing stays out of the signature: a further signature has to change the content types and the
        // package relationships, and it must not invalidate this one.
        List<Part> result = new ArrayList<>();
        for (Part entry : entries) {
            if (!entry.name().startsWith(FOLDER) && !entry.name().equals("[Content_Types].xml") && !entry.name().equals("_rels/.rels")) {
                result.add(entry);
            }
        }
        return result;
    }

    private static XElement reference(String uri, String type, byte[] digest) {
        XElement reference = new XElement(DS.name("Reference"), new XAttribute(XName.of("URI"), uri));
        if (type != null) {
            reference.add(new XAttribute(XName.of("Type"), type));
        }
        reference.add(new XElement(DS.name("DigestMethod"), new XAttribute(XName.of("Algorithm"), DIGEST_METHOD)));
        reference.add(new XElement(DS.name("DigestValue"), base64(digest)));
        return reference;
    }

    /** The Office signature properties (the time of the signature) as the {@code Object} of the signature. */
    private static XElement signedProperties(OffsetDateTime time) {
        XNamespace properties = XNamespace.get("http://schemas.openxmlformats.org/package/2006/digital-signature/signature-properties");
        XNamespace mdssi = XNamespace.get("http://schemas.openxmlformats.org/package/2006/digital-signature");

        String value = time.withOffsetSameInstant(ZoneOffset.UTC).format(DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT));
        return new XElement(DS.name("Object"),
                new XAttribute(XName.of("Id"), "idSignedProperties"),
                new XElement(properties.name("SignatureProperties"),
                        new XAttribute(XNamespace.XMLNS.name("mdssi"), mdssi.uri()),
                        new XElement(properties.name("SignatureProperty"),
                                new XAttribute(XName.of("Id"), "idSignatureTime"),
                                new XAttribute(XName.of("Target"), "#idPackageSignature"),
                                new XElement(mdssi.name("SignatureTime"),
                                        new XElement(mdssi.name("Format"), "YYYY-MM-DDThh:mm:ssTZD"),
                                        new XElement(mdssi.name("Value"), value)))));
    }

    /** Reads all entries of the package (the input stays untouched). */
    private static List<Part> readEntries(byte[] pkg) {
        try {
            ZipReader zip = new ZipReader(pkg);
            List<Part> entries = new ArrayList<>(zip.entries().size());
            for (ZipReader.Entry entry : zip.entries()) {
                try (InputStream stream = entry.open()) {
                    entries.add(new Part(entry.fullName(), stream.readAllBytes()));
                }
            }
            return entries;
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Writes the package with the signature parts, the content types and the relationships. */
    private static byte[] writePackage(List<Part> entries, String signaturePartName, byte[] signatureXml, int index) {
        byte[] originBytes = (DECLARATION + "\r\n").getBytes(StandardCharsets.UTF_8);

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (Part entry : entries) {
                Cancellation.check();
                if (entry.name().equals(ORIGIN_PART)) {
                    continue; // written once below
                }
                writeEntry(zip, entry.name(), entry.data());
            }

            writeEntry(zip, ORIGIN_PART, originBytes);
            writeEntry(zip, signaturePartName, signatureXml);
            if (entries.stream().noneMatch(entry -> entry.name().equals(ORIGIN_RELATIONSHIPS_PART))) {
                writeEntry(zip, ORIGIN_RELATIONSHIPS_PART, originRelationships(null, index));
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return output.toByteArray();
    }

    /** The part name of the n-th signature. */
    static String signaturePart(int index) {
        return FOLDER + "sig" + index + ".xml";
    }

    private static void writeEntry(ZipOutputStream zip, String name, byte[] data) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
    }

    /** Parts of a read package are foreign XML: parsed within the depth limit, since signing walks them recursively. */
    private static XDocument parse(byte[] data) {
        return XmlParser.parse(new String(data, StandardCharsets.UTF_8), false, true);
    }

    private static byte[] serialize(XDocument document) {
        return (DECLARATION + "\n" + document.toString()).getBytes(StandardCharsets.UTF_8);
    }

    /** Adds the content type overrides of the signature parts that are missing. */
    private static byte[] contentTypes(byte[] data, String signaturePartName) {
        XNamespace contentTypes = XNamespace.get(OpcNamespaces.CONTENT_TYPES);
        XDocument document = parse(data);
        XElement root = document.root();
        if (root == null) {
            throw new DocumentValidationException("The package has no content types part.");
        }

        Set<String> existing = new HashSet<>();
        for (XElement element : root.elements(contentTypes.name("Override"))) {
            String partName = element.attributeValue(XName.of("PartName"));
            if (partName != null) {
                existing.add(partName);
            }
        }

        String[][] added = { { ORIGIN_PART, ORIGIN_CONTENT_TYPE }, { signaturePartName, SIGNATURE_CONTENT_TYPE } };
        for (String[] entry : added) {
            if (!existing.contains("/" + entry[0])) {
                root.add(new XElement(contentTypes.name("Override"),
                        new XAttribute(XName.of("PartName"), "/" + entry[0]),
                        new XAttribute(XName.of("ContentType"), entry[1])));
            }
        }
        return serialize(document);
    }

    /** Adds the relationship of the package to the signature origin part, once. */
    private static byte[] rootRelationships(byte[] data) {
        XNamespace relationships = XNamespace.get(OpcNamespaces.RELATIONSHIPS);
        XDocument document = parse(data);
        XElement root = document.root();
        if (root == null) {
            throw new DocumentValidationException("The package has no relationships part.");
        }
        boolean present = root.elements(relationships.name("Relationship")).stream()
                .anyMatch(element -> ORIGIN_RELATIONSHIP.equals(element.attributeValue(XName.of("Type"))));
        if (!present) {
            root.add(new XElement(relationships.name("Relationship"),
                    new XAttribute(XName.of("Id"), "rIdSignatureOrigin"),
                    new XAttribute(XName.of("Type"), ORIGIN_RELATIONSHIP),
                    new XAttribute(XName.of("Target"), ORIGIN_PART)));
        }
        return serialize(document);
    }

    /** The relationships of the origin part to the signature parts. */
    private static byte[] originRelationships(byte[] data, int index) {
        XNamespace relationships = XNamespace.get(OpcNamespaces.RELATIONSHIPS);
        XDocument document = data == null ? new XDocument(new XElement(relationships.name("Relationships"))) : parse(data);

        XElement root = document.root();
        if (root == null) {
            throw new DocumentValidationException("The signature origin has no relationships part.");
        }
        String target = signaturePart(index).substring(FOLDER.length());
        Set<String> ids = new HashSet<>();
        for (XElement element : root.elements(relationships.name("Relationship"))) {
            String id = element.attributeValue(XName.of("Id"));
            if (id != null) {
                ids.add(id);
            }
        }

        int number = 1;
        while (ids.contains("rId" + number)) {
            number++;
        }

        root.add(new XElement(relationships.name("Relationship"),
                new XAttribute(XName.of("Id"), "rId" + number),
                new XAttribute(XName.of("Type"), SIGNATURE_RELATIONSHIP),
                new XAttribute(XName.of("Target"), target)));
        return serialize(document);
    }
}
