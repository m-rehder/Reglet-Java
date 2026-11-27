package io.github.mrehder.reglet.internal;

/** The Word format switches that change capitals but keep all other letters. Internal API. */
public final class FieldCasing {
    private FieldCasing() {}

    /** {@code \* FirstCap}: capitalizes the first letter of the first word. */
    public static String firstCap(String text) {
        int index = 0;
        while (index < text.length() && !Character.isLetter(text.charAt(index))) {
            index++;
        }
        return index < text.length()
            ? text.substring(0, index) + Character.toUpperCase(text.charAt(index)) + text.substring(index + 1)
            : text;
    }

    /** {@code \* Caps}: capitalizes the first letter of each word. */
    public static String caps(String text) {
        char[] target = new char[text.length()];
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            target[index] = index == 0 || NetChar.isWhiteSpace(text.charAt(index - 1)) ? Character.toUpperCase(c) : c;
        }
        return new String(target);
    }
}
