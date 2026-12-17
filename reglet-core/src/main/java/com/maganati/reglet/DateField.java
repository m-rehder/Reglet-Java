package com.maganati.reglet;

import java.time.OffsetDateTime;

/**
 * Inline placeholder for a date. In DOCX/ODT a date field is written (the value serves as a cached
 * result), in PDF the value is rendered directly.
 */
public final class DateField extends Inline implements Cloneable {
    private final OffsetDateTime value;
    private String format;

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

    /**
     * How the date is shown, as a Word date picture ({@code M/d/yy}, {@code MMMM d, yyyy}, {@code dddd},
     * {@code h:mm am/pm}; text in single quotes). Null: {@code yyyy-MM-dd}, and an application that updates the field
     * shows its own default.
     */
    public String format() {
        return format;
    }

    /** Returns a copy with {@link #format()} set. */
    public DateField withFormat(String value) {
        try {
            DateField copy = (DateField) super.clone();
            copy.format = value;
            return copy;
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
