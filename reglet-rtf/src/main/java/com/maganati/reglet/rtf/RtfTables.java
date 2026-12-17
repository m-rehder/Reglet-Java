package com.maganati.reglet.rtf;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Length;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.internal.BlockCollector;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.rtf.RtfFormats.Border;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;

/** The tables of the RTF reader: rows by the edges of their cells, put on one grid when the table ends. */
final class RtfTables {
    /** The definition of a row ({@code \trowd}), in twips. */
    static final class RowDefinition {
        int left;
        int gap;
        boolean header;
        boolean keep;
        int height;
        final List<CellDefinition> cells = new ArrayList<>();
    }

    static final class CellDefinition {
        int edge;
        boolean verticalFirst;
        boolean verticalContinue;
        boolean horizontalContinue;
        int background;
        TableCellVerticalAlignment alignment = TableCellVerticalAlignment.TOP;
        boolean hasBorders;
        Border top;
        Border left;
        Border bottom;
        Border right;
    }

    /** A cell on the grid, which grows with the cells merged into it. */
    private static final class PlacedCell {
        final List<Block> blocks;
        final CellDefinition definition;
        int columnSpan;
        int rowSpan = 1;

        PlacedCell(List<Block> blocks, int span, CellDefinition definition) {
            this.blocks = blocks;
            this.columnSpan = span;
            this.definition = definition;
        }
    }

    private record Row(List<List<Block>> cells, RowDefinition definition) {}

    private record GridRow(Row row, int left, List<Integer> edges) {}

    /** A table being read. */
    static final class TableBuilder {
        BlockCollector cell = new BlockCollector();
        private List<List<Block>> cells = new ArrayList<>();
        private final List<Row> rows = new ArrayList<>();

        void endCell() {
            cells.add(cell.toList());
            cell = new BlockCollector();
        }

        void endRow(RowDefinition definition) {
            if (!cell.isEmpty()) {
                endCell();
            }
            if (!cells.isEmpty()) {
                rows.add(new Row(cells, definition));
            }
            cells = new ArrayList<>();
        }
    }

    private final IntFunction<Color> colors;
    private long cells;

    RtfTables(IntFunction<Color> colors) {
        this.colors = colors;
    }

    void countCells(int count) {
        cells += count;
        if (cells > ResourceLimits.DEFAULT.maxTableCells()) {
            throw new DocumentValidationException("RTF: the tables have too many cells.", "input");
        }
    }

    ParagraphBorder borderOf(Border border) {
        if (!Border.isDrawn(border)) {
            return null;
        }
        Color color = colors.apply(border.color());
        return new ParagraphBorder(border.style(), Length.fromPoints(Math.max(border.width(), 1) / 20.0), color != null ? color : Color.BLACK);
    }

    private static Length twips(int twips) {
        return Length.fromPoints(twips / 20.0);
    }

    private static CellDefinition definitionAt(RowDefinition definition, int index) {
        return definition != null && index < definition.cells.size() ? definition.cells.get(index) : null;
    }

