package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.InvalidXmlCharacterBehavior;
import java.util.Objects;

/**
 * Cleans text for XML 1.0. Allowed are #x9, #xA, #xD, #x20–#xD7FF, #xE000–#xFFFD and
 * #x10000–#x10FFFF; an unpaired surrogate is invalid. Internal API.
 */
public final class XmlText {
    private XmlText() {}

    public static String clean(String text, InvalidXmlCharacterBehavior behavior) {
        Objects.requireNonNull(text, "text");
        if (isClean(text)) {
            return text;
        }
        if (behavior == InvalidXmlCharacterBehavior.FAIL) {
            throw new DocumentValidationException("The text contains characters that are not allowed in XML 1.0.");
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            int length = length(text, index);
            if (length > 0 && isValid(text.codePointAt(index))) {
                builder.append(text, index, index + length);
                index += length - 1;
            } else {
                builder.append('�');
            }
        }
        return builder.toString();
    }

    public static boolean isValid(int codePoint) {
        return codePoint == 0x9 || codePoint == 0xA || codePoint == 0xD
            || (codePoint >= 0x20 && codePoint <= 0xD7FF)
            || (codePoint >= 0xE000 && codePoint <= 0xFFFD)
            || (codePoint >= 0x10000 && codePoint <= 0x10FFFF);
    }

    private static boolean isClean(String text) {
        for (int index = 0; index < text.length(); index++) {
            int length = length(text, index);
            if (length == 0 || !isValid(text.codePointAt(index))) {
                return false;
            }
            index += length - 1;
        }
        return true;
    }

    /** UTF-16 length of the code point at the index, 0 for an unpaired surrogate. */
    private static int length(String text, int index) {
        char character = text.charAt(index);
        if (Character.isHighSurrogate(character)) {
            return index + 1 < text.length() && Character.isLowSurrogate(text.charAt(index + 1)) ? 2 : 0;
        }
        return Character.isLowSurrogate(character) ? 0 : 1;
    }
}
