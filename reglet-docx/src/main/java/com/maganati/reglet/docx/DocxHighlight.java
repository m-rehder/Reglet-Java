package com.maganati.reglet.docx;

import com.maganati.reglet.Color;

/** The 16 named marker colours of Word's {@code w:highlight} (ST_HighlightColor). */
final class DocxHighlight {
    private record Entry(String name, Color color) {}

    private static final Entry[] COLORS = {
        new Entry("black", Color.fromHex("000000")), new Entry("blue", Color.fromHex("0000FF")),
        new Entry("cyan", Color.fromHex("00FFFF")), new Entry("green", Color.fromHex("00FF00")),
        new Entry("magenta", Color.fromHex("FF00FF")), new Entry("red", Color.fromHex("FF0000")),
        new Entry("yellow", Color.fromHex("FFFF00")), new Entry("white", Color.fromHex("FFFFFF")),
        new Entry("darkBlue", Color.fromHex("000080")), new Entry("darkCyan", Color.fromHex("008080")),
        new Entry("darkGreen", Color.fromHex("008000")), new Entry("darkMagenta", Color.fromHex("800080")),
        new Entry("darkRed", Color.fromHex("800000")), new Entry("darkYellow", Color.fromHex("808000")),
        new Entry("darkGray", Color.fromHex("808080")), new Entry("lightGray", Color.fromHex("C0C0C0")),
    };

    private DocxHighlight() {}

    /** The marker name of exactly this colour, or null when Word has none for it. */
    static String nameOf(Color color) {
        for (Entry entry : COLORS) {
            if (entry.color().equals(color)) {
                return entry.name();
            }
        }
        return null;
    }

    /** The colour of a marker name; null for {@code none} or an unknown name. */
    static Color colorOf(String name) {
        for (Entry entry : COLORS) {
            if (entry.name().equals(name)) {
                return entry.color();
            }
        }
        return null;
    }
}
