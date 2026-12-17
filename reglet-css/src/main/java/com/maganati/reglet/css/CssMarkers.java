package com.maganati.reglet.css;

import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.internal.ListNumbers;

/** The text of list markers. */
final class CssMarkers {
    private static final String GREEK = "\u03B1\u03B2\u03B3\u03B4\u03B5\u03B6\u03B7\u03B8\u03B9\u03BA\u03BB\u03BC\u03BD\u03BE\u03BF\u03C0\u03C1\u03C3\u03C4\u03C5\u03C6\u03C7\u03C8\u03C9";

    private CssMarkers() {}

    static boolean isBullet(String type) {
        return type.equals("disc") || type.equals("circle") || type.equals("square");
    }

    static String text(String type, int ordinal) {
        return switch (type) {
            case "decimal-leading-zero" -> leadingZero(ordinal);
            case "lower-alpha", "lower-latin" -> ordinal > 0 ? ListNumbers.format(ordinal, ListNumberFormat.LOWER_LETTER) : Integer.toString(ordinal);
            case "upper-alpha", "upper-latin" -> ordinal > 0 ? ListNumbers.format(ordinal, ListNumberFormat.UPPER_LETTER) : Integer.toString(ordinal);
            case "lower-roman" -> ListNumbers.format(ordinal, ListNumberFormat.LOWER_ROMAN);
            case "upper-roman" -> ListNumbers.format(ordinal, ListNumberFormat.UPPER_ROMAN);
            case "lower-greek" -> ordinal > 0 ? greek(ordinal) : Integer.toString(ordinal);
            default -> Integer.toString(ordinal);
        } + ".";
    }

    /** A number of at least two digits. */
    static String leadingZero(int number) {
        return Math.abs((long) number) > 9 ? Integer.toString(number) : (number < 0 ? "-0" : "0") + Math.abs(number);
    }

    private static String greek(int number) {
        var builder = new StringBuilder();
        while (number > 0) {
            number--;
            builder.insert(0, GREEK.charAt(number % GREEK.length()));
            number /= GREEK.length();
        }

        return builder.toString();
    }
}
