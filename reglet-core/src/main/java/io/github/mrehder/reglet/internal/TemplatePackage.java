package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.internal.xml.XDocument;
import io.github.mrehder.reglet.internal.xml.XmlWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Helpers for reading and writing template packages (DOCX/ODT). Internal API. */
public final class TemplatePackage {
    private TemplatePackage() {}

    /** Reads a ZIP entry completely, bounded by {@link ReaderGuard#MAX_DECODED_BYTES}. */
    public static byte[] readEntry(ZipReader.Entry entry) throws IOException {
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return stream.readAllBytes();
        }
    }

    /** Serializes an XML document compactly with an XML declaration as UTF-8 without a BOM. */
    public static byte[] saveXml(XDocument document) {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        try (XmlWriter writer = new XmlWriter(stream, false)) {
            document.writeTo(writer);
        }
        return stream.toByteArray();
    }
}
