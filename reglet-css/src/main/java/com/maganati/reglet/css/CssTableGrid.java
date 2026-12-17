package com.maganati.reglet.css;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The grid of a table (CSS 2.1, 17.5, the cell placement of HTML): its rows in display order (the first header group first, the
 * first footer group last), the cells at their slots, and the styles of the columns.
 */
final class CssTableGrid {
    /** A cell placed in the grid of its table. */
    static final class Cell {
        /** The cell's place in {@link CssTableGrid#cells}. */
        final int index;
        final CssBlock block;
        final int row;
        final int column;
        final int rowSpan;
        final int columnSpan;

        /** Top, right, bottom, left: the cell's own borders, or in the collapsing model the borders that won its edges. */
        CssBorder[] edges = new CssBorder[4];

        Cell(CssBlock block, int index, int row, int column, int rowSpan, int columnSpan) {
            this.block = block;
            this.index = index;
            this.row = row;
            this.column = column;
            this.rowSpan = rowSpan;
            this.columnSpan = columnSpan;
        }

        CssStyle style() {
            return block.style;
        }

        int lastRow() {
            return row + rowSpan - 1;
        }

        boolean isEmpty() {
            return block.inlines == null && block.children.isEmpty();
        }
    }

    record Row(CssStyle style, CssTable.RowGroup group) {}

    /** The column element of a column, and its column group; either may be null. */
    record Column(CssStyle own, CssStyle group) {
        CssLength width() {
            return own != null ? own.width : group != null ? group.width : CssLength.AUTO;
        }
    }

    /** The widest border on each outer edge of a table. */
    record Outer(double top, double right, double bottom, double left) {
        static final Outer NONE = new Outer(0, 0, 0, 0);
    }

    final List<Row> rows = new ArrayList<>();

    /** The rows of the header group, which come first and repeat on every page the table continues on. */
    int headerRows;
    final List<Cell> cells = new ArrayList<>();

    /** The cells that start in each row, and those that end in it. */
    final List<List<Cell>> starting = new ArrayList<>();
    final List<List<Cell>> ending = new ArrayList<>();

    /**
     * For the first row of a block of rows that cells spanning rows join together, the last row of the block; -1 for the other
     * rows. Such a block moves to the next page as a whole.
     */
    int[] blockEnd;
    int columns;
    Column[] columnStyles;
    private int[][] slots;

    /** The number of slots the grid takes when its borders collapse. */
    long slotCount() {
        return (long) rows.size() * columns;
    }

    static CssTableGrid build(CssTable table) {
        var grid = new CssTableGrid();
        var header = table.groups.stream().filter(group -> group.kind == CssDisplay.TABLE_HEADER_GROUP).findFirst().orElse(null);
        var footer = table.groups.stream().filter(group -> group.kind == CssDisplay.TABLE_FOOTER_GROUP).findFirst().orElse(null);
        if (header != null) {
            grid.add(header);
            grid.headerRows = grid.rows.size();
        }

        for (var group : table.groups) {
            if (group != header && group != footer) {
                grid.add(group);
            }
        }

        if (footer != null) {
            grid.add(footer);
        }

        var columnCount = 0;
        for (var column : table.columns) {
            columnCount += column.span();
        }

        grid.columns = Math.max(grid.columns, Math.min(columnCount, 1000));
        grid.columnStyles = new Column[grid.columns];
        Arrays.fill(grid.columnStyles, new Column(null, null));
        var index = 0;
        for (var column : table.columns) {
            for (var i = 0; i < column.span() && index < grid.columns; i++, index++) {
                grid.columnStyles[index] = new Column(column.style() == column.group() ? null : column.style(), column.group());
            }
        }

        var rows = grid.rows.size();
        for (var r = 0; r < rows; r++) {
            grid.starting.add(new ArrayList<>());
            grid.ending.add(new ArrayList<>());
        }

        for (var cell : grid.cells) {
            grid.starting.get(cell.row).add(cell);
            grid.ending.get(cell.lastRow()).add(cell);
        }

        grid.blockEnd = new int[rows];
        Arrays.fill(grid.blockEnd, -1);
        var start = 0;
        var end = -1;
        for (var r = 0; r < rows; r++) {
            if (r > end) {
                start = r;
            }

            end = Math.max(end, r);
            for (var cell : grid.starting.get(r)) {
                end = Math.max(end, cell.lastRow());
            }

            grid.blockEnd[start] = end;
        }

        return grid;
    }

    /** Adds the rows of a group: each row's cells take the first free slots from the left; a slot stays taken while a cell above spans it. */
    private void add(CssTable.RowGroup group) {
        var groupEnd = rows.size() + group.rows.size() - 1;
        var taken = new int[1000];
        for (var row : group.rows) {
            var r = rows.size();
            rows.add(new Row(row.style, group));
            var column = 0;
            for (var cell : row.cells) {
                while (column < 1000 && taken[column] > r) {
                    column++;
                }

                if (column >= 1000) {
                    break;
                }

                var span = Math.min(cell.columnSpan(), 1000 - column);
                var last = cell.rowSpan() == 0 ? groupEnd : Math.min(groupEnd, r + Math.max(1, cell.rowSpan()) - 1);
                cells.add(new Cell(cell.block(), cells.size(), r, column, last - r + 1, span));
                Arrays.fill(taken, column, column + span, last + 1);
                column += span;
                columns = Math.max(columns, column);
            }
        }
    }

