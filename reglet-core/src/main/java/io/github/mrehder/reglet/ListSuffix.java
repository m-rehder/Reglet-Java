package io.github.mrehder.reglet;

/** What follows the number or the bullet of a list item before the text. */
public enum ListSuffix {
    /** A tab to the text indent (the default). */
    TAB,
    /** A single space. */
    SPACE,
    /** Nothing: the text follows the marker directly. */
    NOTHING,
}
