package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.FontMeasure;
import com.maganati.reglet.pdf.internal.PdfTag;

/** The smallest piece of a line: a word, a space, an image, an anchor, an inside list bullet, a break, a float or an inline-block. */
final class CssAtom {
    enum Kind {
        WORD,
        SPACE,
        IMAGE,
        ANCHOR,
        BULLET,
        /** A forced line break ({@code br}), which may clear floats; without a style one of preserved white space. */
        BREAK,
        /** A float met in the text: it takes no room on the line and is placed by the block layout. */
        FLOAT,
        /** An inline-block, placed on the line like a picture. */
        INLINE_BLOCK,
        /** A box with {@code position: absolute} or {@code fixed}: no room on the line; the line gives its static position. */
        OUT_OF_FLOW,
    }

    final Kind kind;
    final CssStyle style;
    final CssSpan span;

    /** The structure element its text or picture is tagged with; null for an artifact. */
    PdfTag tag;

    /** Its place among the kids of its element. */
    long key;
    String text = "";

    /** The {@code string-set} assignment of an anchor atom (its text is then the string's name). */
    CssStringSet set;
    FontMeasure font;
    double width;

    /** For measuring only: the narrowest width of a float or inline-block. */
    double minWidth;

    /** Height above the baseline the atom takes in the line (with half the leading and its shift), and depth below it. */
    double top;
    double bottom;

    /** A space that collapses with others and hangs at the end of a line. */
    boolean collapsible;

    /** A line may break after this atom. */
    boolean breakAfter;
    CssImage image;
    double imageHeight;

    /** The width of the line an inline-block was sized on (its percentages resolve against it). */
    double containing;

    /** The box of a float or an inline-block. */
    CssBlock box;

    /** Set when the line is placed: the left edge, and the extra width of a justified space. */
    double x;
    double extra;

    CssAtom(Kind kind, CssStyle style, CssSpan span) {
        this.kind = kind;
        this.style = style;
        this.span = span;
    }

    /** A picture or inline-block, before which a line may break. */
    boolean replaced() {
        return kind == Kind.IMAGE || kind == Kind.INLINE_BLOCK;
    }

    /** Out of the line: a float or a positioned box. */
    boolean outside() {
        return kind == Kind.FLOAT || kind == Kind.OUT_OF_FLOW;
    }
}
