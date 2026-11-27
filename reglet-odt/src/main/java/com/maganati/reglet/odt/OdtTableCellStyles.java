package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.Typography;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.TableConditionalStyle;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Collects and writes the automatic ODT cell, row and table styles for the table features Y01–Y04 (vertical alignment,
 * background, padding, borders, row height, width in percent). A cell without direct formatting keeps the fixed
 * {@code Cell}/{@code CellR}/{@code CellU}/{@code CellRU} styles; cells with direct formatting get their own style
 * ({@code TC1}, …).
 */
final class OdtTableCellStyles {
    private record Padding(double horizontal, double vertical) {}

    private record CellKey(Color background, Padding padding, String borders, TableCellVerticalAlignment verticalAlignment,
            String areaBorder, String areaText) {}

    private record RowKey(Double height, TableRowHeightRule rule, boolean keepTogether) {}

    private record TableKey(Double widthPercent, String border, Double cellPaddingHorizontal, Double cellPaddingVertical,
            Double leftIndent, Double fixedWidth, String parent) {
        boolean isEmpty() {
            return widthPercent == null && border.isEmpty() && cellPaddingHorizontal == null && cellPaddingVertical == null
                    && leftIndent == null && fixedWidth == null;
        }
    }

    private static final CellKey DEFAULT_CELL_KEY = new CellKey(null, null, "", TableCellVerticalAlignment.TOP, "", "");

    private final Map<CellKey, String> cells = new LinkedHashMap<>();
    private final Map<RowKey, String> rows = new LinkedHashMap<>();
    private final Map<TableKey, String> tables = new LinkedHashMap<>();
    private final int cellStart;
    private final int rowStart;
    private final int tableStart;

    private OdtTableCellStyles(int cellStart, int rowStart, int tableStart) {
        this.cellStart = cellStart;
        this.rowStart = rowStart;
        this.tableStart = tableStart;
    }

    /** An empty set (for writer passes without tables). */
    static final OdtTableCellStyles EMPTY = new OdtTableCellStyles(0, 0, 0);

    /** Collects the styles of all tables in the given block groups. */
    static OdtTableCellStyles collect(List<? extends List<Block>> groups, OdtBreakPlan breaks, int cellStart, int rowStart, int tableStart) {
        Objects.requireNonNull(breaks, "breaks");
        OdtTableCellStyles styles = new OdtTableCellStyles(cellStart, rowStart, tableStart);
        for (List<Block> blocks : groups) {
            walk(blocks, breaks, styles);
        }
        return styles;
    }

    /** Name of the cell style (default position style if there is no direct formatting). */
    String cellStyleName(TableBlock table, TableCell cell, boolean lastColumn, boolean lastRow, Color background, TableStyleArea area) {
        CellKey key = cellKeyOf(table, cell, background, area);
        if (key.equals(DEFAULT_CELL_KEY)) {
            return "Cell" + (lastColumn ? "R" : "") + (lastRow ? "U" : "");
        }
        return cells.getOrDefault(key, "Cell");
    }

    /** Name of the row style, or null if the row has neither a height nor KeepTogether. */
    String rowStyleName(TableBlock table, TableRow row, boolean lastRow) {
        RowKey key = rowKeyOf(table, row, lastRow);
        return key != null ? rows.get(key) : null;
    }

    // A minimum height is for the content (as in Word), ODF's min-row-height for the whole row: the cells' top and
    // bottom padding and the table's grid above the row go into it. An exact height already includes both.
    private static RowKey rowKeyOf(TableBlock table, TableRow row, boolean lastRow) {
        if (row.height() == null && !row.keepTogether()) {
            return null;
        }
        Double height = null;
        if (row.height() != null) {
            height = row.heightRule() != TableRowHeightRule.EXACTLY ? row.height().points() + rowExtra(table, row, lastRow) : row.height().points();
        }
        return new RowKey(height, row.heightRule(), row.keepTogether());
    }

    /**
     * What a row needs beyond its content minimum: the largest top and bottom padding of its cells, the table's grid
     * above it and, in the table's last row, the widest border below it, which Word adds to the table and LibreOffice
     * draws inside the row.
     */
    // shortcut: the grid is the table's border, not a conditional area's; measure those when a styled table needs it.
    static double rowExtra(TableBlock table, TableRow row, boolean lastRow) {
        ParagraphBorder tableBorder = table.border() != null ? table.border()
                : table.style() != null && table.style().border() != null ? table.style().border()
                : new ParagraphBorder(BorderStyle.SINGLE, Typography.TABLE_BORDER_WIDTH, null);
        double padding = row.cells().isEmpty()
                ? TableLayout.cellPadding(table, null).vertical().points()
                : row.cells().stream().mapToDouble(cell -> TableLayout.cellPadding(table, cell).vertical().points()).max().getAsDouble();
        double border = width(tableBorder);
        double below = 0;
        if (lastRow) {
            below = row.cells().isEmpty() ? width(tableBorder)
                    : row.cells().stream().mapToDouble(cell -> width(cell.borders() != null && cell.borders().bottom() != null
                            ? cell.borders().bottom() : tableBorder)).max().getAsDouble();
        }
        return (2 * padding) + border + below;
    }

