package com.maganati.reglet.css;

import com.maganati.reglet.DocumentValidationException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * The widths of tables (CSS 2.1, 17.5.2): the min-content and max-content widths of boxes, and the columns of the automatic and
 * the fixed table layout. Results are kept per box, so nested tables are measured once.
 */
final class CssTableSizing {
    // The slots of all tables whose borders collapse and the cells of all grids, together: one table of many rows and columns, or many of them.
    private static final long MAX_SLOTS = 4_000_000;

    private final CssInlineLayout inline;
    private long slots;
    private final Map<CssBlock, CssWidths> intrinsic = new HashMap<>();
    private final Map<CssTable, CssTableGrid> grids = new HashMap<>();
    private final Map<CssBlock, Boolean> containsTable = new HashMap<>();
    private final Map<PlacementKey, CssGrid> placements = new HashMap<>();

    private record PlacementKey(CssBlock box, int columnRepetitions, int rowRepetitions) {}

    /** The grid of a table with the widest border on each of its outer edges. */
    record Grid(CssTableGrid cells, CssTableGrid.Outer outer) {}

    /** The min, max, percentage and fixed widths of each column; NaN without one. */
    private record Columns(double[] min, double[] max, double[] percent, double[] fixed) {}

    /** The widths of a table with its edges, and those of its columns before the table's width is known. */
    private record TableWidths(double min, double max, Columns columns) {}

    /** The used width of a table (its border box) and of its columns. */
    record Layout(double width, double[] columns) {}

    /** The horizontal room of a cell beside its content. */
    record Insets(double left, double right) {}

    CssTableSizing(CssInlineLayout inline) {
        this.inline = inline;
    }

    /** The grid of a table with the edges of its cells, built once. */
    Grid grid(CssBlock box) {
        var grid = grids.get(box.table);
        if (grid == null) {
            grid = CssTableGrid.build(box.table);
            grids.put(box.table, grid);
            if (box.style.borderCollapse && (slots += grid.slotCount()) > MAX_SLOTS) {
                throw new DocumentValidationException("The HTML tables have too many rows and columns.", "html");
            }
        }

        if (box.style.borderCollapse) {
            return new Grid(grid, grid.collapseBorders(box.style));
        }

        grid.separateBorders();
        return new Grid(grid, CssTableGrid.Outer.NONE);
    }

    /** Whether a table stands anywhere inside the box. */
    boolean containsTable(CssBlock box) {
        var known = containsTable.get(box);
        if (known == null) {
            known = box.table != null || box.children.stream().anyMatch(this::containsTable);
            containsTable.put(box, known);
        }

        return known;
    }

    /** The min-content and max-content widths of a box's content. */
    CssWidths intrinsic(CssBlock box) {
        var known = intrinsic.get(box);
        if (known == null) {
            known = measure(box);
            intrinsic.put(box, known);
        }

        return known;
    }

    private CssWidths measure(CssBlock box) {
        var style = box.style;
        if (box.table != null) {
            var widths = tableWidths(box);
            return new CssWidths(widths.min, widths.max);
        }

        if (box.image != null) {
            var width = CssImageSize.resolve(box.image, style, 0, Double.POSITIVE_INFINITY).width();
            return style.width.isPercent() ? new CssWidths(0, box.image.width()) : new CssWidths(width, width);
        }

        if (box.inlines != null) {
            return inline.intrinsic(box);
        }

        var min = 0.0;
        var max = 0.0;
        if (style.flexContainer && !style.flexDirection.startsWith("column")) {
            // A row: its items side by side, with the gaps between them (css-flexbox-1, 9.9.1); one that wraps is at least as
            // wide as its widest item.
            var wraps = !style.flexWrap.equals("nowrap");
            var items = 0;
            for (var child : box.children) {
                if (!child.outsideFlex()) {
                    var outer = outer(child);
                    min = wraps ? Math.max(min, outer.min()) : min + outer.min();
                    max += outer.max();
                    items++;
                }
            }

            var gaps = Math.max(0, items - 1) * fixed(style.columnGap);
            return new CssWidths(min + (wraps ? 0 : gaps), max + gaps);
        }

        if (style.gridContainer) {
            // Its columns at their smallest and at their largest content; an automatic repeat stands once.
            var placed = placement(box, 1, 1);
            var gap = fixed(style.columnGap);
            var gaps = gap * Math.max(0, placed.columns().size() - 1);
            return new CssWidths(sum(gridColumns(placed, null, gap, false, false)) + gaps, sum(gridColumns(placed, null, gap, true, false)) + gaps);
        }

        for (var child : box.children) {
            var outer = outer(child);
            min = Math.max(min, outer.min());
            max = Math.max(max, outer.max());
        }

        return new CssWidths(min, max);
    }

