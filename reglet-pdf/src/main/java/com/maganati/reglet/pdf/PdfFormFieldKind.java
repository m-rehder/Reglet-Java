package com.maganati.reglet.pdf;

/** The kind of a field of an existing PDF form (ADR-0052). */
public enum PdfFormFieldKind {
    /** A text field ({@code /FT /Tx}). */
    TEXT,
    /** A check box ({@code /FT /Btn}). */
    CHECK_BOX,
    /** A group of radio buttons that share one value ({@code /FT /Btn} with the radio flag). */
    RADIO_BUTTON,
    /** A drop-down list, editable or not ({@code /FT /Ch} with the combo flag). */
    COMBO_BOX,
    /** A list box ({@code /FT /Ch}). */
    LIST_BOX,
    /** A push button; it has no value. */
    PUSH_BUTTON,
    /** A signature field; it is not filled here. */
    SIGNATURE
}