    private static double width(ParagraphBorder border) {
        return border.style() == BorderStyle.NONE ? 0 : border.width().points();
    }

    /** Name of the table style, or null if the table has no width/border/padding. */
    String tableStyleName(TableBlock table, String parent) {
        TableKey key = tableKeyOf(table, parent);
        return key.isEmpty() ? null : tables.get(key);
    }

    // ODF has the padding only on the cells: a cell takes its own, or else the table's.
    private static CellKey cellKeyOf(TableBlock table, TableCell cell, Color background, TableStyleArea area) {
        TableLayout.Padding padding = TableLayout.cellPadding(table, cell);
        Padding key = !padding.horizontal().equals(Typography.TABLE_CELL_PADDING_HORIZONTAL)
                || !padding.vertical().equals(Typography.TABLE_CELL_PADDING_VERTICAL)
                ? new Padding(padding.horizontal().points(), padding.vertical().points()) : null;
        ParagraphBorder tableBorder = table.border() != null ? table.border() : table.style() != null ? table.style().border() : null;
        // A table without borders clears the default grid on every side of its cells.
        String areaBorder = area != null && area.border() != null ? borderKey(area.border())
                : tableBorder != null && tableBorder.style() == BorderStyle.NONE ? "none" : "";
        return new CellKey(background, key, bordersKey(cell.borders()), cell.verticalAlignment(), areaBorder, areaTextKey(area));
    }

    /** The key of the conditional text formatting of an area. */
    private static String areaTextKey(TableStyleArea area) {
        if (area == null || (!Boolean.TRUE.equals(area.bold()) && !Boolean.TRUE.equals(area.italic()) && area.textColor() == null)) {
            return "";
        }

        List<String> parts = new ArrayList<>(3);
        if (Boolean.TRUE.equals(area.bold())) {
            parts.add("bold");
        }
        if (Boolean.TRUE.equals(area.italic())) {
            parts.add("italic");
        }
        if (area.textColor() != null) {
            parts.add(area.textColor().toString());
        }
        return String.join(",", parts);
    }

    private static TableKey tableKeyOf(TableBlock table, String parent) {
        TableStyle style = table.style();
        Length styleBorderPadding = style != null ? style.cellPadding() : null;
        Length horizontal = table.cellPaddingHorizontal() != null ? table.cellPaddingHorizontal()
                : table.cellPadding() != null ? table.cellPadding() : styleBorderPadding;
        Length vertical = table.cellPaddingVertical() != null ? table.cellPaddingVertical()
                : table.cellPadding() != null ? table.cellPadding() : styleBorderPadding;
        Double fixedWidth = null;
        if (table.fixedColumnWidths() && table.columnWidths() != null && !table.columnWidths().isEmpty()
                && table.columnWidths().size() == TableLayout.logicalColumns(table)) {
            double sum = 0;
            for (Length width : table.columnWidths()) {
                sum += width.points();
            }
            fixedWidth = sum;
        }
        return new TableKey(
                table.widthPercent(),
                borderKey(table.border() != null ? table.border() : style != null ? style.border() : null),
                horizontal != null ? horizontal.points() : null,
                vertical != null ? vertical.points() : null,
                table.leftIndent() != null ? table.leftIndent().points() : null,
                fixedWidth,
                parent != null ? parent : "");
    }

