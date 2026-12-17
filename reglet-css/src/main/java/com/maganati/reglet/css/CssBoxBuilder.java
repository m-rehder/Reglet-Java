package com.maganati.reglet.css;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageInfo;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.html.internal.HtmlDataUri;
import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlStyles;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.SvgMetadata;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Builds the box tree from the parsed and styled HTML. */
final class CssBoxBuilder {
    // Floats are placed against the others of their context: more than this many stand in the flow (reported).
    private static final int MAX_FLOATS = 1000;

    private static final Set<String> NOT_DRAWN = Set.of("input", "select", "textarea", "button", "svg", "math", "iframe", "object", "embed", "video", "audio", "canvas");
    private static final Set<String> LINK_SCHEMES = Set.of("http", "https", "mailto", "ftp", "tel");

    private final Consumer<String> warn;
    private final ReaderGuard.MediaBudget media = new ReaderGuard.MediaBudget();
    private int boxes;
    private int floatCount;
    private int cells;
    private int assignments;
    private double rootFontSize = 12;

    /** The styles of the {@code html} and {@code body} elements, for the page background. */
    CssStyle rootStyle;
    CssStyle bodyStyle;

    CssBoxBuilder(Consumer<String> warn) {
        this.warn = warn;
    }

    CssBlock build(HtmlNode root) {
        var top = CssCascade.root();
        var block = new CssBlock(top);
        var inlines = new ArrayList<CssInline>();
        for (var child : root.children) {
            ordinal = 0;
            walk(child, top, null, block, inlines, 0, false);
        }

        flush(block, inlines, true);

        // The root box stands for the document itself.
        var tagger = new CssTagger();
        for (var child : block.children) {
            tagger.tag(child, null);
        }

        return block;
    }

    private void count() {
        if (++boxes > ResourceLimits.DEFAULT.maxBlocks()) {
            throw new DocumentValidationException("The HTML document has too many boxes.", "html");
        }

        if ((boxes & 1023) == 0) {
            Cancellation.check();
        }
    }

    private void countCell() {
        if (++cells > ResourceLimits.DEFAULT.maxTableCells()) {
            throw new DocumentValidationException("The HTML document has too many table cells.", "html");
        }
    }

    /** The {@code string-set} assignments of an element in document order, null without any. */
    private List<CssStringSet> strings(HtmlNode element, CssStyle style) {
        if (style.stringSet == null) {
            return null;
        }

        var sets = new ArrayList<CssStringSet>();
        for (var set : CssMarginBoxes.stringSets(style.stringSet, element, warn)) {
            sets.add(new CssStringSet(set.name(), set.value(), assignments++));
        }

        return sets;
    }

    /** An empty box of an element, with its id and string assignments. */
    private CssBlock box(HtmlNode element, CssStyle style) {
        count();
        var block = new CssBlock(style);
        block.id = element.attribute("id");
        block.element = element.name;
        block.strings = strings(element, style);
        return block;
    }

    private CssBlock imageBox(HtmlNode element, CssStyle style, CssImage image) {
        var block = box(element, style);
        block.image = image;
        return block;
    }

    private CssBlock buildBlock(HtmlNode element, CssStyle style, int depth, CssMarker marker) {
        var block = box(element, style);
        block.marker = marker;
        var inlines = new ArrayList<CssInline>();

        // A link laid out as a block (a flex item, display: block) keeps its link on its text.
        var link = "a".equals(element.name) ? link(element.attribute("href")) : null;
        var span = link == null ? null : new CssSpan(style.inherit(), link, null);
        var start = "ol".equals(element.name) ? CssValues.integer(element.attribute("start")) : null;
        var outer = ordinal;
        ordinal = start == null ? 0 : start - 1;
        for (var child : element.children) {
            var value = !child.isText() && "li".equals(child.name) ? CssValues.integer(child.attribute("value")) : null;
            if (value != null) {
                ordinal = value - 1;
            }

            walk(child, style, span, block, inlines, depth + 1, style.flexContainer);
        }

        ordinal = outer;

        // Text directly in a flex container is an anonymous item of its own (css-flexbox-1, 4).
        flush(block, inlines, !style.flexContainer);
        return block;
    }

    /** The number of the last list item in the block being built. */
    private int ordinal;

