package com.maganati.reglet.doc;

import java.util.Arrays;

/**
 * The list definitions (PlfLst, each LSTF followed by its levels) and the list overrides (PlfLfo) as Word RTF's list
 * table and list override table; paragraphs refer to an override by its 1-based index, as {@code \ls} does.
 */
final class DocLists {
    private static final int MAX_LISTS = 4096;

    private DocLists() {}

    static String writeRtf(DocFile file) {
        StringBuilder rtf = new StringBuilder();
        byte[] plf = file.tableSlice(DocFile.PLF_LST);
        if (plf.length >= 2) {
            int count = Math.min((short) DocFile.u16(plf, 0), Math.min(MAX_LISTS, (plf.length - 2) / 28));
            int at = file.tableOffset(DocFile.PLF_LST) + plf.length;
            rtf.append("{\\*\\listtable");
            for (int index = 0; index < count; index++) {
                int lstf = 2 + index * 28;
                boolean simple = (plf[lstf + 26] & 0x01) != 0;
                rtf.append("{\\list\\listtemplateid").append(DocFile.i32(plf, lstf + 4));
                if (simple) {
                    rtf.append("\\listsimple");
                }
                for (int level = 0; level < (simple ? 1 : 9); level++) {
                    at = level(file.table, at, rtf);
                }
                rtf.append("\\listid").append(DocFile.i32(plf, lstf)).append('}');
            }
            rtf.append('}');
        }
        byte[] lfo = file.tableSlice(DocFile.PLF_LFO);
        if (lfo.length >= 4) {
            int count = Math.min(DocFile.i32(lfo, 0), Math.min(MAX_LISTS, (lfo.length - 4) / 16));
            rtf.append("{\\*\\listoverridetable");
            // shortcut: the LFO's level overrides are not read (the RTF reader ignores \lfolevel); add both together.
            for (int index = 0; index < count; index++) {
                rtf.append("{\\listoverride\\listid").append(DocFile.i32(lfo, 4 + index * 16)).append("\\listoverridecount0\\ls").append(index + 1).append('}');
            }
            rtf.append('}');
        }
        return rtf.toString();
    }

    /** A LVL: its LVLF, the paragraph and character sprms and the number text, as an RTF list level; returns where the next starts. */
    private static int level(byte[] table, int from, StringBuilder rtf) {
        if (from < 0 || from > table.length - 28) {
            return table.length;
        }
        int format = table[from + 4] & 0xFF;
        int characterSize = table[from + 24] & 0xFF;
        int paragraphSize = table[from + 25] & 0xFF;
        byte[] papx = Arrays.copyOfRange(table, from + 28, Math.min(from + 28 + paragraphSize, table.length));
        int at = from + 28 + paragraphSize + characterSize;
        String text = "";
        if (at + 2 <= table.length) {
            int length = DocFile.u16(table, at);
            if (at + 2 + length * 2 <= table.length) {
                text = DocFile.utf16(table, at + 2, length);
            }
            at += 2 + length * 2;
        }
        Pap pap = new Pap();
        pap.apply(papx);
        rtf.append("{\\listlevel\\levelnfc").append(format).append("\\levelnfcn").append(format).append("\\leveljc").append(table[from + 5] & 0x03)
                .append("\\levelfollow").append(table[from + 15] & 0xFF).append("\\levelstartat").append(DocFile.i32(table, from))
                .append("{\\leveltext\\'").append(String.format("%02x", Math.min(text.length(), 255)));
        for (int index = 0; index < text.length(); index++) {
            // The placeholders 0–8 stand for the levels' numbers.
            if (text.charAt(index) < 9) {
                rtf.append("\\'0").append((int) text.charAt(index));
            } else {
                DocRtf.escape(text.charAt(index), rtf);
            }
        }
        rtf.append(";}\\fi").append(pap.firstLine).append("\\li").append(pap.left).append('}');
        return at;
    }
}
