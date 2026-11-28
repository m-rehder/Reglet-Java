package com.maganati.reglet.pdf;

/**
 * A shaped glyph with advance and offset in 1000ths of an em (phase P). {@code kern} is the adjustment after this glyph.
 * {@code cluster} is the index of the source code point in the shaped text (for a ligature: its first component); it maps
 * glyphs back to text for the ToUnicode CMap also after bidi reordering.
 */
record ShapedGlyph(int glyphId, double advance, double kern, double offsetX, double offsetY, int cluster) {}