    private Cell at(int row, int column) {
        if (slots == null) {
            // The slots of the grid, taken only for collapsing borders (they are what finds a cell's neighbours).
            slots = new int[rows.size()][columns];
            for (var line : slots) {
                Arrays.fill(line, -1);
            }

            for (var cell : cells) {
                for (var r = cell.row; r <= cell.lastRow(); r++) {
                    Arrays.fill(slots[r], cell.column, cell.column + cell.columnSpan, cell.index);
                }
            }
        }

        return row >= 0 && row < rows.size() && column >= 0 && column < columns && slots[row][column] >= 0 ? cells.get(slots[row][column]) : null;
    }

    /** The cells' own borders as their edges (the separated model). */
    void separateBorders() {
        for (var cell : cells) {
            cell.edges = cell.style().border.clone();
        }
    }

    /**
     * The collapsing model (CSS 2.1, 17.6.2.1): each edge of a cell takes the border that wins among those meeting there, in the
     * order cell, row, row group, column, column group, table; the cell above or to the left wins a tie. Returns the widest
     * border on each outer edge of the table.
     */
    Outer collapseBorders(CssStyle table) {
        double outerTop = 0;
        double outerRight = 0;
        double outerBottom = 0;
        double outerLeft = 0;
        var candidates = new ArrayList<CssBorder>();
        for (var cell : cells) {
            var own = cell.style().border;
            var row = rows.get(cell.row);
            var lastRow = rows.get(cell.lastRow());

            // Top.
            candidates.clear();
            var above = at(cell.row - 1, cell.column);
            if (above != null) {
                candidates.add(above.style().border[2]);
            }

            candidates.add(own[0]);
            var before = cell.row > 0 ? rows.get(cell.row - 1) : null;
            if (before != null) {
                candidates.add(before.style.border[2]);
            }

            candidates.add(row.style.border[0]);
            if (before == null || before.group != row.group) {
                if (before != null) {
                    candidates.add(before.group.style.border[2]);
                }

                candidates.add(row.group.style.border[0]);
            }

            if (before == null) {
                column(candidates, cell.column, 0);
                candidates.add(table.border[0]);
            }

            cell.edges[0] = winner(candidates);

            // Bottom.
            candidates.clear();
            candidates.add(own[2]);
            var below = at(cell.lastRow() + 1, cell.column);
            if (below != null) {
                candidates.add(below.style().border[0]);
            }

            candidates.add(lastRow.style.border[2]);
            var after = cell.lastRow() < rows.size() - 1 ? rows.get(cell.lastRow() + 1) : null;
            if (after != null) {
                candidates.add(after.style.border[0]);
            }

            if (after == null || after.group != lastRow.group) {
                candidates.add(lastRow.group.style.border[2]);
                if (after != null) {
                    candidates.add(after.group.style.border[0]);
                }
            }

            if (after == null) {
                column(candidates, cell.column, 2);
                candidates.add(table.border[2]);
            }

            cell.edges[2] = winner(candidates);

            // Left.
            candidates.clear();
            var left = at(cell.row, cell.column - 1);
            if (left != null) {
                candidates.add(left.style().border[1]);
            }

            candidates.add(own[3]);
            if (cell.column == 0) {
                candidates.add(row.style.border[3]);
                candidates.add(row.group.style.border[3]);
            }

            column(candidates, cell.column - 1, 1);
            column(candidates, cell.column, 3);
            if (cell.column == 0) {
                candidates.add(table.border[3]);
            }

            cell.edges[3] = winner(candidates);

            // Right.
            var lastColumn = cell.column + cell.columnSpan - 1;
            candidates.clear();
            candidates.add(own[1]);
            var right = at(cell.row, lastColumn + 1);
            if (right != null) {
                candidates.add(right.style().border[3]);
            }

            if (lastColumn == columns - 1) {
                candidates.add(row.style.border[1]);
                candidates.add(row.group.style.border[1]);
            }

            column(candidates, lastColumn, 1);
            column(candidates, lastColumn + 1, 3);
            if (lastColumn == columns - 1) {
                candidates.add(table.border[1]);
            }

            cell.edges[1] = winner(candidates);
            outerTop = before == null ? Math.max(outerTop, cell.edges[0].used()) : outerTop;
            outerBottom = after == null ? Math.max(outerBottom, cell.edges[2].used()) : outerBottom;
            outerLeft = cell.column == 0 ? Math.max(outerLeft, cell.edges[3].used()) : outerLeft;
            outerRight = lastColumn == columns - 1 ? Math.max(outerRight, cell.edges[1].used()) : outerRight;
        }

        return new Outer(outerTop, outerRight, outerBottom, outerLeft);
    }

    private void column(List<CssBorder> candidates, int column, int side) {
        if (column >= 0 && column < columns) {
            var styles = columnStyles[column];
            if (styles.own != null) {
                candidates.add(styles.own.border[side]);
            }

            if (styles.group != null) {
                candidates.add(styles.group.border[side]);
            }
        }
    }

    private static CssBorder winner(List<CssBorder> candidates) {
        var best = CssBorder.NONE;
        for (var border : candidates) {
            if (border.style() == CssBorder.Style.HIDDEN) {
                return CssBorder.NONE;
            }

            if (border.used() > best.used() || (border.used() == best.used() && border.used() > 0 && rank(border.style()) > rank(best.style()))) {
                best = border;
            }
        }

        return best;
    }

    private static int rank(CssBorder.Style style) {
        return switch (style) {
            case DOUBLE -> 4;
            case SOLID -> 3;
            case DASHED -> 2;
            case DOTTED -> 1;
            default -> 0;
        };
    }
}
