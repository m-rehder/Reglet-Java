package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.CharacterStyle;
import io.github.mrehder.reglet.ParagraphStyle;
import io.github.mrehder.reglet.TextBaseline;
import io.github.mrehder.reglet.TextRun;
import io.github.mrehder.reglet.TextStrikethrough;
import io.github.mrehder.reglet.TextUnderlineStyle;
import java.util.List;

/**
 * Resolves the run formatting of a run: the paragraph style provides the base, a character style of the
 * run overrides it and the formatting of the run itself wins (ADR-0010). Everything is tri-state, so a
 * level can switch an inherited property off. Internal API.
 */
public final class RunFormatResolver {
    private RunFormatResolver() {}

    /** Finds a character style by name. */
    public static CharacterStyle find(List<CharacterStyle> styles, String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        for (CharacterStyle style : styles) {
            if (style.name().equals(name)) {
                return style;
            }
        }
        return null;
    }

    /** A style's font name as a run takes it: a blank one (from a foreign file) means "not set". */
    public static String fontName(String name) {
        return NetChar.isNullOrWhiteSpace(name) ? null : name;
    }

    @SafeVarargs
    private static <T> T first(T... values) {
        for (T value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * The effective formatting of a run: paragraph style, then the character style, then the run itself.
     * Toggles and enumerations that no level sets stay at their "off" value, so the result can be used by
     * a writer without further checks.
     */
    public static TextRun resolve(TextRun run, ParagraphStyle p, CharacterStyle c) {
        TextUnderlineStyle underline = first(underline(run.underlineStyle(), run.underline()),
            c == null ? null : underline(c.underlineStyle(), c.underline()),
            p == null ? null : underline(p.underlineStyle(), p.underline()), TextUnderlineStyle.NONE);
        return new TextRun(run.text())
            .withBold(first(run.bold(), c == null ? null : c.bold(), p == null ? null : p.bold(), false))
            .withItalic(first(run.italic(), c == null ? null : c.italic(), p == null ? null : p.italic(), false))
            .withUnderline(underline != TextUnderlineStyle.NONE)
            .withUnderlineStyle(underline)
            .withUnderlineColor(first(run.underlineColor(), c == null ? null : c.underlineColor(), p == null ? null : p.underlineColor()))
            .withStrikethrough(first(run.strikethrough(), c == null ? null : c.strikethrough(), p == null ? null : p.strikethrough(), TextStrikethrough.NONE))
            .withBaseline(first(run.baseline(), c == null ? null : c.baseline(), p == null ? null : p.baseline(), TextBaseline.NORMAL))
            .withAllCaps(first(run.allCaps(), c == null ? null : c.allCaps(), p == null ? null : p.allCaps(), false))
            .withSmallCaps(first(run.smallCaps(), c == null ? null : c.smallCaps(), p == null ? null : p.smallCaps(), false))
            .withEffects(first(run.effects(), c == null ? null : c.effects(), p == null ? null : p.effects()))
            .withHidden(first(run.hidden(), c == null ? null : c.hidden(), p == null ? null : p.hidden(), false))
            .withBackground(first(run.background(), c == null ? null : c.background(), p == null ? null : p.textBackground()))
            .withHighlight(first(run.highlight(), c == null ? null : c.highlight(), p == null ? null : p.highlight()))
            .withKerning(first(run.kerning(), c == null ? null : c.kerning(), p == null ? null : p.kerning()))
            .withCharacterSpacing(first(run.characterSpacing(), c == null ? null : c.characterSpacing(), p == null ? null : p.characterSpacing()))
            .withHorizontalScaling(first(run.horizontalScaling(), c == null ? null : c.horizontalScaling(), p == null ? null : p.horizontalScaling()))
            .withPosition(first(run.position(), c == null ? null : c.position(), p == null ? null : p.position()))
            .withFontFamily(first(run.fontFamily(), c == null ? null : fontName(c.fontFamily()), p == null ? null : fontName(p.fontFamily())))
            .withEastAsianFontFamily(run.eastAsianFontFamily())
            .withFontSize(first(run.fontSize(), c == null ? null : c.fontSize(), p == null ? null : p.fontSize()))
            .withBorder(first(run.border(), c == null ? null : c.border(), p == null ? null : p.textBorder()))
            .withColor(first(run.color(), c == null ? null : c.color(), p == null ? null : p.textColor()))
            .withCharacterStyleName(run.characterStyleName());
    }

    /** The underline of one level: an underline style wins over the shorthand, null means the level does not set it. */
    private static TextUnderlineStyle underline(TextUnderlineStyle style, Boolean shorthand) {
        return style != null ? style : shorthand == null ? null : shorthand ? TextUnderlineStyle.SINGLE : TextUnderlineStyle.NONE;
    }
}
