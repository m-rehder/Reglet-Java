package io.github.mrehder.reglet;

import java.util.List;

/**
 * A simple header or footer with blocks.
 *
 * @param blocks the blocks of the header/footer (an immutable snapshot)
 */
public record HeaderFooter(List<Block> blocks) {
    /** Creates a header/footer with several blocks. */
    public HeaderFooter {
        blocks = List.copyOf(blocks);
    }

    /** Creates a header/footer with exactly one block. */
    public HeaderFooter(Block block) {
        this(List.of(block));
    }
}
