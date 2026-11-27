package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.NetChar;
import java.util.Objects;

/** A text run with optional formatting. */
public final class TextRun extends Inline implements Cloneable {
    private Boolean bold;
    private Boolean italic;
    private Boolean underline;
    private TextUnderlineStyle underlineStyle;
    private Color underlineColor;
    private TextStrikethrough strikethrough;
    private TextBaseline baseline;
    private Boolean allCaps;
    private Boolean smallCaps;
    private TextEffects effects;
    private Boolean hidden;
    private Color background;
    private Color highlight;
    private Length kerning;
    private Length characterSpacing;
    private Double horizontalScaling;
    private Length position;
    private String fontFamily;
    private String eastAsianFontFamily;
    private Length fontSize;
    private ParagraphBorder border;
    private Color color;
    private String characterStyleName;

    private String text;

    /**
     * Creates a text run.
     *
     * @throws NullPointerException {@code text} is null
     */
    public TextRun(String text) {
        this.text = Objects.requireNonNull(text, "text");
    }

    /** The text content. */
    public String text() {
        return text;
    }

    /** Bold. {@code null} means "not set", so a style provides the value; {@code false} switches an inherited bold off. */
    public Boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public TextRun withBold(Boolean value) {
        TextRun copy = copy();
        copy.bold = value;
        return copy;
    }

    /** Italic; {@code null} means "not set". */
    public Boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public TextRun withItalic(Boolean value) {
        TextRun copy = copy();
        copy.italic = value;
        return copy;
    }

    /** Single underline; {@code null} means "not set". Corresponds to {@link #underlineStyle()} = SINGLE. */
    public Boolean underline() {
        return underline;
    }

    /** Returns a copy with {@link #underline()} set. */
    public TextRun withUnderline(Boolean value) {
        TextRun copy = copy();
        copy.underline = value;
        return copy;
    }

    /** Underline style; {@code null} means "not set", NONE switches an inherited underline off. Overrides {@link #underline()} when not null. */
    public TextUnderlineStyle underlineStyle() {
        return underlineStyle;
    }

    /** Returns a copy with {@link #underlineStyle()} set. */
    public TextRun withUnderlineStyle(TextUnderlineStyle value) {
        TextRun copy = copy();
        copy.underlineStyle = value;
        return copy;
    }

    /** Underline color; null means the text color. */
    public Color underlineColor() {
        return underlineColor;
    }

    /** Returns a copy with {@link #underlineColor()} set. */
    public TextRun withUnderlineColor(Color value) {
        TextRun copy = copy();
        copy.underlineColor = value;
        return copy;
    }

    /** Strikethrough (single or double); {@code null} means "not set", NONE switches an inherited one off. */
    public TextStrikethrough strikethrough() {
        return strikethrough;
    }

    /** Returns a copy with {@link #strikethrough()} set. */
    public TextRun withStrikethrough(TextStrikethrough value) {
        TextRun copy = copy();
        copy.strikethrough = value;
        return copy;
    }

    /** Vertical position (superscript or subscript); {@code null} means "not set", NORMAL switches an inherited one off. */
    public TextBaseline baseline() {
        return baseline;
    }

    /** Returns a copy with {@link #baseline()} set. */
    public TextRun withBaseline(TextBaseline value) {
        TextRun copy = copy();
        copy.baseline = value;
        return copy;
    }

    /** All letters as uppercase; {@code null} means "not set". */
    public Boolean allCaps() {
        return allCaps;
    }

    /** Returns a copy with {@link #allCaps()} set. */
    public TextRun withAllCaps(Boolean value) {
        TextRun copy = copy();
        copy.allCaps = value;
        return copy;
    }

    /** Small capitals; {@code null} means "not set". */
    public Boolean smallCaps() {
        return smallCaps;
    }

    /** Returns a copy with {@link #smallCaps()} set. */
    public TextRun withSmallCaps(Boolean value) {
        TextRun copy = copy();
        copy.smallCaps = value;
        return copy;
    }

    /** Text effects (outline, shadow, relief); {@code null} means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them. */
    public TextEffects effects() {
        return effects;
    }

    /** Returns a copy with {@link #effects()} set. */
    public TextRun withEffects(TextEffects value) {
        TextRun copy = copy();
        copy.effects = value;
        return copy;
    }

    /** Hidden text; {@code null} means "not set". */
    public Boolean hidden() {
        return hidden;
    }

    /** Returns a copy with {@link #hidden()} set. */
    public TextRun withHidden(Boolean value) {
        TextRun copy = copy();
        copy.hidden = value;
        return copy;
    }

