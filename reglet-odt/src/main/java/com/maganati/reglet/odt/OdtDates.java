package com.maganati.reglet.odt;

import com.maganati.reglet.internal.DatePicture;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Dates of ODF attributes and metadata. */
final class OdtDates {
    private static final DateTimeFormatter UTC_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);

    private static final XNamespace NUMBER = XNamespace.get(OdtNamespaces.NUMBER);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);

    private OdtDates() {}

    /**
     * The date styles ({@code number:date-style}) of the parts as Word date pictures, by style name, so a date field keeps
     * how the document shows it; content.xml wins over styles.xml.
     */
    static Map<String, String> read(XElement content, XElement styles) {
        Map<String, String> result = new HashMap<>();
        for (XElement root : new XElement[] {styles, content}) {
            if (root == null) {
                continue;
            }
            for (XElement dateStyle : root.descendants(NUMBER.name("date-style"))) {
                String name = dateStyle.attributeValue(STYLE.name("name"));
                String picture = name != null ? pictureOf(dateStyle) : null;
                if (picture != null) {
                    result.put(name, picture);
                }
            }
        }
        return result;
    }

    /**
     * The Word picture of a date style, or null when it uses a part Word has no picture for (era, quarter, week) or is too
     * long.
     */
    static String pictureOf(XElement dateStyle) {
        boolean twelveHours = dateStyle.element(NUMBER.name("am-pm")) != null;
        StringBuilder picture = new StringBuilder();
        for (XElement part : dateStyle.elements()) {
            if (part.name().namespace() != NUMBER) {
                continue;
            }
            boolean isLong = "long".equals(part.attributeValue(NUMBER.name("style")));
            switch (part.name().localName()) {
                case "day" -> picture.append(isLong ? "dd" : "d");
                case "month" -> {
                    boolean textual = "true".equals(part.attributeValue(NUMBER.name("textual")));
                    picture.append(textual ? isLong ? "MMMM" : "MMM" : isLong ? "MM" : "M");
                }
                case "year" -> picture.append(isLong ? "yyyy" : "yy");
                case "day-of-week" -> picture.append(isLong ? "dddd" : "ddd");
                case "hours" -> picture.append(twelveHours ? isLong ? "hh" : "h" : isLong ? "HH" : "H");
                case "minutes" -> picture.append(isLong ? "mm" : "m");
                case "seconds" -> picture.append(isLong ? "ss" : "s");
                case "am-pm" -> picture.append("AM/PM");
                case "text" -> {
                    // Literal text: letters in single quotes (a letter is a date part in a picture).
                    String text = part.value();
                    if (text.indexOf('\'') >= 0 || text.indexOf('"') >= 0) {
                        return null;
                    }
                    picture.append(text.chars().anyMatch(Character::isLetter) ? "'" + text + "'" : text);
                }
                default -> {
                    return null;
                }
            }
        }
        return !picture.isEmpty() && picture.length() <= DatePicture.MAX_LENGTH ? picture.toString() : null;
    }

    /** {@code date.UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'")}. */
    static String utc(OffsetDateTime date) {
        return date.withOffsetSameInstant(ZoneOffset.UTC).format(UTC_SECONDS);
    }

    /**
     * {@code DateTimeOffset.TryParse(text, InvariantCulture, RoundtripKind)}: a value without an offset is local time.
     */
    // shortcut: ISO 8601 only, as tryParse.
    static OffsetDateTime tryParseLocal(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            // a value without an offset
        }
        try {
            return LocalDateTime.parse(value).atZone(java.time.ZoneId.systemDefault()).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            // a date alone
        }
        try {
            return LocalDate.parse(value).atStartOfDay(java.time.ZoneId.systemDefault()).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    /**
     * {@code DateTimeOffset.TryParse(text, InvariantCulture, AssumeUniversal)} for the ISO 8601 forms LibreOffice writes; null
     * when the text is not a date.
     */
    // shortcut: .NET also parses culture forms such as "11/27/2026 10:00"; only ISO 8601 is read, which Word and LibreOffice write.
    static OffsetDateTime tryParse(String text) {
        if (text == null) {
            return null;
        }
        String value = text.trim();
        try {
            return OffsetDateTime.parse(value);
        } catch (DateTimeParseException ignored) {
            // try the forms without an offset
        }
        try {
            return LocalDateTime.parse(value).atOffset(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            // try a date alone
        }
        try {
            return LocalDate.parse(value).atStartOfDay().atOffset(ZoneOffset.UTC);
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
