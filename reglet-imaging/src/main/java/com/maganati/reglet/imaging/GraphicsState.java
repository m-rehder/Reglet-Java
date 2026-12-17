package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.util.Objects;

/** The graphics state (ISO 32000-1, 8.4), as far as the painter keeps it. */
final class GraphicsState implements Cloneable {
    Affine ctm = Affine.IDENTITY;
    ColorSpace fillSpace = ColorSpace.GRAY;
    ColorSpace strokeSpace = ColorSpace.GRAY;
    Rgb fillColor = Rgb.BLACK;
    Rgb strokeColor = Rgb.BLACK;
    double lineWidth = 1;
    int cap;
    int join;
    double miterLimit = 10;
    double[] dashes = {};
    double dashPhase;
    double fillAlpha = 1;
    double strokeAlpha = 1;

    /** The blend mode (0 Normal, then as {@code Blending} numbers them) and the soft mask (ISO 32000-1, 11.6). */
    int blend;
    StateMask softMask;

    // Patterns: the pattern object, the colour of an uncoloured one, and the space patterns map into (ISO 32000-1, 8.7.3.1).
    PdfValue fillPattern;
    PdfValue strokePattern;
    Rgb fillPatternColor;
    Rgb strokePatternColor;
    Affine patternBase = Affine.IDENTITY;

    // The text state (ISO 32000-1, 9.3).
    RasterFont font;
    double fontSize;
    double charSpacing;
    double wordSpacing;
    double horizontalScale = 1;
    double leading;
    double rise;
    int render;

    /** The clip as a rectangle in pixels and, for any other shape, a coverage mask. */
    Box clipBox;
    ClipMask clipMask;

    /** In vector mode, the clip as XPS geometry. */
    XpsClip vectorClip;

    @Override
    public GraphicsState clone() {
        try {
            return (GraphicsState) super.clone();
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** Whether a mask group would start from the same state: the matrix, colours, patterns and text state it inherits. */
    boolean inheritsAs(GraphicsState other) {
        return ctm.equals(other.ctm) && Objects.equals(fillColor, other.fillColor) && Objects.equals(strokeColor, other.strokeColor)
            && fillSpace.equals(other.fillSpace) && strokeSpace.equals(other.strokeSpace) && fillPattern == other.fillPattern && strokePattern == other.strokePattern
            && Objects.equals(fillPatternColor, other.fillPatternColor) && Objects.equals(strokePatternColor, other.strokePatternColor)
            && patternBase.equals(other.patternBase) && font == other.font && fontSize == other.fontSize && charSpacing == other.charSpacing
            && wordSpacing == other.wordSpacing && horizontalScale == other.horizontalScale && leading == other.leading && rise == other.rise
            && render == other.render;
    }
}
