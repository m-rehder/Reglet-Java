package io.github.mrehder.reglet;

import java.util.Objects;

/** A named character style (a reusable set of character formatting). A run references a style by name ({@link TextRun#characterStyleName()}); the formatting of the run itself takes precedence. The toggles and enumerations are tri-state: {@code null} means the style does not set the property, so the paragraph style provides it, while {@code false} or {@link TextUnderlineStyle#NONE} switch an inherited property off. */
public final class CharacterStyle implements Cloneable {
    private String linkedStyleName;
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
    private Color color;
    private Color background;
    private Color highlight;
    private String fontFamily;
    private Length fontSize;
    private ParagraphBorder border;
    private Length kerning;
    private Length characterSpacing;
    private Double horizontalScaling;
    private Length position;

    private final String name;

    /**
     * Creates a character style.
     *
     * @throws IllegalArgumentException {@code name} is empty
     */
    public CharacterStyle(String name) {
        if (Objects.requireNonNull(name, "name").isEmpty()) {
            throw new IllegalArgumentException("name must not be empty.");
        }
        this.name = name;
    }

    /** The name of the style (referenced by {@link TextRun#characterStyleName()}). */
    public String name() {
        return name;
    }

    /** Optional name of the linked paragraph style (DOCX {@code w:link}); null means none. */
    public String linkedStyleName() {
        return linkedStyleName;
    }

    /** Returns a copy with {@link #linkedStyleName()} set. */
    public CharacterStyle withLinkedStyleName(String value) {
        CharacterStyle copy = copy();
        copy.linkedStyleName = value;
        return copy;
    }

    /** Bold. {@code null} means "not set", so a style provides the value; {@code false} switches an inherited bold off. */
    public Boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public CharacterStyle withBold(Boolean value) {
        CharacterStyle copy = copy();
        copy.bold = value;
        return copy;
    }

    /** Italic; {@code null} means "not set". */
    public Boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public CharacterStyle withItalic(Boolean value) {
        CharacterStyle copy = copy();
        copy.italic = value;
        return copy;
    }

    /** Single underline; {@code null} means "not set". Corresponds to {@link #underlineStyle()} = SINGLE. */
    public Boolean underline() {
        return underline;
    }

    /** Returns a copy with {@link #underline()} set. */
    public CharacterStyle withUnderline(Boolean value) {
        CharacterStyle copy = copy();
        copy.underline = value;
        return copy;
    }

    /** Underline style; {@code null} means "not set", NONE switches an inherited underline off. Overrides {@link #underline()} when not null. */
    public TextUnderlineStyle underlineStyle() {
        return underlineStyle;
    }

    /** Returns a copy with {@link #underlineStyle()} set. */
    public CharacterStyle withUnderlineStyle(TextUnderlineStyle value) {
        CharacterStyle copy = copy();
        copy.underlineStyle = value;
        return copy;
    }

    /** Underline color; null means the text color. */
    public Color underlineColor() {
        return underlineColor;
    }

    /** Returns a copy with {@link #underlineColor()} set. */
    public CharacterStyle withUnderlineColor(Color value) {
        CharacterStyle copy = copy();
        copy.underlineColor = value;
        return copy;
    }

    /** Strikethrough (single or double); {@code null} means "not set", NONE switches an inherited one off. */
    public TextStrikethrough strikethrough() {
        return strikethrough;
    }

    /** Returns a copy with {@link #strikethrough()} set. */
    public CharacterStyle withStrikethrough(TextStrikethrough value) {
        CharacterStyle copy = copy();
        copy.strikethrough = value;
        return copy;
    }

    /** Vertical position (superscript or subscript); {@code null} means "not set", NORMAL switches an inherited one off. */
    public TextBaseline baseline() {
        return baseline;
    }

    /** Returns a copy with {@link #baseline()} set. */
    public CharacterStyle withBaseline(TextBaseline value) {
        CharacterStyle copy = copy();
        copy.baseline = value;
        return copy;
    }

    /** All letters as uppercase; {@code null} means "not set". */
    public Boolean allCaps() {
        return allCaps;
    }

    /** Returns a copy with {@link #allCaps()} set. */
    public CharacterStyle withAllCaps(Boolean value) {
        CharacterStyle copy = copy();
        copy.allCaps = value;
        return copy;
    }

    /** Small capitals; {@code null} means "not set". */
    public Boolean smallCaps() {
        return smallCaps;
    }

    /** Returns a copy with {@link #smallCaps()} set. */
    public CharacterStyle withSmallCaps(Boolean value) {
        CharacterStyle copy = copy();
        copy.smallCaps = value;
        return copy;
    }

    /** Text effects (outline, shadow, relief); {@code null} means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them. */
    public TextEffects effects() {
        return effects;
    }

    /** Returns a copy with {@link #effects()} set. */
    public CharacterStyle withEffects(TextEffects value) {
        CharacterStyle copy = copy();
        copy.effects = value;
        return copy;
    }

    /** Hidden text; {@code null} means "not set". */
    public Boolean hidden() {
        return hidden;
    }

    /** Returns a copy with {@link #hidden()} set. */
    public CharacterStyle withHidden(Boolean value) {
        CharacterStyle copy = copy();
        copy.hidden = value;
        return copy;
    }

    /** The text color. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public CharacterStyle withColor(Color value) {
        CharacterStyle copy = copy();
        copy.color = value;
        return copy;
    }

    /** The background color of the text. */
    public Color background() {
        return background;
    }

    /** Returns a copy with {@link #background()} set. */
    public CharacterStyle withBackground(Color value) {
        CharacterStyle copy = copy();
        copy.background = value;
        return copy;
    }

    /** The highlighting color. */
    public Color highlight() {
        return highlight;
    }

    /** Returns a copy with {@link #highlight()} set. */
    public CharacterStyle withHighlight(Color value) {
        CharacterStyle copy = copy();
        copy.highlight = value;
        return copy;
    }

    /** The font family. */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public CharacterStyle withFontFamily(String value) {
        CharacterStyle copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /** The font size. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public CharacterStyle withFontSize(Length value) {
        CharacterStyle copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** The border around the text. */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public CharacterStyle withBorder(ParagraphBorder value) {
        CharacterStyle copy = copy();
        copy.border = value;
        return copy;
    }

    /** The minimum font size for the kerning. */
    public Length kerning() {
        return kerning;
    }

    /** Returns a copy with {@link #kerning()} set. */
    public CharacterStyle withKerning(Length value) {
        CharacterStyle copy = copy();
        copy.kerning = value;
        return copy;
    }

    /** The spacing between the characters. */
    public Length characterSpacing() {
        return characterSpacing;
    }

    /** Returns a copy with {@link #characterSpacing()} set. */
    public CharacterStyle withCharacterSpacing(Length value) {
        CharacterStyle copy = copy();
        copy.characterSpacing = value;
        return copy;
    }

    /** The horizontal scaling in percent (100 = unchanged). */
    public Double horizontalScaling() {
        return horizontalScaling;
    }

    /** Returns a copy with {@link #horizontalScaling()} set. */
    public CharacterStyle withHorizontalScaling(Double value) {
        CharacterStyle copy = copy();
        copy.horizontalScaling = value;
        return copy;
    }

    /** The vertical position (raised or lowered). */
    public Length position() {
        return position;
    }

    /** Returns a copy with {@link #position()} set. */
    public CharacterStyle withPosition(Length value) {
        CharacterStyle copy = copy();
        copy.position = value;
        return copy;
    }

    private CharacterStyle copy() {
        try {
            return (CharacterStyle) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
