package com.maganati.reglet.pdf;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Comparator;

/** SyntheticTrueTypeFont of the C# suite (a copy of the one in reglet-compat, which this module cannot see). */
final class SyntheticFont {
    private SyntheticFont() {}

    record Table(String tag, byte[] data) {}

    static Table table(String tag, byte[] data) {
        return new Table(tag, data);
    }

    static byte[] build(Table... tables) {
        return build(0x00010000, tables);
    }

    static byte[] build(int version, Table... tables) {
        int size = 12 + tables.length * 16 + Arrays.stream(tables).mapToInt(table -> table.data().length).sum();
        ByteBuffer font = ByteBuffer.allocate(size);
        font.putInt(0, version).putShort(4, (short) tables.length);
        int offset = 12 + tables.length * 16;
        for (int index = 0; index < tables.length; index++) {
            int record = 12 + index * 16;
            font.put(record, tables[index].tag().getBytes(StandardCharsets.US_ASCII)).putInt(record + 8, offset).putInt(record + 12, tables[index].data().length);
            font.put(offset, tables[index].data());
            offset += tables[index].data().length;
        }
        return font.array();
    }

    static byte[] withVersion(int version) {
        return build(version, table("head", new byte[54]));
    }

    static byte[] head(int unitsPerEm, int xMin, int yMin, int xMax, int yMax) {
        byte[] head = new byte[54];
        ByteBuffer.wrap(head).putShort(18, (short) unitsPerEm).putShort(36, (short) xMin).putShort(38, (short) yMin).putShort(40, (short) xMax).putShort(42, (short) yMax);
        return head;
    }

    static byte[] hhea(int ascender, int descender, int lineGap, int numberOfHMetrics) {
        byte[] hhea = new byte[36];
        ByteBuffer.wrap(hhea).putShort(4, (short) ascender).putShort(6, (short) descender).putShort(8, (short) lineGap).putShort(34, (short) numberOfHMetrics);
        return hhea;
    }

    static byte[] maxp(int numGlyphs) {
        byte[] maxp = new byte[6];
        ByteBuffer.wrap(maxp).putShort(4, (short) numGlyphs);
        return maxp;
    }

    /** Pairs of advance and left side bearing. */
    static byte[] hmtx(int... advanceAndLsb) {
        byte[] hmtx = new byte[advanceAndLsb.length * 2];
        ByteBuffer buffer = ByteBuffer.wrap(hmtx);
        for (int index = 0; index < advanceAndLsb.length; index++) {
            buffer.putShort(index * 2, (short) advanceAndLsb[index]);
        }
        return hmtx;
    }

    static byte[] name(String postScriptName) {
        byte[] text = postScriptName.getBytes(StandardCharsets.UTF_16BE);
        byte[] name = new byte[18 + text.length];
        ByteBuffer.wrap(name).putShort(2, (short) 1).putShort(4, (short) 18).putShort(6, (short) 3).putShort(8, (short) 1).putShort(10, (short) 0x409)
                .putShort(12, (short) 6).putShort(14, (short) text.length).putShort(16, (short) 0).put(18, text);
        return name;
    }

