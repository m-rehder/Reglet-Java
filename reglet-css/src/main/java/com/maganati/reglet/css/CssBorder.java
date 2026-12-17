package com.maganati.reglet.css;

import com.maganati.reglet.Color;

/**
 * One side of a border; a side whose style is none has no width. {@code HIDDEN} is no border, and in the collapsing model none
 * of the borders it meets either.
 */
record CssBorder(double width, Style style, Color color, boolean transparent) {
    enum Style { NONE, HIDDEN, SOLID, DASHED, DOTTED, DOUBLE }

    /** The initial value: no border. */
    static final CssBorder NONE = new CssBorder(0, Style.NONE, null, false);

    double used() {
        return style == Style.NONE || style == Style.HIDDEN ? 0 : width;
    }

    /** Takes room and is drawn (a transparent border takes room only). */
    boolean visible() {
        return used() > 0 && !transparent;
    }

    CssBorder withWidth(double value) {
        return new CssBorder(value, style, color, transparent);
    }

    CssBorder withStyle(Style value) {
        return new CssBorder(width, value, color, transparent);
    }

    CssBorder withPaint(CssPaint paint) {
        return new CssBorder(width, style, paint.color(), paint.color() == null);
    }
}
