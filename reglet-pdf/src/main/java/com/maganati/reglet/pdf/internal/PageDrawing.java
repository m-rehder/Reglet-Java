package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.Color;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.pdf.PdfCanvasFont;
import java.util.function.Consumer;

/** The drawing of the CSS layout on a page of a canvas: points from the bottom left of the PDF page, y up. */
public interface PageDrawing {
    void fillRectangle(double x, double y, double width, double height, Color color);

    void fillRoundedRectangle(double x, double y, double width, double height, double radius, Color color);

    void strokeRoundedRectangle(double x, double y, double width, double height, double radius, double lineWidth, Color color);

    void drawLine(double x1, double y1, double x2, double y2, Color color, double width, TextUnderlineStyle style);

    void drawRule(Color color, double x1, double x2, double y, double thickness, TextUnderlineStyle style);

    void writeLine(PdfCanvasFont font, String text, double fontSize, Color color, double x, double y, double characterSpacing);

    void drawImage(ImageBlock image, double width, double height, double x, double y);

    /** Draws an SVG image into a rectangle (its bottom left); its warnings go to {@code warn}. */
    void drawSvg(byte[] data, double x, double y, double width, double height, Consumer<String> warn);

    /** A link over a piece of text: a web address or {@code #name}; {@code tag} is its structure element or null. */
    void addLinkAnnotation(String target, double x1, double x2, double baseline, double fontSize, PdfTag tag);

    void beginClip(double x, double y, double width, double height);

    void endClip();

    /** Moves everything drawn until {@link #endTranslation}, links included. */
    void beginTranslation(double dx, double dy);

    void endTranslation();

    void beginArtifact();

    void endArtifact();

    /**
     * Starts marked content of a tag's element; {@code key} places it among the element's kids. Inside an artifact nothing is
     * tagged.
     */
    void beginTagged(PdfTag tag, long key);

    void endTagged();
}
