package com.maganati.reglet;

/** The mark at an end of a line or an open path, as Word ({@code a:headEnd}, {@code a:tailEnd}) and LibreOffice draw it. */
public enum ShapeArrow {
    /** No mark: the line ends plainly. */
    NONE,
    /** A filled triangle. */
    TRIANGLE,
    /** A filled arrowhead with a notch at its back. */
    STEALTH,
    /** A filled diamond. */
    DIAMOND,
    /** A filled circle. */
    OVAL,
    /** An open arrowhead: two strokes. */
    OPEN,
}
