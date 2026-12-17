package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PdfTag;

/** A piece of inline content. */
abstract sealed class CssInline {
    final CssStyle style;

    /** The inline element it stands in, or null. */
    final CssSpan span;

    /** The structure element its content is tagged with (its block's, a link's or a figure's); null for an artifact. */
    PdfTag tag;

    /** Its place in the document, which orders it among the kids of its element. */
    long key;

    private CssInline(CssStyle style, CssSpan span) {
        this.style = style;
        this.span = span;
    }

    static final class Text extends CssInline {
        final String text;

        Text(String text, CssStyle style, CssSpan span) {
            super(style, span);
            this.text = text;
        }
    }

    static final class LineBreak extends CssInline {
        LineBreak(CssStyle style, CssSpan span) {
            super(style, span);
        }
    }

    /** A named destination inside the text (an inline element with an {@code id}), or a {@code string-set} assignment if set. */
    static final class Anchor extends CssInline {
        final String name;
        final CssStringSet set;

        Anchor(String name, CssStringSet set, CssStyle style, CssSpan span) {
            super(style, span);
            this.name = name;
            this.set = set;
        }
    }

    static final class Image extends CssInline {
        final CssImage image;

        Image(CssImage image, CssStyle style, CssSpan span) {
            super(style, span);
            this.image = image;
        }
    }

    /** A float, standing in the inline content where it appears (CSS 2.1, 9.5.1 places it from that line). */
    static final class Floating extends CssInline {
        final CssBlock box;

        Floating(CssBlock box, CssStyle style, CssSpan span) {
            super(style, span);
            this.box = box;
        }
    }

    /** A box with {@code position: absolute} or {@code fixed}, standing where it appears (its static position). */
    static final class OutOfFlow extends CssInline {
        final CssBlock box;

        OutOfFlow(CssBlock box, CssStyle style, CssSpan span) {
            super(style, span);
            this.box = box;
        }
    }

    /** An inline-block: a block box laid out on its own and placed on the line like a picture. */
    static final class InlineBlock extends CssInline {
        final CssBlock box;

        InlineBlock(CssBlock box, CssStyle style, CssSpan span) {
            super(style, span);
            this.box = box;
        }
    }
}
