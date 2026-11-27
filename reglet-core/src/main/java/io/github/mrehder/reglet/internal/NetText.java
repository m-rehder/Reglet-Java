package io.github.mrehder.reglet.internal;

/** String operations with the semantics of .NET {@code string}. Internal API. */
public final class NetText {
    private NetText() {}

    /** {@code Trim()}: removes leading and trailing .NET white space (including no-break space). */
    public static String trim(String text) {
        int start = 0;
        int end = text.length();
        while (start < end && NetChar.isWhiteSpace(text.charAt(start))) {
            start++;
        }
        while (end > start && NetChar.isWhiteSpace(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(start, end);
    }

    /** {@code Split((char[])null, RemoveEmptyEntries)}: the parts between runs of .NET white space. */
    public static java.util.List<String> splitWhitespace(String text) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        int start = -1;
        for (int i = 0; i <= text.length(); i++) {
            boolean white = i == text.length() || NetChar.isWhiteSpace(text.charAt(i));
            if (white) {
                if (start >= 0) {
                    parts.add(text.substring(start, i));
                    start = -1;
                }
            } else if (start < 0) {
                start = i;
            }
        }
        return parts;
    }

    /** {@code Trim(c)}: removes the character at both ends. */
    public static String trim(String text, char c) {
        int start = 0;
        int end = text.length();
        while (start < end && text.charAt(start) == c) {
            start++;
        }
        while (end > start && text.charAt(end - 1) == c) {
            end--;
        }
        return text.substring(start, end);
    }
}
