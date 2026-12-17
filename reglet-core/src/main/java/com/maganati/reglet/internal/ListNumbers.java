package com.maganati.reglet.internal;

import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import java.util.Locale;
import java.util.function.IntUnaryOperator;

/** A list item's number as its level's format writes it (the PDF and RTF writers draw the marker as text). Internal API. */
public final class ListNumbers {
    /**
     * The longest label a reader keeps (Word's and RTF's limit for a level's text): a label is copied into every item's
     * marker, so a longer one from a file is cut.
     */
    public static final int MAX_LABEL_LENGTH = 255;

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_TEXTS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private ListNumbers() {}

    public static String format(int number, ListNumberFormat format) {
        return switch (format) {
            case LOWER_ROMAN -> toRoman(number).toLowerCase(Locale.ROOT);
            case UPPER_ROMAN -> toRoman(number);
            case LOWER_LETTER -> toLetters(number).toLowerCase(Locale.ROOT);
            case UPPER_LETTER -> toLetters(number);
            case DECIMAL_ZERO -> (number >= 0 && number < 10 ? "0" : "") + number;
            default -> Integer.toString(number);
        };
    }

    /** The default label pattern of a numbered level (0-based): its own number with a dot, {@code "%N."}. */
    public static String defaultPattern(int level) {
        return "%" + (level + 1) + ".";
    }

    /**
     * The marker of a numbered item at {@code level} (0-based): the level's {@link NumberingLevel#label()} (or
     * {@code "%N."}) with each {@code %1} to {@code %9} replaced by {@code numberAt} of that level (0-based), in that
     * level's format, or in Arabic numerals under legal numbering. A placeholder of a level deeper than the item's is
     * dropped, as Word does.
     */
    public static String label(NumberingDefinition definition, int level, IntUnaryOperator numberAt) {
        NumberingLevel spec = definition.levels().get(level);
        String pattern = spec.label() != null ? spec.label() : defaultPattern(level);
        StringBuilder builder = new StringBuilder(pattern.length() + 8);
        for (int index = 0; index < pattern.length(); index++) {
            char character = pattern.charAt(index);
            if (character == '%' && index + 1 < pattern.length() && pattern.charAt(index + 1) >= '1' && pattern.charAt(index + 1) <= '9') {
                int placeholder = pattern.charAt(++index) - '1';
                if (placeholder <= level) {
                    ListNumberFormat format = spec.legalNumbering() && placeholder < level
                        ? ListNumberFormat.DECIMAL
                        : definition.levels().get(placeholder).format();
                    builder.append(format(numberAt.applyAsInt(placeholder), format));
                }
                continue;
            }
            builder.append(character);
        }
        return builder.toString();
    }

    /**
     * A numbered label pattern as the model keeps it: null when it is the level's default ({@code "%N."}), so a file with
     * ordinary numbering reads as before; at most {@link #MAX_LABEL_LENGTH} characters.
     */
    public static String patternOrNull(String pattern, int level) {
        return pattern == null || pattern.isEmpty() || pattern.equals(defaultPattern(level)) ? null : capped(pattern);
    }

    /** A label cut to {@link #MAX_LABEL_LENGTH} characters, not inside a surrogate pair. */
    private static String capped(String label) {
        if (label.length() <= MAX_LABEL_LENGTH) {
            return label;
        }
        return label.substring(0, Character.isHighSurrogate(label.charAt(MAX_LABEL_LENGTH - 1)) ? MAX_LABEL_LENGTH - 1 : MAX_LABEL_LENGTH);
    }

    /**
     * A bullet as Unicode text: the private-use characters of the symbol fonts (Word writes U+F0B7 in Symbol for its round
     * bullet) become the characters they show; a bullet in a symbol font with no known equivalent, an empty one and a
     * control character give null (the writer's own bullet).
     */
    public static String bulletText(String text, String font) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        char character = text.charAt(0);
        boolean wingdings = startsWith(font, "Wingdings");
        boolean openSymbol = startsWith(font, "OpenSymbol");
        if (character >= 0xF000 && character <= 0xF0FF || wingdings || openSymbol || startsWith(font, "Symbol") || startsWith(font, "Webdings")) {
            int code = character >= 0xF000 ? character - 0xF000 : character;
            String mapped = wingdings
                ? switch (code) {
                    case 0xA7 -> "\u25AA";
                    case 0x6C -> "\u25CF";
                    case 0x6E -> "\u25A0";
                    case 0x71 -> "\u2751";
                    case 0x75 -> "\u25C6";
                    case 0x76 -> "\u2756";
                    case 0xD8 -> "\u27A2";
                    case 0xFC -> "\u2713";
                    default -> null;
                }
                : switch (code) {
                    case 0xB7 -> "\u2022";
                    case 0xA8 -> "\u2666";
                    case 0xDE -> "\u21D2";
                    default -> null;
                };
            if (mapped != null || character >= 0xF000) {
                return mapped;
            }
            // (OpenSymbol is a Unicode font: its bullets are the characters they look like.)
            return openSymbol && !Character.isISOControl(character) ? text : null;
        }
        return Character.isISOControl(character) ? null : text;
    }

    private static boolean startsWith(String font, String prefix) {
        return font != null && font.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    /** A bullet as the model keeps it: null when it is the writers' default bullet of the level (0-based). */
    public static String bulletOrNull(String text, String font, int level) {
        String bullet = bulletText(text, font);
        return bullet == null || bullet.equals(defaultBullet(level)) ? null : capped(bullet);
    }

    /** The bullet the writers give a level (0-based) of their own: three characters in rotation. */
    public static String defaultBullet(int level) {
        return switch (level % 3) {
            case 0 -> "\u2022";
            case 1 -> "\u25E6";
            default -> "\u25AA";
        };
    }

    private static String toRoman(int number) {
        if (number < 1 || number > 3999) {
            return Integer.toString(number);
        }
        StringBuilder builder = new StringBuilder();
        int rest = number;
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (rest >= ROMAN_VALUES[i]) {
                builder.append(ROMAN_TEXTS[i]);
                rest -= ROMAN_VALUES[i];
            }
        }
        return builder.toString();
    }

    private static String toLetters(int number) {
        if (number < 1) {
            return Integer.toString(number);
        }
        StringBuilder builder = new StringBuilder();
        for (int rest = number; rest > 0; rest /= 26) {
            rest--;
            builder.insert(0, (char) ('A' + rest % 26));
        }
        return builder.toString();
    }
}
