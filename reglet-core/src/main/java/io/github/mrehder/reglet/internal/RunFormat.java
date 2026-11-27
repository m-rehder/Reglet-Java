package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.CharacterStyle;
import io.github.mrehder.reglet.Color;
import io.github.mrehder.reglet.Length;
import io.github.mrehder.reglet.ParagraphBorder;
import io.github.mrehder.reglet.ParagraphStyle;
import io.github.mrehder.reglet.TextBaseline;
import io.github.mrehder.reglet.TextEffects;
import io.github.mrehder.reglet.TextRun;
import io.github.mrehder.reglet.TextStrikethrough;
import io.github.mrehder.reglet.TextUnderlineStyle;
import java.util.Objects;

/** The run formatting of a level (run, character style, paragraph style), tri-state: null means not set (ADR-0010). Internal API. */
public final class RunFormat implements Cloneable {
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
    private String eastAsianFontFamily;
    private Length fontSize;
    private ParagraphBorder border;
    private Length kerning;
    private Length characterSpacing;
    private Double horizontalScaling;
    private Length position;

    public static final RunFormat EMPTY = new RunFormat();

    private RunFormat() {}

    /** bold; null means not set. */
    public Boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public RunFormat withBold(Boolean value) {
        RunFormat copy = copy();
        copy.bold = value;
        return copy;
    }

    /** italic; null means not set. */
    public Boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public RunFormat withItalic(Boolean value) {
        RunFormat copy = copy();
        copy.italic = value;
        return copy;
    }

    /** underline; null means not set. */
    public Boolean underline() {
        return underline;
    }

    /** Returns a copy with {@link #underline()} set. */
    public RunFormat withUnderline(Boolean value) {
        RunFormat copy = copy();
        copy.underline = value;
        return copy;
    }

    /** underlineStyle; null means not set. */
    public TextUnderlineStyle underlineStyle() {
        return underlineStyle;
    }

    /** Returns a copy with {@link #underlineStyle()} set. */
    public RunFormat withUnderlineStyle(TextUnderlineStyle value) {
        RunFormat copy = copy();
        copy.underlineStyle = value;
        return copy;
    }

    /** underlineColor; null means not set. */
    public Color underlineColor() {
        return underlineColor;
    }

    /** Returns a copy with {@link #underlineColor()} set. */
    public RunFormat withUnderlineColor(Color value) {
        RunFormat copy = copy();
        copy.underlineColor = value;
        return copy;
    }

    /** strikethrough; null means not set. */
    public TextStrikethrough strikethrough() {
        return strikethrough;
    }

    /** Returns a copy with {@link #strikethrough()} set. */
    public RunFormat withStrikethrough(TextStrikethrough value) {
        RunFormat copy = copy();
        copy.strikethrough = value;
        return copy;
    }

    /** baseline; null means not set. */
    public TextBaseline baseline() {
        return baseline;
    }

    /** Returns a copy with {@link #baseline()} set. */
    public RunFormat withBaseline(TextBaseline value) {
        RunFormat copy = copy();
        copy.baseline = value;
        return copy;
    }

    /** allCaps; null means not set. */
    public Boolean allCaps() {
        return allCaps;
    }

    /** Returns a copy with {@link #allCaps()} set. */
    public RunFormat withAllCaps(Boolean value) {
        RunFormat copy = copy();
        copy.allCaps = value;
        return copy;
    }

    /** smallCaps; null means not set. */
    public Boolean smallCaps() {
        return smallCaps;
    }

    /** Returns a copy with {@link #smallCaps()} set. */
    public RunFormat withSmallCaps(Boolean value) {
        RunFormat copy = copy();
        copy.smallCaps = value;
        return copy;
    }

    /** effects; null means not set. */
    public TextEffects effects() {
        return effects;
    }

    /** Returns a copy with {@link #effects()} set. */
    public RunFormat withEffects(TextEffects value) {
        RunFormat copy = copy();
        copy.effects = value;
        return copy;
    }

    /** hidden; null means not set. */
    public Boolean hidden() {
        return hidden;
    }

    /** Returns a copy with {@link #hidden()} set. */
    public RunFormat withHidden(Boolean value) {
        RunFormat copy = copy();
        copy.hidden = value;
        return copy;
    }

    /** color; null means not set. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public RunFormat withColor(Color value) {
        RunFormat copy = copy();
        copy.color = value;
        return copy;
    }

    /** background; null means not set. */
    public Color background() {
        return background;
    }

