package com.maganati.reglet.docx;

import java.util.HexFormat;
import java.util.Locale;

/** {@code System.Guid} helpers: byte order of {@code new Guid(byte[])}, {@code Guid.Parse} and the "B" format. */
final class NetGuid {
    private NetGuid() {}

    /** {@code new Guid(bytes).ToString("B")}: the first three fields are little-endian. */
    static String fromBytesBraced(byte[] b) {
        byte[] o = {
            b[3], b[2], b[1], b[0], b[5], b[4], b[7], b[6], b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15],
        };
        return braced(HexFormat.of().formatHex(o));
    }

    /** The bytes of {@code new Guid(...)} for the canonical text (inverse of {@link #fromBytesBraced}). */
    static byte[] toBytes(String text) {
        byte[] o = HexFormat.of().parseHex(digits(text));
        return new byte[] {
            o[3], o[2], o[1], o[0], o[5], o[4], o[7], o[6], o[8], o[9], o[10], o[11], o[12], o[13], o[14], o[15],
        };
    }

    /**
     * {@code Guid.Parse(text).ToString("B")} (lower case, as .NET).
     *
     * @throws IllegalArgumentException the text is not a GUID
     */
    static String parseBraced(String text) {
        return braced(digits(text));
    }

    private static String digits(String text) {
        String t = text.trim();
        if ((t.startsWith("{") && t.endsWith("}")) || (t.startsWith("(") && t.endsWith(")"))) {
            t = t.substring(1, t.length() - 1);
        }
        boolean dashed = t.length() == 36;
        if (dashed && (t.charAt(8) != '-' || t.charAt(13) != '-' || t.charAt(18) != '-' || t.charAt(23) != '-')) {
            throw new IllegalArgumentException("Unrecognized Guid format.");
        }
        String hex = dashed ? t.replace("-", "") : t;
        if (hex.length() != 32 || !hex.chars().allMatch(c -> Character.digit(c, 16) >= 0)) {
            throw new IllegalArgumentException("Unrecognized Guid format.");
        }
        return hex.toLowerCase(Locale.ROOT);
    }

    private static String braced(String hex) {
        return "{" + hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-" + hex.substring(16, 20) + "-" + hex.substring(20) + "}";
    }
}
