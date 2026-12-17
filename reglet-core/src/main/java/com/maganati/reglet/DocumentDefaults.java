package com.maganati.reglet;

import com.maganati.reglet.internal.NetChar;
import java.util.Objects;

/** Document-wide defaults (the default style). */
public final class DocumentDefaults implements Cloneable {
    private String fontFamily = "Calibri";
    private String eastAsianFontFamily;
    private Length fontSize = Length.fromPoints(11);
    private Color textColor = Color.BLACK;
    private ParagraphStyle paragraphStyle = ParagraphStyle.DEFAULT;
    private boolean addParagraphSpacing;

    /** Creates an instance with default values. */
    public DocumentDefaults() {}

    /** Documented initial values. */
    public static final DocumentDefaults DEFAULT = new DocumentDefaults();

    /** Default font family. */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public DocumentDefaults withFontFamily(String value) {
        if (NetChar.isNullOrWhiteSpace(value)) {
            throw new IllegalArgumentException("Font family must not be empty.");
        }
        DocumentDefaults copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /** The default font for East Asian characters ({@link TextRun#eastAsianFontFamily()}); null means {@link #fontFamily()}. DOCX writes it to {@code w:docDefaults}, ODT to the default style. */
    public String eastAsianFontFamily() {
        return eastAsianFontFamily;
    }

    /** Returns a copy with {@link #eastAsianFontFamily()} set. */
    public DocumentDefaults withEastAsianFontFamily(String value) {
        if (value != null && NetChar.isNullOrWhiteSpace(value)) {
            throw new IllegalArgumentException("Font family must not be empty.");
        }
        DocumentDefaults copy = copy();
        copy.eastAsianFontFamily = value;
        return copy;
    }

    /** Default font size. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public DocumentDefaults withFontSize(Length value) {
        Objects.requireNonNull(value, "fontSize");
        if (value.points() <= 0) {
            throw new IllegalArgumentException("Font size must be positive.");
        }
        DocumentDefaults copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** Default text color. */
    public Color textColor() {
        return textColor;
    }

    /** Returns a copy with {@link #textColor()} set. */
    public DocumentDefaults withTextColor(Color value) {
        Objects.requireNonNull(value, "textColor");
        DocumentDefaults copy = copy();
        copy.textColor = value;
        return copy;
    }

    /** Default paragraph style. Readers fill it from {@code w:docDefaults/w:pPrDefault} or the ODT default style; DOCX and ODT write it and the PDF layout applies it to a document built from the model. */
    public ParagraphStyle paragraphStyle() {
        return paragraphStyle;
    }

    /** Returns a copy with {@link #paragraphStyle()} set. */
    public DocumentDefaults withParagraphStyle(ParagraphStyle value) {
        Objects.requireNonNull(value, "paragraphStyle");
        DocumentDefaults copy = copy();
        copy.paragraphStyle = value;
        return copy;
    }

    /** Whether the space after a paragraph and the space before the next add up, as Word lays out a document whose settings say so ({@code w:doNotUseHTMLParagraphAutoSpacing}, which documents Word makes carry). False, the default, means the larger of the two is the gap: Word's layout of a document without that setting, and the PDF layout's. The DOCX reader and writer keep the setting. The PDF layout always uses the larger of the two. */
    public boolean addParagraphSpacing() {
        return addParagraphSpacing;
    }

    /** Returns a copy with {@link #addParagraphSpacing()} set. */
    public DocumentDefaults withAddParagraphSpacing(boolean value) {
        DocumentDefaults copy = copy();
        copy.addParagraphSpacing = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DocumentDefaults other && Objects.equals(fontFamily, other.fontFamily) && Objects.equals(eastAsianFontFamily, other.eastAsianFontFamily) && Objects.equals(fontSize, other.fontSize) && Objects.equals(textColor, other.textColor) && Objects.equals(paragraphStyle, other.paragraphStyle) && Objects.equals(addParagraphSpacing, other.addParagraphSpacing);
    }

    @Override
    public int hashCode() {
        return Objects.hash(fontFamily, eastAsianFontFamily, fontSize, textColor, paragraphStyle, addParagraphSpacing);
    }

    private DocumentDefaults copy() {
        try {
            return (DocumentDefaults) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
