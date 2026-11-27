package com.maganati.reglet.internal;

import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.TabStop;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Resolves the paragraph formatting of a paragraph that was read from a source package. The readers keep
 * the resolved style on the paragraph and store the formatting that came from the referenced named style
 * separately. When the named style is edited after reading, the change reaches the paragraph: every
 * property that still carries the inherited value follows the style, while direct formatting wins. The
 * writers compare the resolved style with its base and state only the direct formatting (ADR-0011).
 * Internal API.
 */
public final class ParagraphStyleResolver {
    private record Property<T>(Function<ParagraphStyle, T> get, BiFunction<ParagraphStyle, T, ParagraphStyle> with) {
        ParagraphStyle copy(ParagraphStyle target, ParagraphStyle from) {
            return with.apply(target, get.apply(from));
        }
    }

    /** The properties a style edit reaches, in the order of the C# original (the paragraph mark is not one). */
    private static final List<Property<?>> FOLLOWING = List.of(
        new Property<>(ParagraphStyle::alignment, ParagraphStyle::withAlignment),
        new Property<>(ParagraphStyle::spaceBefore, ParagraphStyle::withSpaceBefore),
        new Property<>(ParagraphStyle::spaceAfter, ParagraphStyle::withSpaceAfter),
        new Property<>(ParagraphStyle::leftIndent, ParagraphStyle::withLeftIndent),
        new Property<>(ParagraphStyle::rightIndent, ParagraphStyle::withRightIndent),
        new Property<>(ParagraphStyle::firstLineIndent, ParagraphStyle::withFirstLineIndent),
        new Property<>(ParagraphStyle::lineSpacing, ParagraphStyle::withLineSpacing),
        new Property<>(ParagraphStyle::borders, ParagraphStyle::withBorders),
        new Property<>(ParagraphStyle::background, ParagraphStyle::withBackground),
        new Property<>(ParagraphStyle::keepWithNext, ParagraphStyle::withKeepWithNext),
        new Property<>(ParagraphStyle::keepTogether, ParagraphStyle::withKeepTogether),
        new Property<>(ParagraphStyle::widowControl, ParagraphStyle::withWidowControl),
        new Property<>(ParagraphStyle::eastAsianLatinSpacing, ParagraphStyle::withEastAsianLatinSpacing),
        new Property<>(ParagraphStyle::eastAsianDigitSpacing, ParagraphStyle::withEastAsianDigitSpacing),
        new Property<>(ParagraphStyle::pageBreakBefore, ParagraphStyle::withPageBreakBefore),
        new Property<>(ParagraphStyle::tabStops, ParagraphStyle::withTabStops),
        new Property<>(ParagraphStyle::rightToLeft, ParagraphStyle::withRightToLeft),
        new Property<>(ParagraphStyle::bold, ParagraphStyle::withBold),
        new Property<>(ParagraphStyle::italic, ParagraphStyle::withItalic),
        new Property<>(ParagraphStyle::underline, ParagraphStyle::withUnderline),
        new Property<>(ParagraphStyle::underlineStyle, ParagraphStyle::withUnderlineStyle),
        new Property<>(ParagraphStyle::underlineColor, ParagraphStyle::withUnderlineColor),
        new Property<>(ParagraphStyle::strikethrough, ParagraphStyle::withStrikethrough),
        new Property<>(ParagraphStyle::baseline, ParagraphStyle::withBaseline),
        new Property<>(ParagraphStyle::allCaps, ParagraphStyle::withAllCaps),
        new Property<>(ParagraphStyle::smallCaps, ParagraphStyle::withSmallCaps),
        new Property<>(ParagraphStyle::effects, ParagraphStyle::withEffects),
        new Property<>(ParagraphStyle::hidden, ParagraphStyle::withHidden),
        new Property<>(ParagraphStyle::textColor, ParagraphStyle::withTextColor),
        new Property<>(ParagraphStyle::textBackground, ParagraphStyle::withTextBackground),
        new Property<>(ParagraphStyle::highlight, ParagraphStyle::withHighlight),
        new Property<>(ParagraphStyle::fontFamily, ParagraphStyle::withFontFamily),
        new Property<>(ParagraphStyle::fontSize, ParagraphStyle::withFontSize),
        new Property<>(ParagraphStyle::textBorder, ParagraphStyle::withTextBorder),
        new Property<>(ParagraphStyle::kerning, ParagraphStyle::withKerning),
        new Property<>(ParagraphStyle::characterSpacing, ParagraphStyle::withCharacterSpacing),
        new Property<>(ParagraphStyle::horizontalScaling, ParagraphStyle::withHorizontalScaling),
        new Property<>(ParagraphStyle::position, ParagraphStyle::withPosition));

