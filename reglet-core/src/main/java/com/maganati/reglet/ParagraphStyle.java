package com.maganati.reglet;

import java.util.List;
import java.util.Objects;

/** Style attributes of a paragraph. */
public final class ParagraphStyle implements Cloneable {
    private String styleName;
    private String linkedStyleName;
    private TextAlignment alignment;
    private Length spaceBefore;
    private Length spaceAfter;
    private Length leftIndent;
    private Length rightIndent;
    private Length firstLineIndent;
    private LineSpacing lineSpacing;
    private ParagraphBorders borders;
    private Color background;
    private Boolean keepWithNext;
    private Boolean keepTogether;
    private Boolean widowControl;
    private Boolean eastAsianLatinSpacing;
    private Boolean eastAsianDigitSpacing;
    private Boolean pageBreakBefore;
    private List<TabStop> tabStops;
    private Boolean rightToLeft;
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
    private Color textColor;
    private Color textBackground;
    private Color highlight;
    private String fontFamily;
    private Length fontSize;
    private String markFontFamily;
    private Length markFontSize;
    private ParagraphBorder textBorder;
    private Length kerning;
    private Length characterSpacing;
    private Double horizontalScaling;
    private Length position;
    private Boolean markBold;

    /** Creates an instance with default values. */
    public ParagraphStyle() {}

    /** Default style without special attributes. */
    public static final ParagraphStyle DEFAULT = new ParagraphStyle();

    /** Optional name of the paragraph style (e.g. {@code Heading1}). */
    public String styleName() {
        return styleName;
    }

    /** Returns a copy with {@link #styleName()} set. */
    public ParagraphStyle withStyleName(String value) {
        ParagraphStyle copy = copy();
        copy.styleName = value;
        return copy;
    }

    /** Optional name of the linked character style (DOCX {@code w:link}); null means none. */
    public String linkedStyleName() {
        return linkedStyleName;
    }

    /** Returns a copy with {@link #linkedStyleName()} set. */
    public ParagraphStyle withLinkedStyleName(String value) {
        ParagraphStyle copy = copy();
        copy.linkedStyleName = value;
        return copy;
    }

    /** Horizontal alignment; {@code null} means "not set" and inherits. */
    public TextAlignment alignment() {
        return alignment;
    }

    /** Returns a copy with {@link #alignment()} set. */
    public ParagraphStyle withAlignment(TextAlignment value) {
        ParagraphStyle copy = copy();
        copy.alignment = value;
        return copy;
    }

    /** Space before the paragraph; {@code null} means "not set" and inherits. */
    public Length spaceBefore() {
        return spaceBefore;
    }

