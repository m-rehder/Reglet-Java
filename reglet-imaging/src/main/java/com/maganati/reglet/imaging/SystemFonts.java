package com.maganati.reglet.imaging;

import com.maganati.reglet.fonts.FontCollection;

/** The installed fonts, read once when first needed. */
final class SystemFonts {
    private static final FontCollection FONTS = FontCollection.fromSystem();

    private SystemFonts() {}

    /** The given fonts, or the installed ones for null. */
    static FontCollection or(FontCollection fonts) {
        return fonts != null ? fonts : FONTS;
    }
}