    /** The tri-state layout properties whose null means "inherits the current base". */
    private static final List<Property<?>> INHERITING = List.of(
        new Property<>(ParagraphStyle::alignment, ParagraphStyle::withAlignment),
        new Property<>(ParagraphStyle::spaceBefore, ParagraphStyle::withSpaceBefore),
        new Property<>(ParagraphStyle::spaceAfter, ParagraphStyle::withSpaceAfter),
        new Property<>(ParagraphStyle::borders, ParagraphStyle::withBorders),
        new Property<>(ParagraphStyle::rightToLeft, ParagraphStyle::withRightToLeft),
        new Property<>(ParagraphStyle::tabStops, ParagraphStyle::withTabStops),
        new Property<>(ParagraphStyle::leftIndent, ParagraphStyle::withLeftIndent),
        new Property<>(ParagraphStyle::rightIndent, ParagraphStyle::withRightIndent),
        new Property<>(ParagraphStyle::firstLineIndent, ParagraphStyle::withFirstLineIndent),
        new Property<>(ParagraphStyle::keepWithNext, ParagraphStyle::withKeepWithNext),
        new Property<>(ParagraphStyle::keepTogether, ParagraphStyle::withKeepTogether),
        new Property<>(ParagraphStyle::pageBreakBefore, ParagraphStyle::withPageBreakBefore),
        new Property<>(ParagraphStyle::widowControl, ParagraphStyle::withWidowControl),
        new Property<>(ParagraphStyle::eastAsianLatinSpacing, ParagraphStyle::withEastAsianLatinSpacing),
        new Property<>(ParagraphStyle::eastAsianDigitSpacing, ParagraphStyle::withEastAsianDigitSpacing));

    /**
     * The result of {@link #tryResolve}.
     *
     * @param effective the effective paragraph style after a possible edit of the named style
     * @param inheritedBase the current base the paragraph inherits; the writers state a property only when the
     *     effective style differs from it
     */
    public record Resolution(ParagraphStyle effective, ParagraphStyle inheritedBase) {}

    private ParagraphStyleResolver() {}

    /**
     * Computes the effective paragraph style after a possible edit of the named style, or null when the
     * paragraph does not reference a preserved named style.
     *
     * @param sourceBase the formatting the paragraph inherited from its named style when it was read, or null
     */
    public static Resolution tryResolve(ParagraphStyle paragraph, ParagraphStyle sourceBase, List<ParagraphStyle> styles,
        List<ParagraphStyle> sourceStyles) {
        String name = paragraph.styleName();
        if (sourceBase == null || name == null || name.isEmpty()) {
            return null;
        }
        ParagraphStyle current = find(styles, name);
        ParagraphStyle source = find(sourceStyles, name);
        if (current == null || source == null) {
            return null;
        }
        ParagraphStyle inheritedBase = apply(sourceBase, sourceBase, source, current);
        ParagraphStyle effective = apply(paragraph, sourceBase, source, current);
        // The break flags are tri-state: null means "inherits", so the effective value is the current inherited one.
        ParagraphStyle result = effective;
        for (Property<?> property : INHERITING) {
            if (property.get().apply(paragraph) == null) {
                result = property.copy(result, inheritedBase);
            }
        }
        return new Resolution(result, inheritedBase);
    }

    /** Whether the paragraph carries direct formatting beyond its named style (every property but the names). */
    public static boolean hasDirectFormatting(ParagraphStyle style, ParagraphStyle inheritedBase) {
        return !style.withStyleName(null).withLinkedStyleName(null).equals(inheritedBase.withStyleName(null).withLinkedStyleName(null));
    }

