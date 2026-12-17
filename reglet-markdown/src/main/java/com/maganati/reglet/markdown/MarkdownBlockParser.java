package com.maganati.reglet.markdown;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.markdown.MarkdownNode.Alignment;
import com.maganati.reglet.markdown.MarkdownNode.Kind;
import com.maganati.reglet.markdown.MarkdownNode.ListData;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The block phase of CommonMark 0.31.2 (the algorithm of its appendix, as commonmark.js implements it) with the GFM
 * table extension: lines go into the open containers, the rest starts new blocks; inline content is parsed after.
 */
final class MarkdownBlockParser {
    private static final int CODE_INDENT = 4;

    private static final Pattern ATX_HEADING = Pattern.compile("^(#{1,6})(?:[ \\t]+|\\z)");
    private static final Pattern CODE_FENCE = Pattern.compile("^`{3,}(?![^\\n]*`)|^~{3,}");
    private static final Pattern CLOSING_CODE_FENCE = Pattern.compile("^(`{3,}|~{3,})[ \\t]*\\z");
    private static final Pattern SETEXT_HEADING_LINE = Pattern.compile("^(?:=+|-+)[ \\t]*\\z");
    private static final Pattern THEMATIC_BREAK = Pattern.compile("^(?:(?:\\*[ \\t]*+){3,}+|(?:_[ \\t]*+){3,}+|(?:-[ \\t]*+){3,}+)\\z");
    private static final Pattern ORDERED_LIST_MARKER = Pattern.compile("^([0-9]{1,9})([.)])");
    private static final Pattern TABLE_DELIMITER_ROW = Pattern.compile("^\\|?[ \\t]*:?-+:?[ \\t]*(?:\\|[ \\t]*:?-++:?[ \\t]*+)*+\\|?[ \\t]*\\z");

