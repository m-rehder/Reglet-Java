package com.maganati.reglet.css;

/** The size of a replaced element: its CSS width and height, the intrinsic size and ratio, and the min and max sizes. */
record CssImageSize(double width, double height) {
    static CssImageSize resolve(CssImage image, CssStyle style, double containingWidth, double maxHeight) {
        var given = style.height.isPoints();
        var ratio = image.height() > 0 ? image.width() / image.height() : 1;
        double w;
        double h;
        if (!style.width.isAuto()) {
            w = style.width.resolve(containingWidth);
            h = given ? style.height.value() : ratio > 0 ? w / ratio : image.height();
        } else {
            h = given ? style.height.value() : image.height();
            w = given ? h * ratio : image.width();
        }

        var max = style.maxWidth.resolve(containingWidth, Double.POSITIVE_INFINITY);
        var min = style.minWidth.resolve(containingWidth);
        if (w > max) {
            h = given ? h : h * max / w;
            w = max;
        }

        if (w < min) {
            h = !given && w > 0 ? h * min / w : h;
            w = min;
        }

        // shortcut: a picture taller than the page area is scaled down to it (a browser splits it over pages).
        if (h > maxHeight && maxHeight > 0) {
            w *= maxHeight / h;
            h = maxHeight;
        }

        return new CssImageSize(Math.max(0, w), Math.max(0, h));
    }
}
