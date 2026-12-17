package com.maganati.reglet.html.internal;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;

/** Finds the character set of an HTML byte stream: a byte order mark, then a meta tag in the first 1,024 bytes. */
public final class HtmlEncoding {
    private HtmlEncoding() {}

    public static String decode(byte[] bytes, Consumer<String> warn) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }

        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }

        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }

        String head = new String(bytes, 0, Math.min(bytes.length, 1024), StandardCharsets.ISO_8859_1);
        int index = head.toLowerCase(Locale.ROOT).indexOf("charset");
        if (index >= 0) {
            int start = index + "charset".length();
            while (start < head.length() && "= \"'".indexOf(head.charAt(start)) >= 0) {
                start++;
            }

            int end = start;
            while (end < head.length() && (Character.isLetterOrDigit(head.charAt(end)) || head.charAt(end) == '-' || head.charAt(end) == '_')) {
                end++;
            }

            String name = head.substring(start, end);
            switch (name.toLowerCase(Locale.ROOT)) {
                case "utf-8", "utf8", "" -> { }
                case "iso-8859-1", "latin1", "windows-1252", "cp1252", "us-ascii", "ascii" -> {
                    return decodeWindows1252(bytes);
                }
                // Encoding.Unicode without a byte order mark is little endian.
                case "utf-16", "utf-16le" -> {
                    return new String(bytes, StandardCharsets.UTF_16LE);
                }
                case "utf-16be" -> {
                    return new String(bytes, StandardCharsets.UTF_16BE);
                }
                default -> warn.accept("HTML: the character set the file names is not known; the file is read as UTF-8.");
            }
        }

        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static final char[] CP1252_HIGH = {
        '€', '\u0081', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹', 'Œ', '\u008D', 'Ž', '\u008F',
        '\u0090', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ', '\u009D', 'ž', 'Ÿ',
    };

    public static String decodeWindows1252(byte[] bytes) {
        char[] chars = new char[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            chars[i] = value >= 0x80 && value <= 0x9F ? CP1252_HIGH[value - 0x80] : (char) value;
        }
        return new String(chars);
    }
}
