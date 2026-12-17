package com.maganati.reglet.docx;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipTimestamp;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDeclaration;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XProcessingInstruction;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Flat OPC (ADR-0053 phase 2): a DOCX package as one XML file, as Word saves a "Word XML Document" ({@code .xml}). Each part
 * is a {@code pkg:part} with its name and content type, XML parts inline ({@code pkg:xmlData}), the others in Base64
 * ({@code pkg:binaryData}). The conversion keeps every part as it is, without going through the model.
 */
public final class DocxFlatOpc {
    private static final XNamespace PKG = XNamespace.get("http://schemas.microsoft.com/office/2006/xmlPackage");
    private static final XNamespace CONTENT_TYPES = XNamespace.get("http://schemas.openxmlformats.org/package/2006/content-types");
    private static final String CONTENT_TYPES_PART = "[Content_Types].xml";
    private static final int MAX_PARTS = 10_000;

    private DocxFlatOpc() {}

    /**
     * Converts a Flat OPC file into a DOCX package.
     *
     * @param flat the Flat OPC XML
     * @param docx receives the DOCX package
     * @throws DocumentValidationException the XML is not a Flat OPC package or exceeds a limit
     */
    public static void toDocx(InputStream flat, OutputStream docx) throws IOException {
        Objects.requireNonNull(flat, "flat");
        Objects.requireNonNull(docx, "docx");
        docx.write(toPackage(ReaderGuard.readAllBounded(flat, "Flat OPC")));
    }

    /**
     * Converts a DOCX package into a Flat OPC file.
     *
     * @param docx the DOCX package (not encrypted)
     * @param flat receives the Flat OPC XML (UTF-8)
     * @throws DocumentValidationException the package is damaged or encrypted
     */
    public static void fromDocx(InputStream docx, OutputStream flat) throws IOException {
        Objects.requireNonNull(docx, "docx");
        Objects.requireNonNull(flat, "flat");
        flat.write(fromPackage(ReaderGuard.readAllBounded(docx, "DOCX")));
    }

    /** Whether the bytes are XML rather than a ZIP package or compound file (a Flat OPC candidate). */
    static boolean isXml(byte[] bytes) {
        // UTF-16 with a byte order mark (the XML reader decodes it).
        if (bytes.length >= 4 && (bytes[0] == (byte) 0xFF && bytes[1] == (byte) 0xFE && bytes[2] == '<' && bytes[3] == 0
            || bytes[0] == (byte) 0xFE && bytes[1] == (byte) 0xFF && bytes[2] == 0 && bytes[3] == '<')) {
            return true;
        }
        int start = bytes.length >= 3 && bytes[0] == (byte) 0xEF && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF ? 3 : 0;
        while (start < bytes.length && (bytes[start] == ' ' || bytes[start] == '\t' || bytes[start] == '\r' || bytes[start] == '\n')) {
            start++;
        }
        return start < bytes.length && bytes[start] == '<';
    }

    static byte[] toPackage(byte[] flat) throws IOException {
        // Base64 makes the parts a third larger than the decoded limit allows; beyond that (plus room for the markup) the
        // file is refused before it is parsed, which takes several times its size in memory.
        if (flat.length > ReaderGuard.MAX_DECODED_BYTES / 3L * 4 + 32L * 1024 * 1024) {
            throw new DocumentValidationException("The Flat OPC file exceeds the size limit.");
        }
        return ReaderGuard.run("Flat OPC", () -> {
            // Whitespace is kept: it is text in w:t and the parts are written back as they came.
            XElement root = ReaderGuard.loadXml(flat).root();
            if (root == null || !root.name().equals(PKG.name("package"))) {
                throw new DocumentValidationException("The XML is not a Flat OPC package (pkg:package).");
            }
            Map<String, byte[]> parts = new LinkedHashMap<>();
            XElement types = new XElement(CONTENT_TYPES.name("Types"));
            parts.put(CONTENT_TYPES_PART, new byte[0]);
            Set<String> names = new HashSet<>();
            long total = 0;
            for (XElement part : root.elements(PKG.name("part"))) {
                if (names.size() >= MAX_PARTS) {
                    throw new DocumentValidationException("The Flat OPC package has too many parts.");
                }
                String name = Objects.requireNonNullElse(part.attributeValue(PKG.name("name")), "");
                String contentType = Objects.requireNonNullElse(part.attributeValue(PKG.name("contentType")), "");
                if (!isPartName(name) || contentType.isEmpty() || !names.add(name.toUpperCase(Locale.ROOT))) {
                    throw new DocumentValidationException("The Flat OPC part '" + name + "' has no valid name or content type, or comes twice.");
                }
                byte[] data = partData(part, name);
                total += data.length;
                ReaderGuard.checkDecodedLength(total, "Flat OPC");
                parts.put(name.substring(1), data);
                types.add(new XElement(CONTENT_TYPES.name("Override"), new XAttribute(XName.of("PartName"), name), new XAttribute(XName.of("ContentType"), contentType)));
            }
            parts.put(CONTENT_TYPES_PART, serialize(types));
            return zip(parts);
        });
    }

    private static byte[] partData(XElement part, String name) {
        XElement xmlData = part.element(PKG.name("xmlData"));
        if (xmlData != null) {
            List<XElement> elements = xmlData.elements();
            if (elements.size() != 1) {
                throw new DocumentValidationException("The Flat OPC part '" + name + "' must hold one XML element.");
            }
            return serialize(withAncestorNamespaces(elements.get(0)));
        }
        XElement binaryData = part.element(PKG.name("binaryData"));
        if (binaryData == null) {
            throw new DocumentValidationException("The Flat OPC part '" + name + "' has no data.");
        }
        return Base64.getDecoder().decode(binaryData.value().replaceAll("[ \\t\\r\\n]", ""));
    }