    /** The table; null when it has no rows. */
    TableBlock build(TableBuilder builder) {
        builder.endRow(builder.rows.isEmpty() ? null : builder.rows.getLast().definition());
        if (builder.rows.isEmpty()) {
            return null;
        }

        // The grid: every cell edge of every row.
        List<GridRow> rows = new ArrayList<>();
        TreeSet<Integer> grid = new TreeSet<>();
        for (Row row : builder.rows) {
            RowDefinition definition = row.definition();
            boolean atMargin = definition != null && definition.left == -definition.gap;
            int left = definition == null || atMargin ? 0 : definition.left;
            List<Integer> edges = new ArrayList<>();
            int previous = left;
            int count = Math.max(row.cells().size(), definition != null ? definition.cells.size() : 0);

            // The cells \cellx defines beyond the row's own are made empty: they count too.
            countCells(count - row.cells().size());
            for (int i = 0; i < count; i++) {
                CellDefinition cell = definitionAt(definition, i);
                int edge = cell != null ? cell.edge - (atMargin ? definition.left : 0) : previous + 1440;
                previous = Math.max(edge, previous + 1);
                edges.add(previous);
            }
            grid.add(left);
            grid.addAll(edges);
            rows.add(new GridRow(row, left, edges));
        }
        List<Integer> columns = new ArrayList<>(grid);
        Map<Integer, Integer> index = new HashMap<>();
        for (int i = 0; i < columns.size(); i++) {
            index.put(columns.get(i), i);
        }
        List<List<PlacedCell>> placed = new ArrayList<>();
        Map<Integer, PlacedCell> open = new HashMap<>();
        for (GridRow row : rows) {
            placed.add(place(row, index, open));
        }

        // One border for the table when every cell has the same (or none), else each cell its own.
        Set<List<Border>> specs = new HashSet<>();
        for (List<PlacedCell> row : placed) {
            for (PlacedCell cell : row) {
                CellDefinition definition = cell.definition;
                specs.add(definition != null && definition.hasBorders ? Arrays.asList(definition.top, definition.left, definition.bottom, definition.right) : Arrays.asList(null, null, null, null));
            }
        }
        List<Border> only = specs.size() == 1 ? specs.iterator().next() : null;
        boolean uniform = only != null && new HashSet<>(only).size() == 1;
        ParagraphBorder tableBorder = uniform ? borderOf(only.get(0)) : null;

        List<TableRow> tableRows = new ArrayList<>();
        for (int i = 0; i < placed.size(); i++) {
            RowDefinition definition = rows.get(i).row().definition();
            TableRow row = new TableRow(placed.get(i).stream().map(cell -> cell(cell, uniform)).toList());
            if (definition != null) {
                row = row.withHeader(definition.header).withKeepTogether(definition.keep);
                if (definition.height != 0) {
                    row = row.withHeight(twips(Math.abs(definition.height))).withHeightRule(definition.height < 0 ? TableRowHeightRule.EXACTLY : TableRowHeightRule.AT_LEAST);
                }
            }
            tableRows.add(row);
        }
        List<Length> widths = new ArrayList<>();
        for (int i = 1; i < columns.size(); i++) {
            widths.add(twips(columns.get(i) - columns.get(i - 1)));
        }
        TableBlock table = new TableBlock(tableRows).withBorder(tableBorder != null ? tableBorder : new ParagraphBorder(BorderStyle.NONE))
                .withLeftIndent(columns.get(0) != 0 ? twips(columns.get(0)) : null);
        return !widths.isEmpty() && TableLayout.logicalColumns(table) == widths.size() ? table.withColumnWidths(widths) : table;
    }

    private static List<PlacedCell> place(GridRow gridRow, Map<Integer, Integer> index, Map<Integer, PlacedCell> open) {
        List<List<Block>> cells = gridRow.row().cells();
        List<PlacedCell> row = new ArrayList<>();
        int column = index.get(gridRow.left());
        for (int i = 0; i < gridRow.edges().size(); i++) {
            CellDefinition definition = definitionAt(gridRow.row().definition(), i);
            int right = index.get(gridRow.edges().get(i));
            int span = Math.max(1, right - column);
            PlacedCell above = definition != null && definition.verticalContinue ? open.get(column) : null;
            if (definition != null && definition.horizontalContinue && !row.isEmpty()) {
                row.getLast().columnSpan += span;
            } else if (above != null) {
                above.rowSpan++;
            } else {
                PlacedCell cell = new PlacedCell(i < cells.size() ? cells.get(i) : List.of(), span, definition);
                row.add(cell);
                if (definition != null && definition.verticalFirst) {
                    open.put(column, cell);
                } else {
                    open.remove(column);
                }
            }
            column = right;
        }
        return row;
    }

    private TableCell cell(PlacedCell placed, boolean uniformBorders) {
        TableCell cell = (placed.blocks.isEmpty() ? new TableCell("") : new TableCell(placed.blocks)).withColumnSpan(placed.columnSpan).withRowSpan(placed.rowSpan);
        CellDefinition definition = placed.definition;
        if (definition == null) {
            return cell;
        }
        ParagraphBorders borders = uniformBorders || !definition.hasBorders ? null : new ParagraphBorders().withTop(borderOf(definition.top)).withLeft(borderOf(definition.left))
                .withBottom(borderOf(definition.bottom)).withRight(borderOf(definition.right));
        return cell.withBackground(colors.apply(definition.background)).withVerticalAlignment(definition.alignment).withBorders(borders);
    }
}
