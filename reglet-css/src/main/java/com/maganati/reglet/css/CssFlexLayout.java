package com.maganati.reglet.css;

import com.maganati.reglet.internal.NetMath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;
import java.util.stream.IntStream;

/**
 * Flex containers: lines of items along a row or a column, sized by css-flexbox-1, 9. The items are laid out as inline-blocks are
 * (their own context, painted above the flow); their sizes come from the measurement of floats and inline-blocks, once per box
 * and width. Pages: a line moves whole when it fits on the next page, else breaks inside its items, as it does at a forced
 * break; a column item breaks as a block. Shortcut: several columns side by side move together, they do not break.
 */
final class CssFlexLayout {
    // Each round of resolving the flexible lengths freezes at least one item; past this many the rest keep their sizes.
    private static final int MAX_ROUNDS = 1000;

    // Items laid out once to see how far they grow across page breaks, nested. With the cache below a chain of nested containers
    // tries each item once at any depth; where the place of an item differs between the trial and the final layout, each level can
    // double the trials of the one below. So only this many repeated trials are made deeper than the first three levels; after that
    // an item keeps its measured height.
    private static final int MAX_PROBE_DEPTH = 3;
    private static final int MAX_DEEP_PROBES = 1000;

    private final CssLayout layout;

    // The baseline of the first item of the container being laid out, from its first line.
    private Double containerBaseline;

    // The height layoutOwnBox gives the flex container it lays out next (a stretched or flexed item), null without one, and the
    // part of it its content takes by moving down at page breaks.
    private Double definite;
    private double growth;
    private int probes;
    private int deepProbes;
    private final Set<CssBlock> tried = new HashSet<>();

    // Heights found by trial layouts, by box and place: in a chain of nested containers the outer trial and the final layout put an
    // inner item at the same place. The place decides the pages, so the height is the same each time.
    private final Map<ProbeKey, Double> probed = new HashMap<>();
    private final Map<CssBlock, Breaks> breaks = new HashMap<>();

    /** The forced page breaks of a box: before it, between its parts, and after it. */
    record Breaks(boolean before, boolean inside, boolean after) {}

    private record ProbeKey(CssBlock box, double y, double width, CssEdges edges, Double fixedHeight) {}

    /** A container's height: definite (else null), or a range its content's height is held in. */
    record Range(Double definite, double min, double max) {
        double clamp(double size) {
            return Math.clamp(size, min, Math.max(min, max));
        }
    }

    /**
     * Where an item goes: its margin box's left and top, its content width, the width its percentages are of, its margins and
     * borders, and a height it is held to (or null).
     */
    record Placement(CssFlexItem item, double x, double y, double contentWidth, double containingWidth, CssEdges edges, Double fixedHeight) {}

    /** The space before the first item, between items and in each auto margin along the main axis. */
    private record Justified(double lead, double between, double share) {}

    /** The margins of an item at the start and the end of the cross axis. */
    record CrossMargins(double start, double end) {}

    CssFlexLayout(CssLayout layout) {
        this.layout = layout;
    }

    /** Sets the height of the container laid out next, and how much of it page breaks take. */
    void give(Double height, double part) {
        definite = height;
        growth = part;
    }

    /** The content of a flex or grid container: its items in their places; out-of-flow children stand where the container starts. */
    void items(CssBlock box, double contentLeft, double contentWidth) {
        // Taken before anything else is laid out, so that only this container gets it.
        var stretchedTo = definite;
        var part = growth;
        give(null, 0);
        layout.resolve();
        var style = box.style;
        var top = layout.y;
        var items = new ArrayList<CssFlexItem>();
        for (var child : box.children) {
            if (child.outsideFlex()) {
                layout.block(child, contentLeft, contentWidth);
                layout.y = top;
                continue;
            }

            items.add(new CssFlexItem(child, CssEdges.of(child.style, contentWidth), items.size(), child.style.alignSelf.equals("auto") ? style.alignItems : child.style.alignSelf));
        }

        // order moves the boxes (a stable sort keeps the document order among equals), not the reading order.
        items.sort(Comparator.comparingInt(item -> item.style.order));

        // shortcut: vertical padding in percent is taken of the content width, not of the containing block's.
        var vertical = style.border[0].used() + style.border[2].used() + style.padding[0].resolve(contentWidth) + style.padding[2].resolve(contentWidth);
        var adjust = style.borderBox ? vertical : 0;
        var given = stretchedTo != null ? stretchedTo : contentHeight(style.height, adjust);
        var min = contentHeight(style.minHeight, adjust);
        var max = contentHeight(style.maxHeight, adjust);
        var range = given != null ? new Range(given, given, given) : new Range(null, min == null ? 0 : min, max == null ? Double.POSITIVE_INFINITY : max);
        var outerFirst = layout.firstBaseline;

        // A container inside an item records its own baseline and gives the outer one back.
        var outerBaseline = containerBaseline;
        containerBaseline = null;
        layout.y = top + (style.gridContainer ? new CssGridLayout(layout, this, box, contentLeft, contentWidth, top, range).layOut(range, part)
            : style.flexDirection.startsWith("row")
            ? new Row(items, style, contentLeft, contentWidth, top, range, part).layOut()
            : column(items, style, contentLeft, contentWidth, top, range, part));

        // The container's baseline is its first item's (css-flexbox-1, 8.5), for an inline-flex box on its line.
        if (containerBaseline != null) {
            layout.firstBaseline = outerFirst != null ? outerFirst : containerBaseline;
            layout.lastBaseline = containerBaseline;
        }

        containerBaseline = outerBaseline;
    }

