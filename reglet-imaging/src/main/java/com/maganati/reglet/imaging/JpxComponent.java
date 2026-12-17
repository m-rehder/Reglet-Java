package com.maganati.reglet.imaging;

/**
 * A component of a decoded JPEG 2000 image: its samples on its own grid, as OpenJPEG gives them. {@code dx} and
 * {@code dy} are the subsampling on the reference grid; {@code data} holds rows from the top, clamped to the
 * precision's range.
 */
record JpxComponent(int width, int height, int dx, int dy, int precision, boolean signed, int[] data) {}
