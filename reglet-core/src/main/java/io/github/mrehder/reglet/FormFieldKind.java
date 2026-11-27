package io.github.mrehder.reglet;

/** The kind of a {@link FormField} (ADR-0024). */
public enum FormFieldKind {
    /** A text entry (single line, or several lines with {@link FormField#multiline()}). */
    TEXT,
    /** A box that is checked or not. */
    CHECK_BOX,
    /** A choice of one entry from {@link FormField#options()}. */
    DROP_DOWN,
    /** One button of a group of radio buttons; the buttons of a group share the name. */
    RADIO_BUTTON,
}