    /** The items of a grid container in their places, found once for each number of automatic repeats. */
    CssGrid placement(CssBlock box, int columnRepetitions, int rowRepetitions) {
        var key = new PlacementKey(box, columnRepetitions, rowRepetitions);
        var grid = placements.get(key);
        if (grid == null) {
            grid = CssGrid.build(box, columnRepetitions, rowRepetitions, cells -> {
                if ((slots += cells) > MAX_SLOTS) {
                    throw new DocumentValidationException("The HTML grids have too many rows and columns.", "html");
                }
            });
            placements.put(key, grid);
        }

        return grid;
    }

    /** The widths of a grid's columns: in a width, or (null) at the smallest or largest content. */
    double[] gridColumns(CssGrid grid, Double available, double gap, boolean maxContent, boolean stretch) {
        return CssTrackSizing.size(grid.columns(), grid.items().stream().map(this::demand).toList(), available, gap, maxContent, stretch);
    }

    private CssTrackSizing.Demand demand(CssGrid.Item item) {
        var style = item.box().style;
        var outer = outer(item.box());
        var min = outer.min();
        var max = outer.max();
        var margins = Math.max(0, fixed(style.margin[1])) + Math.max(0, fixed(style.margin[3]));
        var floor = fixed(style.padding[1]) + fixed(style.padding[3]) + style.border[1].used() + style.border[3].used() + Math.max(0, fixed(style.margin[1]))
            + Math.max(0, fixed(style.margin[3]));
        if (style.width.isPoints()) {
            return new CssTrackSizing.Demand(item.column(), item.columnSpan(), min, min, max, null);
        }

        if (item.box().image != null && style.maxWidth.isPercent()) {
            // A picture held to a share of its area may become as narrow as the area does.
            return new CssTrackSizing.Demand(item.column(), item.columnSpan(), floor, floor, max, null);
        }

        if (style.minWidth.isPoints()) {
            var least = Math.max(floor, style.minWidth.value() + (style.borderBox ? margins : floor));
            return new CssTrackSizing.Demand(item.column(), item.columnSpan(), least, Math.max(min, least), Math.max(max, least), null);
        }

        return new CssTrackSizing.Demand(item.column(), item.columnSpan(), style.overflow.equals("visible") ? min : floor, min, max, floor);
    }

    /** The widths a child takes in its parent: its content's, or its own width, with its margins, borders and padding. */
    private CssWidths outer(CssBlock box) {
        var style = box.style;
        var edges = fixed(style.padding[1]) + fixed(style.padding[3]) + style.border[1].used() + style.border[3].used();
        var margins = Math.max(0, fixed(style.margin[1])) + Math.max(0, fixed(style.margin[3]));
        var widths = intrinsic(box);
        var min = widths.min();
        var max = widths.max();
        if (box.table == null && box.image == null && style.width.isPoints()) {
            min = max = Math.max(0, style.width.value() - (style.borderBox ? edges : 0));
        }

        if (box.table == null && style.maxWidth.isPoints()) {
            var limit = Math.max(0, style.maxWidth.value() - (style.borderBox ? edges : 0));
            min = Math.min(min, limit);
            max = Math.min(max, limit);
        }

        if (box.table != null) {
            // A table's widths already hold its borders and padding.
            edges = 0;
        }

        return new CssWidths(min + edges + margins, max + edges + margins);
    }

    /** A length in points, 0 for any other. */
    static double fixed(CssLength length) {
        return length.isPoints() ? length.value() : 0;
    }

    /** The horizontal room a table takes beside its columns: borders, padding and spacing. */
    static double edges(CssBlock box, Grid grid, double containingWidth) {
        var style = box.style;
        if (style.borderCollapse) {
            return (grid.outer.left() + grid.outer.right()) / 2;
        }

        return style.border[1].used() + style.border[3].used() + style.padding[1].resolve(containingWidth) + style.padding[3].resolve(containingWidth)
            + (grid.cells.columns > 0 ? style.borderSpacingX * (grid.cells.columns + 1) : 0);
    }