    private static final Pattern[] HTML_BLOCK_OPEN = {
        null,
        Pattern.compile("^<(?:script|pre|textarea|style)(?:" + MarkdownSyntax.S + "|>|\\z)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("^<!--"),
        Pattern.compile("^<[?]"),
        Pattern.compile("^<![A-Za-z]"),
        Pattern.compile("^<!\\[CDATA\\["),
        Pattern.compile("^</?(?:address|article|aside|base|basefont|blockquote|body|caption|center|col|colgroup|dd|details|dialog|dir|div|dl|dt|fieldset|figcaption"
                + "|figure|footer|form|frame|frameset|h[123456]|head|header|hr|html|iframe|legend|li|link|main|menu|menuitem|nav|noframes|ol|optgroup|option|p|param"
                + "|search|section|summary|table|tbody|td|tfoot|th|thead|title|tr|track|ul)(?:" + MarkdownSyntax.S + "|/?>|\\z)", Pattern.CASE_INSENSITIVE),
        Pattern.compile("^(?:" + MarkdownSyntax.OPEN_TAG + "|" + MarkdownSyntax.CLOSE_TAG + ")" + MarkdownSyntax.S + "*\\z"),
    };

    private static final Pattern[] HTML_BLOCK_CLOSE = {
        null,
        Pattern.compile("</(?:script|pre|textarea|style)>", Pattern.CASE_INSENSITIVE),
        Pattern.compile("-->"),
        Pattern.compile("\\?>"),
        Pattern.compile(">"),
        Pattern.compile("]]>"),
    };

    private final Map<String, MarkdownInlineParser.Reference> references = new HashMap<>();
    private final MarkdownNode document = new MarkdownNode(Kind.DOCUMENT);
    private MarkdownNode tip = document;
    private MarkdownNode oldTip = document;
    private MarkdownNode lastMatchedContainer = document;
    private String line = "";
    private int lineNumber;
    private int offset;
    private int column;
    private int nextNonspace;
    private int nextNonspaceColumn;
    private int indent;
    private boolean indented;
    private boolean blank;
    private boolean partiallyConsumedTab;
    private boolean allClosed = true;
    private int blocks;
    private long tableCells;

    private MarkdownBlockParser() {}

    /** Parses Markdown into a tree of blocks with their inlines; {@code autolinks} adds GFM's extended autolinks. */
    static MarkdownNode parse(String markdown, boolean autolinks) {
        return new MarkdownBlockParser().run(markdown, autolinks);
    }

    private MarkdownNode run(String markdown, boolean autolinks) {
        document.startLine = 1;
        int start = 0;
        do {
            if ((lineNumber & 1023) == 0) {
                Cancellation.check();
            }
            int end = start;
            while (end < markdown.length() && markdown.charAt(end) != '\n' && markdown.charAt(end) != '\r') {
                end++;
            }
            incorporateLine(markdown.substring(start, end));
            start = end + (markdown.startsWith("\r\n", end) ? 2 : 1);
        } while (start < markdown.length());
        int count = lineNumber;
        while (tip != document) {
            close(tip, count);
        }
        close(document, count);
        new MarkdownInlineParser(references, autolinks).processBlocks(document);
        return document;
    }

    private int peek(int position) {
        return position < line.length() ? line.charAt(position) : -1;
    }

    private String rest() {
        return line.substring(nextNonspace);
    }

    private void incorporateLine(String text) {
        MarkdownNode container = document;
        oldTip = tip;
        offset = 0;
        column = 0;
        blank = false;
        partiallyConsumedTab = false;
        lineNumber++;
        line = text.replace('\0', '\uFFFD');

        // 1. The open containers this line continues.
        while (container.lastChild != null && container.lastChild.open) {
            container = container.lastChild;
            findNextNonspace();
            int result = continues(container);
            if (result == 2) {
                return;
            }
            if (result == 1) {
                container = container.parent;
                break;
            }
        }
        allClosed = container == oldTip;
        lastMatchedContainer = container;

        // 2. New block starts, unless the matched block is a leaf that takes lines.
        boolean matchedLeaf = container.kind != Kind.PARAGRAPH && container.kind != Kind.TABLE && acceptsLines(container.kind);
        while (!matchedLeaf) {
            findNextNonspace();
            int result = !indented && !maybeSpecial(peek(nextNonspace)) ? 0 : tryStarts(container);
            if (result == 0) {
                advanceNextNonspace();
                break;
            }
            container = tip;
            matchedLeaf = result == 2;
        }

        // 3. The rest of the line is text: a lazy paragraph continuation, a line of the open leaf, or a new paragraph.
        if (!allClosed && !blank && tip.kind == Kind.PARAGRAPH) {
            addLine();
            return;
        }
        closeUnmatchedBlocks();
        if (acceptsLines(container.kind)) {
            addLine();
            if (container.kind == Kind.HTML_BLOCK && container.htmlBlockType >= 1 && container.htmlBlockType <= 5
                    && HTML_BLOCK_CLOSE[container.htmlBlockType].matcher(line.substring(offset)).find()) {
                close(container, lineNumber);
            }
        } else if (offset < line.length() && !blank) {
            addChild(Kind.PARAGRAPH);
            advanceNextNonspace();
            addLine();
        }
    }

    private static boolean maybeSpecial(int c) {
        return c >= '0' && c <= '9' || (c != -1 && "#`~*+_=<>|:-".indexOf(c) >= 0);
    }

    private static boolean acceptsLines(Kind kind) {
        return kind == Kind.PARAGRAPH || kind == Kind.CODE_BLOCK || kind == Kind.HTML_BLOCK || kind == Kind.TABLE;
    }

    private static boolean canContain(Kind parent, Kind child) {
        return switch (parent) {
            case DOCUMENT, BLOCK_QUOTE, ITEM -> child != Kind.ITEM;
            case LIST -> child == Kind.ITEM;
            default -> false;
        };
    }

    /** 0: the line continues the block; 1: it does not; 2: the line is used up (a closing code fence). */
    private int continues(MarkdownNode container) {
        switch (container.kind) {
            case BLOCK_QUOTE -> {
                if (indented || peek(nextNonspace) != '>') {
                    return 1;
                }
                skipQuoteMarker();
                return 0;
            }
            case ITEM -> {
                int width = container.listData.markerOffset + container.listData.padding;
                if (blank) {
                    if (container.firstChild == null) {
                        return 1;
                    }
                    advanceNextNonspace();
                } else if (indent >= width) {
                    advanceOffset(width, true);
                } else {
                    return 1;
                }
                return 0;
            }
            case HEADING, THEMATIC_BREAK -> {
                return 1;
            }
            case CODE_BLOCK -> {
                if (container.fenced) {
                    if (indent <= 3 && peek(nextNonspace) == container.fenceChar) {
                        Matcher fence = CLOSING_CODE_FENCE.matcher(rest());
                        if (fence.find() && fence.group(1).length() >= container.fenceLength) {
                            close(container, lineNumber);
                            return 2;
                        }
                    }
                    for (int i = container.fenceOffset; i > 0 && MarkdownSyntax.isSpaceOrTab(peek(offset)); i--) {
                        advanceOffset(1, true);
                    }
                } else if (indent >= CODE_INDENT) {
                    advanceOffset(CODE_INDENT, true);
                } else if (blank) {
                    advanceNextNonspace();
                } else {
                    return 1;
                }
                return 0;
            }
            case HTML_BLOCK -> {
                return blank && container.htmlBlockType >= 6 ? 1 : 0;
            }
            case PARAGRAPH, TABLE -> {
                return blank ? 1 : 0;
            }
            default -> {
                return 0;
            }
        }
    }

    private void skipQuoteMarker() {
        advanceNextNonspace();
        advanceOffset(1, false);
        if (MarkdownSyntax.isSpaceOrTab(peek(offset))) {
            advanceOffset(1, true);
        }
    }

    private void skipLine() {
        advanceOffset(line.length() - offset, false);
    }

    /** 0: no block starts here; 1: a container started; 2: a leaf started. */
    private int tryStarts(MarkdownNode container) {
        if (++blocks > ResourceLimits.DEFAULT.maxBlocks()) {
            throw new DocumentValidationException("The Markdown document has too many blocks.", "input");
        }
        if (!indented) {
            int result = tryUnindented(container, peek(nextNonspace));
            if (result > 0) {
                return result;
            }
        }

        // List item.
        ListData data = !indented || container.kind == Kind.LIST ? parseListMarker(container) : null;
        if (data != null) {
            closeUnmatchedBlocks();
            if (tip.kind != Kind.LIST || !tip.listData.matches(data)) {
                addChild(Kind.LIST).listData = data;
            }
            addChild(Kind.ITEM).listData = data;
            return 1;
        }

        // Indented code block.
        if (indented && tip.kind != Kind.PARAGRAPH && !blank) {
            advanceOffset(CODE_INDENT, true);
            closeUnmatchedBlocks();
            addChild(Kind.CODE_BLOCK);
            return 2;
        }
        blocks--;
        return 0;
    }

    private int tryUnindented(MarkdownNode container, int next) {
        // Block quote.
        if (next == '>') {
            skipQuoteMarker();
            closeUnmatchedBlocks();
            addChild(Kind.BLOCK_QUOTE);
            return 1;
        }

        // ATX heading.
        if (next == '#') {
            Matcher atx = ATX_HEADING.matcher(rest());
            if (atx.find()) {
                advanceNextNonspace();
                advanceOffset(atx.end(), false);
                closeUnmatchedBlocks();
                MarkdownNode heading = addChild(Kind.HEADING);
                heading.level = atx.end(1);
                heading.content.append(withoutClosingSequence(line.substring(offset)));
                skipLine();
                return 2;
            }
        }

        // Fenced code block.
        if (next == '`' || next == '~') {
            Matcher fence = CODE_FENCE.matcher(rest());
            if (fence.find()) {
                closeUnmatchedBlocks();
                MarkdownNode code = addChild(Kind.CODE_BLOCK);
                code.fenced = true;
                code.fenceLength = fence.end();
                code.fenceChar = (char) next;
                code.fenceOffset = indent;
                advanceNextNonspace();
                advanceOffset(fence.end(), false);
                return 2;
            }
        }

        // HTML block.
        if (next == '<') {
            for (int type = 1; type <= 7; type++) {
                if (HTML_BLOCK_OPEN[type].matcher(rest()).find()
                        && (type < 7 || (container.kind != Kind.PARAGRAPH && !(!allClosed && !blank && tip.kind == Kind.PARAGRAPH)))) {
                    closeUnmatchedBlocks();
                    addChild(Kind.HTML_BLOCK).htmlBlockType = type;
                    return 2;
                }
            }
        }

        if (container.kind == Kind.PARAGRAPH) {
            // GFM table: a delimiter row under a paragraph line with as many cells.
            if ((next == '|' || next == ':' || next == '-') && TABLE_DELIMITER_ROW.matcher(rest()).find() && startTable(container)) {
                return 2;
            }

            // Setext heading.
            if ((next == '=' || next == '-') && SETEXT_HEADING_LINE.matcher(rest()).find()) {
                closeUnmatchedBlocks();
                removeReferenceDefinitions(container);
                if (!container.content.isEmpty()) {
                    MarkdownNode heading = new MarkdownNode(Kind.HEADING);
                    heading.level = next == '=' ? 1 : 2;
                    heading.startLine = container.startLine;
                    heading.content.append(container.content);
                    container.insertAfter(heading);
                    container.unlink();
                    tip = heading;
                    skipLine();
                    return 2;
                }
            }
        }

        // Thematic break.
        if ((next == '*' || next == '_' || next == '-') && THEMATIC_BREAK.matcher(rest()).find()) {
            closeUnmatchedBlocks();
            addChild(Kind.THEMATIC_BREAK);
            skipLine();
            return 2;
        }
        return 0;
    }

    /** The text of an ATX heading without the {@code #} run that closes it (set off by white space, or all there is). */
    private static String withoutClosingSequence(String text) {
        int hashes = MarkdownSyntax.trimEnd(text, " \t").length();
        int start = hashes;
        while (start > 0 && text.charAt(start - 1) == '#') {
            start--;
        }
        String before = MarkdownSyntax.trimEnd(text.substring(0, start), " \t");
        return start < hashes && (start == 0 || before.length() < start) ? before : text;
    }

    private boolean startTable(MarkdownNode paragraph) {
        // Only the paragraph's last line is the header: it is read from the end, not by splitting the whole paragraph
        // for every line that looks like a delimiter row (which was quadratic).
        StringBuilder content = paragraph.content;
        int end = content.length();
        while (end > 0 && content.charAt(end - 1) == '\n') {
            end--;
        }
        int start = end;
        while (start > 0 && content.charAt(start - 1) != '\n') {
            start--;
        }
        String header = content.substring(start, end);
        String delimiter = rest();
        List<Alignment> alignments = new ArrayList<>();
        for (String cell : MarkdownTable.splitCells(delimiter)) {
            String trimmed = NetText.trim(cell);
            boolean left = trimmed.startsWith(":");
            boolean right = trimmed.endsWith(":");
            alignments.add(left && right ? Alignment.CENTER : left ? Alignment.LEFT : right ? Alignment.RIGHT : Alignment.NONE);
        }
        if (MarkdownTable.splitCells(header).size() != alignments.size() || (header.indexOf('|') < 0 && delimiter.indexOf('|') < 0)) {
            return false;
        }
        closeUnmatchedBlocks();

        // The lines above the header stay a paragraph (after its reference definitions are taken out).
        content.setLength(start);
        removeReferenceDefinitions(paragraph);
        MarkdownNode table = new MarkdownNode(Kind.TABLE);
        table.startLine = lineNumber - 1;
        table.alignments = alignments;
        table.content.append(header).append('\n');
        paragraph.insertAfter(table);
        if (NetText.trim(content.toString()).isEmpty()) {
            paragraph.unlink();
        } else {
            paragraph.open = false;
            paragraph.endLine = lineNumber - 2;
        }
        tip = table;
        skipLine();
        return true;
    }

    private ListData parseListMarker(MarkdownNode container) {
        if (indent >= CODE_INDENT) {
            return null;
        }
        int next = peek(nextNonspace);
        ListData data;
        int length;
        if (next == '*' || next == '+' || next == '-') {
            data = new ListData(false, (char) next, 1);
            length = 1;
        } else {
            Matcher ordered = ORDERED_LIST_MARKER.matcher(rest());
            if (!ordered.find() || (container.kind == Kind.PARAGRAPH && !ordered.group(1).equals("1"))) {
                return null;
            }
            data = new ListData(true, ordered.group(2).charAt(0), Integer.parseInt(ordered.group(1)));
            length = ordered.end();
        }
        int after = peek(nextNonspace + length);
        if (after != -1 && !MarkdownSyntax.isSpaceOrTab(after)) {
            return null;
        }

        // An empty list item cannot interrupt a paragraph.
        if (container.kind == Kind.PARAGRAPH && MarkdownSyntax.trim(line.substring(nextNonspace + length), " \t").isEmpty()) {
            return null;
        }
        int markerOffset = indent;
        advanceNextNonspace();
        advanceOffset(length, true);
        int spacesStartColumn = column;
        int spacesStartOffset = offset;
        do {
            advanceOffset(1, true);
        } while (column - spacesStartColumn < 5 && MarkdownSyntax.isSpaceOrTab(peek(offset)));
        boolean blankItem = peek(offset) == -1;
        int spacesAfterMarker = column - spacesStartColumn;
        if (spacesAfterMarker >= 5 || spacesAfterMarker < 1 || blankItem) {
            data.padding = length + 1;
            column = spacesStartColumn;
            offset = spacesStartOffset;
            if (MarkdownSyntax.isSpaceOrTab(peek(offset))) {
                advanceOffset(1, true);
            }
        } else {
            data.padding = length + spacesAfterMarker;
        }
        data.markerOffset = markerOffset;
        return data;
    }

    private void findNextNonspace() {
        int i = offset;
        int columns = column;
        while (i < line.length() && MarkdownSyntax.isSpaceOrTab(line.charAt(i))) {
            columns += line.charAt(i) == '\t' ? 4 - columns % 4 : 1;
            i++;
        }
        blank = i >= line.length();
        nextNonspace = i;
        nextNonspaceColumn = columns;
        indent = nextNonspaceColumn - column;
        indented = indent >= CODE_INDENT;
    }

    private void advanceNextNonspace() {
        offset = nextNonspace;
        column = nextNonspaceColumn;
        partiallyConsumedTab = false;
    }

    private void advanceOffset(int characters, boolean columns) {
        int count = characters;
        while (count > 0 && offset < line.length()) {
            if (line.charAt(offset) != '\t') {
                partiallyConsumedTab = false;
                offset++;
                column++;
                count--;
                continue;
            }
            int charsToTab = 4 - column % 4;
            if (columns) {
                partiallyConsumedTab = charsToTab > count;
                int advance = Math.min(charsToTab, count);
                column += advance;
                offset += partiallyConsumedTab ? 0 : 1;
                count -= advance;
            } else {
                partiallyConsumedTab = false;
                column += charsToTab;
                offset++;
                count--;
            }
        }
    }

    private void addLine() {
        if (partiallyConsumedTab) {
            offset++;
            tip.content.append(" ".repeat(4 - column % 4));
        }
        if (tip.content.length() + line.length() - offset > ReaderGuard.maxTextLength()) {
            throw new DocumentValidationException("The Markdown document has a block that is too long.", "input");
        }
        tip.content.append(line, offset, line.length()).append('\n');
    }

    private MarkdownNode addChild(Kind kind) {
        while (!canContain(tip.kind, kind)) {
            close(tip, lineNumber - 1);
        }
        int depth = 0;
        for (MarkdownNode node = tip; node != null; node = node.parent) {
            depth++;
        }
        if (depth > ResourceLimits.DEFAULT.maxNestingDepth()) {
            throw new DocumentValidationException("The Markdown document nests too deeply.", "input");
        }
        MarkdownNode block = new MarkdownNode(kind);
        block.startLine = lineNumber;
        tip.appendChild(block);
        tip = block;
        return block;
    }

    private void closeUnmatchedBlocks() {
        if (allClosed) {
            return;
        }
        while (oldTip != lastMatchedContainer) {
            MarkdownNode parent = oldTip.parent;
            close(oldTip, lineNumber - 1);
            oldTip = parent;
        }
        allClosed = true;
    }

    private void close(MarkdownNode block, int endLine) {
        MarkdownNode above = block.parent;
        block.open = false;
        block.endLine = endLine;
        switch (block.kind) {
            case PARAGRAPH -> {
                if (removeReferenceDefinitions(block) && MarkdownSyntax.trim(block.content.toString(), " \t\n").isEmpty()) {
                    block.unlink();
                }
            }
            case CODE_BLOCK -> closeCode(block);
            case HTML_BLOCK -> block.literal = withoutTrailingBlankLines(block.content.toString());
            case ITEM -> block.endLine = block.lastChild != null ? block.lastChild.endLine : block.startLine;
            case LIST -> {
                block.endLine = block.lastChild != null ? block.lastChild.endLine : block.startLine;
                block.listData.tight = isTight(block);
            }
            case TABLE -> tableCells = MarkdownTable.build(block, tableCells);
            default -> { }
        }
        tip = above != null ? above : document;
    }

    /** The text without the line ends and blank lines at its end; a loop, as a regex retried from every blank line. */
    private static String withoutTrailingBlankLines(String text) {
        int end = text.length();
        while (true) {
            int at = end;
            while (at > 0 && text.charAt(at - 1) == ' ') {
                at--;
            }
            if (at == 0 || text.charAt(at - 1) != '\n') {
                return text.substring(0, end);
            }
            end = at - 1;
        }
    }

    private static void closeCode(MarkdownNode block) {
        String content = block.content.toString();
        if (block.fenced) {
            int newline = content.indexOf('\n');
            block.info = MarkdownInlineParser.unescape(MarkdownSyntax.trim(newline < 0 ? content : content.substring(0, newline), " \t\n"));
            block.literal = newline < 0 ? "" : content.substring(newline + 1);
            return;
        }
        List<String> lines = new ArrayList<>(List.of(content.split("\n", -1)));
        while (!lines.isEmpty() && MarkdownSyntax.trim(lines.getLast(), " \t").isEmpty()) {
            lines.removeLast();
        }
        block.literal = String.join("\n", lines) + "\n";
        block.endLine = block.startLine + lines.size() - 1;
    }

    private static boolean isTight(MarkdownNode list) {
        for (MarkdownNode item = list.firstChild; item != null; item = item.next) {
            if (endsWithBlankLine(item)) {
                return false;
            }
            for (MarkdownNode child = item.firstChild; child != null; child = child.next) {
                if (endsWithBlankLine(child)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Whether a blank line lies between the block and the one after it. */
    private static boolean endsWithBlankLine(MarkdownNode block) {
        return block.next != null && block.endLine != block.next.startLine - 1;
    }

    /** Takes the link reference definitions off the start of a paragraph; true when there were any. */
    private boolean removeReferenceDefinitions(MarkdownNode paragraph) {
        // Parsed from a position: cutting the string after each definition would copy it once per definition.
        String content = paragraph.content.toString();
        int position = 0;
        while (position < content.length() && content.charAt(position) == '[') {
            int length = MarkdownInlineParser.parseReference(content, position, references);
            if (length == 0) {
                break;
            }
            position += length;
        }
        paragraph.content.delete(0, position);
        return position > 0;
    }
}
