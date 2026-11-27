package io.github.mrehder.reglet;

/**
 * Common base type for inline content of a paragraph or a heading. Sealed: only the model of this
 * library derives from it (C# private protected).
 */
public abstract sealed class Inline permits
        AlignmentTab,
        Bookmark,
        BookmarkEnd,
        Comment,
        CommentEnd,
        DateField,
        DocPropertyField,
        DocVariableField,
        Field,
        Footnote,
        Hyperlink,
        IndexEntry,
        InlineImage,
        PageCountField,
        PageNumberField,
        PageRefField,
        TextRun,
        TrackedChange,
        TrackedChangeEnd {
    protected Inline() {}
}