    private static Double contentHeight(CssLength length, double adjust) {
        return length.isPoints() ? (Double) Math.max(0, length.value() - adjust) : null;
    }

    private static double sum(List<CssFlexItem> items, ToDoubleFunction<CssFlexItem> value) {
        var sum = 0.0;
        for (var item : items) {
            sum += value.applyAsDouble(item);
        }

        return sum;
    }

    static double sum(double[] values) {
        var sum = 0.0;
        for (var value : values) {
            sum += value;
        }

        return sum;
    }

    private static double gaps(double gap, List<?> items) {
        return gap * Math.max(0, items.size() - 1);
    }

    /** Lays an item out at its place to see how high it grows across page breaks, and undoes the layout; null past the limit of trials. */
    Double probe(CssBlock box, double x, double y, double contentWidth, double containingWidth, CssEdges edges, Double fixedHeight) {
        var key = new ProbeKey(box, NetMath.round(y, 3), NetMath.round(contentWidth, 3), edges, fixedHeight);
        var known = probed.get(key);
        if (known != null) {
            return known;
        }

        if (!tried.add(box) && probes >= MAX_PROBE_DEPTH && ++deepProbes > MAX_DEEP_PROBES) {
            return null;
        }

        probes++;
        var start = layout.save();
        var height = layout.layoutOwnBox(box, x, y, contentWidth, containingWidth, edges, 1, fixedHeight, true, 0);
        layout.restore(start);
        probes--;
        probed.put(key, height);
        return height;
    }

    /** The justify-content keyword along the flex direction: start, end, left and right are physical (css-align-3, 6.1). */
    private static String justification(String keyword, boolean row, boolean reverse) {
        var start = reverse ? "flex-end" : "flex-start";
        var end = reverse ? "flex-start" : "flex-end";
        return switch (keyword) {
            case "start", "left" -> start;
            case "end" -> end;
            case "right" -> row ? end : start;
            default -> keyword;
        };
    }

    /**
     * Records the first item's baseline: its first line's, or for an item without a line (a picture, an empty box) its bottom
     * border edge (css-flexbox-1, 8.5, css-align-3, 9.1).
     */
    void baseline(CssFlexItem item, double marginBoxTop, double marginTop, double contentWidth, double contentHeight) {
        if (containerBaseline == null) {
            containerBaseline = marginBoxTop + marginTop + item.edges.top() + firstBaseline(item, contentWidth, contentHeight);
        }
    }

    private double firstBaseline(CssFlexItem item, double contentWidth, double contentHeight) {
        var first = item.box.image == null ? layout.measureContent(item.box, contentWidth).first() : null;
        return first != null ? first : contentHeight + item.edges.bottom();
    }

    /**
     * Items side by side, on one line or wrapped onto several (css-flexbox-1, 9.3). The places are found in the order the items
     * show; the items are laid out in the order of the document, so that the text of the page keeps it.
     */
    private final class Row {
        private final List<CssFlexItem> items;
        private final CssStyle style;
        private final double left;
        private final double width;
        private final double top;
        private final Range height;
        private final double part;
        private final double gap;
        private final boolean reverse;
        private final boolean wrapReverse;

        // The line being placed.
        private List<CssFlexItem> line;
        private double lineTop;
        private double ascent;
        private double descent;
        private Justified justified;
        private boolean breaking;
        private boolean firstLine = true;

        Row(List<CssFlexItem> items, CssStyle style, double left, double width, double top, Range height, double part) {
            this.items = items;
            this.style = style;
            this.left = left;
            this.width = width;
            this.top = top;
            this.height = height;
            this.part = part;
            gap = style.columnGap.resolve(width);
            reverse = style.flexDirection.endsWith("-reverse");
            wrapReverse = style.flexWrap.equals("wrap-reverse");
        }

