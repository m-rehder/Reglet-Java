package com.maganati.reglet.compat;

import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XmlException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** DocxPackageValidator and OdtPackageValidator: the subset checks of the C# suite (parts, content types, relationships, manifest). */
final class PackageValidators {
    private static final String CONTENT_TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0";
    private static final String OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";

    private PackageValidators() {}

    private static Map<String, XDocument> load(Map<String, byte[]> entries, List<String> errors, boolean rels) {
        Map<String, XDocument> documents = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            if (!entry.getKey().endsWith(".xml") && !(rels && entry.getKey().endsWith(".rels"))) {
                continue;
            }
            try {
                documents.put(entry.getKey(), ReaderGuard.loadXml(entry.getValue()));
            } catch (XmlException exception) {
                errors.add("XML malformed: " + entry.getKey() + " (" + exception.getMessage() + ")");
            }
        }
        return documents;
    }

    private static Map<String, byte[]> entries(byte[] zip) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        Packages.entries(zip).forEach(entry -> entries.put(entry.name(), entry.data()));
        return entries;
    }

    static List<String> docx(byte[] zip) {
        List<String> errors = new ArrayList<>();
        Map<String, byte[]> entries = entries(zip);
        for (String part : List.of("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/_rels/document.xml.rels")) {
            if (!entries.containsKey(part)) {
                errors.add("Required part missing: " + part);
            }
        }
        Map<String, XDocument> documents = load(entries, errors, true);
        XDocument types = documents.get("[Content_Types].xml");
        if (types == null) {
            errors.add("Content types are missing or invalid.");
        } else {
            Set<String> defaults = new HashSet<>();
            types.root().elements(XName.of(CONTENT_TYPES, "Default")).forEach(element -> {
                String extension = element.attributeValue(XName.of("Extension"));
                if (extension != null) {
                    defaults.add(extension.toLowerCase(Locale.ROOT));
                }
            });
            Set<String> overrides = new HashSet<>();
            types.root().elements(XName.of(CONTENT_TYPES, "Override")).forEach(element -> overrides.add(element.attributeValue(XName.of("PartName"))));
            for (String name : entries.keySet()) {
                if (name.equals("[Content_Types].xml") || overrides.contains("/" + name)) {
                    continue;
                }
                int slash = name.lastIndexOf('/');
                int dot = name.lastIndexOf('.');
                String extension = dot > slash ? name.substring(dot + 1) : "";
                if (!defaults.contains(extension.toLowerCase(Locale.ROOT))) {
                    errors.add("No content type for " + name);
                }
            }
        }
        for (Map.Entry<String, XDocument> document : documents.entrySet()) {
            String name = document.getKey();
            if (!name.endsWith(".rels")) {
                continue;
            }
            Set<String> ids = new HashSet<>();
            String base = relsBase(name);
            for (XElement relationship : document.getValue().root().elements(XName.of(RELATIONSHIPS, "Relationship"))) {
                String id = relationship.attributeValue(XName.of("Id"));
                if (!ids.add(id == null ? "" : id)) {
                    errors.add("Duplicate relationship ID in " + name + ": " + id);
                }
                if ("External".equalsIgnoreCase(relationship.attributeValue(XName.of("TargetMode")))) {
                    continue;
                }
                String target = relationship.attributeValue(XName.of("Target"));
                if (!entries.containsKey(resolve(base, target == null ? "" : target))) {
                    errors.add("Relationship target missing (" + name + "): " + target);
                }
            }
        }
        // CT_Numbering: w:numIdMacAtCleanup comes after every w:num.
        XDocument numbering = documents.get("word/numbering.xml");
        if (numbering != null && numbering.root() != null) {
            boolean cleanup = false;
            for (XElement element : numbering.root().elements()) {
                if (cleanup && element.name().localName().equals("num")) {
                    errors.add("word/numbering.xml: a w:num after w:numIdMacAtCleanup.");
                    break;
                }
                cleanup |= element.name().localName().equals("numIdMacAtCleanup");
            }
        }
        return errors;
    }

    private static String relsBase(String relsName) {
        if (relsName.equals("_rels/.rels")) {
            return "";
        }
        int index = relsName.lastIndexOf("/_rels/");
        String source = relsName.substring(0, index) + "/" + relsName.substring(index + "/_rels/".length(), relsName.length() - ".rels".length());
        return source.substring(0, source.lastIndexOf('/') + 1);
    }

    private static String resolve(String base, String target) {
        List<String> segments = new ArrayList<>();
        for (String segment : (base + target).split("/", -1)) {
            switch (segment) {
                case "", "." -> { }
                case ".." -> {
                    if (!segments.isEmpty()) {
                        segments.remove(segments.size() - 1);
                    }
                }
                default -> segments.add(segment);
            }
        }
        return String.join("/", segments);
    }

    static List<String> odt(byte[] zip) {
        List<String> errors = new ArrayList<>();
        ByteBuffer header = ByteBuffer.wrap(zip).order(ByteOrder.LITTLE_ENDIAN);
        if (zip.length < 30 || header.getInt(0) != 0x04034B50) {
            errors.add("mimetype is not the first ZIP entry.");
        } else {
            int method = header.getShort(8) & 0xFFFF;
            int compressedSize = header.getInt(18);
            int nameLength = header.getShort(26) & 0xFFFF;
            int extraLength = header.getShort(28) & 0xFFFF;
            String name = new String(zip, 30, nameLength, StandardCharsets.US_ASCII);
            if (!name.equals("mimetype")) {
                errors.add("First entry is '" + name + "' instead of 'mimetype'.");
            }
            if (method != 0) {
                errors.add("mimetype is compressed.");
            }
            String data = new String(zip, 30 + nameLength + extraLength, compressedSize, StandardCharsets.US_ASCII);
            // A text template (.ott) keeps its own type when it is read and written again.
            if (!data.equals("application/vnd.oasis.opendocument.text") && !data.equals("application/vnd.oasis.opendocument.text-template")) {
                errors.add("mimetype content is '" + data + "'.");
            }
        }
        Map<String, byte[]> entries = entries(zip);
        for (String part : List.of("mimetype", "META-INF/manifest.xml", "content.xml", "styles.xml", "meta.xml")) {
            if (!entries.containsKey(part)) {
                errors.add("Required part missing: " + part);
            }
        }
        Map<String, XDocument> documents = load(entries, errors, false);
        XDocument manifest = documents.get("META-INF/manifest.xml");
        if (manifest == null) {
            errors.add("Manifest is missing or invalid.");
        } else {
            Set<String> listed = new HashSet<>();
            manifest.root().elements(XName.of(MANIFEST, "file-entry")).forEach(element -> listed.add(element.attributeValue(XName.of(MANIFEST, "full-path"))));
            for (String name : entries.keySet()) {
                if (!name.equals("mimetype") && !name.equals("META-INF/manifest.xml") && !listed.contains(name)) {
                    errors.add("Manifest does not list " + name + ".");
                }
            }
            if (!listed.contains("/")) {
                errors.add("Manifest root entry missing.");
            }
        }
        XDocument content = documents.get("content.xml");
        if (content != null && (content.root() == null || !content.root().name().equals(XName.of(OFFICE, "document-content")))) {
            errors.add("content.xml has no office:document-content as root.");
        }
        return errors;
    }
}
