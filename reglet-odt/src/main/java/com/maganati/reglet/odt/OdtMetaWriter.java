package com.maganati.reglet.odt;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.Map;
import java.util.TreeMap;

/** Writes {@code meta.xml} with document metadata. */
final class OdtMetaWriter {
    private OdtMetaWriter() {}

    static void write(OdtPackageWriter packageWriter, PortableDocument document, InvalidXmlCharacterBehavior xmlBehavior) {
        packageWriter.addXmlPart("meta.xml", writer -> writeMeta(writer, document.metadata(), xmlBehavior));
    }

    static void writeMeta(XmlWriter writer, DocumentMetadata metadata, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("office", "document-meta", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "version", OdtNamespaces.OFFICE, "1.3");
        writer.writeStartElement("office", "meta", OdtNamespaces.OFFICE);

        writeElementIfPresent(writer, "dc", "title", OdtNamespaces.DUBLIN_CORE, metadata.title(), xmlBehavior);
        writeElementIfPresent(writer, "dc", "creator", OdtNamespaces.DUBLIN_CORE, metadata.author(), xmlBehavior);
        // text:initial-creator (AUTHOR) shows meta:initial-creator, not dc:creator.
        writeElementIfPresent(writer, "meta", "initial-creator", OdtNamespaces.META, metadata.author(), xmlBehavior);
        writeElementIfPresent(writer, "dc", "subject", OdtNamespaces.DUBLIN_CORE, metadata.subject(), xmlBehavior);

        if (metadata.keywords() != null) {
            for (String keyword : metadata.keywords()) {
                writer.writeElementString("meta", "keyword", OdtNamespaces.META, XmlText.clean(keyword, xmlBehavior));
            }
        }

        writeElementIfPresent(writer, "dc", "language", OdtNamespaces.DUBLIN_CORE, metadata.language(), xmlBehavior);

        if (metadata.created() != null) {
            writer.writeElementString("meta", "creation-date", OdtNamespaces.META, OdtDates.utc(metadata.created()));
        }

        writer.writeElementString("meta", "generator", OdtNamespaces.META, "Reglet");

        if (metadata.customProperties() != null && !metadata.customProperties().isEmpty()) {
            for (Map.Entry<String, String> entry : new TreeMap<>(metadata.customProperties()).entrySet()) {
                writer.writeStartElement("meta", "user-defined", OdtNamespaces.META);
                writer.writeAttributeString("meta", "name", OdtNamespaces.META, entry.getKey());
                writer.writeAttributeString("meta", "value-type", OdtNamespaces.META, "string");
                writer.writeString(XmlText.clean(entry.getValue(), xmlBehavior));
                writer.writeEndElement();
            }
        }

        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeElementIfPresent(XmlWriter writer, String prefix, String localName, String namespaceUri, String value,
            InvalidXmlCharacterBehavior xmlBehavior) {
        if (value != null && !value.isEmpty()) {
            writer.writeElementString(prefix, localName, namespaceUri, XmlText.clean(value, xmlBehavior));
        }
    }
}