        /** The flex base sizes and limits of the items. */
        private void size() {
            for (var item : items) {
                var itemStyle = item.style;
                var edges = item.edges;
                var adjust = itemStyle.borderBox ? edges.horizontal() : 0;
                item.extra = edges.horizontal() + edges.margins();
                var content = layout.sizing.intrinsic(item.box);
                if (item.box.image != null) {
                    var size = CssImageSize.resolve(item.box.image, itemStyle, width, layout.pageHeight(layout.page(top))).width();
                    content = new CssWidths(size, size);
                }

                var basis = content.max();
                if (!itemStyle.flexBasisContent && !itemStyle.flexBasis.isAuto()) {
                    basis = itemStyle.flexBasis.resolve(width) - adjust;
                } else if (!itemStyle.flexBasisContent && !itemStyle.width.isAuto()) {
                    basis = itemStyle.width.resolve(width) - adjust;
                }

                item.base = Math.max(0, basis);
                item.max = itemStyle.maxWidth.isNone() ? Double.POSITIVE_INFINITY : Math.max(0, itemStyle.maxWidth.resolve(width) - adjust);
                if (!itemStyle.minWidth.isAuto()) {
                    item.min = Math.max(0, itemStyle.minWidth.resolve(width) - adjust);
                } else if (itemStyle.overflow.equals("visible")) {
                    var least = itemStyle.width.isAuto() ? content.min() : Math.min(content.min(), Math.max(0, itemStyle.width.resolve(width) - adjust));
                    item.min = Math.min(least, item.max);
                }
            }
        }

        /** Returns the height the lines take (with the moves to later pages). */
        double layOut() {
            size();

            // Each line: its items grown or shrunk into the width, measured at their widths; as high as its highest item, or as its
            // baseline-aligned items above and below their shared baseline.
            var wrap = !style.flexWrap.equals("nowrap");
            var lines = wrap ? lines(items, width, gap) : List.of(items);
            var count = lines.size();
            var sizes = new double[count];
            var ascents = new double[count];
            var descents = new double[count];
            for (var index = 0; index < count; index++) {
                var members = lines.get(index);
                resolveFlexible(members, width - gaps(gap, members));
                var highest = 0.0;
                for (var item : members) {
                    measure(item, width);
                    if (item.ascent != null) {
                        ascents[index] = Math.max(ascents[index], item.ascent);
                        descents[index] = Math.max(descents[index], item.natural - item.ascent);
                    } else {
                        highest = Math.max(highest, item.natural);
                    }
                }

                sizes[index] = Math.max(highest, ascents[index] + descents[index]);
            }

            // The lines in the container's height: a single line fills it, several share it by align-content.
            var lineGap = wrap ? rowGap(style, height, width) : 0;
            var natural = sum(sizes) + gaps(lineGap, lines);
            var total = height.definite != null ? height.definite : height.clamp(natural);
            var positions = new double[] {0};
            if (wrap) {
                positions = placeLines(sizes, total - Math.min(part, Math.max(0, total - natural)), lineGap, style.alignContent, wrapReverse);
            } else {
                sizes[0] = total;
            }

            // Top down: a line that crosses a page break moves to the next page whole when it fits there, else it breaks inside its
            // items as a table row breaks inside its cells; either pushes the lines below it.
            var placements = new ArrayList<Placement>();
            var shift = 0.0;
            var grown = 0.0;
            List<CssFlexItem> previous = null;
            var starts = positions;
            for (var index : IntStream.range(0, count).boxed().sorted(Comparator.comparingDouble(index -> starts[index])).toList()) {
                line = lines.get(index);
                ascent = ascents[index];
                descent = descents[index];
                var size = sizes[index];
                lineTop = top + positions[index] + shift;

                // break-before and break-after of the items are the line's (css-flexbox-1, 10).
                if (layout.forcedBreaks() && previous != null && !layout.atPageStart(lineTop)
                    && (line.stream().anyMatch(item -> breaks(item.box).before) || previous.stream().anyMatch(item -> breaks(item.box).after))) {
                    shift += nextPage();
                }

                // A line with a forced break inside an item breaks there: it does not move as a whole, unless an item that does not
                // break would cross the page end.
                var forced = layout.forcedBreaks() && line.stream().anyMatch(item -> breaks(item.box).inside);
                var whole = !forced || line.stream().anyMatch(item -> (item.box.image != null || (item.style.avoidBreakInside && !breaks(item.box).inside))
                    && layout.page(lineTop) != layout.endPage(lineTop + item.natural));
                if (whole && layout.moves(size, lineTop)) {
                    shift += nextPage();
                }

                justified = justify(justification(style.justifyContent, true, reverse), line, width - sum(line, item -> item.target + item.extra) - gaps(gap, line), 3, 1);

                // A line still crossing a page break is laid out once to see how far its items grow on the pages (lines moved down
                // inside them); it grows to the tallest, its items stand at its top or stretch to it. A definite height or a
                // max-height holds the growth (max is the definite height when there is one).
                var crosses = layout.page(lineTop) != layout.endPage(lineTop + size);
                breaking = forced || crosses;
                var baselineBefore = containerBaseline;
                var placed = place(size);
                if (breaking && layout.measuring == 0) {
                    var tallest = size;
                    for (var place : placed) {
                        var item = place.item;
                        var height = probe(item.box, place.x, place.y, place.contentWidth, width, place.edges, item.clamped ? place.fixedHeight : null);
                        if (height != null) {
                            tallest = Math.max(tallest, height);
                            item.growth = Math.max(0, height - item.natural - (place.edges.marginTop() - item.edges.marginTop()) - (place.edges.marginBottom() - item.edges.marginBottom()));
                        }
                    }

                    tallest = Math.min(tallest, size + Math.max(0, height.max - total - grown));
                    if (tallest > size + CssLayout.EPSILON) {
                        shift = shift + tallest - size;
                        grown = grown + tallest - size;
                        containerBaseline = baselineBefore;
                        placed = place(tallest);
                    } else if (!crosses && line.stream().allMatch(item -> item.growth <= CssLayout.EPSILON)) {
                        // Its breaks fell at a page start: an ordinary line, aligned as one.
                        breaking = false;
                        line.forEach(item -> item.unbroken = true);
                        containerBaseline = baselineBefore;
                        placed = place(size);
                    }
                }

                placements.addAll(placed);
                firstLine = false;
                previous = line;
            }

            layout.use(layout.endPage(top + total + shift));
            layOutItems(placements, true);
            return total + shift;
        }

