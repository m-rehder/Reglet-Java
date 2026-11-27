package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.TableBlock;
import java.util.ArrayList;
import java.util.List;

/**
 * ODF has no table inside a list item, and LibreOffice drops one found there. A list holding a table is therefore
 * written as lists around the table; lists of one definition continue each other, so the numbering runs on.
 */
final class OdtListTables {
    private OdtListTables() {}

    static boolean hasTable(ListBlock list) {
        return list.items().stream().anyMatch(item -> item.blocks().stream()
                .anyMatch(block -> block instanceof TableBlock || (block instanceof ListBlock nested && hasTable(nested))));
    }

    /** shortcut: what follows a table in its item starts a new item and takes a number; keep the item open with a list header if that matters. */
    static List<Block> split(ListBlock list) {
        List<Block> result = new ArrayList<>();
        List<ListItem> items = new ArrayList<>();
        List<Block> current = new ArrayList<>();
        for (ListItem item : list.items()) {
            if (item.blocks().isEmpty()) {
                items.add(item);
            }

            for (Block block : item.blocks()) {
                for (Block part : block instanceof ListBlock nested && hasTable(nested) ? split(nested) : List.of(block)) {
                    if (part instanceof TableBlock) {
                        closeList(list, result, items, current);
                        items = new ArrayList<>();
                        current = new ArrayList<>();
                        result.add(part);
                    } else {
                        current.add(part);
                    }
                }
            }

            if (!current.isEmpty()) {
                items.add(new ListItem(current));
                current = new ArrayList<>();
            }
        }

        closeList(list, result, items, current);
        return result;
    }

    private static void closeList(ListBlock list, List<Block> result, List<ListItem> items, List<Block> current) {
        if (!current.isEmpty()) {
            items.add(new ListItem(List.copyOf(current)));
        }

        if (!items.isEmpty()) {
            result.add(new ListBlock(list.numberingName(), List.copyOf(items)).withNestingLevel(list.nestingLevel()));
        }
    }
}
