package com.maganati.reglet.internal;

import java.nio.charset.Charset;

/** Windows character sets (LOGFONT, RTF {@code \\fcharset}) to code pages, and the text of a code page. Internal API. */
public final class Charsets {
    private Charsets() {}

    /** The code page of a character set; 0 for none (symbol and default). */
    public static int codePage(int charset) {
        return switch (charset) {
            case 0 -> 1252;
            case 77 -> 10000;
            case 128 -> 932;
            case 129 -> 949;
            case 130 -> 1361;
            case 134 -> 936;
            case 136 -> 950;
            case 161 -> 1253;
            case 162 -> 1254;
            case 163 -> 1258;
            case 177 -> 1255;
            case 178 -> 1256;
            case 186 -> 1257;
            case 204 -> 1251;
            case 222 -> 874;
            case 238 -> 1250;
            case 254 -> 437;
            case 255 -> 850;
            default -> 0;
        };
    }

    /** The text of bytes in a code page; an unknown page reads as Windows-1252. */
    public static String decode(int codePage, byte[] bytes) {
        String name = switch (codePage) {
            case 10000 -> "x-MacRoman";
            case 932 -> "windows-31j";
            case 936 -> "x-mswin-936";
            case 949 -> "x-windows-949";
            case 950 -> "x-windows-950";
            case 1361 -> "x-Johab";
            case 874 -> "x-windows-874";
            case 437, 850 -> "IBM" + codePage;
            default -> "windows-" + codePage;
        };
        // The East Asian pages are in the module jdk.charsets, which a runtime image may lack.
        Charset charset = Charset.isSupported(name) ? Charset.forName(name) : Charset.forName("windows-1252");
        String text = new String(bytes, charset);
        if (text.indexOf('\uFFFD') < 0 || text.length() != bytes.length) {
            return text;
        }
        // A byte a single-byte page does not define keeps its number, as Windows reads it.
        StringBuilder result = new StringBuilder(text);
        for (int i = 0; i < bytes.length; i++) {
            if (result.charAt(i) == '\uFFFD') {
                result.setCharAt(i, (char) (bytes[i] & 0xFF));
            }
        }
        return result.toString();
    }
}
