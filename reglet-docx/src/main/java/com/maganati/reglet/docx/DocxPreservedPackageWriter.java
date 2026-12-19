package com.maganati.reglet.docx;

import com.maganati.reglet.internal.ZipTimestamp;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * AF07 (body-unchanged): writes a document read from a DOCX whose sections were not touched by adopting the original
 * package and patching only the parts that may legitimately change (metadata in {@code docProps/core.xml}, managed
 * elements in {@code word/settings.xml}). Everything else is copied byte-identically.
 */
final class DocxPreservedPackageWriter {

    private DocxPreservedPackageWriter() {}

    static void build(PortableDocument document, byte[] source, OutputStream output, DocxWriteOptions options, UnsupportedFeatureHandler handler)
            throws IOException {
        Cancellation.check();

        boolean evenAndOddHeaders = document.sections().stream().anyMatch(section -> section.evenHeader() != null || section.evenFooter() != null);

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

        // A signature does not cover the changed metadata.
        boolean signed = archive.entries().stream().anyMatch(entry -> DocxPackageBuilder.startsWithIgnoreCase(entry.fullName(), DocxSignatureWriter.FOLDER));
        if (signed) {
            handler.report("DOCX: the signature of the source document is removed; it does not cover the changed document.");
        }

        for (ZipReader.Entry entry : archive.entries()) {
            Cancellation.check();
            String name = entry.fullName();
            if (name.endsWith("/") || name.substring(name.lastIndexOf('/') + 1).isEmpty()
                    || DocxPackageBuilder.startsWithIgnoreCase(name, DocxSignatureWriter.FOLDER)
                    // (Word's [trash] folder holds the leftovers of deleted parts, which may hold removed content.)
                    || DocxPackageBuilder.startsWithIgnoreCase(name, "[trash]/")) {
                continue;
            }

            // ADR-0028: the VBA project travels only when the model carries it.
            boolean dropMacro = document.metadata().macroProject() == null;
            if (dropMacro && name.equalsIgnoreCase(DocxConstants.VBA_PROJECT_PART)) {
                continue;
            }

            ZipEntry created = new ZipEntry(name);
            created.setTimeLocal(ZipTimestamp.FIXED);
            target.putNextEntry(created);

            if (name.equals(DocxConstants.CORE_PROPERTIES_PART)) {
                writeXml(target, writer -> DocxPackageBuilder.writeCoreProperties(writer, document.metadata(), options.invalidXmlCharacters()));
            } else if (name.equals(DocxConstants.VBA_PROJECT_PART)) {
                target.write(document.metadata().macroProject().data());
            } else if (name.equals("[Content_Types].xml") && (dropMacro || signed)) {
                XElement types = stripTypes(entry, dropMacro);
                writeXml(target, types::writeTo);
            } else if (name.equals("_rels/.rels") && signed) {
                XElement relationships = stripRelationships(entry, DocxSignatureWriter.ORIGIN_RELATIONSHIP);
                writeXml(target, relationships::writeTo);
            } else if (name.equals("word/_rels/document.xml.rels") && dropMacro) {
                XElement relationships = stripRelationships(entry, DocxConstants.VBA_PROJECT_RELATIONSHIP);
                writeXml(target, relationships::writeTo);
            } else if (name.equals(DocxConstants.SETTINGS_PART)) {
                writeSettings(entry, target, evenAndOddHeaders, options, document);
            } else {
                try (InputStream content = ReaderGuard.openBounded(entry)) {
                    content.transferTo(target);
                }
            }
            target.closeEntry();
        }
        target.close();
    }

    /** The content types without the signature parts and, when the macros are dropped, without the VBA project. */
    private static XElement stripTypes(ZipReader.Entry entry, boolean dropMacro) {
        XElement types = ReaderGuard.loadXml(DocxPackageBuilder.readEntry(entry)).root();
        for (XElement element : new ArrayList<>(types.elements())) {
            String contentType = element.attributeValue(XName.of("ContentType"));
            String partName = element.attributeValue(XName.of("PartName"));
            if (partName != null && DocxPackageBuilder.startsWithIgnoreCase(partName, "/" + DocxSignatureWriter.FOLDER)) {
                element.remove();
            } else if (!dropMacro) {
                continue;
            } else if (DocxConstants.VBA_PROJECT_CONTENT_TYPE.equals(contentType)) {
                element.remove();
            } else if (DocxConstants.MACRO_ENABLED_DOCUMENT_CONTENT_TYPE.equals(contentType)) {
                element.setAttributeValue(XName.of("ContentType"), DocxConstants.DOCUMENT_CONTENT_TYPE);
            }
        }
        return types;
    }

    private static XElement stripRelationships(ZipReader.Entry entry, String type) {
        XElement relationships = ReaderGuard.loadXml(DocxPackageBuilder.readEntry(entry)).root();
        for (XElement r : new ArrayList<>(relationships.elements())) {
            if (type.equals(r.attributeValue(XName.of("Type")))) {
                r.remove();
            }
        }
        return relationships;
    }

    private static void writeSettings(ZipReader.Entry entry, OutputStream destination, boolean evenAndOddHeaders, DocxWriteOptions options,
            PortableDocument document) throws IOException {
        XElement settings = ReaderGuard.loadXml(DocxPackageBuilder.readEntry(entry)).root();
        if (settings == null) {
            try (InputStream content = ReaderGuard.openBounded(entry)) {
                content.transferTo(destination);
            }
            return;
        }

        DocxPackageBuilder.mergeSettings(settings, evenAndOddHeaders, options.protection(), options.protectionPassword(), document.metadata().variables(),
                options.invalidXmlCharacters(), options.autoHyphenation(), options.hyphenationZone(), document.defaults().addParagraphSpacing());
        writeXml(destination, settings::writeTo);
    }

    private static void writeXml(OutputStream destination, Consumer<XmlWriter> write) {
        OutputStream shield = new FilterOutputStream(destination) {
            @Override
            public void write(byte[] buffer, int offset, int count) throws IOException {
                out.write(buffer, offset, count);
            }

            @Override
            public void close() throws IOException {
                flush();
            }
        };
        try (XmlWriter writer = new XmlWriter(shield, false)) {
            write.accept(writer);
        }
    }
}
