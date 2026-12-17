package com.maganati.reglet.pdf;

import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.TrueTypeSubsetter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Embeds glyf-based TrueType fonts: FontFile2 + FontDescriptor as well as Type0/CIDFontType2 with Identity-H,
 * CIDToGIDMap, widths and ToUnicode.
 */
final class PdfTrueTypeFontManager {
    private record Entry(FontFace face, PdfEmbeddedFont font) {}

    private final PdfFileWriter file;
    private final PdfResourceManager resources;
    // per family the already embedded styles (compared by instance).
    private final Map<String, List<Entry>> fonts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final List<PdfEmbeddedFont> order = new ArrayList<>();
    private final boolean kerning;
    private final boolean ligatures;
    private boolean finished;

    PdfTrueTypeFontManager(PdfFileWriter file, PdfResourceManager resources) {
        this(file, resources, true, true);
    }

    PdfTrueTypeFontManager(PdfFileWriter file, PdfResourceManager resources, boolean kerning, boolean ligatures) {
        this.file = Objects.requireNonNull(file, "file");
        this.resources = Objects.requireNonNull(resources, "resources");
        this.kerning = kerning;
        this.ligatures = ligatures;
    }

    /** The embedded style of a family (deduplicated); the objects are only reserved here and written by {@link #finish}. */
    PdfEmbeddedFont font(String family, FontFace face) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(face, "face");
        List<Entry> faces = fonts.computeIfAbsent(family, key -> new ArrayList<>());
        for (Entry entry : faces) {
            if (entry.face() == face) {
                return entry.font();
            }
        }
        if (finished) {
            throw new IllegalStateException("The embedded fonts have already been written.");
        }