    /** Adds a node to the block: text and inline elements to the current inline run, blocks as children. */
    private void walk(HtmlNode node, CssStyle parentStyle, CssSpan span, CssBlock block, List<CssInline> inlines, int depth, boolean blockify) {
        if (node.isText()) {
            if (!node.text.isEmpty()) {
                inlines.add(new CssInline.Text(node.text, parentStyle, span));
            }

            return;
        }

        var name = node.name;
        var style = CssCascade.compute(node, parentStyle, rootFontSize, warn);
        if (name.equals("html")) {
            rootFontSize = style.fontSize;
            rootStyle = style;
        } else if (name.equals("body")) {
            bodyStyle = style;
        }

        if (style.display == CssDisplay.NONE) {
            return;
        }

        if (blockify && !style.outOfFlow() && !name.equals("br")) {
            // A flex item is a block whatever its display, and does not float (css-flexbox-1, 4). A line break is no item: it
            // belongs to the text around it, as in browsers.
            style.display = style.display == CssDisplay.INLINE || style.display == CssDisplay.INLINE_BLOCK ? CssDisplay.BLOCK : style.display;
            style.inlineTable = false;
            style.floating = "none";
        }

        report(style);
        if (NOT_DRAWN.contains(name)) {
            warn.accept("HTML to PDF: <" + name + "> is not drawn in this step.");
            return;
        }

        var page = name.equals("html") || name.equals("body");
        if (style.outOfFlow() && !page) {
            var positioned = ownBox(node, style, depth);
            if (positioned != null) {
                inlines.add(new CssInline.OutOfFlow(positioned, style, span));
            }

            return;
        }

        var alt = node.attribute("alt");
        if (style.floats() && !page && ++floatCount > MAX_FLOATS) {
            warn.accept("HTML to PDF: more than 1,000 floats; the others are laid out in the flow.");
            style.floating = "none";
        }

        if (style.floats() && !page) {
            var box = ownBox(node, style, depth);
            if (box != null) {
                inlines.add(new CssInline.Floating(box, style, span));
            } else if (name.equals("img") && alt != null && !alt.isEmpty()) {
                inlines.add(new CssInline.Text(alt, style, span));
            }

            return;
        }

        if (style.display == CssDisplay.INLINE_BLOCK && !name.equals("img")) {
            inlines.add(new CssInline.InlineBlock(buildBlock(node, style, depth, null), style, span));
            return;
        }

        if (style.display == CssDisplay.TABLE && style.inlineTable) {
            inlines.add(new CssInline.InlineBlock(tableBox(node, style, depth), style.inherit(), span));
            return;
        }

        if (name.equals("img")) {
            var image = image(node);
            if (image == null) {
                if (alt != null && !alt.isEmpty()) {
                    inlines.add(new CssInline.Text(alt, style, span));
                }
            } else if (style.display == CssDisplay.INLINE || style.display == CssDisplay.INLINE_BLOCK) {
                inlines.add(new CssInline.Image(image, style, span));
            } else {
                flush(block, inlines, false);
                block.children.add(imageBox(node, style, image));
            }

            return;
        }

        switch (style.display) {
            case TABLE -> {
                flush(block, inlines, false);
                if (!blockify) {
                    block.children.add(buildTable(node, style, depth));
                    return;
                }

                // A table as a flex item: laid out as a box holding it, which takes the item's flex properties.
                var item = tableBox(node, style, depth);
                item.style.flexGrow = style.flexGrow;
                item.style.flexShrink = style.flexShrink;
                item.style.flexBasis = style.flexBasis;
                item.style.flexBasisContent = style.flexBasisContent;
                item.style.alignSelf = style.alignSelf;
                item.style.order = style.order;
                block.children.add(item);
                return;
            }
            case TABLE_COLUMN, TABLE_COLUMN_GROUP -> {
                return;
            }
            case TABLE_ROW_GROUP, TABLE_HEADER_GROUP, TABLE_FOOTER_GROUP, TABLE_ROW, TABLE_CELL, TABLE_CAPTION -> {
                // shortcut: a table part outside a table is laid out as a block (CSS wraps it in an anonymous table).
                warn.accept("HTML to PDF: a table part outside a table is laid out as a block.");
                style.display = CssDisplay.BLOCK;
            }
            default -> {}
        }

        if (style.display == CssDisplay.BLOCK || style.display == CssDisplay.LIST_ITEM) {
            flush(block, inlines, false);
            CssMarker marker = null;
            if (style.display == CssDisplay.LIST_ITEM) {
                ordinal++;
                marker = style.listStyleType.equals("none") ? null : new CssMarker(style.listStyleType, ordinal, style.listStyleInside, style);
            }

            block.children.add(buildBlock(node, style, depth, marker));
            return;
        }

        if (name.equals("br")) {
            inlines.add(new CssInline.LineBreak(style, span));
            return;
        }

        if (style.relative()) {
            // shortcut: only block-level boxes are offset.
            warn.accept("HTML to PDF: a relatively positioned inline element is not offset in this step.");
        }

        count();
        var inner = new CssSpan(style, name.equals("a") ? link(node.attribute("href")) : null, span);
        var id = node.attribute("id");
        var anchor = id == null || id.isEmpty() ? name.equals("a") ? node.attribute("name") : null : id;
        if (anchor != null && !anchor.isEmpty()) {
            inlines.add(new CssInline.Anchor(anchor, null, style, inner));
        }

        var sets = strings(node, style);
        if (sets != null) {
            sets.forEach(set -> inlines.add(new CssInline.Anchor(set.name(), set, style, inner)));
        }

        for (var child : node.children) {
            walk(child, style, inner, block, inlines, depth + 1, false);
        }
    }

