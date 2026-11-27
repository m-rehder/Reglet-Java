package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.DrawingShape;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Enumerates blocks of one type in document order. Internal API. */
public final class BlockScan {
    private BlockScan() {}

    /** All blocks of the type in document order (also in tables, lists and text boxes). */
    public static <T extends Block> List<T> enumerate(Class<T> type, List<? extends Block> blocks) {
        return enumerate(type, blocks, null);
    }

    /** As {@link #enumerate(Class, List)}; {@code more} (nullable) yields the inner blocks of further containers. */
    public static <T extends Block> List<T> enumerate(Class<T> type, List<? extends Block> blocks, Function<Block, List<Block>> more) {
        List<T> result = new ArrayList<>();
        collect(type, blocks, more, result);
        return result;
    }

    private static <T extends Block> void collect(Class<T> type, List<? extends Block> blocks, Function<Block, List<Block>> more, List<T> result) {
        for (Block block : blocks) {
            if (type.isInstance(block)) {
                result.add(type.cast(block));
                continue;
            }
            List<Block> inner = null;
            if (block instanceof TableBlock table) {
                inner = new ArrayList<>();
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        inner.addAll(cell.blocks());
                    }
                }
            } else if (block instanceof ListBlock list) {
                inner = new ArrayList<>();
                for (ListItem item : list.items()) {
                    inner.addAll(item.blocks());
                }
            } else if (block instanceof DrawingShape shape && shape.content() != null) {
                inner = shape.content();
            } else if (more != null) {
                inner = more.apply(block);
            }
            if (inner != null) {
                collect(type, inner, more, result);
            }
        }
    }
}
