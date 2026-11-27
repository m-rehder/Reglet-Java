package io.github.mrehder.reglet.internal;

/** Character classification with the semantics of .NET {@code char}. Internal API. */
public final class NetChar {
    private NetChar() {}

    /**
     * .NET {@code char.IsWhiteSpace}: the Unicode separators (Zs, Zl, Zp, including no-break space,
     * which Java's {@code Character.isWhitespace} excludes) plus U+0009–U+000D and U+0085.
     */
    public static boolean isWhiteSpace(char c) {
        return Character.isSpaceChar(c) || (c >= '\t' && c <= '\r') || c == '\u0085';
    }

    /** .NET {@code string.IsNullOrWhiteSpace}. */
    public static boolean isNullOrWhiteSpace(String value) {
        if (value == null) {
            return true;
        }
        for (int i = 0; i < value.length(); i++) {
            if (!isWhiteSpace(value.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** .NET {@code char.IsAsciiHexDigit}. */
    public static boolean isAsciiHexDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