    /** The box of a float or positioned box: a block, a picture, or a block holding a table; null for a picture that cannot be read. */
    private CssBlock ownBox(HtmlNode node, CssStyle style, int depth) {
        if (node.name.equals("img")) {
            var image = image(node);
            return image == null ? null : imageBox(node, style, image);
        }

        if (style.display == CssDisplay.TABLE) {
            var box = tableBox(node, style, depth);
            box.style.floating = style.floating;
            box.style.position = style.position;
            box.style.zIndex = style.zIndex;
            box.style.inset = style.inset.clone();
            return box;
        }

        // A float or positioned box is a block box whatever its display (CSS 2.1, 9.7); a list item keeps no marker (shortcut).
        style.display = CssDisplay.BLOCK;
        return buildBlock(node, style, depth, null);
    }

    /** A block holding a table, for a float or inline table: the table keeps its own margins and width inside a box that shrinks to it. */
    private CssBlock tableBox(HtmlNode node, CssStyle style, int depth) {
        var box = new CssBlock(style.anonymous(CssDisplay.BLOCK));
        box.children.add(buildTable(node, style, depth));
        return box;
    }

    /** A table and its parts; rows, cells and other content outside their parent get anonymous ones (CSS 2.1, 17.2.1). */
    private CssBlock buildTable(HtmlNode element, CssStyle style, int depth) {
        var box = box(element, style);
        var table = new CssTable();
        box.table = table;
        CssTable.RowGroup implicitGroup = null;
        var open = new OpenRow();
        var run = new CellRun(depth);
        for (var child : parts(element)) {
            if (child.isText()) {
                if (!NetChar.isNullOrWhiteSpace(child.text)) {
                    implicitGroup = group(implicitGroup, table, style);
                    run.add(child, open.in(implicitGroup, style), style);
                }

                continue;
            }

            var childStyle = CssCascade.compute(child, style, rootFontSize, warn);
            if (childStyle.display == CssDisplay.NONE) {
                continue;
            }

            report(childStyle);
            switch (childStyle.display) {
                case TABLE_CELL, INLINE, BLOCK, LIST_ITEM, TABLE -> {}
                default -> open.row = null;
            }

            switch (childStyle.display) {
                case TABLE_CAPTION -> {
                    run.close();
                    table.captions.add(buildBlock(child, childStyle, depth + 1, null));
                }
                case TABLE_COLUMN_GROUP -> {
                    run.close();
                    columns(table, child, childStyle);
                }
                case TABLE_COLUMN -> {
                    run.close();
                    table.columns.add(new CssTable.Column(childStyle, null, span(child.attribute("span"))));
                }
                case TABLE_ROW_GROUP, TABLE_HEADER_GROUP, TABLE_FOOTER_GROUP -> {
                    run.close();
                    implicitGroup = null;
                    table.groups.add(buildGroup(child, childStyle, depth + 1));
                }
                case TABLE_ROW -> {
                    run.close();
                    implicitGroup = group(implicitGroup, table, style);
                    implicitGroup.rows.add(buildRow(child, childStyle, depth + 1));
                }
                case TABLE_CELL -> {
                    run.close();
                    implicitGroup = group(implicitGroup, table, style);
                    open.in(implicitGroup, style).cells.add(buildCell(child, childStyle, depth + 1));
                }
                default -> {
                    implicitGroup = group(implicitGroup, table, style);
                    run.add(child, open.in(implicitGroup, style), style);
                }
            }
        }

        run.close();
        return box;
    }

    private static CssTable.RowGroup group(CssTable.RowGroup implicit, CssTable table, CssStyle parent) {
        if (implicit != null) {
            return implicit;
        }

        var group = new CssTable.RowGroup(parent.anonymous(CssDisplay.TABLE_ROW_GROUP), CssDisplay.TABLE_ROW_GROUP);
        table.groups.add(group);
        return group;
    }

