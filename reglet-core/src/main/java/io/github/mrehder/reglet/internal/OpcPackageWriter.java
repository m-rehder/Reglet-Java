package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.InvalidXmlCharacterBehavior;
import io.github.mrehder.reglet.internal.xml.CleaningXmlWriter;
import io.github.mrehder.reglet.internal.xml.XmlWriter;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Internal OPC package writer. Manages ZIP entries, content types, relationships and stable part names
 * using only {@code java.util.zip} and the XML writer. Internal API.
 */
public final class OpcPackageWriter implements AutoCloseable {
    private static final LocalDateTime FIXED_TIMESTAMP = LocalDateTime.of(1980, 1, 1, 0, 0);

    private record ContentType(String key, String contentType) {}

    private final ZipOutputStream archive;
    private final List<ContentType> defaults = new ArrayList<>();
    private final List<ContentType> overrides = new ArrayList<>();
    private final Map<String, List<OpcRelationship>> relationships = new LinkedHashMap<>();
    private final Set<String> writtenParts = new HashSet<>();
    private final InvalidXmlCharacterBehavior xmlBehavior;
    private final String format;

    public OpcPackageWriter(OutputStream output) {
        this(output, InvalidXmlCharacterBehavior.REPLACE, "DOCX");
    }

    /** Writes the package to the stream, which stays open. */
    public OpcPackageWriter(OutputStream output, InvalidXmlCharacterBehavior xmlBehavior, String format) {
        Objects.requireNonNull(output, "output");
        this.xmlBehavior = xmlBehavior;
        this.format = format;
        this.archive = new ZipOutputStream(new FilterOutputStream(output) {
            @Override
            public void write(byte[] buffer, int offset, int count) throws IOException {
                out.write(buffer, offset, count);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        });
        addDefault("rels", OpcNamespaces.RELATIONSHIPS_CONTENT_TYPE);
        addDefault("xml", "application/xml");
    }

    /** Registers a content type for a file extension. */
    public void addDefault(String extension, String contentType) {
        requireText(extension, "extension");
        requireText(contentType, "contentType");
        if (defaults.stream().noneMatch(d -> d.key().equalsIgnoreCase(extension))) {
            defaults.add(new ContentType(extension, contentType));
        }
    }

    /** Registers a content type for a specific part. */
    public void addOverride(String partName, String contentType) {
        requireText(partName, "partName");
        requireText(contentType, "contentType");
        String normalized = partName.startsWith("/") ? partName : "/" + partName;
        if (overrides.stream().noneMatch(o -> o.key().equals(normalized))) {
            overrides.add(new ContentType(normalized, contentType));
        }
    }

    /** Registers a relationship for a source part (empty = package root). */
    public void addRelationship(String sourcePart, OpcRelationship relationship) {
        Objects.requireNonNull(sourcePart, "sourcePart");
        Objects.requireNonNull(relationship, "relationship");
        List<OpcRelationship> list = relationships.computeIfAbsent(sourcePart, key -> new ArrayList<>());
        if (list.stream().anyMatch(r -> r.id().equals(relationship.id()))) {
            throw new IllegalStateException("Duplicate relationship id '" + relationship.id() + "' for part '" + sourcePart + "'.");
        }
        list.add(relationship);
    }

    /** The package parts the registered internal relationships point to. */
    public List<String> internalTargets() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, List<OpcRelationship>> entry : relationships.entrySet()) {
            for (OpcRelationship relationship : entry.getValue()) {
                if (!"External".equals(relationship.targetMode())) {
                    result.add(resolveTarget(entry.getKey(), relationship.target()));
                }
            }
        }
        return result;
    }

    /** The part name a relationship target of the source part names ("media/a.png" → "word/media/a.png"). */
    public static String resolveTarget(String sourcePart, String target) {
        String unescaped = NetUri.unescapeDataString(target);
        String start = unescaped.startsWith("/") ? "" : sourcePart.substring(0, sourcePart.lastIndexOf('/') + 1);
        List<String> segments = new ArrayList<>();
        for (String segment : (start + unescaped).split("/", -1)) {
            if (segment.equals("..")) {
                if (!segments.isEmpty()) {
                    segments.remove(segments.size() - 1);
                }
            } else if (!segment.equals(".") && !segment.isEmpty()) {
                segments.add(segment);
            }
        }
        return String.join("/", segments);
    }

    /** Ensures that a (possibly empty) .rels part is created for the source part. */
    public void ensureRelationshipsPart(String sourcePart) {
        relationships.computeIfAbsent(Objects.requireNonNull(sourcePart, "sourcePart"), key -> new ArrayList<>());
    }

    /** Whether a part has already been written by the builder. */
    public boolean hasWritten(String partName) {
        return writtenParts.contains(requireText(partName, "partName"));
    }

    /**
     * Whether the writer reserves a part name itself (the content-types part and every relationships part
     * of a registered source). Preserved source parts must not collide with these.
     */
    public boolean isReserved(String partName) {
        requireText(partName, "partName");
        return partName.equals("[Content_Types].xml") || relationships.keySet().stream().anyMatch(source -> relsPartName(source).equals(partName));
    }

    /** Writes a binary part (e.g. an image) into the package. */
    public void addBinaryPart(String partName, byte[] content) {
        startEntry(partName);
        try {
            archive.write(content);
            archive.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes a part whose content is produced via an XML writer (UTF-8, with declaration). */
    public void writeXmlPart(String partName, Consumer<XmlWriter> write) {
        Objects.requireNonNull(write, "write");
        startEntry(partName);
        OutputStream entry = new FilterOutputStream(archive) {
            @Override
            public void write(byte[] buffer, int offset, int count) throws IOException {
                out.write(buffer, offset, count);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
        try (XmlWriter writer = new CleaningXmlWriter(entry, false, xmlBehavior)) {
            write.accept(writer);
        } catch (IllegalArgumentException exception) {
            if (exception.getClass() != IllegalArgumentException.class) {
                throw exception;
            }
            // The XML writer's refusal of a character that a name or field code of the model carries.
            throw new DocumentValidationException(format + ": the document cannot be written: " + exception.getMessage(), exception);
        }
        try {
            archive.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes relationships and content types and finishes the package; the target stays open. */
    @Override
    public void close() {
        writeRelationshipParts();
        writeContentTypesPart();
        try {
            archive.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The name of the relationships part of a source part. */
    public static String relsPartName(String sourcePart) {
        if (sourcePart.isEmpty()) {
            return "_rels/.rels";
        }
        int slash = sourcePart.lastIndexOf('/');
        return slash < 0 ? "_rels/" + sourcePart + ".rels"
            : sourcePart.substring(0, slash + 1) + "_rels/" + sourcePart.substring(slash + 1) + ".rels";
    }

    private void startEntry(String partName) {
        requireText(partName, "partName");
        PackagePath.validate(partName);
        writtenParts.add(partName);
        ZipEntry entry = new ZipEntry(partName);
        entry.setTimeLocal(FIXED_TIMESTAMP);
        try {
            archive.putNextEntry(entry);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void writeRelationshipParts() {
        for (Map.Entry<String, List<OpcRelationship>> entry : relationships.entrySet()) {
            writeXmlPart(relsPartName(entry.getKey()), writer -> {
                writer.writeStartElement("Relationships", OpcNamespaces.RELATIONSHIPS);
                for (OpcRelationship relationship : entry.getValue()) {
                    writer.writeStartElement("Relationship");
                    writer.writeAttributeString("Id", relationship.id());
                    writer.writeAttributeString("Type", relationship.type());
                    // A hyperlink target is user text: invalid XML characters must not break the package.
                    writer.writeAttributeString("Target", XmlText.clean(relationship.target(), InvalidXmlCharacterBehavior.REPLACE));
                    if (relationship.targetMode() != null) {
                        writer.writeAttributeString("TargetMode", relationship.targetMode());
                    }
                    writer.writeEndElement();
                }
                writer.writeEndElement();
            });
        }
    }

    private void writeContentTypesPart() {
        writeXmlPart("[Content_Types].xml", writer -> {
            writer.writeStartElement("Types", OpcNamespaces.CONTENT_TYPES);
            for (ContentType type : defaults) {
                writer.writeStartElement("Default");
                writer.writeAttributeString("Extension", type.key());
                writer.writeAttributeString("ContentType", type.contentType());
                writer.writeEndElement();
            }
            for (ContentType type : overrides) {
                writer.writeStartElement("Override");
                writer.writeAttributeString("PartName", type.key());
                writer.writeAttributeString("ContentType", type.contentType());
                writer.writeEndElement();
            }
            writer.writeEndElement();
        });
    }

    private static String requireText(String value, String name) {
        if (Objects.requireNonNull(value, name).isEmpty()) {
            throw new IllegalArgumentException(name + " must not be empty.");
        }
        return value;
    }
}