    /** Returns a copy with {@link #background()} set. */
    public RunFormat withBackground(Color value) {
        RunFormat copy = copy();
        copy.background = value;
        return copy;
    }

    /** highlight; null means not set. */
    public Color highlight() {
        return highlight;
    }

    /** Returns a copy with {@link #highlight()} set. */
    public RunFormat withHighlight(Color value) {
        RunFormat copy = copy();
        copy.highlight = value;
        return copy;
    }

    /** fontFamily; null means not set. */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public RunFormat withFontFamily(String value) {
        RunFormat copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /** eastAsianFontFamily; null means not set. */
    public String eastAsianFontFamily() {
        return eastAsianFontFamily;
    }

    /** Returns a copy with {@link #eastAsianFontFamily()} set. */
    public RunFormat withEastAsianFontFamily(String value) {
        RunFormat copy = copy();
        copy.eastAsianFontFamily = value;
        return copy;
    }

    /** fontSize; null means not set. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public RunFormat withFontSize(Length value) {
        RunFormat copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** border; null means not set. */
    public ParagraphBorder border() {
        return border;
    }

    /** Returns a copy with {@link #border()} set. */
    public RunFormat withBorder(ParagraphBorder value) {
        RunFormat copy = copy();
        copy.border = value;
        return copy;
    }

    /** kerning; null means not set. */
    public Length kerning() {
        return kerning;
    }

    /** Returns a copy with {@link #kerning()} set. */
    public RunFormat withKerning(Length value) {
        RunFormat copy = copy();
        copy.kerning = value;
        return copy;
    }

    /** characterSpacing; null means not set. */
    public Length characterSpacing() {
        return characterSpacing;
    }

    /** Returns a copy with {@link #characterSpacing()} set. */
    public RunFormat withCharacterSpacing(Length value) {
        RunFormat copy = copy();
        copy.characterSpacing = value;
        return copy;
    }

    /** horizontalScaling; null means not set. */
    public Double horizontalScaling() {
        return horizontalScaling;
    }

    /** Returns a copy with {@link #horizontalScaling()} set. */
    public RunFormat withHorizontalScaling(Double value) {
        RunFormat copy = copy();
        copy.horizontalScaling = value;
        return copy;
    }

    /** position; null means not set. */
    public Length position() {
        return position;
    }

    /** Returns a copy with {@link #position()} set. */
    public RunFormat withPosition(Length value) {
        RunFormat copy = copy();
        copy.position = value;
        return copy;
    }

    public static RunFormat of(TextRun run) {
        return EMPTY
            .withBold(run.bold())
            .withItalic(run.italic())
            .withUnderline(run.underline())
            .withUnderlineStyle(run.underlineStyle())
            .withUnderlineColor(run.underlineColor())
            .withStrikethrough(run.strikethrough())
            .withBaseline(run.baseline())
            .withAllCaps(run.allCaps())
            .withSmallCaps(run.smallCaps())
            .withEffects(run.effects())
            .withHidden(run.hidden())
            .withColor(run.color())
            .withBackground(run.background())
            .withHighlight(run.highlight())
            .withFontFamily(run.fontFamily())
            .withEastAsianFontFamily(run.eastAsianFontFamily())
            .withFontSize(run.fontSize())
            .withBorder(run.border())
            .withKerning(run.kerning())
            .withCharacterSpacing(run.characterSpacing())
            .withHorizontalScaling(run.horizontalScaling())
            .withPosition(run.position());
    }

    public static RunFormat of(CharacterStyle style) {
        return EMPTY
            .withBold(style.bold())
            .withItalic(style.italic())
            .withUnderline(style.underline())
            .withUnderlineStyle(style.underlineStyle())
            .withUnderlineColor(style.underlineColor())
            .withStrikethrough(style.strikethrough())
            .withBaseline(style.baseline())
            .withAllCaps(style.allCaps())
            .withSmallCaps(style.smallCaps())
            .withEffects(style.effects())
            .withHidden(style.hidden())
            .withColor(style.color())
            .withBackground(style.background())
            .withHighlight(style.highlight())
            .withFontFamily(RunFormatResolver.fontName(style.fontFamily()))
            .withFontSize(style.fontSize())
            .withBorder(style.border())
            .withKerning(style.kerning())
            .withCharacterSpacing(style.characterSpacing())
            .withHorizontalScaling(style.horizontalScaling())
            .withPosition(style.position());
    }

    public static RunFormat of(ParagraphStyle style) {
        return EMPTY
            .withBold(style.bold())
            .withItalic(style.italic())
            .withUnderline(style.underline())
            .withUnderlineStyle(style.underlineStyle())
            .withUnderlineColor(style.underlineColor())
            .withStrikethrough(style.strikethrough())
            .withBaseline(style.baseline())
            .withAllCaps(style.allCaps())
            .withSmallCaps(style.smallCaps())
            .withEffects(style.effects())
            .withHidden(style.hidden())
            .withColor(style.textColor())
            .withBackground(style.textBackground())
            .withHighlight(style.highlight())
            .withFontFamily(RunFormatResolver.fontName(style.fontFamily()))
            .withFontSize(style.fontSize())
            .withBorder(style.textBorder())
            .withKerning(style.kerning())
            .withCharacterSpacing(style.characterSpacing())
            .withHorizontalScaling(style.horizontalScaling())
            .withPosition(style.position());
    }

    /**
     * The formatting that has to be stated on top of {@code inherited}: a value the base already provides is not
     * repeated; a toggle of the base that does not apply has to be switched off explicitly.
     */
    public RunFormat difference(RunFormat inherited) {
        Objects.requireNonNull(inherited, "inherited");
        return EMPTY
            .withBold(toggle(bold, inherited.bold))
            .withItalic(toggle(italic, inherited.italic))
            .withAllCaps(toggle(allCaps, inherited.allCaps))
            .withSmallCaps(toggle(smallCaps, inherited.smallCaps))
            .withEffects(Objects.equals(effects, inherited.effects) ? null : effects)
            .withHidden(toggle(hidden, inherited.hidden))
            .withUnderlineStyle(underline(effectiveUnderline(), inherited.effectiveUnderline()))
            .withUnderline(null)
            .withStrikethrough(enumToggle(strikethrough, inherited.strikethrough))
            .withBaseline(enumToggle(baseline, inherited.baseline))
            .withUnderlineColor(own(underlineColor, inherited.underlineColor))
            .withColor(own(color, inherited.color))
            .withBackground(own(background, inherited.background))
            .withHighlight(own(highlight, inherited.highlight))
            .withFontFamily(own(fontFamily, inherited.fontFamily))
            .withEastAsianFontFamily(own(eastAsianFontFamily, inherited.eastAsianFontFamily))
            .withFontSize(own(fontSize, inherited.fontSize))
            .withBorder(own(border, inherited.border))
            .withKerning(own(kerning, inherited.kerning))
            .withCharacterSpacing(own(characterSpacing, inherited.characterSpacing))
            .withHorizontalScaling(own(horizontalScaling, inherited.horizontalScaling))
            .withPosition(own(position, inherited.position));
    }

    private static Boolean toggle(Boolean value, Boolean inherited) {
        return Boolean.TRUE.equals(value)
            ? Boolean.TRUE.equals(inherited) ? null : Boolean.TRUE
            : Boolean.TRUE.equals(inherited) ? Boolean.FALSE : null;
    }

    // The same for an enumeration: "None"/"Normal" (the first constant, C# default) of the base becomes an explicit off.
    private static <T extends Enum<T>> T enumToggle(T value, T inherited) {
        T own = value != null && value.ordinal() != 0 ? value : null;
        T parent = inherited != null && inherited.ordinal() != 0 ? inherited : null;
        return Objects.equals(own, parent) ? null : own;
    }

    private static TextUnderlineStyle underline(TextUnderlineStyle value, TextUnderlineStyle inherited) {
        return value != null && value != TextUnderlineStyle.NONE
            ? value
            : inherited != null && inherited != TextUnderlineStyle.NONE ? TextUnderlineStyle.NONE : null;
    }

    private static <T> T own(T value, T inherited) {
        return value == null || Objects.equals(value, inherited) ? null : value;
    }

    public static boolean hasFormatting(ParagraphStyle style) {
        return style.bold() != null || style.italic() != null || style.underline() != null
            || style.underlineStyle() != null || style.underlineColor() != null
            || style.strikethrough() != null || style.baseline() != null
            || style.allCaps() != null || style.smallCaps() != null || style.effects() != null || style.hidden() != null
            || style.textColor() != null || style.textBackground() != null
            || style.highlight() != null || style.fontFamily() != null || style.fontSize() != null
            || style.textBorder() != null || style.kerning() != null
            || style.characterSpacing() != null || style.horizontalScaling() != null
            || style.position() != null;
    }

    public static boolean hasFormatting(TextRun run) {
        return run.bold() != null || run.italic() != null || run.underline() != null
            || run.underlineStyle() != null || run.underlineColor() != null
            || run.strikethrough() != null || run.baseline() != null
            || run.allCaps() != null || run.smallCaps() != null || run.effects() != null || run.hidden() != null
            || run.color() != null || run.background() != null || run.highlight() != null
            || run.fontFamily() != null || run.eastAsianFontFamily() != null || run.fontSize() != null || run.kerning() != null
            || run.characterSpacing() != null || run.horizontalScaling() != null
            || run.position() != null || run.border() != null;
    }

    public TextRun toRun(String text) {
        return toRun(text, null);
    }

    public TextRun toRun(String text, String characterStyleName) {
        return new TextRun(text)
            .withBold(bold)
            .withItalic(italic)
            .withUnderline(underline)
            .withUnderlineStyle(underlineStyle)
            .withUnderlineColor(underlineColor)
            .withStrikethrough(strikethrough)
            .withBaseline(baseline)
            .withAllCaps(allCaps)
            .withSmallCaps(smallCaps)
            .withEffects(effects)
            .withHidden(hidden)
            .withColor(color)
            .withBackground(background)
            .withHighlight(highlight)
            .withFontFamily(fontFamily)
            .withEastAsianFontFamily(eastAsianFontFamily)
            .withFontSize(fontSize)
            .withBorder(border)
            .withKerning(kerning)
            .withCharacterSpacing(characterSpacing)
            .withHorizontalScaling(horizontalScaling)
            .withPosition(position)
            .withCharacterStyleName(characterStyleName);
    }

    public ParagraphStyle applyTo(ParagraphStyle style) {
        return style
            .withBold(bold)
            .withItalic(italic)
            .withUnderline(underline)
            .withUnderlineStyle(underlineStyle)
            .withUnderlineColor(underlineColor)
            .withStrikethrough(strikethrough)
            .withBaseline(baseline)
            .withAllCaps(allCaps)
            .withSmallCaps(smallCaps)
            .withEffects(effects)
            .withHidden(hidden)
            .withHighlight(highlight)
            .withFontFamily(fontFamily)
            .withFontSize(fontSize)
            .withKerning(kerning)
            .withCharacterSpacing(characterSpacing)
            .withHorizontalScaling(horizontalScaling)
            .withPosition(position)
            .withTextColor(color)
            .withTextBackground(background)
            .withTextBorder(border);
    }

    public TextUnderlineStyle effectiveUnderline() {
        return underlineStyle != null ? underlineStyle
            : underline == null ? null : underline ? TextUnderlineStyle.SINGLE : TextUnderlineStyle.NONE;
    }

    public boolean isEmpty() {
        return equals(EMPTY);
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof RunFormat other && Objects.equals(bold, other.bold) && Objects.equals(italic, other.italic) && Objects.equals(underline, other.underline) && Objects.equals(underlineStyle, other.underlineStyle) && Objects.equals(underlineColor, other.underlineColor) && Objects.equals(strikethrough, other.strikethrough) && Objects.equals(baseline, other.baseline) && Objects.equals(allCaps, other.allCaps) && Objects.equals(smallCaps, other.smallCaps) && Objects.equals(effects, other.effects) && Objects.equals(hidden, other.hidden) && Objects.equals(color, other.color) && Objects.equals(background, other.background) && Objects.equals(highlight, other.highlight) && Objects.equals(fontFamily, other.fontFamily) && Objects.equals(eastAsianFontFamily, other.eastAsianFontFamily) && Objects.equals(fontSize, other.fontSize) && Objects.equals(border, other.border) && Objects.equals(kerning, other.kerning) && Objects.equals(characterSpacing, other.characterSpacing) && Objects.equals(horizontalScaling, other.horizontalScaling) && Objects.equals(position, other.position);
    }

    @Override
    public int hashCode() {
        return Objects.hash(bold, italic, underline, underlineStyle, underlineColor, strikethrough, baseline, allCaps, smallCaps, effects, hidden, color, background, highlight, fontFamily, eastAsianFontFamily, fontSize, border, kerning, characterSpacing, horizontalScaling, position);
    }

    private RunFormat copy() {
        try {
            return (RunFormat) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
