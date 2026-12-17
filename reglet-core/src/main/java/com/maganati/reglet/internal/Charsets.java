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

    /** The character set of a code page in Java; null for one .NET's code page provider does not know (or Java lacks). */
    private static String name(int codePage) {
        String name = switch (codePage) {
            case 10000 -> "x-MacRoman";
            case 10004 -> "x-MacArabic";
            case 10005 -> "x-MacHebrew";
            case 10006 -> "x-MacGreek";
            case 10007 -> "x-MacCyrillic";
            case 10029 -> "x-MacCentralEurope";
            case 10081 -> "x-MacTurkish";
            case 932 -> "windows-31j";
            case 936 -> "x-mswin-936";
            case 949 -> "x-windows-949";
            case 950 -> "x-windows-950";
            case 1361 -> "x-Johab";
            case 874 -> "x-windows-874";
            case 28592, 28593, 28594, 28595, 28596, 28597, 28598, 28599, 28603, 28605 -> "ISO-8859-" + (codePage - 28590);
            case 54936 -> "GB18030";
            case 20866 -> "KOI8-R";
            case 21866 -> "KOI8-U";
            case 437, 720, 737, 775, 850, 852, 855, 857, 858, 860, 861, 862, 863, 864, 865, 866, 869, 870 -> (codePage == 720 || codePage == 737 ? "x-IBM" : "IBM") + codePage;
            case 1250, 1251, 1252, 1253, 1254, 1255, 1256, 1257, 1258 -> "windows-" + codePage;
            default -> null;
        };
        // The East Asian pages are in the module jdk.charsets, which a runtime image may lack.
        return name != null && Charset.isSupported(name) ? name : null;
    }

    /** Whether the text of a code page can be read. */
    public static boolean isKnown(int codePage) {
        return name(codePage) != null;
    }

    /** The text of bytes in a code page; an unknown page reads as Windows-1252. */
    public static String decode(int codePage, byte[] bytes) {
        String name = name(codePage);
        Charset charset = Charset.forName(name != null ? name : "windows-1252");
        String text = new String(bytes, charset);
        if (text.indexOf('\uFFFD') >= 0 && isDoubleByte(codePage)) {
            return decodeDoubleByte(codePage, charset, bytes);
        }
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

    private static boolean isDoubleByte(int codePage) {
        return codePage == 932 || codePage == 936 || codePage == 949 || codePage == 950 || codePage == 1361;
    }

    private static boolean isLead(int codePage, int value) {
        return switch (codePage) {
            case 932 -> (value >= 0x81 && value <= 0x9F) || (value >= 0xE0 && value <= 0xFC);
            case 1361 -> (value >= 0x84 && value <= 0xD3) || (value >= 0xD8 && value <= 0xDE) || (value >= 0xE0 && value <= 0xF9);
            default -> value >= 0x81 && value <= 0xFE;
        };
    }

    /** Text with damaged characters: a lead byte takes the next byte along, and an unknown pair is one substitute, as Windows reads it. */
    private static String decodeDoubleByte(int codePage, Charset charset, byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length);
        for (int i = 0; i < bytes.length; i++) {
            int length = isLead(codePage, bytes[i] & 0xFF) ? 2 : 1;
            String character = i + length <= bytes.length ? new String(bytes, i, length, charset) : "\uFFFD";
            if (length == 2 && (character.length() != 1 || character.charAt(0) == '\uFFFD')) {
                character = codePage == 932 ? "\u30FB" : "?";
            } else if (character.charAt(0) == '\uFFFD') {
                character = String.valueOf((char) (bytes[i] & 0xFF));
            }
            result.append(character);
            i += length - 1;
        }
        return result.toString();
    }
}
