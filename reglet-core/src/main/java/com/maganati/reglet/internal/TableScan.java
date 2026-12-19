package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Enumerates the tables and collects the table styles used in a document. Internal API. */
public final class TableScan {
    private TableScan() {}

    /** Reports a table without rows or cells once per document: no format shows it. */
    public static void reportEmptyTables(PortableDocument document, UnsupportedFeatureHandler handler, String format) {
        if (enumerate(document).stream().anyMatch(table -> TableLayout.logicalColumns(table) == 0)) {
            handler.report(format + ": a table without rows or cells is not shown.");
        }
    }

    /** All tables of the document (body and bands, including nested tables). */
    public static List<TableBlock> enumerate(PortableDocument document) {
        List<TableBlock> result = new ArrayList<>();
        for (Section section : document.sections()) {
            enumerate(section.blocks(), result);
            for (HeaderFooter band : Bands.of(section)) {
                enumerate(band.blocks(), result);
            }
        }
        return result;
    }

    /** All tables in a block list (including nested tables). */
    public static List<TableBlock> enumerate(List<Block> blocks) {
        List<TableBlock> result = new ArrayList<>();
        enumerate(blocks, result);
        return result;
    }

    private static void enumerate(List<Block> blocks, List<TableBlock> result) {
        for (Block block : blocks) {
            if (block instanceof TableBlock table) {
                result.add(table);
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        enumerate(cell.blocks(), result);
                    }
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    enumerate(item.blocks(), result);
                }
            } else if (block instanceof com.maganati.reglet.DrawingShape shape && shape.content() != null) {
                // A text box holds tables and lists of its own (ADR-0022).
                enumerate(shape.content(), result);
            } else if (block instanceof com.maganati.reglet.PositionedArea area) {
                for (com.maganati.reglet.DrawingShape item : area.items()) {
                    if (item.content() != null) {
                        enumerate(item.content(), result);
                    }
                }
            } else if (block instanceof ShapeGroup group) {
                for (PlacedShape placed : group.shapes()) {
                    if (placed.shape().content() != null) {
                        enumerate(placed.shape().content(), result);
                    }
                }
            }
        }
    }

    /** The distinct table styles used in the document, in document order. */
    public static List<TableStyle> collectStyles(PortableDocument document) {
        List<TableStyle> styles = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (TableBlock table : enumerate(document)) {
            if (table.style() != null && seen.add(table.style().name())) {
                styles.add(table.style());
            }
        }
        return styles;
    }
}
