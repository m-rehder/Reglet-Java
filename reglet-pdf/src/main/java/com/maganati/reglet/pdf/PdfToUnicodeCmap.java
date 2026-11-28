package com.maganati.reglet.pdf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Creates a ToUnicode CMap (CMapType 2) that maps glyph IDs to Unicode so that text remains searchable and copyable. */
final class PdfToUnicodeCmap {
    private PdfToUnicodeCmap() {}

    /** A glyph and the text it stands for (a ligature glyph maps to several characters). */
    record Mapping(int glyphId, String text) {}

    /** Builds the CMap from glyph → code point; invalid code points are left out. */
    static byte[] fromCodePoints(List<int[]> mappings) {
        List<Mapping> texts = new ArrayList<>();
        for (int[] mapping : mappings) {
            int codePoint = mapping[1];
            if (codePoint >= 0 && codePoint <= 0x10FFFF && (codePoint < 0xD800 || codePoint > 0xDFFF)) {
                texts.add(new Mapping(mapping[0], new String(Character.toChars(codePoint))));
            }
        }
        return build(texts);
    }

    /** Builds the CMap from glyph → text. */
    static byte[] build(List<Mapping> mappings) {
        TreeMap<Integer, String> byGlyph = new TreeMap<>();
        for (Mapping mapping : mappings) {
            if (!mapping.text().isEmpty()) {
                byGlyph.putIfAbsent(mapping.glyphId() & 0xFFFF, mapping.text());
            }
        }

        StringBuilder builder = new StringBuilder();
        builder.append("/CIDInit /ProcSet findresource begin\n");
        builder.append("12 dict begin\nbegincmap\n");
        builder.append("/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n");
        builder.append("/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n");
        builder.append("1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n");

        List<Map.Entry<Integer, String>> entries = new ArrayList<>(byGlyph.entrySet());
        for (int start = 0; start < entries.size(); start += 100) {
            List<Map.Entry<Integer, String>> chunk = entries.subList(start, Math.min(entries.size(), start + 100));
            builder.append(chunk.size()).append(" beginbfchar\n");
            for (Map.Entry<Integer, String> entry : chunk) {
                builder.append('<').append(String.format("%04X", entry.getKey())).append("> <");
                for (byte value : entry.getValue().getBytes(StandardCharsets.UTF_16BE)) {
                    builder.append(String.format("%02X", value & 0xFF));
                }
                builder.append(">\n");
            }
            builder.append("endbfchar\n");
        }

        builder.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n");
        return builder.toString().getBytes(StandardCharsets.US_ASCII);
    }
}
