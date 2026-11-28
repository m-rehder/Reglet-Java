package com.maganati.reglet.pdf;

/** Which state of the tracked changes (ADR-0027) a PDF shows. */
public enum PdfRevisionMode {
    /** All changes accepted (default, Word's "Final" view). */
    FINAL,
    /** All changes rejected. */
    ORIGINAL,
    /** Insertions underlined and deletions struck through, one color per author. */
    MARKUP
}
