package com.maganati.reglet.pdf;

/** The kind of a PDF annotation (OF-F01); hyperlinks are written from the model. */
public enum PdfAnnotationKind {
    /** A sticky note ({@code /Text}). */
    TEXT,
    /** A highlighted area ({@code /Highlight}). */
    HIGHLIGHT,
    /** A stamp over an area ({@code /Stamp}). */
    STAMP,
    /** A text box drawn on the page ({@code /FreeText}). */
    FREE_TEXT
}
