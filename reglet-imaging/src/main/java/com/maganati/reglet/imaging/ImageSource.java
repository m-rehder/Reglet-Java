package com.maganati.reglet.imaging;

/** An image's samples as RGB (null for a stencil mask, which paints the fill colour) and alpha. */
record ImageSource(int width, int height, byte[] rgb, byte[] alpha, boolean smooth) {
    long bytes() {
        return (rgb == null ? 0 : rgb.length) + (long) (alpha == null ? 0 : alpha.length);
    }
}