    /** Background color behind the text (shading). */
    public Color background() {
        return background;
    }

    /** Returns a copy with {@link #background()} set. */
    public TextRun withBackground(Color value) {
        TextRun copy = copy();
        copy.background = value;
        return copy;
    }

    /** Text highlighter color (highlight). */
    public Color highlight() {
        return highlight;
    }

    /** Returns a copy with {@link #highlight()} set. */
    public TextRun withHighlight(Color value) {
        TextRun copy = copy();
        copy.highlight = value;
        return copy;
    }

    /** Minimum font size from which kerning is applied; null means no specification. */
    public Length kerning() {
        return kerning;
    }

    /** Returns a copy with {@link #kerning()} set. */
    public TextRun withKerning(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Kerning threshold must not be negative.");
        }
        TextRun copy = copy();
        copy.kerning = value;
        return copy;
    }

    /** Additional character spacing (positive = wider, negative = tighter). */
    public Length characterSpacing() {
        return characterSpacing;
    }

    /** Returns a copy with {@link #characterSpacing()} set. */
    public TextRun withCharacterSpacing(Length value) {
        TextRun copy = copy();
        copy.characterSpacing = value;
        return copy;
    }

    /** Horizontal scaling in per cent (100 = normal). */
    public Double horizontalScaling() {
        return horizontalScaling;
    }

    /** Returns a copy with {@link #horizontalScaling()} set. */
    public TextRun withHorizontalScaling(Double value) {
        if (value != null && (!Double.isFinite(value) || value <= 0)) {
            throw new IllegalArgumentException("Scale must be positive and finite.");
        }
        TextRun copy = copy();
        copy.horizontalScaling = value;
        return copy;
    }

    /** Baseline shift (positive = up). */
    public Length position() {
        return position;
    }

    /** Returns a copy with {@link #position()} set. */
    public TextRun withPosition(Length value) {
        TextRun copy = copy();
        copy.position = value;
        return copy;
    }

    /** Font family; null means the document default. */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public TextRun withFontFamily(String value) {
        if (value != null && NetChar.isNullOrWhiteSpace(value)) {
            throw new IllegalArgumentException("Font family must not be empty.");
        }
        TextRun copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /** The font for East Asian characters (Han, kana, Hangul, CJK punctuation and full-width forms); null means {@link DocumentDefaults#eastAsianFontFamily()}, then {@link #fontFamily()}. DOCX writes it as {@code w:rFonts/@w:eastAsia}, ODT as {@code style:font-name-asian}; the PDF draws those characters with it. */
    public String eastAsianFontFamily() {
        return eastAsianFontFamily;
    }

    /** Returns a copy with {@link #eastAsianFontFamily()} set. */
    public TextRun withEastAsianFontFamily(String value) {
        if (value != null && NetChar.isNullOrWhiteSpace(value)) {
            throw new IllegalArgumentException("Font family must not be empty.");
        }
        TextRun copy = copy();
        copy.eastAsianFontFamily = value;
        return copy;
    }

    /** Font size; null means the document default. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public TextRun withFontSize(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("Font size must be positive.");
        }
        TextRun copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** Border around the run (character border); null means none. */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public TextRun withBorder(ParagraphBorder value) {
        TextRun copy = copy();
        copy.border = value;
        return copy;
    }

    /** Text color; null means the document default. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public TextRun withColor(Color value) {
        TextRun copy = copy();
        copy.color = value;
        return copy;
    }

    /** The name of the character style (see {@link CharacterStyle}); null means no style. The formatting of the run itself takes precedence over the style. */
    public String characterStyleName() {
        return characterStyleName;
    }

    /** Returns a copy with {@link #characterStyleName()} set. */
    public TextRun withCharacterStyleName(String value) {
        TextRun copy = copy();
        copy.characterStyleName = value;
        return copy;
    }

    /**
     * Whether the run is underlined: an underline style other than {@link TextUnderlineStyle#NONE} or,
     * when no style is set, the {@link #underline()} shorthand.
     */
    public boolean isUnderlined() {
        return underlineStyle != null ? underlineStyle != TextUnderlineStyle.NONE : Boolean.TRUE.equals(underline);
    }

    /** A copy of the run with other text and font family, all other formatting kept. Internal API. */
    public TextRun withTextAndFontFamily(String text, String fontFamily) {
        TextRun copy = copy();
        copy.text = Objects.requireNonNull(text, "text");
        copy.fontFamily = fontFamily;
        return copy;
    }

    private TextRun copy() {
        try {
            return (TextRun) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