    /**
     * Applies the document paragraph defaults to a style built from the model. A property that is still
     * at the built-in default inherits the configured document default.
     */
    public static ParagraphStyle applyDefaults(ParagraphStyle style, ParagraphStyle defaults) {
        if (defaults.equals(ParagraphStyle.DEFAULT)) {
            return style;
        }
        ParagraphStyle result = style;
        if (style.alignment() == null && defaults.alignment() != null) {
            result = result.withAlignment(defaults.alignment());
        }
        if (style.spaceBefore() == null && defaults.spaceBefore() != null) {
            result = result.withSpaceBefore(defaults.spaceBefore());
        }
        if (style.spaceAfter() == null && defaults.spaceAfter() != null) {
            result = result.withSpaceAfter(defaults.spaceAfter());
        }
        if (style.leftIndent() == null && defaults.leftIndent() != null) {
            result = result.withLeftIndent(defaults.leftIndent());
        }
        if (style.rightIndent() == null && defaults.rightIndent() != null) {
            result = result.withRightIndent(defaults.rightIndent());
        }
        if (style.firstLineIndent() == null && defaults.firstLineIndent() != null) {
            result = result.withFirstLineIndent(defaults.firstLineIndent());
        }
        if (style.lineSpacing() == null) {
            result = result.withLineSpacing(defaults.lineSpacing());
        }
        if (style.borders() == null) {
            result = result.withBorders(defaults.borders());
        }
        if (style.background() == null) {
            result = result.withBackground(defaults.background());
        }
        if (style.keepWithNext() == null && defaults.keepWithNext() != null) {
            result = result.withKeepWithNext(defaults.keepWithNext());
        }
        if (style.keepTogether() == null && defaults.keepTogether() != null) {
            result = result.withKeepTogether(defaults.keepTogether());
        }
        if (style.widowControl() == null && defaults.widowControl() != null) {
            result = result.withWidowControl(defaults.widowControl());
        }
        if (style.eastAsianLatinSpacing() == null && defaults.eastAsianLatinSpacing() != null) {
            result = result.withEastAsianLatinSpacing(defaults.eastAsianLatinSpacing());
        }
        if (style.eastAsianDigitSpacing() == null && defaults.eastAsianDigitSpacing() != null) {
            result = result.withEastAsianDigitSpacing(defaults.eastAsianDigitSpacing());
        }
        if (style.pageBreakBefore() == null && defaults.pageBreakBefore() != null) {
            result = result.withPageBreakBefore(defaults.pageBreakBefore());
        }
        if (style.tabStops() == null) {
            result = result.withTabStops(defaults.tabStops());
        }
        if (style.rightToLeft() == null && defaults.rightToLeft() != null) {
            result = result.withRightToLeft(defaults.rightToLeft());
        }
        return result;
    }

    private static ParagraphStyle find(List<ParagraphStyle> styles, String name) {
        if (styles == null) {
            return null;
        }
        for (ParagraphStyle style : styles) {
            if (name.equals(style.styleName())) {
                return style;
            }
        }
        return null;
    }

    /**
     * Applies the difference between the old and the edited style definition to the paragraph: a property
     * that still has the inherited value follows the edit, a different one is direct formatting and stays.
     */
    private static ParagraphStyle apply(ParagraphStyle paragraph, ParagraphStyle sourceBase, ParagraphStyle source, ParagraphStyle current) {
        ParagraphStyle result = paragraph;
        for (Property<?> property : FOLLOWING) {
            Function<ParagraphStyle, ?> get = property.get();
            if (Objects.equals(get.apply(paragraph), get.apply(sourceBase)) && !Objects.equals(get.apply(current), get.apply(source))) {
                result = property.copy(result, current);
            }
        }
        return result;
    }

    /** Whether two tab-stop lists are equal in content. */
    public static boolean sameTabStops(List<TabStop> left, List<TabStop> right) {
        return Objects.equals(left, right);
    }
}