        /** Moves the line to the next page; returns how far. */
        private double nextPage() {
            var next = layout.nextPageStart(lineTop);
            var moved = next - lineTop;
            lineTop = next;
            return moved;
        }

        /** The places of the line's items in a line of the given height. */
        private List<Placement> place(double size) {
            // The baseline-aligned items stand flush with the line's cross start: its bottom with wrap-reverse.
            var baseline = ascent + (wrapReverse ? size - ascent - descent : 0);
            if (firstLine && containerBaseline == null && line.stream().anyMatch(item -> item.ascent != null)) {
                // The container's baseline is the one its first line's items share (css-flexbox-1, 8.5).
                containerBaseline = lineTop + ascent + (wrapReverse ? size - ascent - descent : 0);
            }

            var placed = new ArrayList<Placement>();
            var offset = justified.lead;
            for (var item : line) {
                var itemStyle = item.style;
                var edges = item.edges;
                var autoTop = itemStyle.margin[0].isAuto();
                var autoBottom = itemStyle.margin[2].isAuto();
                var stretched = item.align.equals("stretch") && itemStyle.height.isAuto() && !autoTop && !autoBottom;
                if (stretched) {
                    stretch(item, size - edges.vertical() - edges.marginTop() - edges.marginBottom());
                }

                var margins = item.ascent != null
                    ? new CrossMargins(edges.marginTop() + baseline - item.ascent, size - item.cross - edges.vertical() - edges.marginTop() - baseline + item.ascent)
                    : breaking ? new CrossMargins(edges.marginTop(), edges.marginBottom())
                    : crossMargins(crossAlign(item.align, wrapReverse), autoTop, autoBottom, edges.marginTop(), edges.marginBottom(),
                        size - item.cross - edges.vertical() - edges.marginTop() - edges.marginBottom());
                var marginLeft = edges.marginLeft() + (itemStyle.margin[3].isAuto() ? justified.share : 0);
                var marginRight = edges.marginRight() + (itemStyle.margin[1].isAuto() ? justified.share : 0);
                var outer = item.target + edges.horizontal() + marginLeft + marginRight;
                if (firstLine) {
                    baseline(item, lineTop, margins.start, item.target, item.cross);
                }

                placed.add(new Placement(item, reverse ? left + width - offset - outer : left + offset, lineTop, item.target, width,
                    edges.withMargins(margins.start, marginRight, margins.end, marginLeft), stretched || item.clamped ? (Double) item.cross : null));
                offset += outer + gap + justified.between;
            }

            return placed;
        }
    }

    /**
     * The height of an item at its width: its content's within its limits, its margin box's, and for an item aligned by its baseline
     * where that lies.
     */
    void measure(CssFlexItem item, double containingWidth) {
        var style = item.style;
        var edges = item.edges;
        item.cross = layout.contentHeight(item.box, item.target, containingWidth, edges);
        item.clamped = false;
        if (style.maxHeight.isPoints()) {
            var most = style.maxHeight.value() - (style.borderBox ? edges.vertical() : 0);
            if (item.cross > most) {
                // max-height holds the item, and with it the line (the content overflows or is clipped).
                item.cross = Math.max(0, most);
                item.clamped = true;
            }
        }

        item.natural = item.cross + edges.vertical() + edges.marginTop() + edges.marginBottom();

        // Its first line's baseline, or its bottom border edge without a line (css-align-3, 9.1).
        item.ascent = item.align.equals("baseline") && !style.margin[0].isAuto() && !style.margin[2].isAuto()
            ? (Double) (edges.marginTop() + edges.top() + firstBaseline(item, item.target, item.cross)) : null;
    }

    /** A length along a column in points: a percentage only of a definite height; else null. */
    private static Double along(CssLength length, Range height, double adjust) {
        return length.isPoints() ? (Double) (length.value() - adjust)
            : length.isPercent() && height.definite != null ? (Double) (length.resolve(height.definite) - adjust) : null;
    }

