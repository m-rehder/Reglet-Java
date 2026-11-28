package com.maganati.reglet.validation;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.PackagePath;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Office Open XML packages: part names, content types, relationships and their targets, well-formed XML and the
 * ECMA-376 Transitional schemas after markup compatibility.
 */
final class OoxmlValidator {
    private static final String PACKAGE = "[package]";
    private static final String CONTENT_TYPES_PART = "[Content_Types].xml";
    private static final String OFFICE_DOCUMENT = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";
    private static final XNamespace CONTENT_TYPES = XNamespace.get("http://schemas.openxmlformats.org/package/2006/content-types");
    private static final XNamespace RELATIONSHIPS = XNamespace.get("http://schemas.openxmlformats.org/package/2006/relationships");

    private OoxmlValidator() {}

    /** Part names ignore case ({@code StringComparer.OrdinalIgnoreCase}): the key of a name. */
    static String fold(String name) {
        StringBuilder builder = new StringBuilder(name.length());
        for (int index = 0; index < name.length(); index++) {
            builder.append(Character.toUpperCase(name.charAt(index)));
        }
        return builder.toString();
    }

    /** The parts by folded name: the first entry of each name, in entry order. */
    private record Parts(Map<String, ZipReader.Entry> byName) {
        boolean contains(String name) {
            return byName.containsKey(fold(name));
        }

        ZipReader.Entry get(String name) {
            return byName.get(fold(name));
        }
    }

    static String validate(ZipReader zip, IssueList issues) throws IOException {
        issues.setFormat("OOXML");
        List<ZipReader.Entry> entries = zip.entries().stream().filter(entry -> !entry.fullName().endsWith("/")).toList();
        Set<String> names = new HashSet<>();
        Map<String, ZipReader.Entry> byName = new LinkedHashMap<>();
        for (ZipReader.Entry entry : entries) {
            if (!names.add(fold(entry.fullName()))) {
                issues.error(PACKAGE, null, "The part name '" + entry.fullName() + "' occurs twice (part names ignore case).");
            }
            byName.putIfAbsent(fold(entry.fullName()), entry);
            try {
                PackagePath.validate(entry.fullName());
            } catch (IllegalArgumentException exception) {
                issues.error(PACKAGE, null, "'" + entry.fullName() + "' is not a valid part name: " + exception.getMessage());
            }
        }
        Parts parts = new Parts(byName);
        Function<String, String> contentTypes = readContentTypes(parts, issues);
        String format = readRelationships(parts, contentTypes, issues);
        issues.setFormat(format);
        for (ZipReader.Entry entry : entries) {
            Cancellation.check();
            String name = entry.fullName();
            if (name.equals(CONTENT_TYPES_PART) || fold(name).endsWith(".RELS")) {
                continue;
            }
            String type = contentTypes.apply(name);
            if (type == null) {
                issues.error(name, null, "The part has no content type ([Content_Types].xml has neither a Default for its extension nor an Override for it).");
                continue;
            }
            if (type.endsWith("+xml") || type.equals("application/xml") || type.equals("text/xml")) {
                validateXml(entry, issues);
            }
        }
        return format;
    }

    private static void validateXml(ZipReader.Entry entry, IssueList issues) throws IOException {
        XDocument document = PackageXml.load(entry, issues);
        XElement root = document != null ? document.root() : null;
        if (root == null) {
            return;
        }
        if (!OoxmlSchemas.isKnown(root.name().namespaceName())) {
            // Custom XML, core properties, Office extension parts: no ECMA-376 schema to check them against.
            return;
        }
        MarkupCompatibility.apply(root, entry.fullName(), issues);
        OoxmlSchemas.validate(document, entry.fullName(), issues);
    }