    /** The anonymous row that takes cells and content directly in a group or table, while no row or group came between. */
    private static final class OpenRow {
        private CssTable.Row row;

        CssTable.Row in(CssTable.RowGroup group, CssStyle parent) {
            if (row == null || group.rows.isEmpty() || group.rows.get(group.rows.size() - 1) != row) {
                row = new CssTable.Row(parent.anonymous(CssDisplay.TABLE_ROW));
                group.rows.add(row);
            }

            return row;
        }
    }

    private static int span(String value) {
        var span = HtmlStyles.digits(value == null ? null : NetText.trim(value));
        return span != null && span >= 1 ? Math.min(span, 1000) : 1;
    }

    /**
     * The children of a table, group or row, with those of a {@code form} in their place: old pages put forms between rows, and
     * the HTML parser of a browser moves them out of the table.
     */
    private static List<HtmlNode> parts(HtmlNode element) {
        if (element.children.stream().allMatch(child -> child.isText() || !child.name.equals("form"))) {
            return element.children;
        }

        var parts = new ArrayList<HtmlNode>();
        for (var child : element.children) {
            if (!child.isText() && child.name.equals("form")) {
                parts.addAll(parts(child));
            } else {
                parts.add(child);
            }
        }

        return parts;
    }

    private void columns(CssTable table, HtmlNode group, CssStyle groupStyle) {
        var any = false;
        for (var child : group.children) {
            if (!child.isText() && child.name.equals("col")) {
                any = true;
                table.columns.add(new CssTable.Column(CssCascade.compute(child, groupStyle, rootFontSize, message -> {}), groupStyle, span(child.attribute("span"))));
            }
        }

        if (!any) {
            table.columns.add(new CssTable.Column(groupStyle, groupStyle, span(group.attribute("span"))));
        }
    }

    private CssTable.RowGroup buildGroup(HtmlNode element, CssStyle style, int depth) {
        count();
        var group = new CssTable.RowGroup(style, style.display);
        if (style.stringSet != null) {
            // shortcut: a row group's assignments are not taken; put them on its first row.
            warn.accept("HTML to PDF: string-set on a row group is not applied.");
        }

        var open = new OpenRow();
        var run = new CellRun(depth);
        for (var child : parts(element)) {
            if (child.isText()) {
                if (!NetChar.isNullOrWhiteSpace(child.text)) {
                    run.add(child, open.in(group, style), style);
                }

                continue;
            }

            var childStyle = CssCascade.compute(child, style, rootFontSize, warn);
            if (childStyle.display == CssDisplay.NONE) {
                continue;
            }

            report(childStyle);
            if (childStyle.display == CssDisplay.TABLE_ROW) {
                run.close();
                open.row = null;
                group.rows.add(buildRow(child, childStyle, depth + 1));
            } else if (childStyle.display == CssDisplay.TABLE_CELL) {
                run.close();
                open.in(group, style).cells.add(buildCell(child, childStyle, depth + 1));
            } else {
                run.add(child, open.in(group, style), style);
            }
        }

        run.close();
        return group;
    }

    private CssTable.Row buildRow(HtmlNode element, CssStyle style, int depth) {
        count();
        var row = new CssTable.Row(style);
        var rowStrings = strings(element, style);
        var run = new CellRun(depth);
        for (var child : parts(element)) {
            if (child.isText()) {
                if (!NetChar.isNullOrWhiteSpace(child.text)) {
                    run.add(child, row, style);
                }

                continue;
            }

            var childStyle = CssCascade.compute(child, style, rootFontSize, warn);
            if (childStyle.display == CssDisplay.NONE) {
                continue;
            }

            if (childStyle.display == CssDisplay.TABLE_CELL) {
                run.close();
                report(childStyle);
                row.cells.add(buildCell(child, childStyle, depth + 1));
            } else {
                run.add(child, row, style);
            }
        }

        run.close();

        // A row's assignments go with its first cell, where the row starts.
        if (rowStrings != null && !row.cells.isEmpty()) {
            var first = row.cells.get(0).block();
            if (first.strings != null) {
                rowStrings.addAll(first.strings);
            }

            first.strings = rowStrings;
        }

        return row;
    }

    private CssTable.Cell buildCell(HtmlNode element, CssStyle style, int depth) {
        countCell();
        var isCell = element.name.equals("td") || element.name.equals("th");
        var rowspan = isCell && element.attribute("rowspan") != null ? HtmlStyles.digits(NetText.trim(element.attribute("rowspan"))) : null;
        return new CssTable.Cell(buildBlock(element, style, depth, null), isCell ? span(element.attribute("colspan")) : 1, rowspan == null ? 1 : Math.min(rowspan, 65_534));
    }

