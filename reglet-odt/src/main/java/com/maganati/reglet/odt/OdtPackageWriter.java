package com.maganati.reglet.odt;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.internal.PackagePath;
import com.maganati.reglet.internal.xml.CleaningXmlWriter;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Internal ODT package writer. Encapsulates ZIP order, compression and entry names with {@code java.util.zip}. */
final class OdtPackageWriter implements AutoCloseable {
    private static final LocalDateTime FIXED_TIMESTAMP = LocalDateTime.of(1980, 1, 1, 0, 0);

    /** A written part with its media type (for the manifest). */
    record Part(String partName, String mediaType, long size, OdtEncryption.Info encryption) {}

    private final ZipOutputStream archive;
    private final OdtEncryptionOptions encryption;
    private final InvalidXmlCharacterBehavior xmlBehavior;
    private final List<Part> parts = new ArrayList<>();
    private boolean closed;

    OdtPackageWriter(OutputStream output) {
        this(output, null, InvalidXmlCharacterBehavior.REPLACE);
    }

    /**
     * @param output the package stream (stays open)
     * @param encryption the encryption, or null
     * @param xmlBehavior what every XML part does with a character XML 1.0 does not allow
     */
    OdtPackageWriter(OutputStream output, OdtEncryptionOptions encryption, InvalidXmlCharacterBehavior xmlBehavior) {
        Objects.requireNonNull(output, "output");
        this.encryption = encryption;
        this.xmlBehavior = xmlBehavior;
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

        // ODF package rule: mimetype MUST be the first entry and uncompressed.
        writeRaw("mimetype", OdtNamespaces.MIME_TYPE.getBytes(StandardCharsets.US_ASCII), false);
    }

    /** The parts written so far with their media type (for the manifest). */
    List<Part> parts() {
        return List.copyOf(parts);
    }

    /** Whether a part has already been written by the builder. */
    boolean hasPart(String partName) {
        requireText(partName, "partName");
        return parts.stream().anyMatch(part -> part.partName().equals(partName));
    }

    /** Writes an XML part (media type {@code text/xml}). */
    void addXmlPart(String partName, Consumer<XmlWriter> write) {
        requireText(partName, "partName");
        Objects.requireNonNull(write, "write");
        PackagePath.validate(partName);

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (XmlWriter writer = new CleaningXmlWriter(buffer, false, xmlBehavior)) {
            writeChecked(writer, write);
        }

        if (encryption == null) {
            writeRaw(partName, buffer.toByteArray(), true);
            parts.add(new Part(partName, OdtNamespaces.XML_CONTENT_TYPE, 0, null));
            return;
        }

        addPart(partName, OdtNamespaces.XML_CONTENT_TYPE, buffer.toByteArray());
    }

    /** Lists a sub-document directory (e.g. an embedded chart) in the manifest; the zip needs no entry for it. */
    void addDirectoryEntry(String directory, String mediaType) {
        PackagePath.validate(directory);
        parts.add(new Part(directory + "/", mediaType, 0, null));
    }

    /** Writes a binary part (e.g. an image) with a media type. */
    void addBinaryPart(String partName, String mediaType, byte[] content) {
        requireText(partName, "partName");
        requireText(mediaType, "mediaType");
        PackagePath.validate(partName);

        if (encryption == null) {
            writeRaw(partName, content, true);
            parts.add(new Part(partName, mediaType, 0, null));
            return;
        }

        addPart(partName, mediaType, content.clone());
    }

    private void addPart(String partName, String mediaType, byte[] content) {
        // The manifest itself and the mimetype entry stay plain; every other part is encrypted when encryption is
        // requested (ODF 1.3 part 2, 3.4).
        if (encryption == null || partName.equals("META-INF/manifest.xml")) {
            writeRaw(partName, content, true);
            parts.add(new Part(partName, mediaType, content.length, null));
            return;
        }

        OdtEncryption.Encrypted encrypted = OdtEncryption.encrypt(content, encryption);
        writeRaw(partName, encrypted.cipher(), false);
        parts.add(new Part(partName, mediaType, encrypted.plainSize(), encrypted.info()));
    }

