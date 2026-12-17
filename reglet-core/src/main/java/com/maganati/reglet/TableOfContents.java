package com.maganati.reglet;

import java.util.List;

/** A table of contents (phase Z, Z04). The entries are the headings of the document up to {@link #maxLevel()}; DOCX and ODT write a field so the application can fill in the page numbers, PDF renders the entries statically. */
public final class TableOfContents extends Block implements Cloneable {
    private String title;
    private int maxLevel = 3;
    private List<Paragraph> entries;

    /** Creates an instance with default values. */
    public TableOfContents() {}

    /** Optional title above the entries. */
    public String title() {
        return title;
    }

    /** Returns a copy with {@link #title()} set. */
    public TableOfContents withTitle(String value) {
        TableOfContents copy = copy();
        copy.title = value;
        return copy;
    }

    /** Deepest heading level that appears (1–6; default 3). */
    public int maxLevel() {
        return maxLevel;
    }

    /** Returns a copy with {@link #maxLevel()} set. */
    public TableOfContents withMaxLevel(int value) {
        if (value < 1 || value > 6) {
            throw new IllegalArgumentException("Heading level must be between 1 and 6: " + value);
        }
        TableOfContents copy = copy();
        copy.maxLevel = value;
        return copy;
    }

    /** The entries as the source document showed them (the field's last result: entry text, page numbers, links to the headings). Null: a writer makes the entries from the headings. */
    public List<Paragraph> entries() {
        return entries;
    }

    /** Returns a copy with {@link #entries()} set. */
    public TableOfContents withEntries(List<Paragraph> value) {
        TableOfContents copy = copy();
        copy.entries = value == null ? null : List.copyOf(value);
        return copy;
    }

    private TableOfContents copy() {
        try {
            return (TableOfContents) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
