package io.github.mrehder.reglet;

import java.util.List;

/**
 * An item of a list.
 *
 * @param blocks the blocks of the item (an immutable snapshot)
 */
public record ListItem(List<Block> blocks) {
    /** Creates a list item with several blocks. */
    public ListItem {
        blocks = List.copyOf(blocks);
    }

    /** Creates a list item with exactly one block. */
    public ListItem(Block block) {
        this(List.of(block));
    }
}