    private void writeRaw(String partName, byte[] content, boolean compress) {
        ZipEntry entry = new ZipEntry(partName);
        entry.setTimeLocal(FIXED_TIMESTAMP);
        if (!compress) {
            CRC32 crc = new CRC32();
            crc.update(content);
            entry.setMethod(ZipEntry.STORED);
            entry.setSize(content.length);
            entry.setCompressedSize(content.length);
            entry.setCrc(crc.getValue());
        }
        try {
            archive.putNextEntry(entry);
            archive.write(content);
            archive.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Writes the manifest and finishes the package; the target stays open. */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        writeManifest();
        try {
            archive.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void writeManifest() {
        List<Part> listed = List.copyOf(parts);
        addXmlPart("META-INF/manifest.xml", writer -> {
            writer.writeStartElement("manifest", "manifest", OdtNamespaces.MANIFEST);
            writer.writeAttributeString("manifest", "version", OdtNamespaces.MANIFEST, "1.3");
            writeFileEntry(writer, "/", OdtNamespaces.MIME_TYPE, "1.3", null);
            for (Part part : listed) {
                writeFileEntry(writer, part.partName(), part.mediaType(), null, part);
            }
            writer.writeEndElement();
        });
    }

    private static void writeFileEntry(XmlWriter writer, String fullPath, String mediaType, String version, Part part) {
        writer.writeStartElement("manifest", "file-entry", OdtNamespaces.MANIFEST);
        writer.writeAttributeString("manifest", "full-path", OdtNamespaces.MANIFEST, fullPath);
        if (version != null) {
            writer.writeAttributeString("manifest", "version", OdtNamespaces.MANIFEST, version);
        }

        writer.writeAttributeString("manifest", "media-type", OdtNamespaces.MANIFEST, mediaType);
        if (part != null && part.encryption() != null) {
            OdtEncryption.Info info = part.encryption();
            writer.writeAttributeString("manifest", "size", OdtNamespaces.MANIFEST, Long.toString(part.size()));
            writer.writeStartElement("manifest", "encryption-data", OdtNamespaces.MANIFEST);
            writer.writeAttributeString("manifest", "checksum", OdtNamespaces.MANIFEST, info.checksum());
            writer.writeAttributeString("manifest", "checksum-type", OdtNamespaces.MANIFEST, info.checksumType());

            writer.writeStartElement("manifest", "algorithm", OdtNamespaces.MANIFEST);
            writer.writeAttributeString("manifest", "algorithm-name", OdtNamespaces.MANIFEST, info.algorithm());
            writer.writeAttributeString("manifest", "initialisation-vector", OdtNamespaces.MANIFEST, info.iv());
            writer.writeEndElement();

            writer.writeStartElement("manifest", "key-derivation", OdtNamespaces.MANIFEST);
            writer.writeAttributeString("manifest", "key-derivation-name", OdtNamespaces.MANIFEST, info.keyDerivation());
            writer.writeAttributeString("manifest", "key-size", OdtNamespaces.MANIFEST, Integer.toString(info.keySize()));
            writer.writeAttributeString("manifest", "iteration-count", OdtNamespaces.MANIFEST, Integer.toString(info.iterations()));
            writer.writeAttributeString("manifest", "salt", OdtNamespaces.MANIFEST, info.salt());
            writer.writeEndElement();

            writer.writeStartElement("manifest", "start-key-generation", OdtNamespaces.MANIFEST);
            writer.writeAttributeString("manifest", "start-key-generation-name", OdtNamespaces.MANIFEST, info.startKeyGeneration());
            writer.writeAttributeString("manifest", "key-size", OdtNamespaces.MANIFEST, Integer.toString(info.startKeySize()));
            writer.writeEndElement();

            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    /** Turns the XML writer's refusal of a character in a name or field code into a library error. */
    private static void writeChecked(XmlWriter writer, Consumer<XmlWriter> write) {
        try {
            write.accept(writer);
        } catch (IllegalArgumentException exception) {
            if (exception.getClass() != IllegalArgumentException.class) {
                throw exception;
            }
            throw new DocumentValidationException("ODT: the document cannot be written: " + exception.getMessage(), exception);
        }
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string. (Parameter '" + name + "')");
        }
        return value;
    }
}
