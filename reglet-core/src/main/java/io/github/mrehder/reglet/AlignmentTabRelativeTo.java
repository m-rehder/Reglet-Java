package io.github.mrehder.reglet;

/** What an {@link AlignmentTab} is measured from. */
public enum AlignmentTabRelativeTo {
    /** The page margins: right is the right margin, center the middle of the text area. */
    MARGIN,
    /** The paragraph indents: right is the right indent, center the middle between the indents. */
    INDENT,
}
