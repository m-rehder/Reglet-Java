package com.maganati.reglet.pdf.internal;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

/** Decodes the codes of a font: ToUnicode, /Differences, TeX extension glyphs, WinAnsi; and their widths. */
public final class PdfFontDecoder {
    /** A decoded code: text, width in 1/1000 em, and whether no mapping was found. */
    public record Glyph(String text, double width, boolean unmapped) {}

    private final PdfToUnicodeMap toUnicode;
    private final IntFunction<Double> width;
    private final PdfFontMetrics standardMetrics;
    private final Map<Integer, String> differences;
    private final Map<Integer, String> texTable;
    private final boolean type0;
    private final boolean bold;
    private final boolean italic;

    private PdfFontDecoder(String baseFont, PdfToUnicodeMap toUnicode, boolean type0, IntFunction<Double> width, Map<Integer, String> differences) {
        this.toUnicode = toUnicode;
        this.differences = differences;
        this.texTable = type0 ? null : texTable(baseFont);
        this.width = width;
        this.type0 = type0;
        String lower = baseFont.toLowerCase(java.util.Locale.ROOT);
        this.bold = lower.contains("bold") || lower.contains("black") || lower.contains("heavy");
        this.italic = lower.contains("italic") || lower.contains("oblique");
        // Without /Widths the standard metrics stand in; Helvetica-Bold needs the bold ones, not the family's regular.
        this.standardMetrics = type0 ? null : new PdfStandardFontMetrics(PdfStandardFonts.resolve(baseFont, bold, italic));
    }

    public boolean isType0() {
        return type0;
    }

    public boolean bold() {
        return bold;
    }

    public boolean italic() {
        return italic;
    }

    public int codeLength() {
        return type0 ? 2 : 1;
    }

    public static PdfFontDecoder create(PdfFile file, PdfDictionary font) {
        String baseFont = file.name(font.get("BaseFont"));
        if (baseFont == null) {
            baseFont = "";
        }
        boolean type0 = "Type0".equals(file.name(font.get("Subtype")));
        PdfToUnicodeMap toUnicode = null;
        PdfStreamValue cmapStream = file.stream(font.get("ToUnicode"));
        if (cmapStream != null) {
            toUnicode = PdfToUnicodeMap.parse(new String(file.decodeStream(cmapStream), StandardCharsets.ISO_8859_1));
        }
        return new PdfFontDecoder(baseFont, toUnicode, type0, type0 ? cidWidths(file, font) : simpleWidths(file, font), type0 ? null : differences(file, font));
    }

    public Glyph decodeCode(int code) {
        String text;
        boolean unmapped = false;
        String mapped = toUnicode != null ? toUnicode.get(code) : null;
        if (mapped != null) {
            text = mapped;
        } else if (differences != null && differences.containsKey(code)) {
            text = differences.get(code);
        } else if (texTable != null && texTable.containsKey(code)) {
            text = texTable.get(code);
        } else if (!type0) {
            text = PdfWinAnsi.decode(new byte[] {(byte) code});
        } else {
            text = "�";
            unmapped = true;
        }
        Double measured = width.apply(code);
        double glyphWidth = measured != null ? measured
                : standardMetrics != null && !text.isEmpty() ? standardMetrics.width(text.codePointAt(0)) : 500;
        return new Glyph(text, glyphWidth, unmapped);
    }

    /** The text of the bytes; {@code unmapped[0]} tells whether a code had no mapping. */
    public String decode(byte[] bytes, boolean[] unmapped) {
        unmapped[0] = false;
        StringBuilder builder = new StringBuilder(bytes.length);
        int length = codeLength();
        for (int index = 0; index + length <= bytes.length; index += length) {
            int code = length == 2 ? ((bytes[index] & 0xFF) << 8) | (bytes[index + 1] & 0xFF) : bytes[index] & 0xFF;
            Glyph glyph = decodeCode(code);
            builder.append(glyph.text());
            unmapped[0] |= glyph.unmapped();
        }
        return builder.toString();
    }

