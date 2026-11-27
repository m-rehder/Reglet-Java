package com.maganati.reglet.odt;

import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.internal.FontFamilies;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Writes {@code office:font-face-decls}. ODF applications resolve {@code style:font-name} only via a matching
 * {@code style:font-face} declaration; without it the font family is ignored.
 */
final class OdtFontFaces {
    private OdtFontFaces() {}

    static void write(XmlWriter writer, Iterable<String> families, InvalidXmlCharacterBehavior xmlBehavior, OdtEmbeddedFonts embedded) {
        // DistinctBy keeps the first generic per name; the TreeMap orders by name (ordinal).
        Map<String, FontFamilies.GenericFontFamily> faces = new TreeMap<>();
        for (String family : families) {
            FontFamilies.Resolved face = FontFamilies.resolve(family);
            String name = XmlText.clean(face.name(), xmlBehavior);
            if (!faces.containsKey(name)) {
                faces.put(name, face.generic());
            }
        }
        if (faces.isEmpty()) {
            return;
        }

        writer.writeStartElement("office", "font-face-decls", OdtNamespaces.OFFICE);
        for (Map.Entry<String, FontFamilies.GenericFontFamily> entry : faces.entrySet()) {
            String name = entry.getKey();
            writer.writeStartElement("style", "font-face", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
            writer.writeAttributeString("svg", "font-family", OdtNamespaces.SVG, cssFamily(name));
            if (entry.getValue() != null) {
                // If the font is missing, the application falls back to a font of the same category.
                writer.writeAttributeString("style", "font-family-generic", OdtNamespaces.STYLE, switch (entry.getValue()) {
                    case SERIF -> "roman";
                    case SANS_SERIF -> "swiss";
                    default -> "modern";
                });
            }

            List<String> paths = embedded != null ? embedded.pathsOf(name) : List.of();
            if (!paths.isEmpty()) {
                writer.writeStartElement("svg", "font-face-src", OdtNamespaces.SVG);
                for (String path : paths) {
                    writer.writeStartElement("svg", "font-face-uri", OdtNamespaces.SVG);
                    writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, path);
                    writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
                    writer.writeStartElement("svg", "font-face-format", OdtNamespaces.SVG);
                    writer.writeAttributeString("svg", "string", OdtNamespaces.SVG, "truetype");
                    writer.writeEndElement();
                    writer.writeEndElement();
                }
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    /** Name that {@code style:font-name} refers to in the declaration. */
    static String name(String family, InvalidXmlCharacterBehavior xmlBehavior) {
        return XmlText.clean(FontFamilies.resolve(family).name(), xmlBehavior);
    }

    // svg:font-family follows CSS syntax: names with spaces are quoted.
    private static String cssFamily(String family) {
        if (family.chars().noneMatch(c -> NetChar.isWhiteSpace((char) c))) {
            return family;
        }
        return family.indexOf('\'') >= 0 ? "\"" + family + "\"" : "'" + family + "'";
    }
}