    /**
     * Items one below the other, in one column or wrapped into several where the height ends (css-flexbox-1, 9.3); returns the height
     * the column takes (with the moves to later pages).
     */
    private double column(List<CssFlexItem> items, CssStyle style, double left, double width, double top, Range height, double part) {
        if (items.isEmpty()) {
            return height.definite != null ? height.definite : height.min;
        }

        var gap = rowGap(style, height, width);
        var wrap = !style.flexWrap.equals("nowrap");
        for (var item : items) {
            sizeInColumn(item, width, top, height, wrap);
        }

        // Columns wrap where the height, or else the max-height, ends; an indefinite height is the longest column's, within the
        // container's min-height and max-height (css-flexbox-1, 9.2).
        var lines = wrap ? lines(items, height.definite != null ? height.definite : Math.max(height.min, height.max), gap) : List.of(items);
        var longest = Double.NEGATIVE_INFINITY;
        for (var line : lines) {
            longest = Math.max(longest, sum(line, item -> item.clamp(item.base) + item.extra) + gaps(gap, line));
        }

        var main = height.definite != null ? height.definite : height.clamp(longest);

        // The columns across the width: a single one fills it, several share it by align-content.
        // What the content takes at page breaks is not free space: the items share out the rest, and are pushed into it below.
        var pushed = wrap ? 0 : Math.min(part, Math.max(0, main - sum(items, item -> item.clamp(item.base) + item.extra) - gaps(gap, items)));
        var sizes = new double[lines.size()];
        for (var index = 0; index < sizes.length; index++) {
            var line = lines.get(index);
            resolveFlexible(line, main - pushed - gaps(gap, line));
            sizes[index] = line.stream().mapToDouble(item -> item.cross + item.edges.horizontal() + item.edges.margins()).max().orElse(0);
        }

        var wrapReverse = style.flexWrap.equals("wrap-reverse");
        var reverse = style.flexDirection.endsWith("-reverse");
        var positions = new double[] {0};
        if (wrap) {
            positions = placeLines(sizes, width, style.columnGap.resolve(width), style.alignContent, wrapReverse);
        } else {
            sizes[0] = width;
        }

        var placements = new ArrayList<Placement>();
        for (var index = 0; index < sizes.length; index++) {
            var line = lines.get(index);
            var lineLeft = left + positions[index];
            var justified = justify(justification(style.justifyContent, false, reverse), line, main - pushed - sum(line, item -> item.target + item.extra) - gaps(gap, line), 0, 2);
            var offset = justified.lead;
            for (var item : line) {
                var margin = item.style.margin;
                var edges = item.edges;
                if (wrap && item.box.image == null && canStretchAcross(item)) {
                    item.cross = stretchWidth(item, sizes[index], width);
                }

                var marginTop = edges.marginTop() + (margin[0].isAuto() ? justified.share : 0);
                var marginBottom = edges.marginBottom() + (margin[2].isAuto() ? justified.share : 0);
                var outer = item.target + edges.vertical() + marginTop + marginBottom;
                var across = crossMargins(crossAlign(item.align, wrapReverse), margin[3].isAuto(), margin[1].isAuto(), edges.marginLeft(), edges.marginRight(),
                    sizes[index] - item.cross - edges.horizontal() - edges.margins());
                placements.add(new Placement(item, lineLeft, reverse ? top + main - pushed - offset - outer : top + offset, item.cross, width,
                    edges.withMargins(marginTop, across.end, marginBottom, across.start), item.target));
                offset += outer + gap + justified.between;
            }
        }

        var shift = 0.0;
        if (wrap) {
            // Several columns side by side move to the next page together when they fit there (shortcut: breaking them is left).
            if (layout.moves(main, top)) {
                shift = layout.nextPageStart(top) - top;
                for (var index = 0; index < placements.size(); index++) {
                    var place = placements.get(index);
                    placements.set(index, new Placement(place.item, place.x, place.y + shift, place.contentWidth, width, place.edges, place.fixedHeight));
                }
            }
        } else {
            shift = breakColumn(placements, width, gap, top + main, pushed);
        }

        for (var place : placements) {
            if (place.item == items.get(0)) {
                baseline(place.item, place.y, place.edges.marginTop(), place.item.cross, place.item.target);
            }
        }

        layout.use(layout.endPage(top + main + shift));
        layOutItems(placements, !wrap);
        return main + shift;
    }

