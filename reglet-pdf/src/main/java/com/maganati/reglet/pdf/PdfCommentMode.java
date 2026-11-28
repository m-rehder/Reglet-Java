package com.maganati.reglet.pdf;

/** How the comments of a document (ADR-0026) are written into a PDF. */
public enum PdfCommentMode {
    /** The comments are not written (default, like a PDF exported from Word). */
    NONE,
    /** Every comment becomes a sticky note at its anchor; the replies follow in its contents. */
    ANNOTATIONS
}
