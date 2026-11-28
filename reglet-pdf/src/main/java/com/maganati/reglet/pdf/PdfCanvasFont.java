package com.maganati.reglet.pdf;

import java.util.Objects;

/**
 * A font of a {@link PdfCanvas}: a family of the font collection and its style; without a matching font, a standard
 * font is used.
 *
 * @param family the family name, as in {@link PdfWriteOptions#fontCollection()}
 * @param bold bold style
 * @param italic italic style
 */
public record PdfCanvasFont(String family, boolean bold, boolean italic) {
    /** Validates the family. */
    public PdfCanvasFont {
        Objects.requireNonNull(family, "family");
    }

    /** A regular font of the family. */
    public PdfCanvasFont(String family) {
        this(family, false, false);
    }
}
