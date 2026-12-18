package com.maganati.reglet.pdf.internal;

/** A decoded JPEG: 8-bit samples, interleaved, in its own colour model (grey, RGB, or CMYK as stored). */
public record JpegImage(int width, int height, int components, byte[] samples) {}
