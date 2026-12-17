package com.maganati.reglet.css;

import com.maganati.reglet.Color;
import com.maganati.reglet.internal.Cancellation;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The table layout (CSS 2.1, 17): the table box with its captions, the rows one after another in the flow, each cell a block
 * formatting context of its own. A row that fits on a page moves to the next one whole, and the header rows repeat on every page
 * the table continues on.
 */
final class CssTableLayout {
    // Cells holding tables are aligned in the outer two table levels only, so nested tables are laid out a bounded number of times.
    private static final int ALIGNED_TABLE_DEPTH = 2;

    private final CssLayout layout;

    CssTableLayout(CssLayout layout) {
        this.layout = layout;
    }

    /** Where a cell's drawings stand in the lists: one run each, since a cell is laid out in one go. */
    private record Range(int backgrounds, int backgroundsEnd, int content, int contentEnd, int places, int placesEnd) {}

    /**
     * A cell as a row pass placed it: the top and width of its box, its height (at least its CSS height), the height of its content
     * with padding and borders, its background slot, where its drawings stand, and the list markers as they stood before it.
     */
    private record PlacedCell(double top, double left, double width, double height, double natural, List<CssOperation> slot, Range drawn, CssLayout.Markers markers) {
        PlacedCell withDrawn(Range value) {
            return new PlacedCell(top, left, width, height, natural, slot, value, markers);
        }
    }

    /** A cell box whose collapsed borders are drawn once the table is laid out. */
    private record CellEdges(CssTableGrid.Cell cell, double left, double width, double top, double bottom) {}

    private record Shift(CssTableGrid.Cell cell, double top, double by) {}

    /**
     * Lays out a table in the room it stands in; {@code room} is the containing block before floats narrowed it (null without),
     * to measure the room again on a new page; {@code restarted} when it is laid out again at the top of a page: the margin above
     * was dropped at the break.
     */
    void table(CssBlock box, double containingLeft, double containingWidth, CssLayout.Flow room, boolean restarted) {
        var style = box.style;
        var grid = layout.sizing.grid(box);
        var edges = CssTableSizing.edges(box, grid, containingWidth);
        var left = style.margin[3];
        var right = style.margin[1];
        var available = containingWidth - left.resolve(containingWidth) - right.resolve(containingWidth);
        var size = layout.sizing.layout(box, grid, edges, containingWidth, available);
        var tableLeft = containingLeft + CssLayout.autoMarginLeft(left, right, containingWidth - size.width(), containingWidth);

        // A table's margins collapse with its siblings', never with its content.
        var flowBefore = layout.y;
        if (!restarted) {
            layout.margin(style.margin[0].resolve(containingWidth));
            layout.resolve();
        }

        var outerTop = layout.y;
        var state = layout.save();

        // A table whose first row moves to the next page, or that avoids breaks inside and fits on a page, starts there again
        // whole: its captions, top border and background go along.
        var placed = new Body(box, tableLeft, size, containingWidth, outerTop, !layout.atPageStart(outerTop)).layOut();
        if (!placed || (style.avoidBreakInside && layout.moves(layout.y - outerTop, outerTop))) {
            layout.restore(state);
            outerTop = layout.nextPageStart(outerTop);
            layout.y = outerTop;
            if (room != null) {
                // Beside floats the table was narrower: on the new page it takes the room there.
                var beside = layout.beside(layout.needed(box, room.width()), room.left(), room.width());
                if (Math.abs(beside.from() - containingLeft) > CssLayout.EPSILON || Math.abs(beside.width() - containingWidth) > CssLayout.EPSILON) {
                    table(box, beside.from(), beside.width(), room, true);
                    return;
                }
            }

            new Body(box, tableLeft, size, containingWidth, outerTop, false).layOut();
        }

        layout.use(layout.endPage(layout.y));
        layout.paddingBox = new CssLayout.Area(tableLeft, outerTop, size.width(), layout.y);
        layout.anchor(box, outerTop, layout.atPageStart(flowBefore) || layout.atPageStart(outerTop) || layout.page(outerTop) > layout.page(flowBefore));
        layout.margin(style.margin[2].resolve(containingWidth));
        if (style.breakAfter == CssBreak.PAGE && layout.forcedBreaks()) {
            layout.breakPending = true;
        }
    }