    /**
     * Content of a table, group or row that is no cell: consecutive pieces share one anonymous cell, which a proper cell, row or
     * group closes.
     */
    private final class CellRun {
        private final int depth;
        private final List<CssInline> inlines = new ArrayList<>();
        private CssBlock cell;

        CellRun(int depth) {
            this.depth = depth;
        }

        void add(HtmlNode node, CssTable.Row row, CssStyle parent) {
            if (cell == null) {
                countCell();
                count();
                cell = new CssBlock(parent.anonymous(CssDisplay.TABLE_CELL));
                row.cells.add(new CssTable.Cell(cell, 1, 1));
            }

            // List items here start at 1 each, as in .NET.
            var outer = ordinal;
            ordinal = 0;
            walk(node, cell.style, null, cell, inlines, depth + 1, false);
            ordinal = outer;
        }

        void close() {
            if (cell != null) {
                flush(cell, inlines, true);
                cell = null;
            }
        }
    }

    /** The inline run so far: the block's own content, or an anonymous block once the block has block children. */
    private void flush(CssBlock block, List<CssInline> inlines, boolean last) {
        if (inlines.isEmpty()) {
            return;
        }

        // In a flex container white space alone is no item, also where it is preserved (css-flexbox-1, 4).
        var collapsible = inlines.stream().allMatch(inline -> inline instanceof CssInline.Text text && (block.style.flexContainer
            ? CssBlock.documentWhiteSpace(text.text)
            : !text.style.preservesSpaces() && NetChar.isNullOrWhiteSpace(text.text)));
        if (!collapsible) {
            if (last && block.children.isEmpty()) {
                block.inlines = new ArrayList<>(inlines);
            } else {
                count();
                var anonymous = new CssBlock(block.style.anonymous(CssDisplay.BLOCK));
                anonymous.inlines = new ArrayList<>(inlines);
                block.children.add(anonymous);
            }
        }

        inlines.clear();
    }

    private CssImage image(HtmlNode element) {
        var source = element.attribute("src");
        if (source == null || !source.regionMatches(true, 0, "data:", 0, 5)) {
            warn.accept("HTML to PDF: an image that is not a data: URI is not loaded.");
            return null;
        }

        var picture = HtmlDataUri.decode(source, message -> warn.accept(message.replace("HTML: ", "HTML to PDF: ")), media);
        if (picture == null) {
            return null;
        }

        var alt = element.attribute("alt");
        try {
            if (picture.type() == ImageMediaType.SVG) {
                var size = SvgMetadata.read(picture.data());
                return new CssImage(picture.data(), picture.type(), size == null ? 300 * CssValues.PIXEL : size.width(), size == null ? 150 * CssValues.PIXEL : size.height(), alt);
            }

            var info = ImageInfo.read(picture.data());
            if ((long) info.pixelWidth() * info.pixelHeight() > ResourceLimits.DEFAULT.maxImagePixels()) {
                warn.accept("HTML to PDF: an image exceeds the pixel limit and is not drawn.");
                return null;
            }

            return new CssImage(picture.data(), picture.type(), info.pixelWidth() * CssValues.PIXEL, info.pixelHeight() * CssValues.PIXEL, alt);
        } catch (ImageException exception) {
            warn.accept("HTML to PDF: an image cannot be read (" + exception.getMessage() + ").");
            return null;
        }
    }

    /** A link target that is safe to write: an internal {@code #name} or an absolute URI of a known scheme. */
    private static String link(String href) {
        var target = href == null ? "" : NetText.trim(href);
        if (target.isEmpty()) {
            return null;
        }

        if (target.startsWith("#")) {
            return target.length() > 1 ? target : null;
        }

        var colon = target.indexOf(':');
        return colon > 0 && LINK_SCHEMES.contains(CssValues.lower(target.substring(0, colon))) && isAbsolute(target) ? target : null;
    }

    /** Whether .NET's {@code Uri.TryCreate} takes the target as an absolute URI: a web address needs a host. */
    private static boolean isAbsolute(String target) {
        var web = CssValues.lower(target).matches("(?s)(https?|ftp):.*+");
        return !web || target.matches("(?s)[^:]*+:[/\\\\]{2}[^/\\\\?#:\\s][^/\\\\?#\\s]*+([/?#\\\\].*+)?");
    }

    /** What is laid out otherwise than CSS says, reported once per kind. */
    private void report(CssStyle style) {
        if (style.displayAsBlock != null) {
            warn.accept("HTML to PDF: display '" + style.displayAsBlock + "' is laid out as a block in this step.");
        }
    }
}
