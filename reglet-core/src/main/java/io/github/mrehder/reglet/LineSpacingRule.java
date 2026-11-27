package io.github.mrehder.reglet;

/** Rule for the line spacing of a paragraph. */
public enum LineSpacingRule {
    /** Multiple of a single line (e.g. 1.5). */
    MULTIPLE,
    /** Minimum height of a row. */
    AT_LEAST,
    /** Fixed line height. */
    EXACTLY,
}