    private static Map<Integer, String> texTable(String baseFont) {
        String name = baseFont.contains("+") ? baseFont.substring(baseFont.indexOf('+') + 1) : baseFont;
        if (!name.startsWith("CMEX")) {
            return null;
        }
        Map<Integer, String> table = new HashMap<>();
        table.put(0x50, "∑");
        table.put(0x58, "∑");
        table.put(0x51, "∏");
        table.put(0x59, "∏");
        table.put(0x52, "∫");
        table.put(0x5A, "∫");
        for (int code = 0x70; code <= 0x75; code++) {
            table.put(code, "√");
        }
        return table;
    }

    private static Map<Integer, String> differences(PdfFile file, PdfDictionary font) {
        PdfDictionary encoding = file.dictionary(font.get("Encoding"));
        PdfArray array = encoding != null ? file.array(encoding.get("Differences")) : null;
        if (array == null) {
            return null;
        }
        Map<Integer, String> map = new HashMap<>();
        int code = 0;
        List<PdfValue> items = array.items();
        for (PdfValue item : items.subList(0, Math.min(1024, items.size()))) {
            Long number = file.integer(item);
            String glyphName = number == null ? file.name(item) : null;
            if (number != null) {
                code = Math.clamp(number, 0, 255);
            } else if (glyphName != null) {
                String text = PdfGlyphNames.toUnicode(glyphName);
                if (text != null && code <= 255) {
                    map.put(code, text);
                }
                code++;
            }
        }
        return map.isEmpty() ? null : map;
    }

    /** The advance widths of a simple font by code, null where the font gives none. */
    public static IntFunction<Double> simpleWidths(PdfFile file, PdfDictionary font) {
        Long firstValue = file.integer(font.get("FirstChar"));
        int first = Math.clamp(firstValue != null ? firstValue : 0, 0, 255);
        PdfArray widthArray = file.array(font.get("Widths"));
        Double[] widths = widthArray != null ? widthArray.items().stream().map(file::number).toArray(Double[]::new) : new Double[0];
        PdfDictionary descriptor = file.dictionary(font.get("FontDescriptor"));
        Double missing = descriptor != null ? file.number(descriptor.get("MissingWidth")) : null;
        if (widths.length == 0) {
            return code -> null; // standard 14 font: metrics by character
        }
        return code -> {
            int index = code - first;
            return index >= 0 && index < widths.length ? (widths[index] != null ? widths[index] : missing) : missing;
        };
    }

    /** The advance widths of a composite font by CID. */
    public static IntFunction<Double> cidWidths(PdfFile file, PdfDictionary font) {
        PdfArray descendants = file.array(font.get("DescendantFonts"));
        PdfDictionary descendant = descendants != null && !descendants.items().isEmpty() ? file.dictionary(descendants.items().get(0)) : null;
        Double dw = descendant != null ? file.number(descendant.get("DW")) : null;
        double defaultWidth = descendant == null ? 1000 : dw != null ? dw : 1000;
        Map<Integer, Double> map = new HashMap<>();
        PdfArray w = descendant != null ? file.array(descendant.get("W")) : null;
        if (w != null) {
            List<PdfValue> items = w.items();
            for (int index = 0; index < items.size() && map.size() <= 0x10000;) {
                Long firstCid = file.integer(items.get(index));
                if (firstCid == null) {
                    break;
                }
                PdfArray list = index + 1 < items.size() ? file.array(items.get(index + 1)) : null;
                if (list != null) {
                    for (int offset = 0; offset < list.items().size() && firstCid + offset <= 0xFFFF; offset++) {
                        Double value = file.number(list.items().get(offset));
                        if (firstCid + offset >= 0 && value != null) {
                            map.put((int) (firstCid + offset), value);
                        }
                    }
                    index += 2;
                    continue;
                }
                Long lastCid = index + 2 < items.size() ? file.integer(items.get(index + 1)) : null;
                Double value = lastCid != null ? file.number(items.get(index + 2)) : null;
                if (lastCid != null && value != null) {
                    // From 0: a negative first CID from a file would fill millions of entries no code reaches.
                    for (long cid = Math.max(firstCid, 0); cid <= Math.min(lastCid, 0xFFFF); cid++) {
                        map.put((int) cid, value);
                    }
                    index += 3;
                } else {
                    break;
                }
            }
        }
        return code -> map.getOrDefault(code, defaultWidth);
    }
}
