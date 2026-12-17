package com.maganati.reglet.markdown;

import java.util.List;

/** A node of the Markdown syntax tree: blocks while parsing lines, inlines after. */
final class MarkdownNode {
    enum Kind {
        DOCUMENT, BLOCK_QUOTE, LIST, ITEM, PARAGRAPH, HEADING, THEMATIC_BREAK, CODE_BLOCK, HTML_BLOCK, TABLE, TABLE_ROW, TABLE_CELL,
        TEXT, SOFT_BREAK, LINE_BREAK, EMPHASIS, STRONG, STRIKETHROUGH, CODE, HTML_INLINE, LINK, IMAGE
    }

    enum Alignment { NONE, LEFT, CENTER, RIGHT }

    /** The list marker of a list or list item (CommonMark 5.2/5.3). */
    static final class ListData {
        final boolean ordered;
        final char marker;
        final int start;
        int markerOffset;
        int padding;
        boolean tight = true;

        ListData(boolean ordered, char marker, int start) {
            this.ordered = ordered;
            this.marker = marker;
            this.start = start;
        }

        boolean matches(ListData other) {
            return ordered == other.ordered && marker == other.marker;
        }
    }

    final Kind kind;
    MarkdownNode parent;
    MarkdownNode firstChild;
    MarkdownNode lastChild;
    MarkdownNode previous;
    MarkdownNode next;

    boolean open = true;
    final StringBuilder content = new StringBuilder();
    String literal = "";
    int startLine;
    int endLine;
    int level;
    boolean fenced;
    char fenceChar;
    int fenceLength;
    int fenceOffset;
    String info = "";
    int htmlBlockType;
    ListData listData;
    String destination = "";
    String title = "";
    List<Alignment> alignments = List.of();
    Alignment alignment = Alignment.NONE;
    boolean header;

    /** A paragraph that starts a GFM task list item (decided on its source). */
    boolean task;

    /** Text from a backslash escape or a character reference: it is not part of an extended autolink. */
    boolean escaped;

    MarkdownNode(Kind kind) {
        this.kind = kind;
    }

    static MarkdownNode text(String literal) {
        MarkdownNode node = new MarkdownNode(Kind.TEXT);
        node.literal = literal;
        return node;
    }

    static MarkdownNode link(String destination, String text) {
        MarkdownNode node = new MarkdownNode(Kind.LINK);
        node.destination = destination;
        node.appendChild(text(text));
        return node;
    }

    boolean isPlainText() {
        return kind == Kind.TEXT && !escaped;
    }

    void appendChild(MarkdownNode child) {
        child.unlink();
        child.parent = this;
        if (lastChild != null) {
            lastChild.next = child;
            child.previous = lastChild;
            lastChild = child;
        } else {
            firstChild = lastChild = child;
        }
    }

    void insertAfter(MarkdownNode sibling) {
        sibling.unlink();
        sibling.next = next;
        if (next != null) {
            next.previous = sibling;
        }
        sibling.previous = this;
        next = sibling;
        sibling.parent = parent;
        if (sibling.next == null && parent != null) {
            parent.lastChild = sibling;
        }
    }

    void unlink() {
        if (previous != null) {
            previous.next = next;
        } else if (parent != null) {
            parent.firstChild = next;
        }
        if (next != null) {
            next.previous = previous;
        } else if (parent != null) {
            parent.lastChild = previous;
        }
        parent = null;
        next = null;
        previous = null;
    }
}
