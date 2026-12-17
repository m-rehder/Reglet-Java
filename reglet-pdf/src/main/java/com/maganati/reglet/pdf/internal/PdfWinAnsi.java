package com.maganati.reglet.pdf.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Encodes text for the PDF default fonts in the WinAnsi character set (CP1252); characters outside WinAnsi become {@code ?}. */
public final class PdfWinAnsi {
    private static final Map<Character, Integer> SPECIALS = new LinkedHashMap<>();
    private static final char[] DECODE_TABLE = new char[256];

    static {
        Object[][] pairs = {
            {'€', 0x80}, {'‚', 0x82}, {'ƒ', 0x83}, {'„', 0x84}, {'…', 0x85}, {'†', 0x86}, {'‡', 0x87},
            {'ˆ', 0x88}, {'‰', 0x89}, {'Š', 0x8A}, {'‹', 0x8B}, {'Œ', 0x8C}, {'Ž', 0x8E}, {'‘', 0x91},
            {'’', 0x92}, {'“', 0x93}, {'”', 0x94}, {'•', 0x95}, {'–', 0x96}, {'—', 0x97}, {'˜', 0x98},
            {'™', 0x99}, {'š', 0x9A}, {'›', 0x9B}, {'œ', 0x9C}, {'ž', 0x9E}, {'Ÿ', 0x9F},
        };
        for (Object[] pair : pairs) {
            SPECIALS.put((Character) pair[0], (Integer) pair[1]);
        }
        for (int index = 0; index < 256; index++) {
            DECODE_TABLE[index] = index >= 0x80 && index <= 0x9F ? '�' : (char) index;
        }
        SPECIALS.forEach((character, value) -> DECODE_TABLE[value] = character);
    }

    private PdfWinAnsi() {}

    public static byte[] encode(String text) {
        Objects.requireNonNull(text, "text");
        byte[] bytes = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            if (character <= 0x7F || (character >= 0xA0 && character <= 0xFF)) {
                bytes[i] = (byte) character;
            } else {
                Integer mapped = SPECIALS.get(character);
                bytes[i] = (byte) (mapped != null ? mapped : '?');
            }
        }
        return bytes;
    }

    public static boolean canEncode(String text) {
        Objects.requireNonNull(text, "text");
        return text.chars().allMatch(c -> c <= 0x7F || (c >= 0xA0 && c <= 0xFF) || SPECIALS.containsKey((char) c));
    }

    /** Decodes WinAnsi bytes back to characters (for the PDF reader). */
    public static String decode(byte[] bytes, int offset, int length) {
        StringBuilder builder = new StringBuilder(length);
        for (int index = offset; index < offset + length; index++) {
            builder.append(DECODE_TABLE[bytes[index] & 0xFF]);
        }
        return builder.toString();
    }

    public static String decode(byte[] bytes) {
        return decode(bytes, 0, bytes.length);
    }
}
