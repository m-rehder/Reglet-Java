package com.maganati.reglet.imaging;

/** A colour: red, green and blue from 0 to 1. */
record Rgb(double r, double g, double b) {
    static final Rgb BLACK = new Rgb(0, 0, 0);

    static Rgb grey(double value) {
        return new Rgb(value, value, value);
    }

    /** A channel as a byte, through poppler's 16.16 fixed point. */
    static int toByte(double value) {
        var fixedPoint = (int) (Math.clamp(value, 0.0, 1.0) * 65536);
        return ((fixedPoint << 8) - fixedPoint + 0x8000) >> 16;
    }

    /** The colour as 0xRRGGBB. */
    int packed() {
        return toByte(r) << 16 | toByte(g) << 8 | toByte(b);
    }
}
