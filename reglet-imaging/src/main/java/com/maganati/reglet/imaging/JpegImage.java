package com.maganati.reglet.imaging;

/** A decoded JPEG: 8-bit samples, interleaved, in its own colour model (grey, RGB, or CMYK as stored). */
record JpegImage(int width, int height, int components, byte[] samples) {}
