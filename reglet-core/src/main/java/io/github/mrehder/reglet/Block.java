package io.github.mrehder.reglet;

/**
 * Common base type for all block elements of a section: paragraph, heading, list, table, image and
 * page break.
 */
public abstract class Block {
    // Package-private: only the model in this package derives from Block (C# private protected).
    Block() {}
}
