package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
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