    /** Returns a copy with {@link #spaceBefore()} set. */
    public ParagraphStyle withSpaceBefore(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Paragraph spacing must not be negative.");
        }
        ParagraphStyle copy = copy();
        copy.spaceBefore = value;
        return copy;
    }

    /** Space after the paragraph; {@code null} means "not set" and inherits. The built-in default is {@link Typography#PARAGRAPH_SPACE_AFTER} for normal paragraphs and 0 in lists, table cells and headers/footers; {@link Length#ZERO} is an explicit zero. */
    public Length spaceAfter() {
        return spaceAfter;
    }

    /** Returns a copy with {@link #spaceAfter()} set. */
    public ParagraphStyle withSpaceAfter(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("Paragraph spacing must not be negative.");
        }
        ParagraphStyle copy = copy();
        copy.spaceAfter = value;
        return copy;
    }

    /** Left indent; {@code null} means "not set" and inherits. */
    public Length leftIndent() {
        return leftIndent;
    }

    /** Returns a copy with {@link #leftIndent()} set. */
    public ParagraphStyle withLeftIndent(Length value) {
        ParagraphStyle copy = copy();
        copy.leftIndent = value;
        return copy;
    }

    /** Right indent; {@code null} means "not set" and inherits. */
    public Length rightIndent() {
        return rightIndent;
    }

    /** Returns a copy with {@link #rightIndent()} set. */
    public ParagraphStyle withRightIndent(Length value) {
        ParagraphStyle copy = copy();
        copy.rightIndent = value;
        return copy;
    }

    /** First-line indent (negative = hanging indent); {@code null} means "not set" and inherits. */
    public Length firstLineIndent() {
        return firstLineIndent;
    }

    /** Returns a copy with {@link #firstLineIndent()} set. */
    public ParagraphStyle withFirstLineIndent(Length value) {
        ParagraphStyle copy = copy();
        copy.firstLineIndent = value;
        return copy;
    }

    /** Line spacing (multiple or fixed height); null means the font's default. */
    public LineSpacing lineSpacing() {
        return lineSpacing;
    }

    /** Returns a copy with {@link #lineSpacing()} set. */
    public ParagraphStyle withLineSpacing(LineSpacing value) {
        ParagraphStyle copy = copy();
        copy.lineSpacing = value;
        return copy;
    }

    /** Paragraph borders; {@code null} means "not set" and inherits, {@link ParagraphBorders#NONE} means no borders. */
    public ParagraphBorders borders() {
        return borders;
    }

    /** Returns a copy with {@link #borders()} set. */
    public ParagraphStyle withBorders(ParagraphBorders value) {
        ParagraphStyle copy = copy();
        copy.borders = value;
        return copy;
    }

    /** Background color of the paragraph (shading); null means none. */
    public Color background() {
        return background;
    }

    /** Returns a copy with {@link #background()} set. */
    public ParagraphStyle withBackground(Color value) {
        ParagraphStyle copy = copy();
        copy.background = value;
        return copy;
    }

    /** Keep a heading/paragraph together with the first line of the following block; {@code null} means "not set". */
    public Boolean keepWithNext() {
        return keepWithNext;
    }

    /** Returns a copy with {@link #keepWithNext()} set. */
    public ParagraphStyle withKeepWithNext(Boolean value) {
        ParagraphStyle copy = copy();
        copy.keepWithNext = value;
        return copy;
    }

    /** Keep the whole paragraph on one page (do not split across pages); {@code null} means "not set". */
    public Boolean keepTogether() {
        return keepTogether;
    }

    /** Returns a copy with {@link #keepTogether()} set. */
    public ParagraphStyle withKeepTogether(Boolean value) {
        ParagraphStyle copy = copy();
        copy.keepTogether = value;
        return copy;
    }

    /** Widow and orphan control: a paragraph split across pages keeps at least two lines on each. {@code null} means on, as in Word; {@code false} splits a paragraph exactly where the room ends. DOCX writes it as {@code w:widowControl}, ODT as {@code fo:widows}/{@code fo:orphans}. */
    public Boolean widowControl() {
        return widowControl;
    }

    /** Returns a copy with {@link #widowControl()} set. */
    public ParagraphStyle withWidowControl(Boolean value) {
        ParagraphStyle copy = copy();
        copy.widowControl = value;
        return copy;
    }

    /** Room between East Asian text (Han, kana, Hangul) and Latin letters, as Word's {@code w:autoSpaceDE}: a quarter of the font size, as in "パーツ No.". {@code null} means on, as in Word; {@code false} sets the text without it. */
    public Boolean eastAsianLatinSpacing() {
        return eastAsianLatinSpacing;
    }

    /** Returns a copy with {@link #eastAsianLatinSpacing()} set. */
    public ParagraphStyle withEastAsianLatinSpacing(Boolean value) {
        ParagraphStyle copy = copy();
        copy.eastAsianLatinSpacing = value;
        return copy;
    }

    /** Room between East Asian text and digits, as Word's {@code w:autoSpaceDN} ("1 個"); {@code null} means on, as in Word; {@code false} sets the text without it. */
    public Boolean eastAsianDigitSpacing() {
        return eastAsianDigitSpacing;
    }

    /** Returns a copy with {@link #eastAsianDigitSpacing()} set. */
    public ParagraphStyle withEastAsianDigitSpacing(Boolean value) {
        ParagraphStyle copy = copy();
        copy.eastAsianDigitSpacing = value;
        return copy;
    }

    /** Start a new page before the paragraph; {@code null} means "not set". */
    public Boolean pageBreakBefore() {
        return pageBreakBefore;
    }

    /** Returns a copy with {@link #pageBreakBefore()} set. */
    public ParagraphStyle withPageBreakBefore(Boolean value) {
        ParagraphStyle copy = copy();
        copy.pageBreakBefore = value;
        return copy;
    }

    /** Tab stops; {@code null} means "not set" and inherits, an empty list means no tab stops. */
    public List<TabStop> tabStops() {
        return tabStops;
    }

    /** Returns a copy with {@link #tabStops()} set. */
    public ParagraphStyle withTabStops(List<TabStop> value) {
        ParagraphStyle copy = copy();
        copy.tabStops = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Paragraph direction from right to left (base direction); {@code null} means "not set" and inherits, {@code false} is an explicit left-to-right. */
    public Boolean rightToLeft() {
        return rightToLeft;
    }

    /** Returns a copy with {@link #rightToLeft()} set. */
    public ParagraphStyle withRightToLeft(Boolean value) {
        ParagraphStyle copy = copy();
        copy.rightToLeft = value;
        return copy;
    }

    /** Bold. {@code null} means "not set", so a style provides the value; {@code false} switches an inherited bold off. */
    public Boolean bold() {
        return bold;
    }

    /** Returns a copy with {@link #bold()} set. */
    public ParagraphStyle withBold(Boolean value) {
        ParagraphStyle copy = copy();
        copy.bold = value;
        return copy;
    }

    /** Italic; {@code null} means "not set". */
    public Boolean italic() {
        return italic;
    }

    /** Returns a copy with {@link #italic()} set. */
    public ParagraphStyle withItalic(Boolean value) {
        ParagraphStyle copy = copy();
        copy.italic = value;
        return copy;
    }

    /** Single underline; {@code null} means "not set". Corresponds to {@link #underlineStyle()} = SINGLE. */
    public Boolean underline() {
        return underline;
    }

    /** Returns a copy with {@link #underline()} set. */
    public ParagraphStyle withUnderline(Boolean value) {
        ParagraphStyle copy = copy();
        copy.underline = value;
        return copy;
    }

    /** Underline style; {@code null} means "not set", NONE switches an inherited underline off. Overrides {@link #underline()} when not null. */
    public TextUnderlineStyle underlineStyle() {
        return underlineStyle;
    }

    /** Returns a copy with {@link #underlineStyle()} set. */
    public ParagraphStyle withUnderlineStyle(TextUnderlineStyle value) {
        ParagraphStyle copy = copy();
        copy.underlineStyle = value;
        return copy;
    }

    /** Underline color; null means the text color. */
    public Color underlineColor() {
        return underlineColor;
    }

    /** Returns a copy with {@link #underlineColor()} set. */
    public ParagraphStyle withUnderlineColor(Color value) {
        ParagraphStyle copy = copy();
        copy.underlineColor = value;
        return copy;
    }

    /** Strikethrough (single or double); {@code null} means "not set", NONE switches an inherited one off. */
    public TextStrikethrough strikethrough() {
        return strikethrough;
    }

    /** Returns a copy with {@link #strikethrough()} set. */
    public ParagraphStyle withStrikethrough(TextStrikethrough value) {
        ParagraphStyle copy = copy();
        copy.strikethrough = value;
        return copy;
    }

    /** Vertical position (superscript or subscript); {@code null} means "not set", NORMAL switches an inherited one off. */
    public TextBaseline baseline() {
        return baseline;
    }

    /** Returns a copy with {@link #baseline()} set. */
    public ParagraphStyle withBaseline(TextBaseline value) {
        ParagraphStyle copy = copy();
        copy.baseline = value;
        return copy;
    }

    /** All letters as uppercase; {@code null} means "not set". */
    public Boolean allCaps() {
        return allCaps;
    }

    /** Returns a copy with {@link #allCaps()} set. */
    public ParagraphStyle withAllCaps(Boolean value) {
        ParagraphStyle copy = copy();
        copy.allCaps = value;
        return copy;
    }

    /** Small capitals; {@code null} means "not set". */
    public Boolean smallCaps() {
        return smallCaps;
    }

    /** Returns a copy with {@link #smallCaps()} set. */
    public ParagraphStyle withSmallCaps(Boolean value) {
        ParagraphStyle copy = copy();
        copy.smallCaps = value;
        return copy;
    }

    /** Text effects (outline, shadow, relief); {@code null} means "not set", NONE switches them off. DOCX and ODT write them, the PDF does not draw them. */
    public TextEffects effects() {
        return effects;
    }

    /** Returns a copy with {@link #effects()} set. */
    public ParagraphStyle withEffects(TextEffects value) {
        ParagraphStyle copy = copy();
        copy.effects = value;
        return copy;
    }

    /** Hidden text; {@code null} means "not set". */
    public Boolean hidden() {
        return hidden;
    }

    /** Returns a copy with {@link #hidden()} set. */
    public ParagraphStyle withHidden(Boolean value) {
        ParagraphStyle copy = copy();
        copy.hidden = value;
        return copy;
    }

    /** Text color of the runs; {@code null} means the document default. ({@link #background()} is the shading of the paragraph box, not of the text.) */
    public Color textColor() {
        return textColor;
    }

    /** Returns a copy with {@link #textColor()} set. */
    public ParagraphStyle withTextColor(Color value) {
        ParagraphStyle copy = copy();
        copy.textColor = value;
        return copy;
    }

    /** Background of the text (not the paragraph shading); null means none. */
    public Color textBackground() {
        return textBackground;
    }

    /** Returns a copy with {@link #textBackground()} set. */
    public ParagraphStyle withTextBackground(Color value) {
        ParagraphStyle copy = copy();
        copy.textBackground = value;
        return copy;
    }

    /** Highlighting of the text; null means none. */
    public Color highlight() {
        return highlight;
    }

    /** Returns a copy with {@link #highlight()} set. */
    public ParagraphStyle withHighlight(Color value) {
        ParagraphStyle copy = copy();
        copy.highlight = value;
        return copy;
    }

    /** Font family of the runs; null means the document default. */
    public String fontFamily() {
        return fontFamily;
    }

    /** Returns a copy with {@link #fontFamily()} set. */
    public ParagraphStyle withFontFamily(String value) {
        ParagraphStyle copy = copy();
        copy.fontFamily = value;
        return copy;
    }

    /** Font size of the runs; null means the document default. */
    public Length fontSize() {
        return fontSize;
    }

    /** Returns a copy with {@link #fontSize()} set. */
    public ParagraphStyle withFontSize(Length value) {
        ParagraphStyle copy = copy();
        copy.fontSize = value;
        return copy;
    }

    /** Font family of the paragraph mark (Word's {@code w:pPr/w:rPr}); null means {@link #fontFamily()}, else the document default. DOCX and PDF honour it; ODT has no paragraph mark. */
    public String markFontFamily() {
        return markFontFamily;
    }

    /** Returns a copy with {@link #markFontFamily()} set. */
    public ParagraphStyle withMarkFontFamily(String value) {
        ParagraphStyle copy = copy();
        copy.markFontFamily = value;
        return copy;
    }

    /** Font size of the paragraph mark; null means {@link #fontSize()}, else the document default. */
    public Length markFontSize() {
        return markFontSize;
    }

    /** Returns a copy with {@link #markFontSize()} set. */
    public ParagraphStyle withMarkFontSize(Length value) {
        if (value != null && value.points() <= 0) {
            throw new IllegalArgumentException("The mark font size must be positive.");
        }
        ParagraphStyle copy = copy();
        copy.markFontSize = value;
        return copy;
    }

    /** Border around the text ({@link #borders()} is the box of the paragraph). */
    public ParagraphBorder textBorder() {
        return textBorder;
    }

    /** Returns a copy with {@link #textBorder()} set. */
    public ParagraphStyle withTextBorder(ParagraphBorder value) {
        ParagraphStyle copy = copy();
        copy.textBorder = value;
        return copy;
    }

    /** Minimum font size for the kerning; null means no specification. */
    public Length kerning() {
        return kerning;
    }

    /** Returns a copy with {@link #kerning()} set. */
    public ParagraphStyle withKerning(Length value) {
        ParagraphStyle copy = copy();
        copy.kerning = value;
        return copy;
    }

    /** Additional character spacing; null means the default. */
    public Length characterSpacing() {
        return characterSpacing;
    }

    /** Returns a copy with {@link #characterSpacing()} set. */
    public ParagraphStyle withCharacterSpacing(Length value) {
        ParagraphStyle copy = copy();
        copy.characterSpacing = value;
        return copy;
    }

    /** Horizontal scaling in percent (100 = unchanged); null means the default. */
    public Double horizontalScaling() {
        return horizontalScaling;
    }

    /** Returns a copy with {@link #horizontalScaling()} set. */
    public ParagraphStyle withHorizontalScaling(Double value) {
        ParagraphStyle copy = copy();
        copy.horizontalScaling = value;
        return copy;
    }

    /** Baseline shift of the runs (positive = up); null means the default. */
    public Length position() {
        return position;
    }

    /** Returns a copy with {@link #position()} set. */
    public ParagraphStyle withPosition(Length value) {
        ParagraphStyle copy = copy();
        copy.position = value;
        return copy;
    }

    /** Whether the paragraph mark is bold (Word's {@code w:pPr/w:rPr/w:b}); null means {@link #bold()} (the paragraph's, else its style's). A list's number has the mark's formatting, as in Word: DOCX and PDF honour it; ODT has no paragraph mark. */
    public Boolean markBold() {
        return markBold;
    }

    /** Returns a copy with {@link #markBold()} set. */
    public ParagraphStyle withMarkBold(Boolean value) {
        ParagraphStyle copy = copy();
        copy.markBold = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof ParagraphStyle other && Objects.equals(styleName, other.styleName) && Objects.equals(linkedStyleName, other.linkedStyleName) && Objects.equals(alignment, other.alignment) && Objects.equals(spaceBefore, other.spaceBefore) && Objects.equals(spaceAfter, other.spaceAfter) && Objects.equals(leftIndent, other.leftIndent) && Objects.equals(rightIndent, other.rightIndent) && Objects.equals(firstLineIndent, other.firstLineIndent) && Objects.equals(lineSpacing, other.lineSpacing) && Objects.equals(borders, other.borders) && Objects.equals(background, other.background) && Objects.equals(keepWithNext, other.keepWithNext) && Objects.equals(keepTogether, other.keepTogether) && Objects.equals(widowControl, other.widowControl) && Objects.equals(eastAsianLatinSpacing, other.eastAsianLatinSpacing) && Objects.equals(eastAsianDigitSpacing, other.eastAsianDigitSpacing) && Objects.equals(pageBreakBefore, other.pageBreakBefore) && Objects.equals(tabStops, other.tabStops) && Objects.equals(rightToLeft, other.rightToLeft) && Objects.equals(bold, other.bold) && Objects.equals(italic, other.italic) && Objects.equals(underline, other.underline) && Objects.equals(underlineStyle, other.underlineStyle) && Objects.equals(underlineColor, other.underlineColor) && Objects.equals(strikethrough, other.strikethrough) && Objects.equals(baseline, other.baseline) && Objects.equals(allCaps, other.allCaps) && Objects.equals(smallCaps, other.smallCaps) && Objects.equals(effects, other.effects) && Objects.equals(hidden, other.hidden) && Objects.equals(textColor, other.textColor) && Objects.equals(textBackground, other.textBackground) && Objects.equals(highlight, other.highlight) && Objects.equals(fontFamily, other.fontFamily) && Objects.equals(fontSize, other.fontSize) && Objects.equals(markFontFamily, other.markFontFamily) && Objects.equals(markFontSize, other.markFontSize) && Objects.equals(textBorder, other.textBorder) && Objects.equals(kerning, other.kerning) && Objects.equals(characterSpacing, other.characterSpacing) && Objects.equals(horizontalScaling, other.horizontalScaling) && Objects.equals(position, other.position) && Objects.equals(markBold, other.markBold);
    }

    @Override
    public int hashCode() {
        return Objects.hash(styleName, linkedStyleName, alignment, spaceBefore, spaceAfter, leftIndent, rightIndent, firstLineIndent, lineSpacing, borders, background, keepWithNext, keepTogether, widowControl, eastAsianLatinSpacing, eastAsianDigitSpacing, pageBreakBefore, tabStops, rightToLeft, bold, italic, underline, underlineStyle, underlineColor, strikethrough, baseline, allCaps, smallCaps, effects, hidden, textColor, textBackground, highlight, fontFamily, fontSize, markFontFamily, markFontSize, textBorder, kerning, characterSpacing, horizontalScaling, position, markBold);
    }

    private ParagraphStyle copy() {
        try {
            return (ParagraphStyle) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