    /** The sizes of an item of a column along and across it. */
    private void sizeInColumn(CssFlexItem item, double width, double top, Range height, boolean wrap) {
        var style = item.style;
        var edges = item.edges;
        var adjust = style.borderBox ? edges.vertical() : 0;
        item.extra = edges.vertical() + edges.marginTop() + edges.marginBottom();
        double content;

        // The cross size first: a single column's width when stretched, else shrink-to-fit (several columns are as wide as their
        // widest item, and stretch them after).
        if (item.box.image != null) {
            var size = CssImageSize.resolve(item.box.image, style, width, layout.pageHeight(layout.page(top)));
            item.cross = size.width();
            content = size.height();
        } else {
            item.cross = !wrap && canStretchAcross(item) ? stretchWidth(item, width, width) : layout.shrinkWidth(item.box, width, edges);
            content = layout.measureContent(item.box, item.cross).height();
        }

        var given = along(style.height, height, adjust);
        var basis = style.flexBasisContent ? null : along(style.flexBasis, height, adjust);
        if (basis == null && !style.flexBasisContent) {
            basis = given;
        }

        item.base = Math.max(0, basis != null ? basis : content);
        var most = along(style.maxHeight, height, adjust);
        item.max = most != null ? Math.max(0, most) : Double.POSITIVE_INFINITY;
        var least = along(style.minHeight, height, adjust);
        if (least != null) {
            item.min = Math.max(0, least);
        } else if (style.minHeight.isAuto() && style.overflow.equals("visible")) {
            item.min = Math.min(given != null ? Math.min(content, Math.max(0, given)) : content, item.max);
        }
    }

    /**
     * The pages of a single column, which breaks between its items and inside them as blocks do: top down, an item crossing a page
     * break that is a picture or avoids breaks inside moves to the next page when it fits there; any other grows by what its content
     * moves down on the pages, and pushes what is below it. The free space after an item (justify-content, auto margins, the end of a
     * definite height) takes up the push first, so a footer held at the bottom of a stretched card stays there. Returns how much
     * longer the column gets.
     */
    private double breakColumn(List<Placement> placements, double width, double gap, double columnEnd, double pushed) {
        var shift = 0.0;
        var end = 0.0;
        placements.sort(Comparator.comparingDouble(Placement::y));
        for (var index = 0; index < placements.size(); index++) {
            var place = placements.get(index);
            var item = place.item;
            var edges = place.edges;
            var autoTop = edges.marginTop() - item.edges.marginTop();
            if (index > 0) {
                shift -= Math.clamp(shift - pushed, 0.0, Math.max(0, place.y + autoTop - end - gap));
            }

            end = place.y + autoTop + item.edges.marginTop() + item.target + edges.vertical() + item.edges.marginBottom();
            var y = place.y + shift;
            if (layout.forcedBreaks() && index > 0 && !layout.atPageStart(y) && (breaks(item.box).before || breaks(placements.get(index - 1).item.box).after)) {
                shift += layout.nextPageStart(y) - y;
                y = layout.nextPageStart(y);
            }

            var fixedHeight = place.fixedHeight;
            var outer = item.target + edges.vertical() + edges.marginTop() + edges.marginBottom();
            var forced = layout.forcedBreaks() && breaks(item.box).inside;
            if (!forced && (item.box.image != null || item.style.avoidBreakInside) && layout.moves(outer, y)) {
                shift += layout.nextPageStart(y) - y;
                y = layout.nextPageStart(y);
            } else if ((forced || layout.page(y) != layout.endPage(y + outer)) && item.box.image == null && layout.measuring == 0) {
                // An item held below its content (max-height, shrunk) keeps its height; any other grows by what its content takes
                // beyond its height across the breaks.
                var content = layout.contentHeight(item.box, place.contentWidth, width, item.edges);
                var height = item.target >= content - CssLayout.EPSILON ? probe(item.box, place.x, y, place.contentWidth, width, edges, null) : null;
                if (height != null) {
                    var more = height - outer;
                    item.growth = Math.max(0, more + item.target - content);
                    if (more > CssLayout.EPSILON) {
                        shift += more;
                        fixedHeight += more;
                    }
                }
            }

            placements.set(index, new Placement(item, place.x, y, place.contentWidth, width, edges, fixedHeight));
        }

        // What is still pushed past the column's end makes it longer.
        return Math.max(0, shift - (columnEnd - end));
    }

    /** Lays the placed items out in the order of the document (tagged PDF and text order follow it, not {@code order}). */
    void layOutItems(List<Placement> placements, boolean breaks) {
        if (layout.measuring > 0) {
            return;
        }

        placements.sort(Comparator.comparingInt(place -> place.item.index));
        for (var place : placements) {
            layout.layoutOwnBox(place.item.box, place.x, place.y, place.contentWidth, place.containingWidth, place.edges, 1, place.fixedHeight, breaks && !place.item.unbroken,
                place.item.growth);
        }
    }

