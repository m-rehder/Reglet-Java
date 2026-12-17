package com.maganati.reglet.doc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** String tables (STTB): Unicode (marked by 0xFFFF) or single-byte strings, each with its extra data. */
final class DocStrings {
    record Entry(String text, byte[] extra) {}

    private DocStrings() {}

    static List<Entry> read(byte[] sttb) {
        List<Entry> strings = new ArrayList<>();
        if (sttb.length < 4) {
            return strings;
        }
        boolean wide = DocFile.u16(sttb, 0) == 0xFFFF;
        int at = wide ? 2 : 0;
        int count = DocFile.u16(sttb, at);
        int extra = DocFile.u16(sttb, at + 2);
        at += 4;
        for (int index = 0; index < count && at < sttb.length; index++) {
            if (wide && at + 2 > sttb.length) {
                break;
            }
            int length = wide ? DocFile.u16(sttb, at) : sttb[at] & 0xFF;
            int start = at + (wide ? 2 : 1);
            int end = start + (wide ? length * 2 : length);
            if (end > sttb.length) {
                break;
            }
            String text = wide ? DocFile.utf16(sttb, start, length) : DocFile.latin(sttb, start, length);
            strings.add(new Entry(text, end + extra <= sttb.length ? Arrays.copyOfRange(sttb, end, end + extra) : DocFile.NONE));
            at = end + extra;
        }
        return strings;
    }
}
