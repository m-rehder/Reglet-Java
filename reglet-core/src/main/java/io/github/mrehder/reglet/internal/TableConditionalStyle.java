package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TableStyle;
import io.github.mrehder.reglet.TableStyleArea;
import java.util.List;
import java.util.Objects;

/**
 * The conditional table formats (phase Y, Y05): header row, banded rows, last row and first/last
 * column. The banding counts the data rows (leading header rows excluded), so a table with and without
 * a header starts banding on its first data row. Internal API.
 */
public final class TableConditionalStyle {
    private TableConditionalStyle() {}

    /** Whether the data row at {@code rowIndex} carries the band background. */
    public static boolean isBanded(TableBlock table, int rowIndex) {
        List<TableRow> rows = table.rows();
        if (rowIndex < 0 || rowIndex >= rows.size() || rows.get(rowIndex).isHeader()) {
            return false;
        }
        int headerCount = 0;
        while (headerCount < rows.size() && rows.get(headerCount).isHeader()) {
            headerCount++;
        }
        return (rowIndex - headerCount) % 2 == 0;
    }

    /** The conditional formatting of the area a cell belongs to, or null when the style has no such area. */
    public static TableStyleArea areaOf(TableBlock table, TableStyle style, TableRow row, int rowIndex, int columnIndex, int columnCount) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(row, "row");
        if (style == null) {
            return null;
        }
        if (row.isHeader()) {
            return style.headerRow();
        }
        if (rowIndex == table.rows().size() - 1 && style.lastRow() != null) {
            return style.lastRow();
        }
        if (isBanded(table, rowIndex) && style.bandRow() != null) {
            return style.bandRow();
        }
        if (columnIndex == 0 && style.firstColumn() != null) {
            return style.firstColumn();
        }
        if (columnIndex == columnCount - 1 && style.lastColumn() != null) {
            return style.lastColumn();
        }
        return null;
    }
}
