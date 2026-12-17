package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.FontException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Reduces a glyf-based TrueType font to the glyphs that were actually drawn (phase P, P05). The glyph IDs are retained:
 * unused glyphs keep their slot with an empty outline, so the content streams need no remapping. Subsetting must never
 * damage a document: the call returns {@code null} if the structure is unexpected, there is no saving or the check of
 * the result fails; then the complete file is embedded.
 */
public final class TrueTypeSubsetter {
    private static final String[] RETAINED_TABLES = {"name", "OS/2", "cvt ", "fpgm", "prep", "gasp"};

    private TrueTypeSubsetter() {}

    /** Builds the reduced font file, or {@code null} if the complete font must be embedded. */
    public static byte[] trySubset(TrueTypeFont font, Set<Integer> usedGlyphs) {
        Objects.requireNonNull(font, "font");
        Objects.requireNonNull(usedGlyphs, "usedGlyphs");
        for (String tag : new String[] {"glyf", "loca", "head", "hhea", "hmtx", "maxp"}) {
            if (font.table(tag) == null) {
                return null;
            }
        }
        TrueTypeFont.Table glyfTable = font.table("glyf");
        TrueTypeFont.Table headTable = font.table("head");
        if (headTable.length() < 54) {
            return null;
        }

        byte[] data = font.data();
        int[] offsets = readGlyphOffsets(font, data);
        if (offsets == null) {
            return null;
        }
        TreeSet<Integer> used = collectUsedGlyphs(font, data, offsets, glyfTable.offset(), glyfTable.length(), usedGlyphs);
        if (used == null) {
            return null;
        }

        byte[][] loca = new byte[1][];
        byte[] glyf = buildGlyf(data, offsets, glyfTable.offset(), used, loca);
        Map<String, byte[]> tables = new TreeMap<>();
        tables.put("glyf", glyf);
        tables.put("loca", loca[0]);
        tables.put("head", buildHead(data, headTable.offset()));
        tables.put("hhea", copy(font, data, "hhea"));
        tables.put("hmtx", copy(font, data, "hmtx"));
        tables.put("maxp", copy(font, data, "maxp"));
        tables.put("cmap", buildCmap(font, used));
        tables.put("post", buildPost());
        for (String tag : RETAINED_TABLES) {
            if (font.table(tag) != null) {
                tables.put(tag, copy(font, data, tag));
            }
        }

        byte[] result = assemble(tables);
        if (result.length >= data.length) {
            return null; // no saving
        }

        // validate the result: same glyph count and metrics for every used glyph.
        try {
            TrueTypeFont check = TrueTypeFont.load(result);
            if (check.numGlyphs() != font.numGlyphs() || check.unitsPerEm() != font.unitsPerEm()) {
                return null;
            }
            for (int glyph : used) {
                if (check.advanceWidth(glyph) != font.advanceWidth(glyph)) {
                    return null;
                }
            }
        } catch (FontException | UnsupportedFeatureException | IndexOutOfBoundsException | IllegalArgumentException exception) {
            return null;
        }
        return result;
    }

    private static byte[] copy(TrueTypeFont font, byte[] data, String tag) {
        TrueTypeFont.Table table = font.table(tag);
        return Arrays.copyOfRange(data, table.offset(), table.offset() + table.length());
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static long u32(byte[] data, int offset) {
        return ((long) u16(data, offset) << 16) | u16(data, offset + 2);
    }

    private static void put16(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >> 8);
        data[offset + 1] = (byte) value;
    }

    private static void put32(byte[] data, int offset, long value) {
        put16(data, offset, (int) (value >> 16));
        put16(data, offset + 2, (int) value);
    }

