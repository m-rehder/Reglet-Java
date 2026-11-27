package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TableStyle;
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
