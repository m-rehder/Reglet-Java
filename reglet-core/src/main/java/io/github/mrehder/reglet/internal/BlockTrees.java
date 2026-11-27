package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * Rebuilds lists and tables with changed inner blocks and keeps every untouched object the same
 * instance (the tree rebuilds of the C# original, which compare by reference). Internal API.
 */
public final class BlockTrees {
    private BlockTrees() {}

    /**
     * The list or table with the blocks of its items or cells mapped; the same instance when nothing changed.
     * Other blocks are returned unchanged.
     */
    public static Block mapInner(Block block, UnaryOperator<List<Block>> map) {
        if (block instanceof ListBlock list) {
            boolean changed = false;
            List<ListItem> items = new ArrayList<>(list.items().size());
            for (ListItem item : list.items()) {
                List<Block> blocks = map.apply(item.blocks());
                changed |= blocks != item.blocks();
                items.add(blocks == item.blocks() ? item : new ListItem(blocks));
            }
            return changed ? new ListBlock(list.numberingName(), items).withNestingLevel(list.nestingLevel()) : list;
        }
        if (block instanceof TableBlock table) {
            boolean changed = false;
            List<TableRow> rows = new ArrayList<>(table.rows().size());
            for (TableRow row : table.rows()) {
                boolean rowChanged = false;
                List<TableCell> cells = new ArrayList<>(row.cells().size());
                for (TableCell cell : row.cells()) {
                    List<Block> blocks = map.apply(cell.blocks());
                    rowChanged |= blocks != cell.blocks();
                    cells.add(blocks == cell.blocks() ? cell : cell.withBlocks(blocks));
                }
                changed |= rowChanged;
                rows.add(rowChanged ? row.withCells(cells) : row);
            }
            return changed ? table.withRows(rows) : table;
        }
        return block;
    }
}
