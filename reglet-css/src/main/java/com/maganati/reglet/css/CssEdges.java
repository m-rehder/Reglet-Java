package com.maganati.reglet.css;

/** The margins (auto as 0) and the borders with padding of each side of a box, in points. */
record CssEdges(double marginTop, double marginRight, double marginBottom, double marginLeft, double top, double right, double bottom, double left) {
    static CssEdges of(CssStyle style, double containingWidth) {
        return new CssEdges(
            style.margin[0].resolve(containingWidth), style.margin[1].resolve(containingWidth), style.margin[2].resolve(containingWidth), style.margin[3].resolve(containingWidth),
            style.border[0].used() + style.padding[0].resolve(containingWidth), style.border[1].used() + style.padding[1].resolve(containingWidth),
            style.border[2].used() + style.padding[2].resolve(containingWidth), style.border[3].used() + style.padding[3].resolve(containingWidth));
    }

    CssEdges withMargins(double newTop, double newRight, double newBottom, double newLeft) {
        return new CssEdges(newTop, newRight, newBottom, newLeft, top, right, bottom, left);
    }

    double horizontal() {
        return left + right;
    }

    double vertical() {
        return top + bottom;
    }

    double margins() {
        return marginLeft + marginRight;
    }
}
