package com.maganati.reglet.validation;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * ODF packages (ODF 1.3 part 2): the mimetype entry first, stored and without an extra field; the manifest listing every
 * file and only existing ones, with the package's media type; every XML part well-formed; content, styles, meta and
 * settings parts and the manifest valid against the ODF 1.3 or 1.4 RELAX NG schema (foreign markup removed first).
 */
final class OdfValidator {
    private static final String MANIFEST = "META-INF/manifest.xml";
    private static final XNamespace M = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:manifest:1.0");
    private static final XNamespace OFFICE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:office:1.0");

    private OdfValidator() {}

    static String validate(byte[] data, ZipReader zip, IssueList issues) throws IOException {
        ZipReader.Entry mimeEntry = zip.entry("mimetype");
        String mimetype = mimeEntry != null ? readText(mimeEntry) : null;
        String format = switch (mimetype != null ? mimetype : "") {
            case "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.text-template" -> "ODT";
            case "application/vnd.oasis.opendocument.spreadsheet", "application/vnd.oasis.opendocument.spreadsheet-template" -> "ODS";
            case "application/vnd.oasis.opendocument.presentation" -> "ODP";
            case "application/vnd.oasis.opendocument.graphics" -> "ODG";
            default -> "ODF";
        };
        issues.setFormat(format);
        checkMimetypeEntry(data, mimetype, issues);

        Map<String, ZipReader.Entry> files = new LinkedHashMap<>();
        for (ZipReader.Entry entry : zip.entries()) {
            if (!entry.fullName().endsWith("/") && files.putIfAbsent(entry.fullName(), entry) != null) {
                issues.error("[package]", null, "The entry '" + entry.fullName() + "' occurs twice in the package.");
            }
        }
        Set<String> encrypted = new HashSet<>();
        ZipReader.Entry manifestEntry = zip.entry(MANIFEST);
        if (manifestEntry == null) {
            issues.error("[package]", null, "The package has no " + MANIFEST + ".");
        } else {
            XDocument manifest = PackageXml.load(manifestEntry, issues);
            XElement root = manifest != null ? manifest.root() : null;
            if (root != null) {
                OdfSchemas.validate(OdfSchemas.manifest(root.attributeValue(M.name("version"))), root, MANIFEST, issues);
                if (!root.name().equals(M.name("manifest"))) {
                    issues.error(MANIFEST, PackageXml.line(root), "The root element is not manifest:manifest.");
                }
                Set<String> listed = new HashSet<>();
                for (XElement entry : root.elements(M.name("file-entry"))) {
                    String path = entry.attributeValue(M.name("full-path"));
                    Integer line = PackageXml.line(entry);
                    if (path == null) {
                        issues.error(MANIFEST, line, "A file-entry has no manifest:full-path.");
                        continue;
                    }
                    listed.add(path);
                    if (entry.element(M.name("encryption-data")) != null) {
                        encrypted.add(path);
                    }
                    if (path.equals("/")) {
                        String mediaType = entry.attributeValue(M.name("media-type"));
                        if (mimetype != null && !mimetype.equals(mediaType)) {
                            issues.error(MANIFEST, line, "The media type of '/' is '" + (mediaType != null ? mediaType : "") + "', but the mimetype entry says '" + mimetype + "'.");
                        }
                    } else if (!path.endsWith("/") && !files.containsKey(path)) {
                        issues.error(MANIFEST, line, "The manifest lists '" + path + "', which is not in the package.");
                    }
                }
                if (!listed.contains("/")) {
                    issues.error(MANIFEST, null, "The manifest has no entry for the package itself ('/').");
                }
                for (String name : files.keySet()) {
                    if (!name.equals("mimetype") && !name.startsWith("META-INF/") && !listed.contains(name)) {
                        issues.error(MANIFEST, null, "'" + name + "' is in the package but not in the manifest; LibreOffice reports such a file as corrupt.");
                    }
                }
            }
        }
        for (Map.Entry<String, ZipReader.Entry> file : files.entrySet()) {
            String name = file.getKey();
            if (!OoxmlValidator.fold(name).endsWith(".XML") || name.equals(MANIFEST) || encrypted.contains(name)) {
                continue;
            }
            Cancellation.check();
            XDocument document = PackageXml.load(file.getValue(), issues);
            XElement part = document != null ? document.root() : null;
            if (part != null && part.name().namespace() == OFFICE && switch (part.name().localName()) {
                case "document-content", "document-styles", "document-meta", "document-settings" -> true;
                default -> false;
            }) {
                OdfSchemas.validate(OdfSchemas.document(part.attributeValue(OFFICE.name("version"))), part, name, issues);
            }
        }
        return format;
    }

    /** The first local file header: the name, the compression method and the extra field length. */
    private static void checkMimetypeEntry(byte[] data, String mimetype, IssueList issues) {
        if (data.length < 30 || u32(data, 0) != 0x04034B50L) {
            issues.error("mimetype", null, "The package does not start with a ZIP entry.");
            return;
        }
        int nameLength = u16(data, 26);
        String name = data.length >= 30 + nameLength ? ascii(data, 30, nameLength) : "";
        if (!name.equals("mimetype")) {
            issues.error("mimetype", null, mimetype == null
                    ? "The package has no mimetype entry."
                    : "The mimetype entry must be the first in the package, but '" + name + "' is.");
            return;
        }
        if (u16(data, 8) != 0) {
            issues.error("mimetype", null, "The mimetype entry must be stored uncompressed.");
        }
        if (u16(data, 28) != 0) {
            issues.warning("mimetype", null, "The mimetype entry has an extra field, which ODF does not allow (most programs still read it).");
        }
        if (mimetype != null && (mimetype.isEmpty() || !mimetype.startsWith("application/vnd.oasis.opendocument."))) {
            issues.error("mimetype", null, "'" + mimetype + "' is not an ODF media type.");
        }
    }

    private static String readText(ZipReader.Entry entry) throws IOException {
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            byte[] bytes = stream.readAllBytes();
            // StreamReader(Encoding.ASCII): a UTF-8 byte order mark is detected and skipped.
            int start = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF ? 3 : 0;
            return ascii(bytes, start, bytes.length - start);
        }
    }

    /** {@code Encoding.ASCII.GetString}: bytes above 0x7F become '?'. */
    private static String ascii(byte[] data, int offset, int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int index = offset; index < offset + length; index++) {
            int value = data[index] & 0xFF;
            builder.append(value < 0x80 ? (char) value : '?');
        }
        return builder.toString();
    }

    private static int u16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] data, int offset) {
        return u16(data, offset) | ((long) u16(data, offset + 2) << 16);
    }
}
