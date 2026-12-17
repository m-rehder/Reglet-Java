package com.maganati.reglet.css;

import com.maganati.reglet.pdf.internal.PdfTag;
import java.util.ArrayList;
import java.util.List;

/**
 * The structure of the tagged PDF: a structure element for each box, in the order of the document, by the HTML element it comes
 * from (headings, paragraphs, lists with their labels and bodies, tables with their row groups, rows and cells, figures with
 * their alternate text, links); a box with only text and no element of its own is a paragraph. The layout draws each piece of
 * text inside its element; the structure tree orders the elements by these keys, whatever order the drawings come in.
 */
final class CssTagger {
    private long key;

    /** Tags a box and what is inside it; {@code parent} is the element it stands in, null for the document. */
    void tag(CssBlock box, PdfTag parent) {
        tag(box, parent, null, null);
    }

    /**
     * Tags a box whose place may give its role (a caption, a cell; null: from its element); {@code scope} is that of a header
     * cell: a column in the header, a row elsewhere.
     */
    private void tag(CssBlock box, PdfTag parent, String placeRole, String scope) {
        var role = placeRole != null ? placeRole : role(box);
        var own = role == null ? null : new PdfTag(parent, role, key++, box.image != null ? box.image.alt() : null, role.equals("TH") ? scope : null);
        box.tag = own;
        var content = own != null ? own : parent;
        if ("LI".equals(role)) {
            // A list item: its marker as the label, its content as the body.
            if (box.marker != null) {
                box.marker.tag = new PdfTag(own, "Lbl", key++);
            }

            content = new PdfTag(own, "LBody", key++);
        }

        if (box.inlines != null) {
            // A float or absolute box in the text of an anonymous block stands beside that text, not in its paragraph.
            inlines(box.inlines, content, box.element == null ? parent : content);
        }

        if (box.table != null) {
            for (var caption : box.table.captions) {
                tag(caption, own, "Caption", null);
            }

            // The groups in the order the table lays them out: the first header, the bodies, the first footer.
            var header = first(box.table, CssDisplay.TABLE_HEADER_GROUP);
            var footer = first(box.table, CssDisplay.TABLE_FOOTER_GROUP);
            var groups = new ArrayList<>(box.table.groups);
            groups.remove(header);
            groups.remove(footer);
            if (header != null) {
                groups.add(0, header);
            }

            if (footer != null) {
                groups.add(footer);
            }

            for (var group : groups) {
                var groupTag = new PdfTag(own, group == header ? "THead" : group == footer ? "TFoot" : "TBody", key++);
                for (var row : group.rows) {
                    var rowTag = new PdfTag(groupTag, "TR", key++);
                    for (var cell : row.cells) {
                        tag(cell.block(), rowTag, "th".equals(cell.block().element) ? "TH" : "TD", group == header ? "Column" : "Row");
                    }
                }
            }
        }

        for (var child : box.children) {
            tag(child, content);
        }
    }

    private static CssTable.RowGroup first(CssTable table, CssDisplay kind) {
        return table.groups.stream().filter(group -> group.kind == kind).findFirst().orElse(null);
    }

    private void inlines(List<CssInline> inlines, PdfTag content, PdfTag beside) {
        for (var inline : inlines) {
            inline.key = key++;
            var tag = content;
            var span = inline.span;
            if (span != null && span.link != null) {
                // The outermost span of the link is its element; a link split by a block has one element in each block; a link
                // inside another (invalid HTML the parser keeps) stands inside the outer one.
                while (span.parent != null && span.link.equals(span.parent.link)) {
                    span = span.parent;
                }

                var outer = outer(span);
                var linkParent = outer != null && outer.linkTag != null && outer.linkTag.parent() == content ? outer.linkTag : content;
                // A link outside any element has no parent, as has a span without a tag: then nothing is made, as in .NET.
                if ((span.linkTag == null ? null : span.linkTag.parent()) != linkParent) {
                    span.linkTag = new PdfTag(linkParent, "Link", inline.key);
                }

                tag = span.linkTag;
            }

            switch (inline) {
                // An empty alt marks a decoration: an artifact.
                case CssInline.Image image -> inline.tag = "".equals(image.image.alt()) ? null : new PdfTag(tag, "Figure", key++, image.image.alt(), null);
                case CssInline.Floating floating -> tag(floating.box, tag == content ? beside : tag);
                case CssInline.OutOfFlow positioned -> tag(positioned.box, tag == content ? beside : tag);
                case CssInline.InlineBlock block -> tag(block.box, tag);
                default -> inline.tag = tag;
            }
        }
    }

    /** The span of the link around a link's outermost span, if any. */
    private static CssSpan outer(CssSpan span) {
        for (var current = span.parent; current != null; current = current.parent) {
            if (current.link != null && (current.parent == null || !current.link.equals(current.parent.link))) {
                return current;
            }
        }

        return null;
    }

    /** The structure type of a box: by its element, a paragraph for a box with only text, none for the root. */
    private static String role(CssBlock box) {
        if (box.table != null) {
            return "Table";
        }

        if (box.image != null) {
            return "".equals(box.image.alt()) ? null : "Figure";
        }

        if (box.element == null) {
            return "P";
        }

        var text = box.inlines != null && box.children.isEmpty();
        return switch (box.element) {
            case "html", "body" -> text ? "P" : null;
            case "h1", "h2", "h3", "h4", "h5", "h6" -> "H" + box.element.charAt(1);
            case "p" -> "P";
            case "li" -> "LI";
            case "ul", "ol" -> "L";
            case "blockquote" -> "BlockQuote";
            case "caption", "figcaption" -> "Caption";
            case "section", "article" -> "Sect";
            default -> text ? "P" : "Div";
        };
    }
}
