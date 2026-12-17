package com.maganati.reglet.docx;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Dates of WordprocessingML attributes ({@code w:date}) and core properties. */
final class DocxDates {
    private static final DateTimeFormatter UTC_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);

    private DocxDates() {}

    /** {@code date.UtcDateTime.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'")}. */
    static String utc(OffsetDateTime date) {
        return date.withOffsetSameInstant(ZoneOffset.UTC).format(UTC_SECONDS);
    }

    /**
     * {@code DateTimeOffset.TryParse(text, InvariantCulture, AssumeUniversal)} for the ISO 8601 forms Word writes; null
     * when the text is not a date.
     */
    // shortcut: .NET also parses culture forms such as "11/27/2026 10:00"; only ISO 8601 is read, which Word and LibreOffice write.
    static OffsetDateTime tryParse(String text) {
        return tryParse(text, ZoneOffset.UTC);
    }

    /** A date without an offset is taken in {@code zone} ({@code DateTimeStyles.RoundtripKind}: the system's). */
    static OffsetDateTime tryParse(String text, ZoneId zone) {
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
            return LocalDateTime.parse(value).atZone(zone).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            // try a date alone
        }
        try {
            return LocalDate.parse(value).atStartOfDay(zone).toOffsetDateTime();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
