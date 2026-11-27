package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A footnote or endnote reference in the text. The writers place the reference marker and the note content (for example at the bottom of the page). A note inside a header or footer is written as its text at the reference and reported: Word shows no notes in a band, LibreOffice drops a {@code text:note} there, and a note reference in a header or footer part makes a DOCX unreadable for LibreOffice. */
public final class Footnote extends Inline implements Cloneable {
    private NoteKind kind = NoteKind.FOOTNOTE;
    private Integer sourceId;

    private final List<Block> blocks;

    /** Creates a footnote with exactly one block. */
    public Footnote(Block block) {
        this(List.of(block));
    }

    /** Creates a footnote with several blocks. */
    public Footnote(Collection<? extends Block> blocks) {
        this.blocks = List.copyOf(blocks);
    }

    /** The blocks of the note content. */
    public List<Block> blocks() {
        return blocks;
    }

    /** Footnote or endnote (default: footnote). */
    public NoteKind kind() {
        return kind;
    }

    /** Returns a copy with {@link #kind()} set. */
    public Footnote withKind(NoteKind value) {
        Objects.requireNonNull(value, "kind");
        Footnote copy = copy();
        copy.kind = value;
        return copy;
    }

    /** Internal API: the note id in the source package when the note was read from DOCX. The writer keeps it when it is unique, so a preserved block that references the note stays valid (AF07). */
    public Integer sourceId() {
        return sourceId;
    }

    /** Returns a copy with {@link #sourceId()} set. */
    public Footnote withSourceId(Integer value) {
        Footnote copy = copy();
        copy.sourceId = value;
        return copy;
    }

    private Footnote copy() {
        try {
            return (Footnote) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