    /** Checks [Content_Types].xml and returns the content type of a part name (null when it has none). */
    private static Function<String, String> readContentTypes(Parts parts, IssueList issues) throws IOException {
        ZipReader.Entry entry = parts.get(CONTENT_TYPES_PART);
        if (entry == null) {
            issues.error(PACKAGE, null, "The package has no [Content_Types].xml.");
            return name -> null;
        }
        XDocument document = PackageXml.load(entry, issues);
        XElement root = document != null ? document.root() : null;
        if (root == null) {
            return name -> null;
        }
        OoxmlSchemas.validate(document, CONTENT_TYPES_PART, issues);
        Map<String, String> defaults = new LinkedHashMap<>();
        for (XElement element : root.elements(CONTENT_TYPES.name("Default"))) {
            String extension = element.attributeValue(XName.of("Extension"));
            String type = element.attributeValue(XName.of("ContentType"));
            if (extension != null && type != null) {
                defaults.putIfAbsent(fold(extension), type);
            }
        }
        Map<String, String> overrides = new LinkedHashMap<>();
        Map<String, String> overrideNames = new LinkedHashMap<>();
        for (XElement element : root.elements(CONTENT_TYPES.name("Override"))) {
            String partName = element.attributeValue(XName.of("PartName"));
            String type = element.attributeValue(XName.of("ContentType"));
            if (partName != null && type != null) {
                String trimmed = trimStart(partName, '/');
                overrides.putIfAbsent(fold(trimmed), type);
                overrideNames.putIfAbsent(fold(trimmed), trimmed);
            }
        }
        overrideNames.values().stream().filter(name -> !parts.contains(name))
                .forEach(name -> issues.warning(CONTENT_TYPES_PART, null, "An Override names the part '/" + name + "', which is not in the package."));
        return name -> {
            String type = overrides.get(fold(name));
            return type != null ? type : defaults.get(fold(trimStart(extension(name), '.')));
        };
    }

    /** Checks every relationships part and its targets; returns the format named by the main part's content type. */
    private static String readRelationships(Parts parts, Function<String, String> contentTypes, IssueList issues) throws IOException {
        String format = "OOXML";
        if (!parts.contains("_rels/.rels")) {
            issues.error(PACKAGE, null, "The package has no _rels/.rels, so no program finds its main part.");
        }
        for (ZipReader.Entry entry : parts.byName().values()) {
            String name = entry.fullName();
            if (!fold(name).endsWith(".RELS")) {
                continue;
            }
            int folder = fold(name).lastIndexOf("_RELS/");
            if (folder < 0) {
                issues.warning(name, null, "A relationships part outside a _rels folder is not used by any program.");
                continue;
            }
            String source = name.substring(0, folder) + name.substring(folder + "_rels/".length(), name.length() - ".rels".length());
            if (!source.isEmpty() && !parts.contains(source)) {
                issues.warning(name, null, "The relationships belong to the part '" + source + "', which is not in the package.");
            }
            XDocument document = PackageXml.load(entry, issues);
            XElement root = document != null ? document.root() : null;
            if (root == null) {
                continue;
            }
            OoxmlSchemas.validate(document, name, issues);
            Set<String> ids = new HashSet<>();
            boolean main = false;
            for (XElement relationship : root.elements(RELATIONSHIPS.name("Relationship"))) {
                String id = relationship.attributeValue(XName.of("Id"));
                id = id != null ? id : "";
                Integer line = PackageXml.line(relationship);
                if (!ids.add(id)) {
                    issues.error(name, line, "The relationship id '" + id + "' occurs twice.");
                }
                String target = relationship.attributeValue(XName.of("Target"));
                if ("External".equals(relationship.attributeValue(XName.of("TargetMode"))) || target == null) {
                    continue;
                }
                int hash = target.indexOf('#');
                String resolved = OpcPackageWriter.resolveTarget(source, hash < 0 ? target : target.substring(0, hash));
                if (!resolved.isEmpty() && !parts.contains(resolved)) {
                    issues.error(name, line, "The relationship '" + id + "' points to '" + resolved + "', which is not in the package.");
                }
                if (source.isEmpty() && OFFICE_DOCUMENT.equals(relationship.attributeValue(XName.of("Type")))) {
                    main = true;
                    String type = contentTypes.apply(resolved);
                    if (type != null && type.contains("wordprocessingml")) {
                        format = "DOCX";
                    } else if (type != null && type.contains("spreadsheetml")) {
                        format = "XLSX";
                    } else if (type != null && type.contains("presentationml")) {
                        format = "PPTX";
                    }
                }
            }
            if (source.isEmpty() && !main) {
                issues.error(name, null, "The package relationships name no main part (officeDocument).");
            }
        }
        return format;
    }

    private static String trimStart(String value, char character) {
        int start = 0;
        while (start < value.length() && value.charAt(start) == character) {
            start++;
        }
        return value.substring(start);
    }

    /** {@code Path.GetExtension}: from the last dot after the last separator, empty when there is none or it ends the name. */
    private static String extension(String path) {
        for (int index = path.length() - 1; index >= 0; index--) {
            char character = path.charAt(index);
            if (character == '.') {
                return index == path.length() - 1 ? "" : path.substring(index);
            }
            if (character == '/' || character == '\\') {
                break;
            }
        }
        return "";
    }
}
