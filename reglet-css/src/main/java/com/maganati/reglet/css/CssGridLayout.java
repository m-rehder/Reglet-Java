package com.maganati.reglet.css;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Grid containers: the items in the areas {@link CssGrid} finds for them, the tracks sized by {@link CssTrackSizing}; the items are
 * laid out as flex items are. Pages: a row moves whole when it fits on the next page, else it breaks inside its items and grows by
 * what they move down; an item over several rows breaks where its rows do. Shortcut: an out-of-flow child stands where the
 * container starts, not in an area of the grid.
 */
final class CssGridLayout {
    private final CssLayout layout;
    private final CssFlexLayout flex;
    private final CssBlock box;
    private final CssStyle style;
    private final double left;
    private final double top;
    private final double rowGap;
    private final CssGrid grid;
    private final double[] columns;
    private final double[] x;

    // Of each item: how wide its area is, and how far it goes down to the baseline of its row.
    private final CssFlexItem[] items;
    private final double[] areas;
    private final double[] shims;
    private final List<CssTrackSizing.Demand> demands = new ArrayList<>();

    CssGridLayout(CssLayout layout, CssFlexLayout flex, CssBlock box, double left, double width, double top, CssFlexLayout.Range height) {
        this.layout = layout;
        this.flex = flex;
        this.box = box;
        this.left = left;
        this.top = top;
        style = box.style;
        var columnGap = style.columnGap.resolve(width);
        rowGap = CssFlexLayout.rowGap(style, height, width);
        grid = layout.sizing.placement(box, CssTrackList.repetitions(style.gridColumns, width, columnGap), CssTrackList.repetitions(style.gridRows, height.definite(), rowGap));
        columns = layout.sizing.gridColumns(grid, width, columnGap, false, style.justifyContent.equals("normal"));
        x = CssFlexLayout.placeLines(columns, width, columnGap, trackPlaces(style.justifyContent), false);
        var count = grid.items().size();
        items = new CssFlexItem[count];
        areas = new double[count];
        shims = new double[count];
        measure();
    }

    /** The keyword for {@code placeLines}: the tracks of size auto took the space to stretch already. */
    private static String trackPlaces(String keyword) {
        return switch (keyword) {
            case "normal", "stretch", "left" -> "start";
            case "right" -> "end";
            default -> keyword;
        };
    }

    private String justified(CssFlexItem item) {
        return item.style.justifySelf.equals("auto") ? style.justifyItems : item.style.justifySelf;
    }

    /** Each item in the width of its area, stretched or as wide as its content, and what it asks of its rows. */
    private void measure() {
        var ascents = new double[grid.rows().size()];
        for (var index = 0; index < items.length; index++) {
            var place = grid.items().get(index);
            var last = place.column() + place.columnSpan() - 1;
            var area = areas[index] = Math.max(0, x[last] + columns[last] - x[place.column()]);
            var itemStyle = place.box().style;
            var item = items[index] = new CssFlexItem(place.box(), CssEdges.of(itemStyle, area), place.index(), itemStyle.alignSelf.equals("auto") ? style.alignItems : itemStyle.alignSelf);
            if (item.box.image != null) {
                item.target = CssImageSize.resolve(item.box.image, itemStyle, area, layout.pageHeight(layout.page(top))).width();
            } else if (justified(item).equals("stretch") && itemStyle.width.isAuto() && !itemStyle.margin[1].isAuto() && !itemStyle.margin[3].isAuto()) {
                item.target = CssFlexLayout.stretchWidth(item, area, area);
            } else {
                item.target = layout.shrinkWidth(item.box, area, item.edges);
            }

            flex.measure(item, area);
            ascents[place.row()] = Math.max(ascents[place.row()], item.ascent == null ? 0 : item.ascent);
        }

        // Items aligned by their baselines go down to the lowest of their row.
        for (var index = 0; index < items.length; index++) {
            var place = grid.items().get(index);
            var item = items[index];
            shims[index] = item.ascent == null ? 0 : ascents[place.row()] - item.ascent;
            item.natural += shims[index];
            var floor = item.edges.vertical() + item.edges.marginTop() + item.edges.marginBottom();
            var automatic = !item.style.height.isPoints() && item.style.minHeight.isAuto() && item.box.image == null;
            demands.add(new CssTrackSizing.Demand(place.row(), place.rowSpan(), automatic && !item.style.overflow.equals("visible") ? floor : item.natural,
                item.natural, item.natural, automatic ? (Double) floor : null));
        }
    }

