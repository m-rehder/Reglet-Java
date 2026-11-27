package com.maganati.reglet.odt;

import com.maganati.reglet.internal.xml.XmlWriter;

/** Writes {@code settings.xml} with only interoperable, required settings. */
final class OdtSettingsWriter {
    private OdtSettingsWriter() {}

    static void write(OdtPackageWriter packageWriter) {
        packageWriter.addXmlPart("settings.xml", OdtSettingsWriter::writeSettings);
    }

    private static void writeSettings(XmlWriter writer) {
        writer.writeStartElement("office", "document-settings", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "version", OdtNamespaces.OFFICE, "1.3");
        writer.writeStartElement("office", "settings", OdtNamespaces.OFFICE);
        writer.writeStartElement("config", "config-item-set", OdtNamespaces.CONFIG);
        writer.writeAttributeString("config", "name", OdtNamespaces.CONFIG, "ooo:view-settings");
        writeConfigItem(writer, "ViewAreaTop", "long", "0");
        writeConfigItem(writer, "ViewAreaLeft", "long", "0");
        writeConfigItem(writer, "ZoomValue", "int", "100");
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeConfigItem(XmlWriter writer, String name, String type, String value) {
        writer.writeStartElement("config", "config-item", OdtNamespaces.CONFIG);
        writer.writeAttributeString("config", "name", OdtNamespaces.CONFIG, name);
        writer.writeAttributeString("config", "type", OdtNamespaces.CONFIG, type);
        writer.writeString(value);
        writer.writeEndElement();
    }
}
