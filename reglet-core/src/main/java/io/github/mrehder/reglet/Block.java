package io.github.mrehder.reglet;

/**
 * Common base type for all block elements of a section: paragraph, heading, list, table, image and
 * page break. Sealed: only the model of this library derives from it (C# private protected).
 */
public abstract sealed class Block permits
        AlphabeticalIndex,
        io.github.mrehder.reglet.internal.CanvasBlock,
        Chart,
        ColumnBreak,
        Diagram,
        DrawingShape,
        EmbeddedObject,
        Equation,
        FormField,
        Heading,
        ImageBlock,
        ListBlock,
        PageBreak,
        Paragraph,
        TableBlock,
        TableOfContents,
        TableOfFigures {
    protected Block() {}
}
