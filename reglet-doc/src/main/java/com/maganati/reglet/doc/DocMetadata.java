package com.maganati.reglet.doc;

import com.maganati.reglet.internal.Charsets;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** The document properties of the summary information property set (MS-OLEPS) as RTF's info group. */
final class DocMetadata {
    private static final String[] WORDS = {"title", "subject", "author", "keywords"};

    private DocMetadata() {}

    static String infoRtf(DocFile file) {
        byte[] stream = file.summary;
        if (stream == null || stream.length < 48 || DocFile.u16(stream, 0) != 0xFFFE) {
            return "";
        }
        int set = DocFile.i32(stream, 44);
        if (set < 0 || set > stream.length - 8) {
            return "";
        }
        int count = Math.min(DocFile.i32(stream, set + 4), 1000);
        Map<Integer, Integer> values = new HashMap<>();
        for (int index = 0; index < count && set + 8 + index * 8 + 8 <= stream.length; index++) {
            values.put(DocFile.i32(stream, set + 8 + index * 8), set + DocFile.i32(stream, set + 12 + index * 8));
        }

        // PID 1 is the code page of the single-byte strings.
        Integer at = values.get(1);
        int codePage = at != null && at <= stream.length - 6 && DocFile.u16(stream, at) == 2 ? DocFile.u16(stream, at + 4) : 1252;
        StringBuilder rtf = new StringBuilder("{\\info");
        for (int id = 2; id <= 5; id++) {
            String value = text(stream, values.get(id), codePage);
            if (!value.isEmpty()) {
                rtf.append("{\\").append(WORDS[id - 2]).append(' ').append(DocRtf.escaped(value)).append('}');
            }
        }
        return rtf.append('}').toString();
    }

    private static String text(byte[] stream, Integer offset, int codePage) {
        if (offset == null || offset < 0 || offset > stream.length - 8) {
            return "";
        }
        int type = DocFile.i32(stream, offset);
        int length = DocFile.i32(stream, offset + 4);
        int start = offset + 8;
        String value;
        if (type == 0x1F && length > 0 && start + length * 2L <= stream.length) {
            value = DocFile.utf16(stream, start, length);
        } else if (type != 0x1E || length <= 0 || start + (long) length > stream.length) {
            return "";
        } else {
            byte[] bytes = Arrays.copyOfRange(stream, start, start + length);
            value = codePage == 1200 ? DocFile.utf16(bytes, 0, length / 2) : codePage == 65001 ? new String(bytes, StandardCharsets.UTF_8) : Charsets.decode(codePage, bytes);
        }
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == 0) {
            end--;
        }
        return value.substring(0, end);
    }
}
