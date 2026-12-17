package com.maganati.reglet.imaging;

/** A colour for each pixel, and how much of it there is. */
abstract class PixelSource {
    /** The bytes it holds. */
    long bytes;

    /** 0xAARRGGBB at a pixel; 0 where the source has none. */
    abstract int get(int x, int y);
}