    private double[] rows(Double available) {
        return CssTrackSizing.size(grid.rows(), demands, available, rowGap, true, style.alignContent.equals("stretch"));
    }

    private boolean forced(int index) {
        return layout.forcedBreaks() && flex.breaks(items[index].box).inside();
    }

    /** Lays the items out in their rows and columns; returns the height they take (with the moves to later pages). */
    double layOut(CssFlexLayout.Range height, double part) {
        // The rows: in a definite height, else by their content within the container's min-height and max-height.
        var count = items.length;
        var gaps = rowGap * Math.max(0, grid.rows().size() - 1);
        var rows = rows(height.definite());
        var growth = 0.0;
        double total;
        if (height.definite() == null) {
            var natural = CssFlexLayout.sum(rows);
            total = height.clamp(natural + gaps);
            if (Math.abs(total - natural - gaps) > CssLayout.EPSILON) {
                rows = rows(total);
            }
        } else {
            total = height.definite();
            if (part > 0) {
                // What the content takes at page breaks is not free space: the rows share out the rest and grow into it below.
                growth = Math.min(part, Math.max(0, total - CssFlexLayout.sum(rows(null)) - gaps));
                rows = rows(total - growth);
            }
        }

        var y = CssFlexLayout.placeLines(rows, total - growth, rowGap, trackPlaces(style.alignContent), false);
        var starting = new ArrayList<List<Integer>>();
        var ending = new ArrayList<List<Integer>>();
        for (var row = 0; row < rows.length; row++) {
            starting.add(new ArrayList<>());
            ending.add(new ArrayList<>());
        }

        for (var index = 0; index < count; index++) {
            var place = grid.items().get(index);
            starting.get(place.row()).add(index);
            ending.get(place.row() + place.rowSpan() - 1).add(index);
        }

        // Top down: the rows on their pages.
        var tops = new double[rows.length];
        var bottoms = new double[rows.length];
        var aligned = new boolean[count];
        Arrays.fill(aligned, true);
        var shift = 0.0;
        var grown = 0.0;
        var room = height.max() - CssFlexLayout.sum(rows) - gaps;
        for (var row = 0; row < rows.length; row++) {
            var rowTop = top + y[row] + shift;

            // break-before and break-after of the items are the row's, as of a flex line (the first row's may have become the
            // container's).
            if (layout.forcedBreaks() && (row > 0 || !flex.breaks(box).before()) && !layout.atPageStart(rowTop)
                && (starting.get(row).stream().anyMatch(index -> flex.breaks(items[index].box).before())
                    || (row > 0 && ending.get(row - 1).stream().anyMatch(index -> flex.breaks(items[index].box).after())))) {
                shift += layout.nextPageStart(rowTop) - rowTop;
                rowTop = layout.nextPageStart(rowTop);
            }

            // A row crossing a page break moves whole when it fits on the next page, unless a forced break inside an item breaks it;
            // with it what does not break: a picture, or an item with break-inside: avoid, over all its rows.
            var extent = starting.get(row).stream().anyMatch(this::forced) ? 0 : rows[row];
            for (var index : starting.get(row)) {
                var item = items[index];
                if (item.box.image != null || (item.style.avoidBreakInside && !flex.breaks(item.box).inside())) {
                    extent = Math.max(extent, item.natural);
                }
            }

            if (layout.moves(extent, rowTop)) {
                shift += layout.nextPageStart(rowTop) - rowTop;
                rowTop = layout.nextPageStart(rowTop);
            }

            tops[row] = rowTop;
            var bottom = rowTop + rows[row];
            var more = 0.0;
            for (var index : ending.get(row)) {
                var place = grid.items().get(index);
                var item = items[index];
                var itemTop = tops[place.row()];
                var crosses = layout.page(itemTop) != layout.endPage(Math.max(bottom, itemTop + item.natural));
                if (!crosses && !forced(index)) {
                    continue;
                }

                // Laid out once to see how far it grows on the pages; what it overflows its area by anyway does not count.
                aligned[index] = false;
                var edges = item.edges;
                var tried = layout.measuring == 0 && item.box.image == null
                    ? flex.probe(item.box, left + x[place.column()], itemTop, item.target, areas[index],
                        edges.withMargins(edges.marginTop() + shims[index], edges.marginRight(), edges.marginBottom(), edges.marginLeft()), item.clamped ? (Double) item.cross : null)
                    : null;
                if (tried != null) {
                    item.growth = Math.max(0, tried - item.natural);
                    var overflow = Math.max(0, item.natural - (y[row] + rows[row] - y[place.row()]));
                    more = item.growth > CssLayout.EPSILON ? Math.max(more, itemTop + tried - overflow - bottom) : more;
                    if (!crosses && item.growth <= CssLayout.EPSILON) {
                        // Its breaks fell at a page start: an ordinary item.
                        aligned[index] = true;
                        item.unbroken = true;
                    }
                }
            }

            // A definite height or a max-height holds the growth.
            more = Math.min(more, Math.max(0, room - grown));
            shift += more;
            grown += more;
            bottoms[row] = bottom + more;
        }

        var placed = new ArrayList<CssFlexLayout.Placement>();
        for (var index = 0; index < count; index++) {
            var place = grid.items().get(index);
            placed.add(place(index, tops[place.row()], bottoms[place.row() + place.rowSpan() - 1], aligned[index]));
        }

        if (count > 0) {
            // The container's baseline: the one the items of its first row share, else its first item's (css-grid-1, 10.6).
            int first = IntStream.range(0, count).boxed().min(Comparator.<Integer>comparingInt(index -> grid.items().get(index).row())
                .thenComparing(index -> items[index].ascent == null).thenComparing(index -> grid.items().get(index).column())).orElseThrow();
            flex.baseline(items[first], placed.get(first).y(), placed.get(first).edges().marginTop(), items[first].target, items[first].cross);
        }

        var end = rows.length == 0 ? total : Math.max(total, bottoms[rows.length - 1] - top);
        layout.use(layout.endPage(top + end));
        flex.layOutItems(placed, true);
        return end;
    }

