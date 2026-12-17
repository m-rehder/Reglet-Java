package com.maganati.reglet.pdf;

import java.util.Objects;

/** Writes the font objects of the default fonts (Type1, WinAnsiEncoding) once and registers them as resources. */
final class PdfStandardFontManager {
    private final PdfFileWriter file;
    private final PdfResourceManager resources;

    /** Whether a standard font has been drawn with (it is not embedded). */
    boolean used;

    PdfStandardFontManager(PdfFileWriter file, PdfResourceManager resources) {
        this.file = Objects.requireNonNull(file, "file");
        this.resources = Objects.requireNonNull(resources, "resources");
    }

    /** Returns the resource name (e.g. {@code F1}) for a default font. */
    String font(String baseFont) {
        Objects.requireNonNull(baseFont, "baseFont");
        used = true;
        String key = "standardfont:" + baseFont;
        int objectNumber = file.registry().getOrAdd(key, () -> {
            int number = file.reserveObject();
            file.writeObject(number, tokens -> tokens.writeDictionary(font -> {
                font.writeName("Type");
                font.writeName("Font");
                font.writeName("Subtype");
                font.writeName("Type1");
                font.writeName("BaseFont");
                font.writeName(baseFont);
                font.writeName("Encoding");
                font.writeName("WinAnsiEncoding");
            }));
            return number;
        });
        return resources.addFont(key, objectNumber);
    }
}
