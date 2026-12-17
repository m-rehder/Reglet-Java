package com.maganati.reglet.css;

import java.util.ArrayList;
import java.util.List;

/** A table: its captions, columns and row groups, in the order of the source (CSS 2.1, 17.2). */
final class CssTable {
    final List<CssBlock> captions = new ArrayList<>();
    final List<Column> columns = new ArrayList<>();
    final List<RowGroup> groups = new ArrayList<>();

    /** A column element (or its column group when it has none) standing for {@code span} columns; {@code group} may be null. */
    record Column(CssStyle style, CssStyle group, int span) {}

    /** A header, footer or body group. */
    static final class RowGroup {
        final CssStyle style;
        final CssDisplay kind;
        final List<Row> rows = new ArrayList<>();

        RowGroup(CssStyle style, CssDisplay kind) {
            this.style = style;
            this.kind = kind;
        }
    }

    static final class Row {
        final CssStyle style;
        final List<Cell> cells = new ArrayList<>();

        Row(CssStyle style) {
            this.style = style;
        }
    }

    /** A cell: its content as a block box, and how many columns and rows it spans (0 rows: to the end of its group). */
    record Cell(CssBlock block, int columnSpan, int rowSpan) {}
}
