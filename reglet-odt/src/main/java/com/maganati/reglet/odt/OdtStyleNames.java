package com.maganati.reglet.odt;

import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.internal.xml.XmlParser;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.Locale;

/**
 * The ODF name of a model style: a style name must be an NCName, so a character it may not hold (a space, a leading digit as
 * in Word's id "1Char") is written as its hexadecimal code between underscores, as LibreOffice does ("Text_20_body"), with
 * the name itself as {@code style:display-name}.
 */
final class OdtStyleNames {
    private OdtStyleNames() {}

    static String of(String name) {
        if (NumberingDefinition.isNcName(name)) {
            return name;
        }
        StringBuilder encoded = new StringBuilder(name.length() + 8);
        for (char character : name.toCharArray()) {
            // (by UTF-16 unit, as .NET: a surrogate is encoded)
            boolean allowed = character != ':' && !Character.isSurrogate(character)
                    && (encoded.isEmpty() ? XmlParser.isNameStart(character) : XmlParser.isNameChar(character));
            if (allowed) {
                encoded.append(character);
            } else {
                encoded.append('_').append(String.format(Locale.ROOT, "%02x", (int) character)).append('_');
            }
        }
        return encoded.toString();
    }

    /** Writes {@code style:name} and, when the name had to be encoded, {@code style:display-name}. */
    static void write(XmlWriter writer, String name) {
        String encoded = of(name);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, encoded);
        if (!encoded.equals(name)) {
            writer.writeAttributeString("style", "display-name", OdtNamespaces.STYLE, name);
        }
    }
}
