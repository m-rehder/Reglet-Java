package com.maganati.reglet.imaging;

/** A decoded JPEG 2000 image: its components and the JP2 file's colour space. */
record JpxImage(JpxComponent[] components, int colorSpace) {}
