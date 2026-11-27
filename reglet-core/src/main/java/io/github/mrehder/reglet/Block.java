package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.CanvasBlock;

/**
 * Common base type for all block elements of a section: paragraph, heading, list, table, image and
 * page break. Sealed: only the model of this library derives from it (C# private protected).
 */
public abstract sealed class Block permits PageBreak, ColumnBreak, AlphabeticalIndex, CanvasBlock {
    protected Block() {}
}
