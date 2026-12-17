package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;

/** A point, in user space or device pixels. */
record Point(double x, double y) {
    /** (x, y) through a mapping. */
    static Point map(Affine map, double x, double y) {
        return new Point(map.x(x, y), map.y(x, y));
    }

    /** Equal coordinates, as {@code double} compares them. */
    boolean same(Point other) {
        return x == other.x && y == other.y;
    }
}
