package com.maganati.reglet.imaging;

/** A font file that does not hold what its tables promise; the glyph or font is left out. */
final class FontDamageException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    FontDamageException() {
        super("The font program is damaged.");
    }
}
