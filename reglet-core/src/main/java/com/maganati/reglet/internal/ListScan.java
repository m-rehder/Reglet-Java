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
import java.util.ArrayList;
import java.util.List;

/** Collects the lists of a document (body, headers and footers), in the order of the document. Internal API. */
public final class ListScan {
    private ListScan() {}

    /** All lists of the document. */
    public static List<ListBlock> collect(PortableDocument document) {
        List<ListBlock> result = new ArrayList<>();
        for (Section section : document.sections()) {
            collect(section.blocks(), result);
            for (HeaderFooter band : Bands.of(section)) {
                collect(band.blocks(), result);
            }
        }
        return result;
    }

    /** All lists of a block list (including the lists in the items). */
    public static List<ListBlock> collect(List<Block> blocks) {
        List<ListBlock> result = new ArrayList<>();
        collect(blocks, result);
        return result;
    }

    private static void collect(List<Block> blocks, List<ListBlock> result) {
        for (Block block : blocks) {
            if (block instanceof ListBlock list) {
                result.add(list);
                for (ListItem item : list.items()) {
                    collect(item.blocks(), result);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collect(cell.blocks(), result);
                    }
                }
            } else if (block instanceof com.maganati.reglet.DrawingShape shape && shape.content() != null) {
                // A text box holds tables and lists of its own (ADR-0022).
                collect(shape.content(), result);
            } else if (block instanceof com.maganati.reglet.PositionedArea area) {
                for (com.maganati.reglet.DrawingShape item : area.items()) {
                    if (item.content() != null) {
                        collect(item.content(), result);
                    }
                }
            } else if (block instanceof ShapeGroup group) {
                for (PlacedShape placed : group.shapes()) {
                    if (placed.shape().content() != null) {
                        collect(placed.shape().content(), result);
                    }
                }
            }
        }
    }
}
