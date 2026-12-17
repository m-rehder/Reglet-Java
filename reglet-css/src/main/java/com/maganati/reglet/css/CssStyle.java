package com.maganati.reglet.css;

import com.maganati.reglet.Color;
import java.util.Collections;
import java.util.List;

/**
 * The computed style of a box (CSS 2.1): lengths in points except percentages and {@code auto}, which layout resolves against
 * the containing block. The first group is inherited, the second is not.
 */
final class CssStyle implements Cloneable {
    static final int UNDERLINE = 1;
    static final int OVERLINE = 2;
    static final int LINE_THROUGH = 4;

    // Inherited.
    String fontFamily = "serif";
    double fontSize = 12;
    int fontWeight = 400;
    boolean italic;
    Color color = Color.BLACK;

    /** A factor of the font size, or NaN for {@code normal} (the font's own line height). */
    double lineHeightFactor = Double.NaN;

    /** A line height in points; wins over the factor. */
    Double lineHeightPoints;
    CssTextAlign textAlign = CssTextAlign.LEFT;
    CssLength textIndent = CssLength.ZERO;
    String textTransform = "none";
    CssWhiteSpace whiteSpace = CssWhiteSpace.NORMAL;
    String listStyleType = "disc";
    boolean listStyleInside;
    double letterSpacing;
    double wordSpacing;
    boolean hidden;
    int orphans = 2;
    int widows = 2;

    /** The text decorations of this box and its ancestors as flags (propagated, not inherited, but drawn alike). */
    int decorations;
    boolean borderCollapse;

    /** The horizontal and vertical {@code border-spacing} of a table in points. */
    double borderSpacingX;
    double borderSpacingY;
    boolean emptyCellsHidden;
    boolean captionBottom;

    // Not inherited. Four sides are top, right, bottom, left.
    CssDisplay display = CssDisplay.INLINE;
    CssLength[] margin = {CssLength.ZERO, CssLength.ZERO, CssLength.ZERO, CssLength.ZERO};
    CssLength[] padding = {CssLength.ZERO, CssLength.ZERO, CssLength.ZERO, CssLength.ZERO};

    /** A null colour is the current colour until the cascade ends. */
    CssBorder[] border = {CssBorder.NONE, CssBorder.NONE, CssBorder.NONE, CssBorder.NONE};
    double borderRadius;
    Color background;
    CssLength width = CssLength.AUTO;
    CssLength height = CssLength.AUTO;

    /** auto (the initial value) is 0, except for a flex item, where it is its content's minimum. */
    CssLength minWidth = CssLength.AUTO;
    CssLength maxWidth = CssLength.NONE;

    /** auto (the initial value) is 0, except for a flex item in a column, where it is its content's height. */
    CssLength minHeight = CssLength.AUTO;
    CssLength maxHeight = CssLength.NONE;
    boolean borderBox;

    /** How far the baseline is raised (sub and super, a length or percentage of {@code vertical-align}). */
    double baselineShift;
    CssBreak breakBefore = CssBreak.AUTO;
    CssBreak breakAfter = CssBreak.AUTO;
    boolean avoidBreakInside;

    /** The keyword of {@code float}. */
    String floating = "none";
    String position = "static";

    /** The insets of a positioned box (auto unless given). */
    CssLength[] inset = {CssLength.AUTO, CssLength.AUTO, CssLength.AUTO, CssLength.AUTO};

    /** The {@code z-index} of a positioned box; null for auto. */
    Integer zIndex;

    /** none, left, right or both. */
    String clear = "none";

    /** The {@code page} of a box (CSS Paged Media 7.1): the name of the pages it goes on, lower case; null for auto. */
    String page;

    /** The {@code string-set} value of the box as written (CSS GCPM 1.1); null for none. Not inherited. */
    String stringSet;

    /** The keyword of {@code overflow}: anything but visible makes the box a block formatting context. */
    String overflow = "visible";

    /** {@code display: flow-root}: a block that is a block formatting context. */
    boolean flowRoot;

    /** {@code display: inline-table}: a table standing on the line like an inline-block. */
    boolean inlineTable;

    /** The keyword of {@code vertical-align}, for table cells (top, middle, bottom; the others stand at the top). */
    String verticalAlign = "baseline";
    boolean fixedTableLayout;

    /** {@code display: flex}, or {@code inline-flex} (with {@code INLINE_BLOCK}): its children are flex items. */
    boolean flexContainer;

    /** row, row-reverse, column or column-reverse. */
    String flexDirection = "row";

    /** nowrap, wrap or wrap-reverse. */
    String flexWrap = "nowrap";

    /**
     * flex-start, flex-end, start, end, left, right, center, space-between, space-around, space-evenly or normal (flex-start; the
     * columns of a grid stretch).
     */
    String justifyContent = "normal";

    /** stretch (normal), flex-start, flex-end, start, end, center or baseline. */
    String alignItems = "stretch";

    /**
     * How the lines of a wrapping flex container share its cross size: stretch (normal), flex-start, flex-end, start, end,
     * center, space-between, space-around or space-evenly.
     */
    String alignContent = "stretch";