    /** The captions, the table box and its rows, laid out from a top. */
    private final class Body {
        private final CssBlock box;
        private final CssStyle style;
        private final double tableLeft;
        private final double width;
        private final double[] columns;
        private final double containingWidth;
        private final double outerTop;
        private final boolean mayRestart;
        private final boolean collapse;
        private final CssTableGrid.Outer outer;
        private final CssTableGrid grid;
        private final double spacingX;
        private final double spacingY;
        private final PlacedCell[] placed;
        private final List<CellEdges> cellEdges = new ArrayList<>();

        /** The cells spanning rows that have started and not ended yet. */
        private final List<CssTableGrid.Cell> pending = new ArrayList<>();

        /** The left edge of each column's cell boxes; a cell spans to the left edge of the column after it, less the spacing. */
        private final double[] x;

        // The header repeats when it takes at most a quarter of the page (as Firefox; a taller one would crowd out the rows).
        private double headerHeight = Double.POSITIVE_INFINITY;

        // Where a header repeated at the top of a page ends: a row there gains nothing by moving.
        private double headerEnd = Double.NaN;

        Body(CssBlock box, double tableLeft, CssTableSizing.Layout size, double containingWidth, double outerTop, boolean mayRestart) {
            this.box = box;
            this.tableLeft = tableLeft;
            this.containingWidth = containingWidth;
            this.outerTop = outerTop;
            this.mayRestart = mayRestart;
            style = box.style;
            width = size.width();
            columns = size.columns();
            collapse = style.borderCollapse;
            var sized = layout.sizing.grid(box);
            outer = sized.outer();
            grid = sized.cells();
            spacingX = collapse ? 0 : style.borderSpacingX;
            spacingY = collapse ? 0 : style.borderSpacingY;
            placed = new PlacedCell[grid.cells.size()];
            x = new double[grid.columns + 1];
        }

        private void captions(boolean atBottom) {
            for (var caption : box.table.captions) {
                if (caption.style.captionBottom == atBottom) {
                    layout.block(caption, tableLeft, width);
                }
            }

            layout.resolve();
        }

        /** False when the table should start on the next page. */
        boolean layOut() {
            layout.y = outerTop;
            captions(false);
            var tableTop = layout.y;
            var slot = layout.slot();
            var borderTop = collapse ? outer.top() / 2 : style.border[0].used();
            var borderBottom = collapse ? outer.bottom() / 2 : style.border[2].used();
            var borderLeft = collapse ? outer.left() / 2 : style.border[3].used();
            var paddingTop = collapse ? 0 : style.padding[0].resolve(containingWidth);
            var paddingBottom = collapse ? 0 : style.padding[2].resolve(containingWidth);
            var paddingLeft = collapse ? 0 : style.padding[3].resolve(containingWidth);
            x[0] = tableLeft + borderLeft + paddingLeft + spacingX;
            for (var c = 0; c < grid.columns; c++) {
                x[c + 1] = x[c] + columns[c] + spacingX;
            }

            layout.y = tableTop + borderTop + paddingTop + (grid.rows.isEmpty() ? 0 : spacingY);
            if (!rows()) {
                return false;
            }

            layout.y += paddingBottom + borderBottom;

            // shortcut: a table taller by its height than its rows leaves the room at its bottom (a browser gives it to the rows).
            if (style.height.isPoints()) {
                layout.y = Math.max(layout.y, tableTop + style.height.value());
            }

            var tableBottom = layout.y;
            if (collapse) {
                fill(slot, style.hidden ? null : style.background, tableLeft, tableTop, width, tableBottom);
                collapsedBorders(layout.slot());
            } else {
                layout.paint(slot, style, tableLeft, tableTop, width, tableBottom);
            }

            captions(true);
            return true;
        }

