package com.maganati.reglet.pdf;

/** The mode the viewer opens the document in (OF-F02, ISO 32000-1 12.3.3). */
public enum PdfPageMode {
    /** No mode is requested (nothing is written). */
    DEFAULT,
    /** The outline (bookmarks) is shown. */
    USE_OUTLINES,
    /** The page thumbnails are shown. */
    USE_THUMBNAILS,
    /** Full screen mode. */
    FULL_SCREEN,
    /** The optional content groups are shown. */
    USE_OPTIONAL_CONTENT,
    /** The attachments are shown. */
    USE_ATTACHMENTS
}
