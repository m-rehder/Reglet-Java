package com.maganati.reglet.imaging;

/** A glyph of a run: its index, its origin along the baseline, how much it is stretched across, and its text. */
record XpsGlyph(int glyph, double x, double stretch, String text) {}
