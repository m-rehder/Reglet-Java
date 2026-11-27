package io.github.mrehder.reglet.fonts;

import java.util.Objects;

/**
 * Result of a font selection: the matching style and the attributes still to be simulated.
 *
 * @param face the chosen style
 * @param syntheticBold bold is requested, but the style is not bold (is simulated)
 * @param syntheticItalic italic is requested, but the style is not italic (is simulated)
 */
public record FontMatch(FontFace face, boolean syntheticBold, boolean syntheticItalic) {
    /** Checks the face. */
    public FontMatch {
        Objects.requireNonNull(face, "face");
    }
}