    static byte[] fromPackage(byte[] docx) throws IOException {
        return ReaderGuard.run("DOCX", () -> {
            Map<String, byte[]> parts = ReaderGuard.readPackageParts(docx, "DOCX");
            byte[] typesBytes = parts.get(CONTENT_TYPES_PART);
            if (typesBytes == null) {
                throw new DocumentValidationException("The DOCX package has no [Content_Types].xml.");
            }
            XElement types = ReaderGuard.loadXml(typesBytes).root();
            Map<String, String> defaults = contentTypes(types, "Default", "Extension");
            Map<String, String> overrides = contentTypes(types, "Override", "PartName");
            XElement root = new XElement(PKG.name("package"), new XAttribute(XNamespace.XMLNS.name("pkg"), PKG.uri()));

            // Relationships first, as Word writes them; then the parts in package order.
            List<String> entries = new ArrayList<>(parts.keySet().stream().filter(entry -> entry.endsWith(".rels")).toList());
            entries.addAll(parts.keySet().stream().filter(entry -> !entry.endsWith(".rels")).toList());
            for (String entry : entries) {
                // A signature covers the part bytes, which Flat OPC does not keep: it is left out with its origin.
                if (entry.equals(CONTENT_TYPES_PART) || entry.endsWith("/") || DocxPackageBuilder.startsWithIgnoreCase(entry, "_xmlsignatures/")) {
                    continue;
                }
                String file = entry.substring(entry.lastIndexOf('/') + 1);
                String contentType = overrides.get("/" + entry);
                if (contentType == null) {
                    contentType = defaults.getOrDefault(file.substring(file.lastIndexOf('.') + 1), "application/octet-stream");
                }
                XElement part = new XElement(PKG.name("part"), new XAttribute(PKG.name("name"), "/" + entry), new XAttribute(PKG.name("contentType"), contentType));
                // XML parts inline (not images such as SVG, which Word keeps as bytes); a part that does not parse stays bytes.
                String lower = contentType.toLowerCase(Locale.ROOT);
                XElement element = lower.endsWith("xml") && !lower.startsWith("image/") ? tryParse(parts.get(entry)) : null;
                if (element == null) {
                    part.add(new XAttribute(PKG.name("compression"), "store"));
                    part.add(new XElement(PKG.name("binaryData"), Base64.getMimeEncoder(76, new byte[] {'\n'}).encodeToString(parts.get(entry))));
                } else {
                    if (entry.equals("_rels/.rels")) {
                        for (XElement relationship : List.copyOf(element.elements())) {
                            String type = relationship.attributeValue(XName.of("Type"));
                            if (type != null && type.endsWith("/digital-signature/origin")) {
                                relationship.remove();
                            }
                        }
                    }
                    part.add(new XElement(PKG.name("xmlData"), element));
                }
                root.add(part);
            }
            // The processing instruction lets Windows open the file with Word.
            return new XDocument(new XDeclaration("1.0", "UTF-8", "yes"), new XProcessingInstruction("mso-application", "progid=\"Word.Document\""), root).toBytes();
        });
    }

    /** Content types by extension or part name; the first entry of a key counts, as a duplicate does not stop the reader either. */
    private static Map<String, String> contentTypes(XElement types, String element, String key) {
        Map<String, String> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (XElement type : types == null ? List.<XElement>of() : types.elements(CONTENT_TYPES.name(element))) {
            result.putIfAbsent(Objects.requireNonNullElse(type.attributeValue(XName.of(key)), ""), Objects.requireNonNullElse(type.attributeValue(XName.of("ContentType")), ""));
        }
        return result;
    }

    /**
     * The part's root element with the namespace declarations of its ancestors (pkg:package, pkg:part, pkg:xmlData) it does
     * not declare itself, so prefixes keep their names: mc:Ignorable lists prefixes, not namespaces.
     */
    private static XElement withAncestorNamespaces(XElement content) {
        XElement copy = new XElement(content);
        for (XElement ancestor : content.ancestors()) {
            for (XAttribute attribute : ancestor.attributes()) {
                if (attribute.isNamespaceDeclaration() && !attribute.value().equals(PKG.uri()) && copy.attribute(attribute.name()) == null) {
                    copy.add(new XAttribute(attribute.name(), attribute.value()));
                }
            }
        }
        return copy;
    }

    /** A part name as OPC allows it: absolute, no empty or dot segments, no backslash, no drive (a colon). */
    private static boolean isPartName(String name) {
        if (name.length() <= 1 || name.length() >= 1024 || name.charAt(0) != '/' || name.indexOf('\\') >= 0 || name.indexOf(':') >= 0
            || name.equalsIgnoreCase("/" + CONTENT_TYPES_PART)) {
            return false;
        }
        for (String segment : name.substring(1).split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private static XElement tryParse(byte[] data) {
        try {
            return ReaderGuard.loadXml(data).root();
        } catch (XmlException exception) {
            return null;
        }
    }

    private static byte[] serialize(XElement element) {
        return new XDocument(new XDeclaration("1.0", "UTF-8", "yes"), element).toBytes();
    }

    /** A package of the parts in their order; a fixed time, so the same input always gives the same bytes. */
    static byte[] zip(Map<String, byte[]> parts) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> part : parts.entrySet()) {
                ZipEntry entry = new ZipEntry(part.getKey());
                entry.setTimeLocal(ZipTimestamp.FIXED);
                zip.putNextEntry(entry);
                zip.write(part.getValue());
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
