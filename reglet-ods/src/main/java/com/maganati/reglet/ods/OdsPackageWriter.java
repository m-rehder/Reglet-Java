package com.maganati.reglet.ods;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.internal.ZipTimestamp;
import com.maganati.reglet.internal.xml.CleaningXmlWriter;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The ODF package of a spreadsheet: the stored {@code mimetype} entry first, the XML parts, and the manifest on close.
 */
// shortcut: its own small writer instead of reglet-odt's, which is tied to ODT encryption; share one in core when ODS
// needs encryption or a second ODF format comes.
final class OdsPackageWriter implements AutoCloseable {
    static final String MIME_TYPE = "application/vnd.oasis.opendocument.spreadsheet";
    static final String MANIFEST_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0";

    private record Part(String path, String mediaType) {}

    private final ZipOutputStream archive;
    private final InvalidXmlCharacterBehavior xmlBehavior;
    private final List<Part> parts = new ArrayList<>();
    private boolean closed;

    OdsPackageWriter(OutputStream output, InvalidXmlCharacterBehavior xmlBehavior) {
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

        // ODF package rule: mimetype is the first entry and stored without compression.
        write("mimetype", MIME_TYPE.getBytes(StandardCharsets.US_ASCII), false);
    }

    void addXmlPart(String path, Consumer<XmlWriter> write) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (XmlWriter writer = new CleaningXmlWriter(buffer, false, xmlBehavior)) {
            write.accept(writer);
        } catch (IllegalArgumentException exception) {
            if (exception.getClass() != IllegalArgumentException.class) {
                throw exception;
            }
            throw new DocumentValidationException("ODS: the workbook cannot be written: " + exception.getMessage(), exception);
        }

        write(path, buffer.toByteArray(), true);
        parts.add(new Part(path, "text/xml"));
    }

    /** Writes a binary part (an image) with its media type. */
    void addBinaryPart(String path, String mediaType, byte[] content) {
        write(path, content, true);
        parts.add(new Part(path, mediaType));
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }

        closed = true;
        List<Part> listed = List.copyOf(parts);
        addXmlPart("META-INF/manifest.xml", writer -> {
            writer.writeStartElement("manifest", "manifest", MANIFEST_NAMESPACE);
            writer.writeAttributeString("manifest", "version", MANIFEST_NAMESPACE, "1.3");
            entry(writer, "/", MIME_TYPE, "1.3");
            for (Part part : listed) {
                entry(writer, part.path(), part.mediaType(), null);
            }

            writer.writeEndElement();
        });
        try {
            archive.close();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static void entry(XmlWriter writer, String path, String mediaType, String version) {
        writer.writeStartElement("manifest", "file-entry", MANIFEST_NAMESPACE);
        writer.writeAttributeString("manifest", "full-path", MANIFEST_NAMESPACE, path);
        if (version != null) {
            writer.writeAttributeString("manifest", "version", MANIFEST_NAMESPACE, version);
        }

        writer.writeAttributeString("manifest", "media-type", MANIFEST_NAMESPACE, mediaType);
        writer.writeEndElement();
    }

    private void write(String name, byte[] data, boolean compress) {
        try {
            ZipEntry entry = new ZipEntry(name);
            entry.setTimeLocal(ZipTimestamp.FIXED);
            if (!compress) {
                CRC32 crc = new CRC32();
                crc.update(data);
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(data.length);
                entry.setCompressedSize(data.length);
                entry.setCrc(crc.getValue());
            }
            archive.putNextEntry(entry);
            archive.write(data);
            archive.closeEntry();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
