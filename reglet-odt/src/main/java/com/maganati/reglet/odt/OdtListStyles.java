package com.maganati.reglet.odt;

import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;

/**
 * Maps the numbering definitions of a document to ODF list styles (phase AJ, AJ04). OF-B01: one
 * {@code text:list-style} per {@link NumberingDefinition}, so all levels of a definition survive a read/write cycle and
 * every list that uses the definition shares one style.
 */
final class OdtListStyles {
    private OdtListStyles() {}

    /** The ODF style name of a numbering definition: the name of the definition (a unique NCName). */
    static String styleName(NumberingDefinition definition) {
        return definition.name();
    }

    /** The {@code style:num-format} of a number format. */
    static String numberedFormat(ListNumberFormat format) {
        return switch (format) {
            case LOWER_ROMAN -> "i";
            case UPPER_ROMAN -> "I";
            case LOWER_LETTER -> "a";
            case UPPER_LETTER -> "A";
            // (LibreOffice's and Word's name for numbers with a leading zero below 10)
            case DECIMAL_ZERO -> "01, 02, 03, ...";
            default -> "1";
        };
    }

    /** A label pattern as ODF can keep it. */
    record Label(String prefix, String suffix, int levels) {}

    /**
     * A label pattern as ODF can keep it: the text before the first number, the text after the last and how many numbers it
     * shows (0 when it shows none: then the whole text is the suffix).
     */
    static Label label(String pattern) {
        int first = -1;
        int last = -1;
        int count = 0;
        for (int index = 0; index + 1 < pattern.length(); index++) {
            if (pattern.charAt(index) == '%' && pattern.charAt(index + 1) >= '1' && pattern.charAt(index + 1) <= '9') {
                first = first < 0 ? index : first;
                last = index;
                count++;
                index++;
            }
        }
        return count == 0 ? new Label("", pattern, 0) : new Label(pattern.substring(0, first), pattern.substring(last + 2), count);
    }

    /**
     * A label pattern as LibreOffice's loext:num-list-format ("%1%/%2%"), or null when num-prefix, display-levels and
     * num-suffix keep it (the numbers of the last levels up to this one, joined by dots).
     */
    static String listFormat(String pattern, int level) {
        Label label = label(pattern);
        StringBuilder kept = new StringBuilder(label.levels() == 0 ? "" : label.prefix());
        for (int at = level - label.levels() + 1; at <= level; at++) {
            kept.append(at == level - label.levels() + 1 ? "%" : ".%").append(number(at));
        }
        kept.append(label.suffix());
        return kept.toString().equals(pattern) ? null : pattern.replaceAll("%([1-9])", "%$1%");
    }

    /** The bullet character of a level (three characters in rotation, as in DOCX). */
    static String bulletChar(int level) {
        return switch ((level - 1) % 3) {
            case 0 -> "•";
            case 1 -> "◦";
            default -> "▪";
        };
    }

    /** A number the way ODF writes it. */
    static String number(int value) {
        return Integer.toString(value);
    }
}
