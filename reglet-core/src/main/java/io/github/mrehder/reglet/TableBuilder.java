package io.github.mrehder.reglet;

import java.util.ArrayList;
import java.util.List;

/** Fluent builder for a table. */
public final class TableBuilder {
    private final List<TableRow> rows = new ArrayList<>();
    private List<Length> columnWidths;

    TableBuilder() {}

    /** Adds a header row with the specified cell texts. */
    public TableBuilder header(String... cells) {
        return addRow(cells, true);
    }

    /** Adds a data row with the specified cell texts. */
    public TableBuilder row(String... cells) {
        return addRow(cells, false);
    }

    /** Sets optional column widths. */
    public TableBuilder columnWidths(Length... widths) {
        columnWidths = List.of(widths);
        return this;
    }

    /** Creates the table. */
    public TableBlock build() {
        return new TableBlock(rows).withColumnWidths(columnWidths);
    }

    private TableBuilder addRow(String[] cells, boolean isHeader) {
        List<TableCell> row = new ArrayList<>();
        for (String cell : cells) {
            row.add(new TableCell(cell));
        }
        rows.add(new TableRow(row).withHeader(isHeader));
        return this;
    }
}
