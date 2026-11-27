package io.github.mrehder.reglet;

import java.time.OffsetDateTime;

/**
 * Inline placeholder for a date. In DOCX/ODT a date field is written (the value serves as a cached
 * result), in PDF the value is rendered directly.
 */
public final class DateField extends Inline {
    private final OffsetDateTime value;

    /** Creates a date field with the current date at runtime. */
    public DateField() {
        this(null);
    }

    /**
     * Creates a date field.
     *
     * @param value the value; {@code null} means the current date at runtime
     */
    public DateField(OffsetDateTime value) {
        this.value = value;
    }

    /** The value of the field; {@code null} means the current date. */
    public OffsetDateTime value() {
        return value;
    }
}
