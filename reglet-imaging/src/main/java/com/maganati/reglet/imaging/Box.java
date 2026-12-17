package com.maganati.reglet.imaging;

/** A rectangle: its least and its greatest corner. */
record Box(double x0, double y0, double x1, double y1) {
    static final Box EMPTY = new Box(0, 0, 0, 0);
}
