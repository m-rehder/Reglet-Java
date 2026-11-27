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
}
