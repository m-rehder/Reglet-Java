package com.maganati.reglet.odt;

import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.internal.FontEmbedding;
import com.maganati.reglet.internal.FontUsage;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fonts embedded in an ODT: the files go to {@code Fonts/} and the font declarations point to them
 * ({@code svg:font-face-uri}), keyed by the font name the declaration uses.
 */
final class OdtEmbeddedFonts {
    private final Map<String, List<String>> paths = new HashMap<>();

    List<String> pathsOf(String fontName) {
        return paths.getOrDefault(fontName, List.of());
    }

    /** Writes the font files into the package; null when there is nothing to embed. */
    static OdtEmbeddedFonts embed(OdtPackageWriter packageWriter, PortableDocument document, FontCollection fonts,
            InvalidXmlCharacterBehavior xmlBehavior, UnsupportedFeatureHandler handler) {
        if (fonts == null) {
            return null;
        }

        List<FontEmbedding.Selected> faces = FontEmbedding.select(fonts, FontUsage.families(document), message -> handler.report("ODT: " + message));
        if (faces.isEmpty()) {
            return null;
        }

        OdtEmbeddedFonts result = new OdtEmbeddedFonts();
        for (int index = 0; index < faces.size(); index++) {
            String name = OdtFontFaces.name(faces.get(index).family(), xmlBehavior);
            String path = "Fonts/font" + (index + 1) + ".ttf";
            packageWriter.addBinaryPart(path, "application/x-font-ttf", faces.get(index).face().data());
            result.paths.computeIfAbsent(name, key -> new ArrayList<>()).add(path);
        }
        return result;
    }
}