        // The empty name stands for the default font family. The first style keeps the key, further ones are numbered.
        String key = (family.isEmpty() ? "default" : family) + (faces.isEmpty() ? "" : ":" + faces.size());
        TrueTypeFont font = face.font();
        OpenTypeLayout layout = OpenTypeLayout.tryCreate(font);
        int type0Object = file.reserveObject();
        int cidFontObject = file.reserveObject();
        int descriptorObject = file.reserveObject();
        int fontFileObject = file.reserveObject();
        int toUnicodeObject = file.reserveObject();
        PdfEmbeddedFont embedded = new PdfEmbeddedFont(face, font, layout,
                new TextShaper(font, layout, kerning, ligatures), // without layout tables it still applies the bidi order
                fontFileObject, descriptorObject, cidFontObject, type0Object, toUnicodeObject, resources.addFont("embedded:" + key, type0Object));
        faces.add(new Entry(face, embedded));
        order.add(embedded);
        return embedded;
    }

    /** Writes all embedded fonts: reduced to the drawn glyphs where the license allows it. */
    void finish() {
        if (finished) {
            return;
        }
        finished = true;
        for (PdfEmbeddedFont embedded : order) {
            write(file, embedded);
        }
    }

    /**
     * Writes the objects of one embedded font (its numbers reserved before) to a new file or to an incremental update
     * (ADR-0052, values of filled form fields): reduced to the drawn glyphs where the license allows it.
     */
    static void write(PdfObjectSink file, PdfEmbeddedFont embedded) {
        TrueTypeFont font = embedded.font;
        byte[] subset = embedded.face.allowsSubsetting() ? TrueTypeSubsetter.trySubset(font, embedded.usedGlyphs()) : null;
        // ISO 32000-1, 9.6.4: the name of a subset starts with a six-letter tag.
        String name = subset == null ? font.postScriptName() : subsetTag(embedded.usedGlyphs()) + "+" + font.postScriptName();
        writeFontFile(file, embedded.fontFileObject, subset != null ? subset : embedded.face.data());
        writeDescriptor(file, embedded.descriptorObject, font, name, embedded.fontFileObject);
        writeCidFont(file, embedded.cidFontObject, font, name, embedded.descriptorObject, subset == null ? null : embedded.usedGlyphs());
        file.writeStreamObject(embedded.toUnicodeObject, PdfToUnicodeCmap.build(toUnicodeMappings(embedded)));
        writeType0(file, embedded.type0Object, name, embedded.cidFontObject, embedded.toUnicodeObject);
    }

    /** The recorded glyph texts; glyphs without a recorded text use the font's cmap. */
    private static List<PdfToUnicodeCmap.Mapping> toUnicodeMappings(PdfEmbeddedFont embedded) {
        TreeMap<Integer, String> result = new TreeMap<>(embedded.glyphText());
        Set<Integer> missing = new HashSet<>();
        for (int glyph : embedded.usedGlyphs()) {
            if (glyph != 0 && !result.containsKey(glyph)) {
                missing.add(glyph);
            }
        }
        if (!missing.isEmpty()) {
            embedded.font.forEachMapping((codePoint, glyph) -> {
                if (missing.remove(glyph) && (codePoint < 0xD800 || codePoint > 0xDFFF)) {
                    result.put(glyph, new String(Character.toChars(codePoint)));
                }
                return !missing.isEmpty();
            });
        }
        List<PdfToUnicodeCmap.Mapping> mappings = new ArrayList<>(result.size());
        result.forEach((glyph, text) -> mappings.add(new PdfToUnicodeCmap.Mapping(glyph, text)));
        return mappings;
    }

    /** A deterministic six-letter tag derived from the glyph set. */
    private static String subsetTag(Set<Integer> glyphs) {
        byte[] bytes = new byte[glyphs.size() * 2];
        int index = 0;
        for (int glyph : new java.util.TreeSet<>(glyphs)) {
            bytes[index++] = (byte) (glyph >> 8);
            bytes[index++] = (byte) glyph;
        }
        byte[] hash = PdfCrypto.sha256(bytes);
        char[] tag = new char[6];
        for (int i = 0; i < tag.length; i++) {
            tag[i] = (char) ('A' + ((hash[i] & 0xFF) % 26));
        }
        return new String(tag);
    }

    private static void writeFontFile(PdfObjectSink file, int objectNumber, byte[] fontData) {
        file.writeStreamObject(objectNumber, PdfStreamCompressor.compress(fontData), "/Filter /FlateDecode /Length1 " + fontData.length);
    }

    private static void writeDescriptor(PdfObjectSink file, int objectNumber, TrueTypeFont font, String name, int fontFileObject) {
        double scale = 1000.0 / font.unitsPerEm();
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(descriptor -> {
            descriptor.writeName("Type");
            descriptor.writeName("FontDescriptor");
            descriptor.writeName("FontName");
            descriptor.writeName(name);
            descriptor.writeName("Flags");
            descriptor.writeInteger(32);
            descriptor.writeName("FontBBox");
            descriptor.writeArray(box -> {
                box.writeInteger(scale(font.xMin(), scale));
                box.writeInteger(scale(font.yMin(), scale));
                box.writeInteger(scale(font.xMax(), scale));
                box.writeInteger(scale(font.yMax(), scale));
            });
            descriptor.writeName("ItalicAngle");
            descriptor.writeInteger(0);
            descriptor.writeName("Ascent");
            descriptor.writeInteger(scale(font.ascender(), scale));
            descriptor.writeName("Descent");
            descriptor.writeInteger(scale(font.descender(), scale));
            descriptor.writeName("CapHeight");
            descriptor.writeInteger(scale(font.ascender(), scale));
            descriptor.writeName("StemV");
            descriptor.writeInteger(80);
            descriptor.writeName("FontFile2");
            descriptor.writeReference(fontFileObject);
        }));
    }

    private static void writeCidFont(PdfObjectSink file, int objectNumber, TrueTypeFont font, String name, int descriptorObject, Set<Integer> usedGlyphs) {
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(cidFont -> {
            cidFont.writeName("Type");
            cidFont.writeName("Font");
            cidFont.writeName("Subtype");
            cidFont.writeName("CIDFontType2");
            cidFont.writeName("BaseFont");
            cidFont.writeName(name);
            cidFont.writeName("CIDSystemInfo");
            cidFont.writeDictionary(systemInfo -> {
                systemInfo.writeName("Registry");
                systemInfo.writeLiteralString("Adobe");
                systemInfo.writeName("Ordering");
                systemInfo.writeLiteralString("Identity");
                systemInfo.writeName("Supplement");
                systemInfo.writeInteger(0);
            });
            cidFont.writeName("FontDescriptor");
            cidFont.writeReference(descriptorObject);
            writeWidths(cidFont, font, usedGlyphs);
            cidFont.writeName("CIDToGIDMap");
            cidFont.writeName("Identity");
        }));
    }

    private static void writeType0(PdfObjectSink file, int objectNumber, String name, int cidFontObject, int toUnicodeObject) {
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(type0 -> {
            type0.writeName("Type");
            type0.writeName("Font");
            type0.writeName("Subtype");
            type0.writeName("Type0");
            type0.writeName("BaseFont");
            type0.writeName(name);
            type0.writeName("Encoding");
            type0.writeName("Identity-H");
            type0.writeName("DescendantFonts");
            type0.writeArray(descendants -> descendants.writeReference(cidFontObject));
            type0.writeName("ToUnicode");
            type0.writeReference(toUnicodeObject);
        }));
    }

    /** The /W array: runs of equal widths as {@code first last width}, other runs as {@code first [w1 w2 …]}. */
    private static void writeWidths(PdfTokenWriter tokens, TrueTypeFont font, Set<Integer> usedGlyphs) {
        double scale = 1000.0 / font.unitsPerEm();
        List<Integer> glyphs = new ArrayList<>();
        if (usedGlyphs == null) {
            for (int glyph = 0; glyph < font.numGlyphs(); glyph++) {
                glyphs.add(glyph);
            }
        } else {
            for (int glyph : new java.util.TreeSet<>(usedGlyphs)) {
                if (glyph < font.numGlyphs()) {
                    glyphs.add(glyph);
                }
            }
        }
        tokens.writeName("DW");
        tokens.writeInteger(1000);
        tokens.writeName("W");
        tokens.writeArray(widths -> {
            int index = 0;
            while (index < glyphs.size()) {
                int start = index;
                while (index + 1 < glyphs.size() && glyphs.get(index + 1) == glyphs.get(index) + 1) {
                    index++;
                }
                List<Long> values = new ArrayList<>();
                for (int i = start; i <= index; i++) {
                    values.add(scale(font.advanceWidth(glyphs.get(i)), scale));
                }
                widths.writeInteger(glyphs.get(start));
                if (values.size() > 1 && values.stream().allMatch(value -> value.equals(values.get(0)))) {
                    widths.writeInteger(glyphs.get(index));
                    widths.writeInteger(values.get(0));
                } else {
                    widths.writeArray(group -> values.forEach(group::writeInteger));
                }
                index++;
            }
        });
    }

    private static long scale(int value, double scale) {
        return (long) com.maganati.reglet.internal.NetMath.roundAwayFromZero(value * scale);
    }

}