    /**
     * The forced page breaks of a box. A flex container takes over the breaks before its first line and after its last
     * (css-flexbox-1, 10), a block those after its last child.
     */
    Breaks breaks(CssBlock box) {
        var known = breaks.get(box);
        if (known != null) {
            return known;
        }

        var style = box.style;
        var before = style.breakBefore == CssBreak.PAGE;
        var inside = false;
        var after = style.breakAfter == CssBreak.PAGE;
        if (box.table != null) {
            var rows = box.table.groups.stream().flatMap(group -> group.rows.stream()).toList();
            for (var index = 0; index < rows.size(); index++) {
                inside |= (index > 0 && rows.get(index).style.breakBefore == CssBreak.PAGE) || (index < rows.size() - 1 && rows.get(index).style.breakAfter == CssBreak.PAGE);
            }
        } else if (box.inlines == null) {
            var children = new ArrayList<>(box.children);
            children.removeIf(CssBlock::outsideFlex);
            var row = style.flexDirection.startsWith("row");
            if (style.itemContainer()) {
                children.sort(Comparator.comparingInt(child -> child.style.order));
                if (style.flexContainer && (style.flexDirection.equals("column-reverse") || (style.flexWrap.equals("wrap-reverse") && row))) {
                    Collections.reverse(children);
                }
            }

            // The items of one line break together. Shortcut: which items share the first and last line of a wrapping row or of
            // a grid is not known before its layout, so only its first and last item count for the container.
            var oneLine = style.flexContainer && style.flexWrap.equals("nowrap") && row;
            for (var index = 0; index < children.size(); index++) {
                var child = breaks(children.get(index));
                var takesBefore = style.itemContainer() && (oneLine || index == 0);
                var last = oneLine || index == children.size() - 1;
                before |= takesBefore && child.before;
                after |= last && child.after;
                inside |= child.inside || (child.before && !takesBefore) || (child.after && !last);
            }
        }

        var result = new Breaks(before, inside, after);
        breaks.put(box, result);
        return result;
    }

    /** Breaks the items into lines (css-flexbox-1, 9.3, step 5): as many as fit by their hypothetical outer sizes, at least one. */
    private static List<List<CssFlexItem>> lines(List<CssFlexItem> items, double available, double gap) {
        var lines = new ArrayList<List<CssFlexItem>>();
        var used = 0.0;
        for (var item : items) {
            var outer = item.clamp(item.base) + item.extra;
            if (lines.isEmpty() || used + gap + outer > available + CssLayout.EPSILON) {
                lines.add(new ArrayList<>());
                used = outer;
            } else {
                used += gap + outer;
            }

            lines.get(lines.size() - 1).add(item);
        }

        if (lines.isEmpty()) {
            lines.add(new ArrayList<>());
        }

        return lines;
    }

    /** Free space shared out around {@code count} lines or items by a keyword. */
    private static Justified distribute(String keyword, int count, double free) {
        return switch (keyword) {
            case "flex-end" -> new Justified(free, 0, 0);
            case "center" -> new Justified(free / 2, 0, 0);
            case "space-between" -> new Justified(0, count > 1 && free > 0 ? free / (count - 1) : 0, 0);
            case "space-around" -> count == 0 ? new Justified(0, 0, 0) : free > 0 ? new Justified(free / count / 2, free / count, 0) : new Justified(free / 2, 0, 0);
            case "space-evenly" -> count == 0 ? new Justified(0, 0, 0) : free > 0 ? new Justified(free / (count + 1), free / (count + 1), 0) : new Justified(free / 2, 0, 0);
            default -> new Justified(0, 0, 0);
        };
    }

    /**
     * Where the lines of a wrapping container start along its cross axis (css-flexbox-1, 9.4, step 15, {@code align-content});
     * stretch grows {@code sizes}. With {@code wrap-reverse} the first line is at the cross end.
     */
    static double[] placeLines(double[] sizes, double total, double gap, String alignContent, boolean wrapReverse) {
        var count = sizes.length;
        var free = total - sum(sizes) - gap * Math.max(0, count - 1);

        // start and end are the container's own sides; flex-start and flex-end turn with wrap-reverse, by the mirror below.
        var align = switch (alignContent) {
            case "start" -> wrapReverse ? "flex-end" : "flex-start";
            case "end" -> wrapReverse ? "flex-start" : "flex-end";
            default -> alignContent;
        };
        var space = distribute(align, count, free);
        if (align.equals("stretch") && free > 0) {
            for (var index = 0; index < count; index++) {
                sizes[index] += free / count;
            }
        }

        var positions = new double[count];
        var offset = space.lead;
        for (var index = 0; index < count; index++) {
            positions[index] = wrapReverse ? total - offset - sizes[index] : offset;
            offset += sizes[index] + gap + space.between;
        }

        return positions;
    }

    /**
     * The cross alignment of an item: with wrap-reverse the cross start is the far side, so flex-start and flex-end swap; start and
     * end are the container's own sides and do not.
     */
    static String crossAlign(String align, boolean wrapReverse) {
        return switch (align) {
            case "start" -> "flex-start";
            case "end" -> "flex-end";
            case "center" -> "center";
            case "flex-end" -> wrapReverse ? "flex-start" : "flex-end";
            default -> wrapReverse ? "flex-end" : align;
        };
    }

