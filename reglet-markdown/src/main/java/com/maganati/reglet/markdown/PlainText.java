package com.maganati.reglet.markdown;

import com.maganati.reglet.ReadWarning;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The character set of a text file: a byte order mark, else UTF-8, else Windows-1252. */
final class PlainText {
    private PlainText() {}

    static String decode(byte[] bytes, String format, List<ReadWarning> warnings) {
        int first = bytes.length > 1 ? (bytes[0] & 0xFF) << 8 | bytes[1] & 0xFF : 0;
        if (first == 0xEFBB && bytes.length > 2 && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        if (first == 0xFFFE || first == 0xFEFF) {
            return new String(bytes, 2, bytes.length - 2, first == 0xFFFE ? StandardCharsets.UTF_16LE : StandardCharsets.UTF_16BE);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notUtf8) {
            warnings.add(new ReadWarning(format + ": the file is not UTF-8; it is read as Windows-1252."));
            char[] text = new String(bytes, Charset.forName("windows-1252")).toCharArray();
            for (int i = 0; i < text.length; i++) {
                // The five bytes Windows-1252 leaves open are the control characters of the same number, as in .NET.
                text[i] = text[i] == '\uFFFD' ? (char) (bytes[i] & 0xFF) : text[i];
            }
            return new String(text);
        }
    }
}