    /** The cell's horizontal room beside its content: its borders (half of them when they collapse) and padding. */
    static Insets insets(CssTableGrid.Cell cell, boolean collapse, double width) {
        var padding = cell.style().padding;
        return new Insets(
            padding[3].resolve(width) + (collapse ? cell.edges[3].used() / 2 : cell.edges[3].used()),
            padding[1].resolve(width) + (collapse ? cell.edges[1].used() / 2 : cell.edges[1].used()));
    }

    // Added up in order: a stream's sum compensates rounding and gives other last digits than .NET.
    private static double sum(double[] values) {
        var sum = 0.0;
        for (var value : values) {
            sum += value;
        }

        return sum;
    }

    private TableWidths tableWidths(CssBlock box) {
        var grid = grid(box);
        var columns = columns(box, grid.cells);
        var edges = edges(box, grid, 0);
        var min = sum(columns.min) + edges;
        var max = sum(columns.max) + edges;
        if (box.style.width.isPoints()) {
            min = max = Math.max(min, box.style.width.value());
        }

        return new TableWidths(min, Math.max(min, max), columns);
    }

    private static double orZero(double value) {
        return Double.isNaN(value) ? 0 : value;
    }

    /** The min, max, percentage and fixed widths of each column, from the column elements and the cells. */
    private Columns columns(CssBlock box, CssTableGrid grid) {
        var n = grid.columns;
        var min = new double[n];
        var max = new double[n];
        var percent = new double[n];
        var fixed = new double[n];
        Arrays.fill(percent, Double.NaN);
        Arrays.fill(fixed, Double.NaN);
        var collapse = box.style.borderCollapse;
        var spacing = collapse ? 0 : box.style.borderSpacingX;
        for (var c = 0; c < n; c++) {
            var width = grid.columnStyles[c].width();
            if (width.isPoints()) {
                fixed[c] = width.value();
            } else if (width.isPercent()) {
                percent[c] = width.value();
            }
        }

        // Single cells first, then the spanning ones from the narrowest span, each spreading what its columns lack.
        for (var cell : grid.cells.stream().sorted(Comparator.comparingInt(cell -> cell.columnSpan)).toList()) {
            var insets = insets(cell, collapse, 0);
            var content = intrinsic(cell.block);
            var cellMin = content.min() + insets.left + insets.right;
            var cellMax = content.max() + insets.left + insets.right;
            var width = cell.style().width;
            var c = cell.column;
            if (width.isPoints()) {
                var outerWidth = width.value() + (cell.style().borderBox ? 0 : insets.left + insets.right);
                cellMax = Math.max(cellMin, outerWidth);
                if (cell.columnSpan == 1) {
                    fixed[c] = Math.max(orZero(fixed[c]), outerWidth);
                }
            } else if (width.isPercent() && cell.columnSpan == 1) {
                percent[c] = Math.max(orZero(percent[c]), width.value());
            }

            if (cell.columnSpan == 1) {
                min[c] = Math.max(min[c], cellMin);
                max[c] = Math.max(max[c], cellMax);
                continue;
            }

            var gaps = spacing * (cell.columnSpan - 1);
            spread(min, c, cell.columnSpan, cellMin - gaps, max);
            spread(max, c, cell.columnSpan, cellMax - gaps, max);
        }

        for (var c = 0; c < n; c++) {
            if (!Double.isNaN(fixed[c])) {
                max[c] = Math.max(min[c], fixed[c]);
            }

            max[c] = Math.max(max[c], min[c]);
        }

        return new Columns(min, max, percent, fixed);
    }

    /** Widens columns {@code first} onwards until together they reach {@code needed}, in proportion to their max widths. */
    private static void spread(double[] widths, int first, int span, double needed, double[] weights) {
        var have = 0.0;
        var weight = 0.0;
        for (var c = first; c < first + span; c++) {
            have += widths[c];
            weight += weights[c];
        }

        if (needed <= have) {
            return;
        }

        for (var c = first; c < first + span; c++) {
            widths[c] += (needed - have) * (weight > 0 ? weights[c] / weight : 1.0 / span);
        }
    }

    /** The used width of a table (its border box) and of its columns. */
    Layout layout(CssBlock box, Grid grid, double edges, double containingWidth, double available) {
        var style = box.style;
        var specified = style.width.isAuto() ? null : (Double) Math.max(0, style.width.resolve(containingWidth));
        if (style.fixedTableLayout && specified != null) {
            return fixedLayout(box, grid.cells, edges, specified);
        }

        var widths = tableWidths(box);
        var width = specified != null ? Math.max(specified, widths.min) : Math.max(widths.min, Math.min(available, widths.max));
        if (style.maxWidth.isPoints()) {
            width = Math.max(widths.min, Math.min(width, style.maxWidth.value()));
        }

        if (style.minWidth.isPoints()) {
            width = Math.max(width, style.minWidth.value());
        }

        return new Layout(width, distribute(Math.max(0, width - edges), widths.columns));
    }