        /**
         * The rows in display order, block by block (rows joined by cells spanning rows make one block): a block that fits on a page
         * moves to the next one whole, with the header repeated before it. Returns false when the first block should move and the
         * table may start on the next page instead.
         */
        private boolean rows() {
            var bodyStarted = false;
            var breakAfter = false;
            var lastPage = -1;
            var r = 0;
            while (r < grid.rows.size()) {
                Cancellation.check();
                var end = grid.blockEnd[r];
                var header = r < grid.headerRows;
                if (!header && layout.forcedBreaks() && (breakAfter || grid.rows.get(r).style().breakBefore == CssBreak.PAGE) && !layout.atPageStart(layout.y) && lastPage >= 0) {
                    layout.y = layout.nextPageStart(layout.y);
                }

                // A body row that starts a page the table continues on: the header comes first.
                if (!header && repeats() && lastPage >= 0 && layout.page(layout.y) > lastPage) {
                    repeatHeader();
                }

                var start = layout.save();
                var edges = cellEdges.size();
                var top = layout.y;
                var bottom = rowBlock(r, end, top);
                if (layout.page(top) != layout.endPage(bottom) && layout.fitsNextPage(bottom - top, top) && !layout.atPageStart(top) && top != headerEnd) {
                    if (mayRestart && !bodyStarted && layout.fitsNextPage(bottom - outerTop, outerTop)) {
                        return false;
                    }

                    layout.restore(start);
                    CssLayout.truncate(cellEdges, edges);
                    pending.clear();
                    layout.y = layout.nextPageStart(top);
                    if (!header && repeats()) {
                        repeatHeader();
                    }

                    bottom = rowBlock(r, end, layout.y);
                }

                if (header && end == grid.headerRows - 1 && Double.isInfinite(headerHeight)) {
                    headerHeight = bottom - outerTop;
                }

                bodyStarted |= !header;
                lastPage = layout.endPage(bottom);
                breakAfter = grid.rows.get(end).style().breakAfter == CssBreak.PAGE;
                layout.y = bottom + spacingY;
                r = end + 1;
            }

            return true;
        }

        private boolean repeats() {
            return grid.headerRows > 0 && headerHeight <= layout.pageHeight(layout.page(outerTop)) / 4;
        }

        private void repeatHeader() {
            var top = layout.y;

            // The absolute boxes of the header stand where it was first laid out.
            layout.repeating++;
            for (var h = 0; h < grid.headerRows; h++) {
                layout.y = row(h, layout.y) + spacingY;
            }

            layout.repeating--;
            if (layout.atPageStart(top)) {
                headerEnd = layout.y;
            }
        }

        private double rowBlock(int first, int last, double top) {
            var bottom = top;
            for (var row = first; row <= last; row++) {
                bottom = row(row, top);
                top = bottom + spacingY;
            }

            return bottom;
        }

        /** Lays out a row from {@code top}, aligns its cells vertically and paints the cells that end in it. Returns its bottom. */
        private double row(int r, double top) {
            var starting = grid.starting.get(r);
            var ending = grid.ending.get(r);
            starting.stream().filter(cell -> cell.rowSpan > 1).forEach(pending::add);
            var rowHeight = grid.rows.get(r).style().height;
            var bottom = top + (rowHeight.isPoints() ? rowHeight.value() : 0);
            for (var cell : starting) {
                placed[cell.index] = placeCell(cell, top, 0);
                if (cell.rowSpan == 1) {
                    bottom = Math.max(bottom, top + placed[cell.index].height);
                }
            }

            for (var cell : ending) {
                if (cell.rowSpan > 1) {
                    bottom = Math.max(bottom, placed[cell.index].top + placed[cell.index].height);
                }
            }

            align(r, bottom);
            pending.removeIf(cell -> cell.lastRow() <= r);
            for (var cell : ending) {
                paintCell(cell, placed[cell.index], bottom);
            }

            return bottom;
        }

