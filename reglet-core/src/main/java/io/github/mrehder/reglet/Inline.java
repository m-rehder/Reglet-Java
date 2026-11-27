package io.github.mrehder.reglet;

/**
 * Common base type for inline content of a paragraph or a heading. Sealed: only the model of this
 * library derives from it (C# private protected).
 */
public abstract sealed class Inline permits
        Bookmark,
        BookmarkEnd,
        CommentEnd,
        DateField,
        DocPropertyField,
        DocVariableField,
        Field,
        PageCountField,
        PageNumberField,
        PageRefField,
        TextRun,
        TrackedChangeEnd {
    protected Inline() {}
}
