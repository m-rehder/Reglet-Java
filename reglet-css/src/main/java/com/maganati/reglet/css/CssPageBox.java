package com.maganati.reglet.css;

/** The paper of a page and its margins in points. */
record CssPageBox(double width, double height, double top, double right, double bottom, double left) {
    double areaWidth() {
        return width - left - right;
    }

    double areaHeight() {
        return height - top - bottom;
    }
}