    /** A format-4 cmap that maps 'A' to glyph 4. */
    static byte[] cmap4() {
        byte[] cmap = new byte[46];
        ByteBuffer.wrap(cmap).putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 1).putInt(8, 12).putShort(12, (short) 4).putShort(14, (short) 34)
                .putShort(18, (short) 4).putShort(26, (short) 'A').putShort(28, (short) 0xFFFF).putShort(32, (short) 'A').putShort(34, (short) 0xFFFF)
                .putShort(38, (short) 1).putShort(40, (short) 4).putShort(44, (short) 3);
        return cmap;
    }

    /** A format-12 cmap: 'A' to glyph 3 and U+1F600 to glyph 4. */
    static byte[] cmap12() {
        byte[] cmap = new byte[52];
        ByteBuffer.wrap(cmap).putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 10).putInt(8, 12).putShort(12, (short) 12).putInt(16, 40)
                .putInt(24, 2).putInt(28, 'A').putInt(32, 'A').putInt(36, 3).putInt(40, 0x1F600).putInt(44, 0x1F600).putInt(48, 4);
        return cmap;
    }

    /** A format-12 cmap of (code, glyph) pairs. */
    static byte[] cmap12(int[]... mappings) {
        int[][] ordered = mappings.clone();
        Arrays.sort(ordered, Comparator.comparingInt(mapping -> mapping[0]));
        byte[] cmap = new byte[12 + 16 + ordered.length * 12];
        ByteBuffer buffer = ByteBuffer.wrap(cmap).putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 10).putInt(8, 12).putShort(12, (short) 12)
                .putInt(16, 16 + ordered.length * 12).putInt(24, ordered.length);
        for (int index = 0; index < ordered.length; index++) {
            int group = 28 + index * 12;
            buffer.putInt(group, ordered[index][0]).putInt(group + 4, ordered[index][0]).putInt(group + 8, ordered[index][1]);
        }
        return cmap;
    }

    static byte[] u16(int... values) {
        ByteBuffer buffer = ByteBuffer.allocate(values.length * 2);
        for (int value : values) {
            buffer.putShort((short) value);
        }
        return buffer.array();
    }

    static byte[] i16(int... values) {
        return u16(values);
    }

    /** The one-glyph test font most checks use: head, hhea, maxp, hmtx and cmap4. */
    static byte[] simple() {
        return build(table("head", head(1000, 0, 0, 500, 800)), table("hhea", hhea(800, -200, 0, 1)), table("maxp", maxp(5)), table("hmtx", hmtx(500, 0)),
                table("cmap", cmap4()));
    }

    /** PdfAChecks.Font(): "PdfATest" with H, a, e, l, o (glyphs 3 to 6). */
    static byte[] pdfA() {
        return glyphFont("PdfATest", null, new int[] {'H', 3}, new int[] {'a', 4}, new int[] {'e', 4}, new int[] {'l', 5}, new int[] {'o', 6});
    }

    /** PdfAChecks.Font(name, codePages, characters): seven empty glyphs, its own name and character map, optionally an OS/2 table. */
    static byte[] glyphFont(String name, Long codePages, int[]... characters) {
        int count = 7;
        java.io.ByteArrayOutputStream glyf = new java.io.ByteArrayOutputStream();
        java.util.List<Integer> offsets = new java.util.ArrayList<>(java.util.List.of(0));
        for (int index = 0; index < count; index++) {
            glyf.writeBytes(new byte[10]);
            while (glyf.size() % 4 != 0) {
                glyf.write(0);
            }
            offsets.add(glyf.size());
        }
        ByteBuffer loca = ByteBuffer.allocate(offsets.size() * 4);
        offsets.forEach(loca::putInt);
        byte[] head = head(1000, 0, 0, 500, 800);
        ByteBuffer.wrap(head).putShort(50, (short) 1);
        int[] metrics = new int[count * 2];
        for (int index = 0; index < count; index++) {
            metrics[index * 2] = 500;
        }
        java.util.List<Table> tables = new java.util.ArrayList<>(java.util.List.of(table("head", head), table("hhea", hhea(800, -200, 0, count)), table("maxp", maxp(count)),
                table("hmtx", hmtx(metrics)), table("name", name(name)), table("cmap", cmap12(characters)), table("glyf", glyf.toByteArray()), table("loca", loca.array())));
        if (codePages != null) {
            byte[] os2 = new byte[86];
            ByteBuffer.wrap(os2).putShort(0, (short) 1).putShort(4, (short) 400).putShort(74, (short) 900).putShort(76, (short) 300).putInt(78, (int) (long) codePages);
            tables.add(table("OS/2", os2));
        }
        return build(tables.toArray(Table[]::new));
    }

    /** SubsetChecks.BuildFont(): "SubsetTest", 40 glyphs, glyph 5 a composite of 3; A, B and U+1F600 mapped; optionally a GDEF table. */
    static byte[] subset(boolean withGdef) {
        int count = 40;
        java.io.ByteArrayOutputStream glyf = new java.io.ByteArrayOutputStream();
        java.util.List<Integer> offsets = new java.util.ArrayList<>(java.util.List.of(0));
        for (int index = 0; index < count; index++) {
            byte[] glyph;
            if (index == 0) {
                glyph = new byte[0];
            } else if (index == 5) {
                glyph = new byte[16];
                ByteBuffer.wrap(glyph).putShort(0, (short) -1).putShort(10, (short) 0x0002).putShort(12, (short) 3); // ARGS_ARE_XY_VALUES, component 3
            } else {
                glyph = new byte[10];
            }
            glyf.writeBytes(glyph);
            while (glyf.size() % 4 != 0) {
                glyf.write(0);
            }
            offsets.add(glyf.size());
        }
        ByteBuffer loca = ByteBuffer.allocate(offsets.size() * 4);
        offsets.forEach(loca::putInt);
        byte[] head = head(1000, 0, 0, 500, 800);
        ByteBuffer.wrap(head).putShort(50, (short) 1); // indexToLocFormat = long
        int[] metrics = new int[count * 2];
        for (int index = 0; index < count; index++) {
            metrics[index * 2] = 500;
        }
        metrics[6] = 600;
        metrics[8] = 700;
        metrics[10] = 800;
        java.util.List<Table> tables = new java.util.ArrayList<>(java.util.List.of(table("head", head), table("hhea", hhea(800, -200, 0, count)), table("maxp", maxp(count)),
                table("hmtx", hmtx(metrics)), table("name", name("SubsetTest")), table("cmap", cmap12(new int[] {'A', 3}, new int[] {'B', 5}, new int[] {0x1F600, 4})),
                table("glyf", glyf.toByteArray()), table("loca", loca.array())));
        if (withGdef) {
            byte[] gdef = new byte[22];
            ByteBuffer.wrap(gdef).putShort(0, (short) 1).putShort(4, (short) 12).putShort(12, (short) 1).putShort(14, (short) 3).putShort(16, (short) 1).putShort(18, (short) 1);
            tables.add(table("GDEF", gdef));
        }
        return build(tables.toArray(Table[]::new));
    }
}