    private static int[] readGlyphOffsets(TrueTypeFont font, byte[] data) {
        TrueTypeFont.Table locaTable = font.table("loca");
        TrueTypeFont.Table headTable = font.table("head");
        if (locaTable == null || headTable == null) {
            return null;
        }
        int count = font.numGlyphs() + 1;
        boolean longFormat = (short) u16(data, headTable.offset() + 50) != 0;
        int entrySize = longFormat ? 4 : 2;
        if (locaTable.length() < count * entrySize) {
            return null;
        }
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            result[i] = longFormat ? (int) u32(data, locaTable.offset() + i * 4) : u16(data, locaTable.offset() + i * 2) * 2;
        }
        for (int i = 0; i < count - 1; i++) {
            if (result[i] > result[i + 1]) {
                return null;
            }
        }
        // Ascending order bounds every entry by the first and last; offsets >= 2^31 turn negative above.
        if (result[0] < 0 || result[count - 1] > font.table("glyf").length()) {
            return null;
        }
        return result;
    }

    private static TreeSet<Integer> collectUsedGlyphs(TrueTypeFont font, byte[] data, int[] offsets, int glyfOffset, int glyfLength, Set<Integer> usedGlyphs) {
        TreeSet<Integer> used = new TreeSet<>();
        used.add(0);
        for (int glyph : usedGlyphs) {
            if (glyph < font.numGlyphs()) {
                used.add(glyph);
            }
        }

        // Composite glyphs: include the referenced components.
        Deque<Integer> pending = new ArrayDeque<>(used);
        Set<Integer> seen = new HashSet<>(used);
        while (!pending.isEmpty()) {
            int glyph = pending.pop();
            if (glyph >= offsets.length - 1) {
                return null;
            }
            int start = glyfOffset + offsets[glyph];
            int end = glyfOffset + offsets[glyph + 1];
            if (end > glyfOffset + glyfLength || start > end) {
                return null;
            }
            for (int component : readComponents(data, start, end)) {
                if (component >= font.numGlyphs()) {
                    return null;
                }
                if (seen.add(component)) {
                    used.add(component);
                    pending.push(component);
                }
            }
        }
        return used;
    }

    private static List<Integer> readComponents(byte[] data, int start, int end) {
        List<Integer> components = new ArrayList<>();
        if (start + 10 > end || (short) u16(data, start) >= 0) {
            return components;
        }
        int position = start + 10;
        while (position + 4 <= end) {
            int flags = u16(data, position);
            components.add(u16(data, position + 2));
            position += 4;
            position += (flags & 0x0001) != 0 ? 4 : 2;
            if ((flags & 0x0008) != 0) {
                position += 2;
            } else if ((flags & 0x0040) != 0) {
                position += 4;
            } else if ((flags & 0x0080) != 0) {
                position += 8;
            }
            if ((flags & 0x0020) == 0) {
                break;
            }
        }
        return components;
    }

    /** glyf/loca with the original glyph IDs; unused glyphs get an empty outline. */
    private static byte[] buildGlyf(byte[] data, int[] offsets, int glyfOffset, TreeSet<Integer> used, byte[][] loca) {
        int count = offsets.length - 1;
        ByteArrayOutputStream glyf = new ByteArrayOutputStream();
        byte[] locaBuffer = new byte[(count + 1) * 4];
        for (int glyph = 0; glyph < count; glyph++) {
            put32(locaBuffer, glyph * 4, glyf.size());
            if (used.contains(glyph)) {
                int start = glyfOffset + offsets[glyph];
                int end = glyfOffset + offsets[glyph + 1];
                glyf.write(data, start, end - start);
                while (glyf.size() % 4 != 0) {
                    glyf.write(0);
                }
            }
        }
        put32(locaBuffer, count * 4, glyf.size());
        loca[0] = locaBuffer;
        return glyf.toByteArray();
    }

    private static byte[] buildHead(byte[] data, int headOffset) {
        byte[] head = Arrays.copyOfRange(data, headOffset, headOffset + 54);
        put32(head, 8, 0); // checksumAdjustment
        put16(head, 50, 1); // indexToLocFormat = long
        put16(head, 52, 0); // glyphDataFormat
        return head;
    }

    /** A cmap limited to the used glyphs (the PDF addresses glyphs by ID; the cmap keeps the font valid). */
    private static byte[] buildCmap(TrueTypeFont font, TreeSet<Integer> used) {
        TreeMap<Integer, Integer> bmp = new TreeMap<>();
        TreeMap<Integer, Integer> supplementary = new TreeMap<>();
        font.forEachMapping((codePoint, glyph) -> {
            if (glyph != 0 && used.contains(glyph) && (codePoint < 0xD800 || codePoint > 0xDFFF)) {
                (codePoint < 0xFFFF ? bmp : supplementary).putIfAbsent(codePoint, glyph);
            }
            return true;
        });

        byte[] format4 = buildFormat4(bmp);
        byte[] format12 = supplementary.isEmpty() ? null : buildFormat12(bmp, supplementary);
        List<int[]> ids = new ArrayList<>();
        List<byte[]> tables = new ArrayList<>();
        if (format12 != null) {
            ids.add(new int[] {3, 10});
            tables.add(format12);
        }
        ids.add(new int[] {3, 1});
        tables.add(format4);

        int headerSize = 4 + ids.size() * 8;
        int total = headerSize;
        for (byte[] table : tables) {
            total += table.length;
        }
        byte[] cmap = new byte[total];
        put16(cmap, 2, ids.size());
        int position = headerSize;
        for (int i = 0; i < ids.size(); i++) {
            int record = 4 + i * 8;
            put16(cmap, record, ids.get(i)[0]);
            put16(cmap, record + 2, ids.get(i)[1]);
            put32(cmap, record + 4, position);
            System.arraycopy(tables.get(i), 0, cmap, position, tables.get(i).length);
            position += tables.get(i).length;
        }
        return cmap;
    }

    /** cmap format 4: runs of consecutive codes with consecutive glyphs share a segment. */
    private static byte[] buildFormat4(TreeMap<Integer, Integer> bmp) {
        List<int[]> segments = new ArrayList<>(); // start, end, glyph
        for (Map.Entry<Integer, Integer> entry : bmp.entrySet()) {
            int code = entry.getKey();
            int glyph = entry.getValue();
            int[] last = segments.isEmpty() ? null : segments.get(segments.size() - 1);
            if (last != null && code == last[1] + 1 && glyph == last[2] + (code - last[0])) {
                last[1] = code;
            } else {
                segments.add(new int[] {code, code, glyph});
            }
        }

        // The subtable length is a 16-bit value; a larger mapping stays in format 12 only.
        if (16 + ((segments.size() + 1) * 8) > 0xFFFF) {
            segments.clear();
        }

        int segCount = segments.size() + 1;
        int length = 16 + segCount * 8;
        byte[] format4 = new byte[length];
        put16(format4, 0, 4);
        put16(format4, 2, length);
        put16(format4, 6, segCount * 2);
        int power = 1;
        int selector = 0;
        while (power * 2 <= segCount) {
            power *= 2;
            selector++;
        }
        put16(format4, 8, power * 2);
        put16(format4, 10, selector);
        put16(format4, 12, segCount * 2 - power * 2);

        int endBase = 14;
        int startBase = endBase + segCount * 2 + 2;
        int deltaBase = startBase + segCount * 2;
        for (int i = 0; i < segments.size(); i++) {
            int[] segment = segments.get(i);
            put16(format4, endBase + i * 2, segment[1]);
            put16(format4, startBase + i * 2, segment[0]);
            put16(format4, deltaBase + i * 2, (short) (segment[2] - segment[0]));
        }
        int lastIndex = segments.size();
        put16(format4, endBase + lastIndex * 2, 0xFFFF);
        put16(format4, startBase + lastIndex * 2, 0xFFFF);
        put16(format4, deltaBase + lastIndex * 2, 1);
        return format4;
    }

    private static byte[] buildFormat12(TreeMap<Integer, Integer> bmp, TreeMap<Integer, Integer> supplementary) {
        TreeMap<Integer, Integer> all = new TreeMap<>(bmp);
        all.putAll(supplementary);
        List<int[]> groups = new ArrayList<>(); // start, end, start glyph
        for (Map.Entry<Integer, Integer> entry : all.entrySet()) {
            int code = entry.getKey();
            int glyph = entry.getValue();
            int[] previous = groups.isEmpty() ? null : groups.get(groups.size() - 1);
            if (previous != null && code == previous[1] + 1 && glyph == previous[2] + (previous[1] - previous[0]) + 1) {
                previous[1] = code;
                continue;
            }
            groups.add(new int[] {code, code, glyph});
        }

        byte[] format12 = new byte[16 + groups.size() * 12];
        put16(format12, 0, 12);
        put32(format12, 4, format12.length);
        put32(format12, 12, groups.size());
        for (int i = 0; i < groups.size(); i++) {
            int group = 16 + i * 12;
            put32(format12, group, groups.get(i)[0]);
            put32(format12, group + 4, groups.get(i)[1]);
            put32(format12, group + 8, groups.get(i)[2]);
        }
        return format12;
    }

    private static byte[] buildPost() {
        byte[] post = new byte[32];
        put32(post, 0, 0x00030000);
        return post;
    }

    private static byte[] assemble(Map<String, byte[]> tables) {
        List<Map.Entry<String, byte[]>> sorted = new ArrayList<>(tables.entrySet()); // TreeMap: ordinal order
        int count = sorted.size();
        int headerSize = 12 + count * 16;
        int offset = headerSize;
        int[] offsets = new int[count];
        for (int i = 0; i < count; i++) {
            offsets[i] = offset;
            offset += (sorted.get(i).getValue().length + 3) & ~3;
        }

        byte[] font = new byte[offset];
        put32(font, 0, 0x00010000);
        put16(font, 4, count);
        int power = 1;
        int selector = 0;
        while (power * 2 <= count) {
            power *= 2;
            selector++;
        }
        put16(font, 6, power * 16);
        put16(font, 8, selector);
        put16(font, 10, count * 16 - power * 16);

        int headIndex = -1;
        for (int i = 0; i < count; i++) {
            int record = 12 + i * 16;
            String tag = sorted.get(i).getKey();
            for (int c = 0; c < 4; c++) {
                font[record + c] = (byte) tag.charAt(c);
            }
            byte[] value = sorted.get(i).getValue();
            put32(font, record + 4, checksum(value));
            put32(font, record + 8, offsets[i]);
            put32(font, record + 12, value.length);
            System.arraycopy(value, 0, font, offsets[i], value.length);
            if (tag.equals("head")) {
                headIndex = i;
            }
        }

        // head.checksumAdjustment = 0xB1B0AFBA − checksum of the whole file (computed with the adjustment set to 0).
        long adjustment = (0xB1B0AFBAL - checksum(font)) & 0xFFFFFFFFL;
        if (headIndex >= 0) {
            put32(font, offsets[headIndex] + 8, adjustment);
        }
        return font;
    }

    private static long checksum(byte[] table) {
        long sum = 0;
        int padded = (table.length + 3) & ~3;
        for (int i = 0; i < padded; i += 4) {
            long value = 0;
            for (int b = 0; b < 4; b++) {
                value <<= 8;
                if (i + b < table.length) {
                    value |= table[i + b] & 0xFF;
                }
            }
            sum = (sum + value) & 0xFFFFFFFFL;
        }
        return sum;
    }
}
