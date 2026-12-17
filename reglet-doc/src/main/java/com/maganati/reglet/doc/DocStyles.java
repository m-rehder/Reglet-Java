package com.maganati.reglet.doc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The style sheet (STSH): each style's name, kind, base style and property groups, resolved along its bases into the
 * paragraph and character properties a paragraph of the style starts from.
 */
final class DocStyles {
    private static final int MAX_DEPTH = 32;

    private record Style(int sti, int kind, int base, String name, byte[] papx, byte[] chpx) {}

    /** The properties a paragraph of a style starts from; not to be changed. */
    record Formats(Pap pap, Chp chp) {}

    private final List<Style> styles = new ArrayList<>();
    private final Map<Integer, Formats> paragraphs = new HashMap<>();
    private int font;

    DocStyles(DocFile file) {
        byte[] stsh = file.tableSlice(DocFile.STSHF);
        if (stsh.length < 2) {
            return;
        }
        int header = DocFile.u16(stsh, 0);
        if (header < 4 || 2 + header > stsh.length) {
            return;
        }
        int count = DocFile.u16(stsh, 2);
        int baseSize = DocFile.u16(stsh, 4);
        if (header >= 18) {
            font = DocFile.u16(stsh, 2 + 12);
        }
        int at = 2 + header;
        for (int index = 0; index < count && at + 2 <= stsh.length; index++) {
            int size = DocFile.u16(stsh, at);
            at += 2;
            if (size == 0 || at + size > stsh.length) {
                styles.add(null);
                at += Math.min(size, stsh.length - at);
                continue;
            }
            styles.add(readStyle(Arrays.copyOfRange(stsh, at, at + size), baseSize));
            at += size;
        }
    }

    /** The number of style slots (istd values). */
    int count() {
        return styles.size();
    }

    private Style at(int istd) {
        return istd >= 0 && istd < styles.size() ? styles.get(istd) : null;
    }

    /** A style's name; the built-in headings by their English names, which the RTF reader knows. */
    String name(int istd) {
        Style style = at(istd);
        return style == null ? null : style.sti() >= 1 && style.sti() <= 9 ? "heading " + style.sti() : style.name();
    }

    /** Whether a style is a paragraph style. */
    boolean isParagraph(int istd) {
        Style style = at(istd);
        return style != null && style.kind() == 1;
    }

    /** The paragraph and character properties a paragraph of a style starts from. */
    Formats paragraph(int istd) {
        return resolve(isParagraph(istd) ? istd : 0, 0);
    }

    /** A character style applied to the character properties of a paragraph; null when it is none. */
    Chp character(int istd, Chp paragraph) {
        List<Style> chain = new ArrayList<>();
        for (Style style = at(istd); chain.size() < MAX_DEPTH && style != null && style.kind() == 2; style = at(style.base())) {
            chain.add(style);
        }
        if (chain.isEmpty()) {
            return null;
        }
        Chp chp = paragraph.copy();
        for (Style style : chain.reversed()) {
            chp.apply(style.chpx(), chp.copy(), none -> null);
        }
        return chp;
    }

    private Formats resolve(int istd, int depth) {
        Formats known = paragraphs.get(istd);
        if (known != null) {
            return known;
        }
        Style style = depth > MAX_DEPTH ? null : at(istd);
        Formats result;
        if (style == null) {
            Chp chp = new Chp();
            chp.font = font;
            result = new Formats(new Pap(), chp);
        } else {
            Formats base = resolve(style.base() < 0xFFF && style.base() != istd ? style.base() : -1, depth + 1);
            Pap pap = base.pap().copy();
            pap.apply(style.papx());
            pap.style = istd;
            Chp chp = base.chp().copy();
            chp.apply(style.chpx(), base.chp(), none -> null);
            result = new Formats(pap, chp);
        }
        paragraphs.put(istd, result);
        return result;
    }

    private static Style readStyle(byte[] std, int baseSize) {
        int sti = DocFile.u16(std, 0) & 0x0FFF;
        int kind = DocFile.u16(std, 2) & 0x000F;
        int parent = DocFile.u16(std, 2) >> 4;
        int groups = DocFile.u16(std, 4) & 0x000F;

        // The name (an Xstz: a count, the characters and a terminating zero), then the property groups, each padded to even.
        int at = baseSize;
        String name = "";
        if (at + 2 <= std.length) {
            int length = DocFile.u16(std, at);
            if (at + 2 + length * 2 <= std.length) {
                name = DocFile.utf16(std, at + 2, length);
            }
            at += 2 + (length + 1) * 2;
        }
        List<byte[]> upx = new ArrayList<>();
        for (int index = 0; index < groups && at + 2 <= std.length; index++) {
            int size = DocFile.u16(std, at);
            at += 2;
            if (at + size > std.length) {
                break;
            }
            upx.add(Arrays.copyOfRange(std, at, at + size));
            at += size + size % 2;
        }

        // Paragraph styles: PAPX (with its istd) and CHPX; character styles: CHPX; table styles: TAPX, PAPX, CHPX.
        return switch (kind) {
            case 1 -> new Style(sti, kind, parent, name, papx(upx, 0), group(upx, 1));
            case 2 -> new Style(sti, kind, parent, name, DocFile.NONE, group(upx, 0));
            case 3 -> new Style(sti, kind, parent, name, papx(upx, 1), group(upx, 2));
            default -> new Style(sti, kind, parent, name, papx(upx, 0), DocFile.NONE);
        };
    }

    private static byte[] group(List<byte[]> upx, int index) {
        return index < upx.size() ? upx.get(index) : DocFile.NONE;
    }

    private static byte[] papx(List<byte[]> upx, int index) {
        byte[] group = group(upx, index);
        return group.length >= 2 ? Arrays.copyOfRange(group, 2, group.length) : DocFile.NONE;
    }
}
