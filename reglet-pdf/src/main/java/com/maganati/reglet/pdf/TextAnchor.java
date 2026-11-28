package com.maganati.reglet.pdf;

/**
 * Which point of the text {@link PdfCanvasPage#drawText} places at the given position. The line box runs from the
 * ascender above the baseline to the descender below it.
 */
public enum TextAnchor {
    /** Left end of the baseline. */
    BASELINE_LEFT,
    /** Centre of the baseline. */
    BASELINE_CENTER,
    /** Right end of the baseline. */
    BASELINE_RIGHT,
    /** Top left of the line box (the baseline lies one ascender lower). */
    TOP_LEFT,
    /** Top centre of the line box. */
    TOP_CENTER,
    /** Top right of the line box. */
    TOP_RIGHT,
    /** Left end of the line box's vertical centre. */
    CENTER_LEFT,
    /** Centre of the line box. */
    CENTER,
    /** Right end of the line box's vertical centre. */
    CENTER_RIGHT
}
