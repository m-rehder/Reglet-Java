package com.maganati.reglet.pdf;

import com.maganati.reglet.fonts.FontCollection;

/** How {@link PdfForm#fill} draws the values (ADR-0052). */
public final class PdfFormFillOptions implements Cloneable {
    /** The default options: Helvetica only, the empty password. */
    public static final PdfFormFillOptions DEFAULT = new PdfFormFillOptions();

    private FontCollection fonts;
    private String fontFamily;
    private String password;

    /** Creates options with default values. */
    public PdfFormFillOptions() {}

    /**
     * Fonts to embed for values Helvetica cannot show (Greek, Cyrillic, Chinese…): the first font of the collection (its
     * default, then its families, then its fallbacks) that has every character of a value draws it, embedded as a subset.
     * Null: such values are reported and not filled.
     */
    public FontCollection fonts() {
        return fonts;
    }

    /** Returns a copy with {@link #fonts()} set. */
    public PdfFormFillOptions withFonts(FontCollection value) {
        PdfFormFillOptions copy = copy();
        copy.fonts = value;
        return copy;
    }

    /**
     * A family of {@link #fonts()} that draws every value, also those Helvetica could show (for one look across the form);
     * null to draw values Helvetica can show in Helvetica.
     */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public PdfFormFillOptions withFontFamily(String value) {
        PdfFormFillOptions copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /**
     * The password of an encrypted form (user or owner); null tries the empty password, as forms often have only an owner
     * password. The update is encrypted with the form's own key and method.
     */
    public String password() {
        return password;
    }

    /** Returns a copy with {@link #password()} set. */
    public PdfFormFillOptions withPassword(String value) {
        PdfFormFillOptions copy = copy();
        copy.password = value;
        return copy;
    }

    private PdfFormFillOptions copy() {
        try {
            return (PdfFormFillOptions) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }
}
