package com.maganati.reglet.css;

import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.internal.FontFamilies;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.internal.FontMeasure;
import com.maganati.reglet.pdf.internal.PdfCanvasAccess;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * The fonts of the layout: a CSS family list resolved to the first family of the font collection, else to a standard font (a
 * generic family of the list preferred), measured as the PDF writer draws them.
 */
final class CssFonts {
    private final PdfCanvas canvas;
    private final FontCollection collection;
    private final Map<PdfCanvasFont, FontMeasure> handles = new HashMap<>();
    private final Map<String, String> families = new HashMap<>();

    CssFonts(PdfCanvas canvas, FontCollection collection) {
        this.canvas = canvas;
        this.collection = collection;
    }

    FontMeasure handle(CssStyle style) {
        return handles.computeIfAbsent(canvasFont(style), font -> PdfCanvasAccess.get().font(canvas, font));
    }

    PdfCanvasFont canvasFont(CssStyle style) {
        return new PdfCanvasFont(family(style.fontFamily), style.bold(), style.italic);
    }

    /** The family a CSS {@code font-family} list stands for. */
    String family(String list) {
        return families.computeIfAbsent(list, this::find);
    }

    private String find(String list) {
        var names = new ArrayList<String>();
        for (var part : list.split(",")) {
            var name = NetText.trim(part);
            while (!name.isEmpty() && "\"'".indexOf(name.charAt(0)) >= 0) {
                name = name.substring(1);
            }

            while (!name.isEmpty() && "\"'".indexOf(name.charAt(name.length() - 1)) >= 0) {
                name = name.substring(0, name.length() - 1);
            }

            name = NetText.trim(name);
            if (!name.isEmpty()) {
                names.add(name);
            }
        }

        if (collection != null) {
            for (var name : names) {
                var resolved = FontFamilies.resolve(name).name();
                if (collection.contains(resolved)) {
                    return resolved;
                }
            }
        }

        // Without a font of the collection: the generic family of the list decides the standard font, else its first name.
        for (var name : names) {
            var resolved = FontFamilies.resolve(name);
            if (resolved.generic() != null) {
                return resolved.name();
            }
        }

        return names.isEmpty() ? "Times New Roman" : names.get(0);
    }
}
