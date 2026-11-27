package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.CellReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/** A worksheet: addressed cells, merged ranges, column widths, row heights, images and the page setup. */
public final class Worksheet {
    private final TreeMap<Long, WorksheetCell> cells = new TreeMap<>();
    private final List<CellRange> merged = new ArrayList<>();
    private final Map<Integer, Double> columnWidths = new TreeMap<>();
    private final Map<Integer, Double> rowHeights = new TreeMap<>();
    private final List<WorksheetImage> images = new ArrayList<>();
    private final String name;
    private final Workbook workbook;
    private SheetPageSetup pageSetup = new SheetPageSetup();

    Worksheet(String name, Workbook workbook) {
        this.name = name;
        this.workbook = workbook;
    }

    /** Internal API: the workbook the sheet belongs to (for references to other sheets). */
    public Workbook workbook() {
        return workbook;
    }

    /** The sheet name. */
    public String name() {
        return name;
    }

    /** The cell at a 1-based row and column; it is created when it does not exist yet. */
    public WorksheetCell cell(int row, int column) {
        CellReference.check(row, column);
        return cells.computeIfAbsent(key(row, column), key -> new WorksheetCell(row, column, this));
    }

    /** The cell at an A1 reference such as {@code B3}; it is created when it does not exist yet. */
    public WorksheetCell cell(String reference) {
        CellReference.Address address = CellReference.parse(reference);
        return cell(address.row(), address.column());
    }

    /** The cells that exist, by row and then column. */
    public Collection<WorksheetCell> cells() {
        return Collections.unmodifiableCollection(cells.values());
    }

    /** Merged ranges, in the order they were merged. */
    public List<CellRange> mergedRanges() {
        return Collections.unmodifiableList(merged);
    }

    /**
     * Column widths as Excel shows them (characters of the default font's digit width), by 1-based column; a
     * column without one has the default width (8.43). Modifiable.
     */
    public Map<Integer, Double> columnWidths() {
        return columnWidths;
    }

    /** Row heights in points, by 1-based row; a row without one is as high as its content. Modifiable. */
    public Map<Integer, Double> rowHeights() {
        return rowHeights;
    }

    /** Images anchored at cells. Modifiable. */
    public List<WorksheetImage> images() {
        return images;
    }

    /** Paper, orientation, scaling, margins, print area and repeated rows. */
    public SheetPageSetup pageSetup() {
        return pageSetup;
    }

    /** Replaces the page setup. */
    public void setPageSetup(SheetPageSetup value) {
        pageSetup = Objects.requireNonNull(value, "value");
    }

    /**
     * Merges a range such as {@code A1:C1}; the top-left cell keeps the value.
     *
     * @throws IllegalArgumentException the range is one cell or overlaps a merged range
     */
    public void merge(String range) {
        CellRange parsed = CellRange.parse(range);
        if (parsed.isSingleCell()) {
            throw new IllegalArgumentException("A merged range needs more than one cell.");
        }
        if (merged.stream().anyMatch(existing -> existing.overlaps(parsed))) {
            throw new IllegalArgumentException("The range " + parsed + " overlaps a merged range.");
        }
        merged.add(parsed);
    }

    /** Changes the style of every cell in a range such as {@code A1:D4} (creating the cells). */
    public void setStyle(String range, UnaryOperator<CellStyle> change) {
        Objects.requireNonNull(change, "change");
        CellRange parsed = CellRange.parse(range);
        for (int row = parsed.firstRow(); row <= parsed.lastRow(); row++) {
            for (int column = parsed.firstColumn(); column <= parsed.lastColumn(); column++) {
                WorksheetCell cell = cell(row, column);
                cell.setStyle(change.apply(cell.style()));
            }
        }
    }

    /** Draws a border around a range: the outer side of each edge cell gets the line. */
    public void setOutsideBorder(String range, CellBorderLine line) {
        Objects.requireNonNull(line, "line");
        CellRange parsed = CellRange.parse(range);
        for (int row = parsed.firstRow(); row <= parsed.lastRow(); row++) {
            for (int column = parsed.firstColumn(); column <= parsed.lastColumn(); column++) {
                if (row != parsed.firstRow() && row != parsed.lastRow() && column != parsed.firstColumn() && column != parsed.lastColumn()) {
                    continue;
                }
                WorksheetCell cell = cell(row, column);
                CellBorders border = cell.style().border();
                cell.setStyle(cell.style().withBorder(border
                    .withTop(row == parsed.firstRow() ? line : border.top())
                    .withBottom(row == parsed.lastRow() ? line : border.bottom())
                    .withLeft(column == parsed.firstColumn() ? line : border.left())
                    .withRight(column == parsed.lastColumn() ? line : border.right())));
            }
        }
    }

    /** Internal API: the cell if it exists, without creating it. */
    public WorksheetCell find(int row, int column) {
        return cells.get(key(row, column));
    }

    private static long key(int row, int column) {
        return (long) row << 32 | column;
    }
}