        /**
         * Cells shorter than their rows stand in the middle or at the bottom: laid out again lower, when the cell's box stays on one
         * page. A cell spanning rows is aligned in its last row. Only those cells are laid out again; their drawings are taken out
         * first, the last one first, and the cells spanning on past this row keep track of where theirs stand.
         */
        private void align(int r, double bottom) {
            var cells = new ArrayList<CssTableGrid.Cell>();
            grid.starting.get(r).stream().filter(cell -> cell.rowSpan == 1).forEach(cells::add);
            grid.ending.get(r).stream().filter(cell -> cell.rowSpan > 1).forEach(cells::add);
            var shifts = new ArrayList<Shift>();
            for (var cell : cells) {
                var factor = switch (cell.style().verticalAlign) {
                    case "middle" -> 0.5;
                    case "bottom" -> 1.0;
                    default -> 0.0;
                };
                var top = placed[cell.index].top;
                var room = bottom - top - placed[cell.index].natural;
                if (factor > 0 && room > CssLayout.EPSILON && layout.page(top) == layout.endPage(bottom)
                    && (layout.cellDepth < ALIGNED_TABLE_DEPTH || !layout.sizing.containsTable(cell.block))) {
                    shifts.add(new Shift(cell, top, room * factor));
                }
            }

            if (shifts.isEmpty()) {
                return;
            }

            var lastFirst = new ArrayList<>(shifts);
            lastFirst.sort(Comparator.comparingInt((Shift shift) -> placed[shift.cell.index].drawn.backgrounds).reversed());
            for (var shift : lastFirst) {
                takeOut(placed[shift.cell.index].drawn, r);
            }

            // Each cell again from the list markers as they stood before it (a marker its first line drew goes along).
            var markers = layout.markers();
            for (var shift : shifts) {
                layout.setMarkers(placed[shift.cell.index].markers);
                placed[shift.cell.index] = placeCell(shift.cell, shift.top, shift.by);
            }

            layout.setMarkers(markers);
        }

        private void takeOut(Range drawn, int r) {
            layout.places.subList(drawn.places, drawn.placesEnd).clear();
            layout.content.subList(drawn.content, drawn.contentEnd).clear();
            layout.backgrounds.subList(drawn.backgrounds, drawn.backgroundsEnd).clear();
            var backgrounds = drawn.backgroundsEnd - drawn.backgrounds;
            var content = drawn.contentEnd - drawn.content;
            var places = drawn.placesEnd - drawn.places;
            for (var cell : pending) {
                var later = placed[cell.index].drawn;
                if (cell.lastRow() > r && later.backgrounds > drawn.backgrounds) {
                    placed[cell.index] = placed[cell.index].withDrawn(new Range(later.backgrounds - backgrounds, later.backgroundsEnd - backgrounds,
                        later.content - content, later.contentEnd - content, later.places - places, later.placesEnd - places));
                }
            }
        }

        /** Lays out a cell whose box starts at {@code top}, its content lowered by {@code shift}. */
        private PlacedCell placeCell(CssTableGrid.Cell cell, double top, double shift) {
            var cellStyle = cell.style();
            var left = x[cell.column];
            var cellWidth = Math.max(0, x[cell.column + cell.columnSpan] - left - spacingX);
            var insets = CssTableSizing.insets(cell, collapse, cellWidth);
            var insetTop = cellStyle.padding[0].resolve(cellWidth) + (collapse ? cell.edges[0].used() / 2 : cell.edges[0].used());
            var insetBottom = cellStyle.padding[2].resolve(cellWidth) + (collapse ? cell.edges[2].used() / 2 : cell.edges[2].used());
            var backgrounds = layout.backgrounds.size();
            var content = layout.content.size();
            var places = layout.places.size();
            var markers = layout.markers();
            var slot = layout.slot();

            // The content is a block formatting context: margins inside it stay inside.
            var contentTop = top + insetTop + shift;
            var height = layout.contained(cell.block, left + insets.left(), Math.max(0, cellWidth - insets.left() - insets.right()), contentTop, false);
            layout.y = contentTop + height;
            layout.anchor(cell.block, contentTop);
            var natural = insetTop + height + insetBottom;
            var boxHeight = natural;
            if (cellStyle.height.isPoints()) {
                boxHeight = Math.max(boxHeight, cellStyle.height.value() + (cellStyle.borderBox ? 0 : insetTop + insetBottom));
            }

            var drawn = new Range(backgrounds, layout.backgrounds.size(), content, layout.content.size(), places, layout.places.size());
            return new PlacedCell(top, left, cellWidth, Math.max(boxHeight, shift + natural), natural, slot, drawn, markers);
        }

