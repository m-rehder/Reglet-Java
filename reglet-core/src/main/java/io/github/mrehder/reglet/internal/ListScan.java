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
            }
        }
    }
}