    private static void walk(List<Block> blocks, OdtBreakPlan breaks, OdtTableCellStyles styles) {
        for (Block block : blocks) {
            if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    walk(item.blocks(), breaks, styles);
                }
            } else if (block instanceof TableBlock table) {
                styles.registerTable(table, breaks.tableStyleName(table));
                int columnCount = TableLayout.logicalColumns(table);
                int rowIndex = 0;
                for (TableRow row : table.rows()) {
                    styles.registerRow(table, row, rowIndex == table.rows().size() - 1);
                    TableStyle style = table.style();
                    Color conditional = row.isHeader()
                            ? (style != null ? style.headerBackground() : null)
                            : TableConditionalStyle.isBanded(table, rowIndex) && style != null ? style.bandBackground() : null;
                    if (rowIndex == table.rows().size() - 1 && !row.isHeader() && style != null && style.lastRowBackground() != null) {
                        conditional = style.lastRowBackground();
                    }

                    int column = 0;
                    for (TableCell cell : row.cells()) {
                        int span = Math.max(1, cell.columnSpan());
                        Color styleBackground = conditional;
                        if (!row.isHeader() && column == 0 && style != null && style.firstColumnBackground() != null) {
                            styleBackground = style.firstColumnBackground();
                        } else if (!row.isHeader() && column + span - 1 == columnCount - 1 && style != null && style.lastColumnBackground() != null) {
                            styleBackground = style.lastColumnBackground();
                        }

                        TableStyleArea area = TableConditionalStyle.areaOf(table, style, row, rowIndex, column, columnCount);
                        styles.registerCell(table, cell, cell.background() != null ? cell.background() : styleBackground, area);
                        column += span;
                    }

                    rowIndex++;
                }

                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        walk(cell.blocks(), breaks, styles);
                    }
                }
            }
        }
    }

    private void registerCell(TableBlock table, TableCell cell, Color background, TableStyleArea area) {
        CellKey key = cellKeyOf(table, cell, background, area);
        if (!key.equals(DEFAULT_CELL_KEY) && !cells.containsKey(key)) {
            cells.put(key, "TC" + (cellStart + cells.size() + 1));
        }
    }

    private void registerRow(TableBlock table, TableRow row, boolean lastRow) {
        RowKey key = rowKeyOf(table, row, lastRow);
        if (key != null && !rows.containsKey(key)) {
            rows.put(key, "TR" + (rowStart + rows.size() + 1));
        }
    }

    private void registerTable(TableBlock table, String parent) {
        TableKey key = tableKeyOf(table, parent);
        if (!key.isEmpty() && !tables.containsKey(key)) {
            tables.put(key, "TT" + (tableStart + tables.size() + 1));
        }
    }

    /** Writes the collected cell, row and table styles. */
    void write(XmlWriter writer) {
        cells.forEach((key, name) -> writeCellStyle(writer, name, key));
        rows.forEach((key, name) -> writeRowStyle(writer, name, key));
        tables.forEach((key, name) -> writeTableStyle(writer, name, key));
    }

    private static void writeCellStyle(XmlWriter writer, String name, CellKey key) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table-cell");
        writer.writeStartElement("style", "table-cell-properties", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "vertical-align", OdtNamespaces.STYLE, verticalAlignmentValue(key.verticalAlignment()));

        if (key.background() != null) {
            writer.writeAttributeString("fo", "background-color", OdtNamespaces.FO, key.background().toString());
        }

        // Without its own padding, a cell style replaces the default one, which would have brought the padding.
        double horizontal = key.padding() != null ? key.padding().horizontal() : Typography.TABLE_CELL_PADDING_HORIZONTAL.points();
        double vertical = key.padding() != null ? key.padding().vertical() : Typography.TABLE_CELL_PADDING_VERTICAL.points();
        writer.writeAttributeString("fo", "padding-left", OdtNamespaces.FO, pointsText(horizontal));
        writer.writeAttributeString("fo", "padding-right", OdtNamespaces.FO, pointsText(horizontal));
        writer.writeAttributeString("fo", "padding-top", OdtNamespaces.FO, pointsText(vertical));
        writer.writeAttributeString("fo", "padding-bottom", OdtNamespaces.FO, pointsText(vertical));

        Set<String> writtenBorders = new HashSet<>();
        if (!key.borders().isEmpty()) {
            for (String side : key.borders().split("\\|", -1)) {
                String[] parts = side.split(":", 3);
                if (parts.length == 3) {
                    writer.writeAttributeString("fo", "border-" + parts[0], OdtNamespaces.FO,
                            parts[1].equals("none") ? "none" : parts[1] + " " + parts[2]);
                    writtenBorders.add(parts[0]);
                }
            }
        }

        // The conditional border of the area applies to all four sides, otherwise the default grid.
        String sideBorder = !key.areaBorder().isEmpty() ? key.areaBorder()
                : pointsText(Typography.TABLE_BORDER_WIDTH.points()) + " solid #000000";
        for (String side : new String[] {"top", "left", "bottom", "right"}) {
            if (!writtenBorders.contains(side)) {
                writer.writeAttributeString("fo", "border-" + side, OdtNamespaces.FO, sideBorder);
            }
        }

        writer.writeEndElement();

        if (!key.areaText().isEmpty()) {
            writer.writeStartElement("style", "text-properties", OdtNamespaces.STYLE);
            for (String part : key.areaText().split(",", -1)) {
                switch (part) {
                    case "bold" -> writer.writeAttributeString("fo", "font-weight", OdtNamespaces.FO, "bold");
                    case "italic" -> writer.writeAttributeString("fo", "font-style", OdtNamespaces.FO, "italic");
                    default -> writer.writeAttributeString("fo", "color", OdtNamespaces.FO, part);
                }
            }
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    private static void writeRowStyle(XmlWriter writer, String name, RowKey key) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table-row");
        writer.writeStartElement("style", "table-row-properties", OdtNamespaces.STYLE);
        if (key.height() != null) {
            boolean exactly = key.rule() == TableRowHeightRule.EXACTLY;
            writer.writeAttributeString("style", exactly ? "row-height" : "min-row-height", OdtNamespaces.STYLE, pointsText(key.height()));
            writer.writeAttributeString("style", "use-optimal-row-height", OdtNamespaces.STYLE, exactly ? "false" : "true");
        }

        if (key.keepTogether()) {
            writer.writeAttributeString("fo", "keep-together", OdtNamespaces.FO, "always");
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeTableStyle(XmlWriter writer, String name, TableKey key) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "table");
        if (!key.parent().isEmpty()) {
            writer.writeAttributeString("style", "parent-style-name", OdtNamespaces.STYLE, key.parent());
        }

        writer.writeStartElement("style", "table-properties", OdtNamespaces.STYLE);
        if (key.widthPercent() != null) {
            writer.writeAttributeString("style", "rel-width", OdtNamespaces.STYLE, NetFormat.fixed(key.widthPercent(), 2) + "%");
        }

        if (!key.border().isEmpty()) {
            writer.writeAttributeString("reglet", "border", OdtNamespaces.REGLET, key.border());
        }

        if (key.cellPaddingHorizontal() != null && key.cellPaddingHorizontal().equals(key.cellPaddingVertical())) {
            writer.writeAttributeString("reglet", "padding", OdtNamespaces.REGLET, pointsText(key.cellPaddingHorizontal()));
        } else {
            // Read back by this library; ODF knows the cell padding only on the cells, so it is a Reglet attribute.
            if (key.cellPaddingHorizontal() != null) {
                writer.writeAttributeString("reglet", "padding-left", OdtNamespaces.REGLET, pointsText(key.cellPaddingHorizontal()));
            }
            if (key.cellPaddingVertical() != null) {
                writer.writeAttributeString("reglet", "padding-top", OdtNamespaces.REGLET, pointsText(key.cellPaddingVertical()));
            }
        }

        if (key.fixedWidth() != null) {
            writer.writeAttributeString("style", "width", OdtNamespaces.STYLE, pointsText(key.fixedWidth()));
        }

        if (key.leftIndent() != null || key.fixedWidth() != null) {
            // LibreOffice honours the left margin and a width past the margin only for a left-aligned table.
            writer.writeAttributeString("table", "align", OdtNamespaces.TABLE, "left");
        }

        if (key.leftIndent() != null) {
            writer.writeAttributeString("fo", "margin-left", OdtNamespaces.FO, pointsText(key.leftIndent()));
        }

        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static String verticalAlignmentValue(TableCellVerticalAlignment alignment) {
        return switch (alignment) {
            case CENTER -> "middle";
            case BOTTOM -> "bottom";
            default -> "top";
        };
    }

    private static String bordersKey(ParagraphBorders borders) {
        if (borders == null) {
            return "";
        }

        List<String> parts = new ArrayList<>();
        appendBorder(parts, "top", borders.top());
        appendBorder(parts, "right", borders.right());
        appendBorder(parts, "bottom", borders.bottom());
        appendBorder(parts, "left", borders.left());
        return String.join("|", parts);
    }

    private static void appendBorder(List<String> parts, String side, ParagraphBorder border) {
        if (border != null && border.style() == BorderStyle.NONE) {
            parts.add(side + ":none:");
        } else if (border != null) {
            parts.add(side + ":" + pointsText(border.width().points()) + ":" + borderStyleValue(border.style()) + " " + border.color());
        }
    }

    private static String borderKey(ParagraphBorder border) {
        return border == null || border.style() == BorderStyle.NONE ? ""
                : pointsText(border.width().points()) + " " + borderStyleValue(border.style()) + " " + border.color();
    }

    static String borderStyleValue(BorderStyle style) {
        return switch (style) {
            case DOUBLE -> "double";
            case DOTTED -> "dotted";
            case DASHED -> "dashed";
            default -> "solid";
        };
    }

    static String pointsText(double points) {
        return NetFormat.fixed(points, 2) + "pt";
    }
}
