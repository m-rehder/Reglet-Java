package com.maganati.reglet.odt;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/** Dates of ODF attributes and metadata. */
final class OdtDates {
    private static final DateTimeFormatter UTC_SECONDS = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);

    private OdtDates() {}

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
