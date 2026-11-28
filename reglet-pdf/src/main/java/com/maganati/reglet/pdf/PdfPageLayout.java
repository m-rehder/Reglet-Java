package com.maganati.reglet.pdf;

/** The page layout of the PDF viewer (OF-F02, ISO 32000-1 12.3.2). */
public enum PdfPageLayout {
    /** The viewer decides (nothing is written). */
    DEFAULT,
    /** One page at a time. */
    SINGLE_PAGE,
    /** One column at a time. */
    ONE_COLUMN,
    /** Two columns, the odd pages on the left. */
    TWO_COLUMN_LEFT,
    /** Two columns, the odd pages on the right. */
    TWO_COLUMN_RIGHT,
    /** Two pages side by side, the odd pages on the left (PDF 1.5). */
    TWO_PAGE_LEFT,
    /** Two pages side by side, the odd pages on the right (PDF 1.5). */
    TWO_PAGE_RIGHT
}
