package io.github.mrehder.reglet;

/** The kind of a {@link Chart} (ADR-0025). */
public enum ChartKind {
    /** Vertical bars, grouped by category. */
    COLUMN,
    /** Horizontal bars, grouped by category. */
    BAR,
    /** Lines with markers through the values of each series. */
    LINE,
    /** Filled areas below the values of each series. */
    AREA,
    /** A pie of the values of the single series. */
    PIE,
    /** Points at (x, y) pairs; every series needs x values. */
    SCATTER,
}