    /** An item between the top and the bottom of its area: stretched to it, or aligned in it unless a page break divides it. */
    private CssFlexLayout.Placement place(int index, double itemTop, double bottom, boolean aligned) {
        var item = items[index];
        var itemStyle = item.style;
        var edges = item.edges;
        var area = bottom - itemTop;
        var stretched = item.box.image == null && item.align.equals("stretch") && itemStyle.height.isAuto() && !itemStyle.margin[0].isAuto() && !itemStyle.margin[2].isAuto();
        if (stretched) {
            CssFlexLayout.stretch(item, area - edges.vertical() - edges.marginTop() - edges.marginBottom());
        } else if (item.box.image == null && itemStyle.height.isPercent()) {
            // A percentage height is of the area, which is known by now.
            item.cross = Math.max(0, itemStyle.height.resolve(area) - (itemStyle.borderBox ? edges.vertical() : 0));
            stretched = true;
        }

        var across = CssFlexLayout.crossMargins(CssFlexLayout.crossAlign(justified(item), false), itemStyle.margin[3].isAuto(), itemStyle.margin[1].isAuto(),
            edges.marginLeft(), edges.marginRight(), areas[index] - item.target - edges.horizontal() - edges.margins());
        var down = item.ascent != null ? new CssFlexLayout.CrossMargins(edges.marginTop() + shims[index], edges.marginBottom())
            : !aligned ? new CssFlexLayout.CrossMargins(edges.marginTop(), edges.marginBottom())
            : CssFlexLayout.crossMargins(CssFlexLayout.crossAlign(item.align, false), itemStyle.margin[0].isAuto(), itemStyle.margin[2].isAuto(),
                edges.marginTop(), edges.marginBottom(), area - item.cross - edges.vertical() - edges.marginTop() - edges.marginBottom());
        return new CssFlexLayout.Placement(item, left + x[grid.items().get(index).column()], itemTop, item.target, areas[index],
            edges.withMargins(down.start(), across.end(), down.end(), across.start()), stretched || item.clamped ? (Double) item.cross : null);
    }
}