        /** The layers under a cell's content (CSS 2.1, 17.5.1): column group, column, row group, row, then the cell itself. */
        private void paintCell(CssTableGrid.Cell cell, PlacedCell at, double bottom) {
            var row = grid.rows.get(cell.row);
            var column = grid.columnStyles[cell.column];
            for (var under : new CssStyle[] {column.group(), column.own(), row.group().style, row.style()}) {
                if (under != null && !under.hidden) {
                    fill(at.slot, under.background, at.left, at.top, at.width, bottom);
                }
            }

            var cellStyle = cell.style();
            if (collapse) {
                if (!cellStyle.hidden) {
                    fill(at.slot, cellStyle.background, at.left, at.top, at.width, bottom);
                    cellEdges.add(new CellEdges(cell, at.left, at.width, at.top, bottom));
                }
            } else if (!cellStyle.emptyCellsHidden || !cell.isEmpty()) {
                layout.paint(at.slot, cellStyle, at.left, at.top, at.width, bottom);
            }
        }

        /**
         * The collapsed borders: each cell's edges centred on the grid lines, the horizontal ones reaching over the half of the
         * vertical ones they meet. Neighbours draw a shared edge alike, so drawing it twice changes nothing.
         */
        private void collapsedBorders(List<CssOperation> slot) {
            for (var cell : cellEdges) {
                var edges = cell.cell.edges;
                var x0 = cell.left - edges[3].used() / 2;
                var x1 = cell.left + cell.width + edges[1].used() / 2;
                horizontal(slot, edges[0], x0, x1, cell.top, layout.page(cell.top));
                horizontal(slot, edges[2], x0, x1, cell.bottom, layout.endPage(cell.bottom));
                vertical(slot, edges[3], cell.left, cell.top, cell.bottom);
                vertical(slot, edges[1], cell.left + cell.width, cell.top, cell.bottom);
            }
        }

        private void horizontal(List<CssOperation> slot, CssBorder border, double x0, double x1, double y, int page) {
            if (!border.visible()) {
                return;
            }

            layout.use(page);
            var w = border.used();
            var pdfY = layout.pdfY(y, page);
            slot.add(new CssOperation(page, CssOperation.artifact(renderer -> CssLayout.side(renderer, border, x0, pdfY - w / 2, x1 - x0, w, true))));
        }

        private void vertical(List<CssOperation> slot, CssBorder border, double at, double top, double bottom) {
            if (!border.visible() || bottom - top <= CssLayout.EPSILON) {
                return;
            }

            var w = border.used();
            var first = layout.page(top);
            var last = Math.max(first, layout.endPage(bottom));
            for (var page = first; page <= last; page++) {
                layout.use(page);
                var pdfTop = layout.pdfY(Math.max(top, layout.pageStart(page)), page);
                var pdfBottom = layout.pdfY(Math.min(bottom, layout.pageStart(page + 1)), page);
                slot.add(new CssOperation(page, CssOperation.artifact(renderer -> CssLayout.side(renderer, border, at - w / 2, pdfBottom, w, pdfTop - pdfBottom, false))));
            }
        }
    }

    /** A background colour over a rectangle of the flow, slice by slice over its pages. */
    private void fill(List<CssOperation> slot, Color color, double left, double top, double width, double bottom) {
        if (color == null || width <= 0 || bottom - top <= CssLayout.EPSILON) {
            return;
        }

        var first = layout.page(top);
        var last = Math.max(first, layout.endPage(bottom));
        for (var page = first; page <= last; page++) {
            layout.use(page);
            var pdfTop = layout.pdfY(Math.max(top, layout.pageStart(page)), page);
            var pdfBottom = layout.pdfY(Math.min(bottom, layout.pageStart(page + 1)), page);
            slot.add(new CssOperation(page, CssOperation.artifact(renderer -> renderer.fillRectangle(left, pdfBottom, width, pdfTop - pdfBottom, color))));
        }
    }
}
