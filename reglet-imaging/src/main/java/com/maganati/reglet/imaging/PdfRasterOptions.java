package com.maganati.reglet.imaging;

import com.maganati.reglet.fonts.FontCollection;

/** Options for {@link PdfRasterizer}. */
public final class PdfRasterOptions implements Cloneable {
    /** The default options: 96 pixels an inch, no password. */
    public static final PdfRasterOptions DEFAULT = new PdfRasterOptions();

    private double resolution = 96;
    private String password;
    private FontCollection fontCollection;

    /** Creates options with default values. */
    public PdfRasterOptions() {}

    /** Pixels an inch (1 to 2,400); 96 by default, as a screen shows a page at 100 %. */
    public double resolution() {
        return resolution;
    }

    /** Returns a copy with {@link #resolution()} set. */
    public PdfRasterOptions withResolution(double value) {
        var copy = copy();
        copy.resolution = value;
        return copy;
    }

    /** The password of an encrypted PDF, or null. */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public PdfRasterOptions withPassword(String value) {
        var copy = copy();
        copy.password = value;
        return copy;
    }

    /**
     * The fonts that stand in for fonts a PDF names but does not embed (Helvetica, Times, Courier and others): the same
     * family, else one of its class (Arial, Liberation Sans and the like), stretched to the PDF's widths. Null for the
     * installed fonts ({@link FontCollection#fromSystem()}, read once); {@link FontCollection#EMPTY} leaves such text out
     * with a warning.
     */
    public FontCollection fontCollection() {
        return fontCollection;
    }

    /** Returns a copy with {@link #fontCollection()} set. */
    public PdfRasterOptions withFontCollection(FontCollection value) {
        var copy = copy();
        copy.fontCollection = value;
        return copy;
    }

    private PdfRasterOptions copy() {
        try {
            return (PdfRasterOptions) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
