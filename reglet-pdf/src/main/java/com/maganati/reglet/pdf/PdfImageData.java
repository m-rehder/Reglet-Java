package com.maganati.reglet.pdf;

/** Decoded image data for an image XObject: 8-bit color samples and, with transparency, an 8-bit alpha channel. */
record PdfImageData(int width, int height, String colorSpace, byte[] samples, byte[] alpha) {}
