package com.maganati.reglet.imaging;

import com.maganati.reglet.fonts.internal.TrueTypeFont;

/**
 * A TrueType font XPS text embeds: its program's bytes, the installed font it stands in with (subset to the glyphs used
 * when written) or null, and whether italic is simulated.
 */
record XpsFont(byte[] data, TrueTypeFont standIn, boolean italic) {}