    /** A percentage gap between rows is of the container's height, 0 while that is indefinite (css-align-3, 8.1). */
    static double rowGap(CssStyle style, Range height, double width) {
        return !style.rowGap.isPercent() ? style.rowGap.resolve(width) : height.definite != null ? style.rowGap.resolve(height.definite) : 0;
    }

    /** An item a column stretches to its width: auto width, no auto margins across, aligned stretch. */
    private static boolean canStretchAcross(CssFlexItem item) {
        return item.align.equals("stretch") && item.style.width.isAuto() && !item.style.margin[1].isAuto() && !item.style.margin[3].isAuto();
    }

    /** The content width of an item stretched across a line of the given width, within its min-width and max-width. */
    static double stretchWidth(CssFlexItem item, double lineWidth, double containingWidth) {
        var style = item.style;
        var edges = item.edges;
        var adjust = style.borderBox ? edges.horizontal() : 0;
        var max = style.maxWidth.isNone() ? Double.POSITIVE_INFINITY : style.maxWidth.resolve(containingWidth) - adjust;
        return Math.max(0, Math.max(Math.min(lineWidth - edges.horizontal() - edges.margins(), max), style.minWidth.resolve(containingWidth) - adjust));
    }

    /** Stretches an item of auto height to the line (css-flexbox-1, 9.4, step 11), within its min-height and max-height. */
    static void stretch(CssFlexItem item, double room) {
        var style = item.style;
        var adjust = style.borderBox ? item.edges.vertical() : 0;
        var max = style.maxHeight.isPoints() ? style.maxHeight.value() - adjust : Double.POSITIVE_INFINITY;
        var min = style.minHeight.isPoints() ? style.minHeight.value() - adjust : 0;
        item.cross = Math.max(0, Math.max(min, Math.min(room, max)));
    }

    private static double freeSpace(List<CssFlexItem> items, double available) {
        return available - sum(items, item -> (item.frozen ? item.target : item.base) + item.extra);
    }

    /** Resolves the flexible lengths of a line (css-flexbox-1, 9.7): grows or shrinks the items into {@code available}. */
    private static void resolveFlexible(List<CssFlexItem> items, double available) {
        for (var item : items) {
            item.target = item.clamp(item.base);
        }

        var grow = sum(items, item -> item.target + item.extra) < available;
        for (var item : items) {
            item.frozen = (grow ? item.style.flexGrow : item.style.flexShrink) == 0 || (grow ? item.base > item.target : item.base < item.target);
        }

        var initial = freeSpace(items, available);
        for (var round = 0; round < MAX_ROUNDS; round++) {
            var open = items.stream().filter(item -> !item.frozen).toList();
            if (open.isEmpty()) {
                return;
            }

            var free = freeSpace(items, available);
            var factors = sum(open, item -> grow ? item.style.flexGrow : item.style.flexShrink);
            if (factors < 1 && Math.abs(initial * factors) < Math.abs(free)) {
                free = initial * factors;
            }

            var scaled = grow ? factors : sum(open, item -> item.style.flexShrink * item.base);
            var violation = 0.0;
            var violations = new double[open.size()];
            for (var index = 0; index < violations.length; index++) {
                var item = open.get(index);
                var share = grow ? item.style.flexGrow : item.style.flexShrink * item.base;
                var target = item.base + (scaled > 0 ? free * share / scaled : 0);
                item.target = item.clamp(target);
                violations[index] = item.target - target;
                violation += violations[index];
            }

            for (var index = 0; index < violations.length; index++) {
                open.get(index).frozen = Math.abs(violation) < CssLayout.EPSILON || (violation > 0 ? violations[index] > 0 : violations[index] < 0);
            }
        }
    }

    /**
     * The space around the items of a line along the main axis: auto margins (on the sides {@code start} and {@code end}) take the
     * free space first, then {@code justify-content} (css-flexbox-1, 8.1, 8.2); without room the items start at the start.
     */
    private static Justified justify(String justify, List<CssFlexItem> items, double free, int start, int end) {
        var margins = 0;
        for (var item : items) {
            margins += (item.style.margin[start].isAuto() ? 1 : 0) + (item.style.margin[end].isAuto() ? 1 : 0);
        }

        return margins > 0 && free > 0 ? new Justified(0, 0, free / margins) : distribute(justify, items.size(), free);
    }

    /** The margins on the cross axis: auto margins take the free space, else the item is aligned in the line (css-flexbox-1, 8.3). */
    static CrossMargins crossMargins(String align, boolean startAuto, boolean endAuto, double start, double end, double free) {
        if (free > 0 && startAuto) {
            return endAuto ? new CrossMargins(start + free / 2, end + free / 2) : new CrossMargins(start + free, end);
        }

        if (free > 0 && endAuto) {
            return new CrossMargins(start, end + free);
        }

        return switch (align) {
            case "flex-end" -> new CrossMargins(start + free, end);
            case "center" -> new CrossMargins(start + free / 2, end + free / 2);
            default -> new CrossMargins(start, end + free);
        };
    }
}
