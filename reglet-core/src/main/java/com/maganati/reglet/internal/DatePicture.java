package com.maganati.reglet.internal;

import com.maganati.reglet.DateField;
import java.time.OffsetDateTime;
import java.time.format.TextStyle;
import java.util.Locale;

/** Shows a date with a Word date picture ({@link DateField#format()}). Internal API. */
public final class DatePicture {
    /** The longest picture kept; a longer one is no date picture. */
    public static final int MAX_LENGTH = 64;

    private DatePicture() {}

    /** The DATE field code, with the picture of the date when it has one. */
    public static String instruction(DateField date) {
        String picture = date.format();
        return picture != null && !picture.isEmpty() && picture.length() <= MAX_LENGTH && picture.indexOf('"') < 0
            ? "DATE \\@ \"" + picture + "\""
            : "DATE";
    }

    /**
     * The date as the picture shows it (English names); without a picture {@code yyyy-MM-dd}. The letters of the date and
     * time parts are the same as in a .NET custom format (Word also takes y and d in capitals), am/pm shows the half of
     * the day in lower case, every other character is literal.
     */
    public static String format(OffsetDateTime value, String picture) {
        String text = picture == null || picture.isEmpty() || picture.length() > MAX_LENGTH ? "yyyy-MM-dd" : picture;
        StringBuilder result = new StringBuilder(text.length() * 2);
        int index = 0;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (character == '\'') {
                // Quoted text: literal up to the closing quote.
                int end = text.indexOf('\'', index + 1);
                end = end < 0 ? text.length() : end;
                result.append(text, index + 1, end);
                index = end + 1;
            } else if (text.regionMatches(true, index, "AM/PM", 0, 5)) {
                String half = value.getHour() < 12 ? "AM" : "PM";
                result.append(character == 'a' ? half.toLowerCase(Locale.ROOT) : half);
                index += 5;
            } else if ("dDyYMHhms".indexOf(character) >= 0) {
                char part = character == 'D' ? 'd' : character == 'Y' ? 'y' : character;
                int end = index;
                while (end < text.length() && (text.charAt(end) == part || (part == 'd' || part == 'y') && Character.toLowerCase(text.charAt(end)) == part)) {
                    end++;
                }
                result.append(part(value, part, end - index));
                index = end;
            } else {
                result.append(character);
                index++;
            }
        }
        return result.toString();
    }

    private static String part(OffsetDateTime value, char part, int length) {
        return switch (part) {
            case 'd' -> length <= 2 ? padded(value.getDayOfMonth(), length)
                : value.getDayOfWeek().getDisplayName(length == 3 ? TextStyle.SHORT : TextStyle.FULL, Locale.US);
            case 'M' -> length <= 2 ? padded(value.getMonthValue(), length)
                : value.getMonth().getDisplayName(length == 3 ? TextStyle.SHORT : TextStyle.FULL, Locale.US);
            case 'y' -> padded(length <= 2 ? value.getYear() % 100 : value.getYear(), length);
            case 'H' -> padded(value.getHour(), Math.min(length, 2));
            case 'h' -> padded((value.getHour() + 11) % 12 + 1, Math.min(length, 2));
            case 'm' -> padded(value.getMinute(), Math.min(length, 2));
            default -> padded(value.getSecond(), Math.min(length, 2));
        };
    }

    private static String padded(int number, int length) {
        String digits = Integer.toString(number);
        return "0".repeat(Math.max(0, length - digits.length())) + digits;
    }
}
