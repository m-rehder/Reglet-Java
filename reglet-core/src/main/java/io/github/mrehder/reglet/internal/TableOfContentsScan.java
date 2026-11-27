package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableOfContents;
import io.github.mrehder.reglet.TableRow;
import java.util.List;

/** Detects whether a document contains a table of contents. Internal API. */
public final class TableOfContentsScan {
    private TableOfContentsScan() {}

    /** Whether any block (body, list or table cell) is a table of contents. */
    public static boolean contains(PortableDocument document) {
        for (Section section : document.sections()) {
            if (contains(section.blocks())) {
                return true;
            }
        }
        return false;
    }

    private static boolean contains(List<Block> blocks) {
        for (Block block : blocks) {
            if (block instanceof TableOfContents) {
                return true;
            }
            if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    if (contains(item.blocks())) {
                        return true;
                    }
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        if (contains(cell.blocks())) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }
}
