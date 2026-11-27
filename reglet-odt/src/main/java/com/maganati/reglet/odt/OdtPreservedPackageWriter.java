package com.maganati.reglet.odt;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.TemplatePackage;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.zip.ZipOutputStream;

/**
 * AF12 (body-unchanged): writes an ODT read from a package whose sections were not touched by adopting the original
 * package and patching only {@code meta.xml} (the metadata). Everything else — {@code content.xml}, styles, automatic
 * styles, pictures, unmodelled parts — is copied byte-identically.
 */
final class OdtPreservedPackageWriter {
    private OdtPreservedPackageWriter() {}

    static void build(PortableDocument document, byte[] source, OutputStream output, OdtWriteOptions options, UnsupportedFeatureHandler handler)
            throws IOException {
        Cancellation.check();
        ZipReader archive = new ZipReader(source);
        ZipOutputStream target = new ZipOutputStream(new FilterOutputStream(output) {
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
        OdtZip.write(target, "mimetype", OdtNamespaces.MIME_TYPE.getBytes(StandardCharsets.US_ASCII), false);

        // The signature does not cover the changed meta.xml; macros never travel into a changed document unasked.
        Set<String> dropped = new HashSet<>();
        for (ZipReader.Entry entry : archive.entries()) {
            if (isSignature(entry.fullName()) || isMacro(entry.fullName())) {
                dropped.add(entry.fullName());
            }
        }
        if (dropped.stream().anyMatch(OdtPreservedPackageWriter::isSignature)) {
            handler.report("ODT: the signature of the source document is removed; it does not cover the changed document.");
        }
        if (dropped.stream().anyMatch(OdtPreservedPackageWriter::isMacro)) {
            handler.report("ODT: the macros of the source document are removed.");
        }

        for (ZipReader.Entry entry : archive.entries()) {
            Cancellation.check();
            String name = entry.fullName();
            if (name.endsWith("/") || name.substring(name.lastIndexOf('/') + 1).isEmpty() || name.equals("mimetype") || dropped.contains(name)) {
                continue;
            }

            byte[] data;
            if (name.equals("META-INF/manifest.xml") && !dropped.isEmpty()) {
                XDocument manifest = ReaderGuard.loadXml(TemplatePackage.readEntry(entry));
                XNamespace ns = XNamespace.get(OdtNamespaces.MANIFEST);
                if (manifest.root() != null) {
                    for (XElement fileEntry : manifest.root().elements(ns.name("file-entry"))) {
                        String path = fileEntry.attributeValue(ns.name("full-path"));
                        if (path != null && (dropped.contains(path) || isMacro(path))) {
                            fileEntry.remove();
                        }
                    }
                }
                data = xml(manifest::writeTo);
            } else if (name.equals("meta.xml")) {
                data = xml(writer -> OdtMetaWriter.writeMeta(writer, document.metadata(), options.invalidXmlCharacters()));
            } else {
                try (InputStream content = ReaderGuard.openBounded(entry)) {
                    data = content.readAllBytes();
                }
            }
            OdtZip.write(target, name, data, true);
        }

        target.close();
    }

    static boolean isSignature(String name) {
        return name.equals(OdtSignatureWriter.SIGNATURE_PART_NAME) || name.equals("META-INF/macrosignatures.xml");
    }

    static boolean isMacro(String name) {
        return name.startsWith("Basic/") || name.startsWith("Scripts/");
    }

    /** {@code XmlWriter.Create(stream, settings)}: UTF-8 without BOM, with the declaration, not indented. */
    private static byte[] xml(Consumer<XmlWriter> write) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (XmlWriter writer = new XmlWriter(buffer, false)) {
            write.accept(writer);
        }
        return buffer.toByteArray();
    }
}