    /** The automatic layout's columns: percentages and fixed widths first, the others between their min and max widths. */
    private static double[] distribute(double width, Columns columns) {
        var n = columns.min.length;
        var target = new double[n];
        var kind = new int[n]; // 0 auto, 1 fixed, 2 percent
        for (var c = 0; c < n; c++) {
            if (!Double.isNaN(columns.percent[c])) {
                target[c] = Math.max(columns.min[c], columns.percent[c] * width / 100);
                kind[c] = 2;
            } else if (!Double.isNaN(columns.fixed[c])) {
                target[c] = Math.max(columns.min[c], columns.fixed[c]);
                kind[c] = 1;
            } else {
                target[c] = columns.max[c];
            }
        }

        var sum = sum(target);
        if (sum < width - 1e-9) {
            // The room left goes to the auto columns by their max widths; without any, to the others by their widths.
            var extra = width - sum;
            IntPredicate member = c -> true;
            for (var k = 1; k >= 0; k--) {
                for (var other : kind) {
                    if (other == k) {
                        var wanted = k;
                        member = c -> kind[c] == wanted;
                        break;
                    }
                }
            }

            var weight = 0.0;
            var count = 0;
            for (var c = 0; c < n; c++) {
                if (member.test(c)) {
                    weight += target[c];
                    count++;
                }
            }

            for (var c = 0; c < n; c++) {
                if (member.test(c)) {
                    target[c] += extra * (weight > 0 ? target[c] / weight : 1.0 / count);
                }
            }
        } else if (sum > width + 1e-9) {
            // Too wide: the auto columns give way down to their min widths first, then the fixed ones, then the percentages.
            var need = sum - width;
            for (var k = 0; k < 3 && need > 1e-9; k++) {
                var room = 0.0;
                for (var c = 0; c < n; c++) {
                    room += kind[c] == k ? target[c] - columns.min[c] : 0;
                }

                if (room <= 0) {
                    continue;
                }

                var take = Math.min(need, room);
                for (var c = 0; c < n; c++) {
                    if (kind[c] == k) {
                        target[c] -= (target[c] - columns.min[c]) * take / room;
                    }
                }

                need -= take;
            }
        }

        return target;
    }

    /** The fixed layout (CSS 2.1, 17.5.2.1): the column elements and the first row decide, the rest share the room. */
    private static Layout fixedLayout(CssBlock box, CssTableGrid grid, double edges, double width) {
        var n = grid.columns;
        var room = Math.max(0, width - edges);
        var columns = new double[n];
        Arrays.fill(columns, Double.NaN);
        for (var c = 0; c < n; c++) {
            var length = grid.columnStyles[c].width();
            if (!length.isAuto() && !length.isNone()) {
                columns[c] = Math.max(0, length.resolve(room));
            }
        }

        if (!grid.rows.isEmpty()) {
            var spacing = box.style.borderCollapse ? 0 : box.style.borderSpacingX;
            for (var cell : grid.starting.get(0)) {
                var length = cell.style().width;
                if (length.isAuto() || length.isNone()) {
                    continue;
                }

                var insets = insets(cell, box.style.borderCollapse, room);
                var cellWidth = Math.max(0, length.resolve(room) + (cell.style().borderBox ? 0 : insets.left + insets.right) - spacing * (cell.columnSpan - 1));
                for (var c = cell.column; c < cell.column + cell.columnSpan; c++) {
                    if (Double.isNaN(columns[c])) {
                        columns[c] = cellWidth / cell.columnSpan;
                    }
                }
            }
        }

        var given = 0.0;
        var open = 0;
        for (var value : columns) {
            given += orZero(value);
            open += Double.isNaN(value) ? 1 : 0;
        }

        var share = open > 0 ? Math.max(0, room - given) / open : 0;
        for (var c = 0; c < n; c++) {
            columns[c] = Double.isNaN(columns[c]) ? share : columns[c];
        }

        var used = sum(columns);
        if (open == 0 && used < room && used > 0) {
            // Every column has a width and they fall short: they grow in proportion.
            for (var c = 0; c < n; c++) {
                columns[c] *= room / used;
            }

            used = room;
        }

        return new Layout(Math.max(width, used + edges), columns);
    }
}
