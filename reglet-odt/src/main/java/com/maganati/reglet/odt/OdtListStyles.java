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
            default -> "1";
        };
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
