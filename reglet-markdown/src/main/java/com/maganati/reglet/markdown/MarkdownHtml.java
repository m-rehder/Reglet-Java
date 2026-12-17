package com.maganati.reglet.markdown;

import com.maganati.reglet.markdown.MarkdownNode.Alignment;
import com.maganati.reglet.markdown.MarkdownNode.Kind;
import java.util.Locale;

/**
 * Writes the Markdown syntax tree as HTML, as the CommonMark reference renderer does; for reading a thematic break is a
 * page break and a GFM task list item starts with ☐ or ☑.
 */
final class MarkdownHtml {
    private final StringBuilder out = new StringBuilder();
    private final boolean forReading;
    private int disableTags;

    private MarkdownHtml(boolean forReading) {
        this.forReading = forReading;
    }

    static String render(MarkdownNode document, boolean forReading) {
        MarkdownHtml renderer = new MarkdownHtml(forReading);
        renderer.children(document);
        return renderer.out.toString();
    }

    private void cr() {
        if (!out.isEmpty() && out.charAt(out.length() - 1) != '\n') {
            out.append('\n');
        }
    }

    private void tag(String tag) {
        if (disableTags == 0) {
            out.append(tag);
        }
    }

    private void escaped(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> out.append(c);
            }
        }
    }

    private void children(MarkdownNode node) {
        for (MarkdownNode child = node.firstChild; child != null; child = child.next) {
            node(child);
        }
    }

    private void node(MarkdownNode node) {
        switch (node.kind) {
            case PARAGRAPH -> {
                MarkdownNode list = node.parent != null ? node.parent.parent : null;
                if (list != null && list.kind == Kind.LIST && list.listData.tight) {
                    children(node);
                } else {
                    cr();
                    wrap(node, "p");
                    cr();
                }
            }
            case HEADING -> {
                cr();
                wrap(node, "h" + node.level);
                cr();
            }
            case BLOCK_QUOTE -> {
                cr();
                tag("<blockquote>");
                cr();
                children(node);
                cr();
                tag("</blockquote>");
                cr();
            }
            case LIST -> {
                String tag = node.listData.ordered ? "ol" : "ul";
                cr();
                tag(node.listData.ordered && node.listData.start != 1 ? "<ol start=\"" + node.listData.start + "\">" : "<" + tag + ">");
                cr();
                children(node);
                cr();
                tag("</" + tag + ">");
                cr();
            }
            case ITEM -> {
                tag("<li>");
                if (forReading) {
                    markTask(node);
                }
                children(node);
                tag("</li>");
                cr();
            }
            case CODE_BLOCK -> {
                cr();
                String language = node.info.split("[ \t\n]", 2)[0];
                out.append("<pre><code");
                if (!language.isEmpty()) {
                    out.append(" class=\"language-");
                    escaped(language);
                    out.append('"');
                }
                out.append('>');
                escaped(node.literal);
                out.append("</code></pre>");
                cr();
            }
            case HTML_BLOCK -> {
                cr();
                out.append(node.literal);
                cr();
            }
            case THEMATIC_BREAK -> {
                cr();
                out.append(forReading ? "<div style=\"page-break-after:always\"></div>" : "<hr />");
                cr();
            }
            case TABLE -> table(node);
            case TEXT -> escaped(node.literal);
            case SOFT_BREAK -> out.append('\n');
            case LINE_BREAK -> {
                tag("<br />");
                out.append('\n');
            }
            case EMPHASIS -> wrap(node, "em");
            case STRONG -> wrap(node, "strong");
            case STRIKETHROUGH -> wrap(node, "del");
            case CODE -> {
                tag("<code>");
                escaped(node.literal);
                tag("</code>");
            }
            case HTML_INLINE -> out.append(node.literal);
            case LINK -> {
                if (disableTags == 0) {
                    out.append("<a href=\"");
                    escaped(node.destination);
                    out.append('"');
                    title(node);
                    out.append('>');
                }
                children(node);
                tag("</a>");
            }
            case IMAGE -> {
                if (disableTags == 0) {
                    out.append("<img src=\"");
                    escaped(node.destination);
                    out.append("\" alt=\"");
                }
                disableTags++;
                children(node);
                disableTags--;
                if (disableTags == 0) {
                    out.append('"');
                    title(node);
                    out.append(" />");
                }
            }
            default -> { }
        }
    }

    private void title(MarkdownNode node) {
        if (!node.title.isEmpty()) {
            out.append(" title=\"");
            escaped(node.title);
            out.append('"');
        }
    }

    private void table(MarkdownNode node) {
        cr();
        out.append("<table>\n");
        boolean body = false;
        for (MarkdownNode row = node.firstChild; row != null; row = row.next) {
            if (row.header) {
                out.append("<thead>\n");
            } else if (!body) {
                out.append("<tbody>\n");
                body = true;
            }
            out.append("<tr>\n");
            for (MarkdownNode cell = row.firstChild; cell != null; cell = cell.next) {
                String name = cell.header ? "th" : "td";
                out.append('<').append(name);
                if (cell.alignment != Alignment.NONE) {
                    out.append(" style=\"text-align:").append(cell.alignment.name().toLowerCase(Locale.ROOT)).append('"');
                }
                out.append('>');
                children(cell);
                out.append("</").append(name).append(">\n");
            }
            out.append("</tr>\n");
            if (row.header) {
                out.append("</thead>\n");
            }
        }
        out.append(body ? "</tbody>\n</table>" : "</table>");
        cr();
    }

    private void wrap(MarkdownNode node, String tag) {
        tag("<" + tag + ">");
        children(node);
        tag("</" + tag + ">");
    }

    /** A GFM task list item: {@code [ ]} or {@code [x]} and a space at the start of its first paragraph. */
    private static void markTask(MarkdownNode item) {
        MarkdownNode paragraph = item.firstChild;
        if (paragraph != null && paragraph.kind == Kind.PARAGRAPH && paragraph.task && paragraph.firstChild != null && paragraph.firstChild.kind == Kind.TEXT
                && MarkdownInlineParser.startsTask(paragraph.firstChild.literal)) {
            String literal = paragraph.firstChild.literal;
            paragraph.firstChild.literal = (literal.charAt(1) == ' ' ? "☐" : "☑") + literal.substring(3);
        }
    }
}