    /** auto (the container's {@code alignItems}) or one of its values. */
    String alignSelf = "auto";
    double flexGrow;
    double flexShrink = 1;

    /** auto (the item's width or height, else its content), or a length or percentage of the container. */
    CssLength flexBasis = CssLength.AUTO;

    /** {@code flex-basis: content}: the item's content, whatever its width or height. */
    boolean flexBasisContent;
    int order;

    /** The gaps between rows and between columns of a flex or grid container (normal is 0). */
    CssLength rowGap = CssLength.ZERO;
    CssLength columnGap = CssLength.ZERO;

    /** {@code display: grid}, or {@code inline-grid} (with {@code INLINE_BLOCK}): its children are grid items. */
    boolean gridContainer;

    /** {@code grid-template-columns} and {@code grid-template-rows}; null for none. */
    CssTrackList gridColumns;
    CssTrackList gridRows;

    /** The names of {@code grid-template-areas}, row by row; null for none. */
    List<List<String>> gridAreas;

    /** The sizes of implicit tracks, taken in turn. */
    List<CssTrack> gridAutoColumns = List.of(CssTrack.AUTO);
    List<CssTrack> gridAutoRows = List.of(CssTrack.AUTO);

    /** {@code grid-auto-flow: column} and {@code dense}. */
    boolean gridFlowColumn;
    boolean gridDense;

    /** The lines of a grid item: row start, column start, row end, column end (the order of {@code grid-area}); replaced, not changed. */
    List<CssGridLine> gridLines = Collections.nCopies(4, CssGridLine.AUTO);

    /** How a grid's items stand in the width of their areas, with the values of {@code alignItems}. */
    String justifyItems = "stretch";

    /** auto (the container's {@code justifyItems}) or one of its values. */
    String justifySelf = "auto";

    boolean bold() {
        return fontWeight >= 600;
    }

    /** Taken out of the flow (absolute or fixed). */
    boolean outOfFlow() {
        return position.equals("absolute") || position.equals("fixed");
    }

    /** Offset after the layout (relative, and sticky as relative). */
    boolean relative() {
        return position.equals("relative") || position.equals("sticky");
    }

    /** Floats to the left or right (positioned boxes do not float). */
    boolean floats() {
        return (floating.equals("left") || floating.equals("right")) && !outOfFlow();
    }

    /** Lays out its content in a block formatting context of its own, which holds the floats inside it. */
    boolean ownContext() {
        return !overflow.equals("visible") || flowRoot || itemContainer();
    }

    /** A flex or grid container: its children are items, blocks whatever their display. */
    boolean itemContainer() {
        return flexContainer || gridContainer;
    }

    /** The style a child starts from: the inherited properties of this one, the others at their initial values. */
    CssStyle inherit() {
        var child = new CssStyle();
        child.fontFamily = fontFamily;
        child.fontSize = fontSize;
        child.fontWeight = fontWeight;
        child.italic = italic;
        child.color = color;
        child.lineHeightFactor = lineHeightFactor;
        child.lineHeightPoints = lineHeightPoints;
        child.textAlign = textAlign;
        child.textIndent = textIndent;
        child.textTransform = textTransform;
        child.whiteSpace = whiteSpace;
        child.listStyleType = listStyleType;
        child.listStyleInside = listStyleInside;
        child.letterSpacing = letterSpacing;
        child.wordSpacing = wordSpacing;
        child.hidden = hidden;
        child.orphans = orphans;
        child.widows = widows;
        child.decorations = decorations;
        child.borderCollapse = borderCollapse;
        child.borderSpacingX = borderSpacingX;
        child.borderSpacingY = borderSpacingY;
        child.emptyCellsHidden = emptyCellsHidden;
        child.captionBottom = captionBottom;
        return child;
    }

    /** An anonymous box's style in this one. */
    CssStyle anonymous(CssDisplay display) {
        var style = inherit();
        style.display = display;
        return style;
    }

    /** A copy of every property (a box split over a change of page width). */
    CssStyle copy() {
        try {
            var copy = (CssStyle) clone();
            copy.margin = margin.clone();
            copy.padding = padding.clone();
            copy.border = border.clone();
            copy.inset = inset.clone();
            return copy;
        } catch (CloneNotSupportedException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** The line height in points for this box's font, given the font's own line height factor for {@code normal}. */
    double lineHeight(double normalFactor) {
        return lineHeightPoints != null ? lineHeightPoints : fontSize * (Double.isNaN(lineHeightFactor) ? normalFactor : lineHeightFactor);
    }

    boolean preservesSpaces() {
        return whiteSpace == CssWhiteSpace.PRE || whiteSpace == CssWhiteSpace.PRE_WRAP;
    }

    boolean preservesNewlines() {
        return preservesSpaces() || whiteSpace == CssWhiteSpace.PRE_LINE;
    }

    boolean wraps() {
        return whiteSpace != CssWhiteSpace.PRE && whiteSpace != CssWhiteSpace.NO_WRAP;
    }
}
