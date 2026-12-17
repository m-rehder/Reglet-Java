package com.maganati.reglet;

import java.util.List;

/**
 * An item of a list. The indents of its paragraphs are relative to the list level's: a paragraph's
 * {@link ParagraphStyle#leftIndent()} adds to the level's {@link NumberingLevel#leftIndent()}, and the first paragraph's
 * {@link ParagraphStyle#firstLineIndent()}, where set, replaces the level's {@link NumberingLevel#firstLineIndent()}.
 * The DOCX, ODT and PDF writers all lay an item out so.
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
