package com.maganati.reglet.markdown;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Builds the Markdown of one document. */
final class MarkdownBuilder {
    /** .NET's {@code \w}, for its Unicode word boundary. */
    private static final String WORD = "[\\p{L}\\p{Mn}\\p{Nd}\\p{Pc}\\u200C\\u200D]";
    private static final Pattern ORDERED_MARKER = Pattern.compile("^([0-9]{1,9})([.)])");
    private static final Pattern SPECIAL = Pattern.compile("[\\\\`*_\\[\\]<>~]|&(?=#?[A-Za-z0-9]+;)|!(?=\\n?\\z)");
    private static final Pattern ENTITY_LIKE = Pattern.compile("&(?=#?[A-Za-z0-9]+;)");

    /** Where text would become an extended autolink: the dot of www., the colon of http://, the @ of an address. */
    private static final Pattern AUTOLINK_TRIGGER = Pattern.compile("(?<=(?<!" + WORD + ")www)\\.|(?<=(?<!" + WORD + ")https?):(?=//)|(?<=[A-Za-z0-9._+-])@(?=[A-Za-z0-9])",
            Pattern.CASE_INSENSITIVE);
    private static final List<String> MONOSPACE = List.of("mono", "courier", "consolas", "menlo", "monaco", "code");

    private record Segment(String text, boolean bold, boolean italic, boolean strike, boolean code, Hyperlink link, String raw) {
        static Segment raw(String markdown, Hyperlink link) {
            return new Segment("", false, false, false, false, link, markdown);
        }

        boolean flag(int level) {
            return level == 0 ? bold : level == 1 ? italic : strike;
        }
    }

    private record Piece(String inner, boolean on, boolean mixed) {}

    private final PortableDocument document;
    private final MarkdownWriteOptions options;
    private final UnsupportedFeatureHandler handler;
    private final List<List<Block>> notes = new ArrayList<>();
    private final Map<String, ListKind> kinds = new HashMap<>();

    // In a table cell a pipe is escaped (text, link targets) or written as a character reference (code).
    private boolean inCell;

    // A link's own text cannot become another link: there the autolink triggers stay unescaped.
    private boolean inLink;

    MarkdownBuilder(PortableDocument document, MarkdownWriteOptions options, UnsupportedFeatureHandler handler) {
        this.document = document;
        this.options = options;
        this.handler = handler;
        for (NumberingDefinition definition : document.numbering()) {
            kinds.put(definition.name(), definition.levels().isEmpty() ? ListKind.BULLET : definition.levels().get(0).kind());
        }
    }

    String build() {
        List<String> chunks = new ArrayList<>();
        for (Section section : document.sections()) {
            if (section.header() != null || section.footer() != null || section.firstHeader() != null || section.firstFooter() != null
                    || section.evenHeader() != null || section.evenFooter() != null) {
                report("headers and footers");
            }
            chunks.add(blocks(section.blocks(), false, true));
        }

        // Notes may hold notes: each definition is written once, in the order of its reference.
        for (int i = 0; i < notes.size(); i++) {
            chunks.add("[^" + (i + 1) + "]: " + indent(blocks(notes.get(i), false, false), "    ", false));
        }
        String markdown = chunks.stream().filter(chunk -> !chunk.isEmpty()).collect(Collectors.joining("\n\n"));
        return markdown.isEmpty() ? "" : markdown + "\n";
    }

    private void report(String what) {
        handler.reportOnce("Markdown: " + what + " is not written.");
    }

    private static String indent(String text, String indent, boolean first) {
        String[] lines = text.split("\n", -1);
        for (int index = first ? 0 : 1; index < lines.length; index++) {
            lines[index] = lines[index].isEmpty() ? "" : indent + lines[index];
        }
        return String.join("\n", lines);
    }

    /**
     * The blocks separated by blank lines; in a tight list item a nested list follows directly. At the top, an indented
     * paragraph is a block quote (the readers read a quote as an indented paragraph).
     */
    private String blocks(List<Block> blocks, boolean tight, boolean topLevel) {
        Cancellation.check();
        StringBuilder output = new StringBuilder();
        Block previous = null;

        // Two lists of the same level one after the other take different markers, or Markdown would join them.
        Map<Integer, Boolean> alternate = new HashMap<>();
        for (Block block : blocks) {
            String text;
            if (block instanceof ListBlock list) {
                int level = list.nestingLevel();
                if (!(previous instanceof ListBlock before)) {
                    alternate.clear();
                } else if (before.nestingLevel() == level) {
                    // Lists of different kinds (bullets, numbers) stay apart anyway.
                    alternate.put(level, ordered(before) == ordered(list) && !alternate.getOrDefault(level, false));
                } else if (before.nestingLevel() < level) {
                    alternate.put(level, false);
                }

                // At the top, a deeper level of a flat list (as DOCX has them) is indented under the list before it.
                text = list(list, alternate.getOrDefault(level, false));
                text = topLevel && level > 1 && previous instanceof ListBlock ? indent(text, " ".repeat(4 * (level - 1)), true) : text;
            } else {
                text = block(block);
            }
            if (topLevel && block instanceof Paragraph paragraph && paragraph.style().leftIndent() != null && paragraph.style().leftIndent().points() > 0
                    && !text.isEmpty() && !text.startsWith("```")) {
                text = "> " + text.replace("\n", "\n> ");
            }
            if (text.isEmpty()) {
                continue;
            }
            if (!output.isEmpty()) {
                // A deeper level of a list stays in it, and so does a nested list in a tight item.
                boolean follows = block instanceof ListBlock list
                        && (topLevel && list.nestingLevel() > 1 && previous instanceof ListBlock || tight && !(previous instanceof ListBlock));
                output.append(follows ? "\n" : "\n\n");
            }
            output.append(text);
            previous = block;
        }
        return output.toString();
    }

    private String block(Block block) {
        return switch (block) {
            case Heading heading -> {
                String title = inlines(heading.inlines(), true, false);
                if (title.endsWith("#") && !title.endsWith("\\#")) {
                    // A closing # would be taken as the end of an ATX heading.
                    title = title.substring(0, title.length() - 1) + "\\#";
                }
                yield title.isEmpty() ? "" : "#".repeat(heading.level().value()) + " " + title;
            }
            case Paragraph paragraph when isCode(paragraph.inlines()) ->
                    codeBlock(paragraph.inlines().stream().map(run -> ((TextRun) run).text()).collect(Collectors.joining()));
            case Paragraph paragraph -> inlines(paragraph.inlines(), false, false);
            case ListBlock list -> list(list, false);
            case TableBlock table -> table(table);
            case ImageBlock image -> image(image);
            case PageBreak pageBreak -> "---";
            case ColumnBreak columnBreak -> "";
            default -> {
                report(block.getClass().getSimpleName());
                yield "";
            }
        };
    }

    private static boolean isMonospace(String family) {
        return family != null && MONOSPACE.stream().anyMatch(family.toLowerCase(Locale.ROOT)::contains);
    }

    /** A paragraph of text runs that are all monospaced, as the readers make of a code block. */
    private static boolean isCode(List<Inline> inlines) {
        return inlines.stream().allMatch(inline -> inline instanceof TextRun run && isMonospace(run.fontFamily()))
                && inlines.stream().anyMatch(inline -> !NetChar.isNullOrWhiteSpace(((TextRun) inline).text()));
    }

    private static String codeBlock(String code) {
        String fence = "`".repeat(Math.max(3, longestBacktickRun(code) + 1));
        return fence + "\n" + MarkdownSyntax.trimEnd(code.replace("\r\n", "\n"), "\n") + "\n" + fence;
    }

    private static int longestBacktickRun(String text) {
        int longest = 0;
        int current = 0;
        for (int i = 0; i < text.length(); i++) {
            current = text.charAt(i) == '`' ? current + 1 : 0;
            longest = Math.max(longest, current);
        }
        return longest;
    }

    private boolean ordered(ListBlock list) {
        return kinds.get(list.numberingName()) == ListKind.NUMBER;
    }

    private String list(ListBlock list, boolean alternate) {
        boolean ordered = ordered(list);
        List<String> items = new ArrayList<>();
        boolean loose = false;
        for (ListItem item : list.items()) {
            String marker = ordered ? (items.size() + 1) + (alternate ? ") " : ". ") : alternate ? "* " : "- ";

            // A paragraph followed by a nested list stays tight; other blocks in an item make the list loose.
            loose |= item.blocks().stream().skip(1).anyMatch(block -> !(block instanceof ListBlock));
            String body = blocks(item.blocks(), !loose, false);
            if (body.startsWith("☐ ") || body.startsWith("☑ ")) {
                body = (body.charAt(0) == '☐' ? "[ ] " : "[x] ") + body.substring(2);
            }
            items.add(body.isEmpty() ? marker.substring(0, marker.length() - 1) : marker + indent(body, " ".repeat(marker.length()), false));
        }
        return String.join(loose ? "\n\n" : "\n", items);
    }

    private String table(TableBlock table) {
        List<TableRow> rows = table.rows();
        int columns = rows.stream().mapToInt(row -> row.cells().stream().mapToInt(TableCell::columnSpan).sum()).max().orElse(0);
        if (columns == 0) {
            return "";
        }
        List<List<String>> cells = new ArrayList<>();
        for (TableRow row : rows) {
            List<String> line = new ArrayList<>();
            for (TableCell cell : row.cells()) {
                if (cell.columnSpan() > 1 || cell.rowSpan() > 1) {
                    report("a merged table cell (written as single cells)");
                }
                line.add(cell(cell, row.isHeader()));
                line.addAll(Collections.nCopies(cell.columnSpan() - 1, ""));
            }
            line.addAll(Collections.nCopies(columns - line.size(), ""));
            cells.add(line);
        }
        List<String> alignments = new ArrayList<>();
        for (int column = 0; column < columns; column++) {
            TextAlignment alignment = column < rows.get(0).cells().size() ? rows.get(0).cells().get(column).alignment() : null;
            alignments.add(alignment == TextAlignment.CENTER ? ":---:" : alignment == TextAlignment.RIGHT ? "---:" : "---");
        }
        if (!rows.get(0).isHeader()) {
            cells.add(0, Collections.nCopies(columns, ""));
        }
        cells.add(1, alignments);
        return cells.stream().map(line -> "| " + String.join(" | ", line) + " |").collect(Collectors.joining("\n"));
    }

    /** A cell on one line: paragraphs joined by {@code <br>}, pipes escaped. */
    private String cell(TableCell cell, boolean header) {
        // Restored, not cleared: a table inside a list of a cell must leave the outer cell's pipes escaped.
        boolean outer = inCell;
        inCell = true;
        try {
            return cellText(cell, header);
        } finally {
            inCell = outer;
        }
    }

    private String cellText(TableCell cell, boolean header) {
        List<String> parts = new ArrayList<>();
        for (Block block : cell.blocks()) {
            if (!(block instanceof Paragraph || block instanceof Heading)) {
                report("a list, table or image in a table cell (written as text)");
            }

            // A paragraph stays inline: a cell of code is a code span, not a code block.
            // A table in a cell would end the outer row with its pipes: its cells are written as text, a row a line.
            String text = switch (block) {
                case Paragraph paragraph -> inlines(paragraph.inlines(), false, header);
                case TableBlock inner -> inner.rows().stream().map(row -> row.cells().stream().map(innerCell -> cellText(innerCell, false)).collect(Collectors.joining(" ")))
                        .collect(Collectors.joining("<br>"));
                default -> block(block);
            };
            if (!text.isEmpty()) {
                parts.add(text);
            }
        }

        // A line break (written as a backslash and a newline) becomes <br>, the only break a table row can hold.
        return String.join("<br>", parts).replace("\\\n", "<br>").replace("\n", "<br>");
    }

    private String image(ImageBlock image) {
        ImageGuard.check(image, options.limits());
        if (!options.embedImages()) {
            report("an image (EmbedImages is off)");
            return "";
        }
        String mime = switch (image.mediaType()) {
            case PNG -> "image/png";
            case JPEG -> "image/jpeg";
            case SVG -> "image/svg+xml";
        };
        return "![" + escape(image.altText() != null ? image.altText() : "") + "](data:" + mime + ";base64," + Base64.getEncoder().encodeToString(image.data()) + ")";
    }

    private String inlines(List<Inline> inlines, boolean inHeading, boolean headerCell) {
        List<Segment> segments = new ArrayList<>();
        flatten(inlines, null, segments, inHeading);

        // A header cell is bold anyway: bold over all of its text is not written again.
        if (headerCell && segments.stream().allMatch(segment -> segment.raw() != null || segment.bold() || NetChar.isNullOrWhiteSpace(segment.text()))) {
            segments.replaceAll(segment -> new Segment(segment.text(), false, segment.italic(), segment.strike(), segment.code(), segment.link(), segment.raw()));
        }
        String text = MarkdownSyntax.trim(emit(segments), " \t");
        while (text.endsWith("\\\n")) {
            // A line break at the end of a paragraph has no line after it to break to.
            text = MarkdownSyntax.trimEnd(text.substring(0, text.length() - 2), " \t");
        }

        // What starts a line could start a block: a heading, quote, list, thematic break or table delimiter row.
        String[] lines = text.split("\n", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = MarkdownSyntax.trimStart(lines[index], " \t");
            lines[index] = !line.isEmpty() && "#>+-=|:".indexOf(line.charAt(0)) >= 0 ? "\\" + line : ORDERED_MARKER.matcher(line).replaceFirst("$1\\\\$2");
        }
        return String.join("\n", lines);
    }

    private void flatten(List<Inline> inlines, Hyperlink link, List<Segment> segments, boolean inHeading) {
        for (Inline inline : inlines) {
            switch (inline) {
                case TextRun run -> segments.add(new Segment(inHeading ? run.text().replace('\n', ' ').replace('\r', ' ') : run.text(),
                        Boolean.TRUE.equals(run.bold()), Boolean.TRUE.equals(run.italic()), run.strikethrough() != null && run.strikethrough() != TextStrikethrough.NONE,
                        isMonospace(run.fontFamily()), link, null));
                case Hyperlink hyperlink -> {
                    boolean allowed = ReaderGuard.isAllowedLinkTarget(hyperlink.target());
                    if (!allowed) {
                        report("a link with a disallowed target (kept as text)");
                    }
                    flatten(hyperlink.inlines(), allowed && link == null ? hyperlink : link, segments, inHeading);
                }
                case InlineImage image -> {
                    String markdown = image(image.image());
                    if (!markdown.isEmpty()) {
                        segments.add(Segment.raw(markdown, link));
                    }
                }
                case Footnote note -> {
                    notes.add(note.blocks());
                    segments.add(Segment.raw("[^" + notes.size() + "]", null));
                }
                case Bookmark bookmark -> { }
                case BookmarkEnd end -> { }
                default -> report(inline.getClass().getSimpleName());
            }
        }
    }

    private String emit(List<Segment> segments) {
        StringBuilder output = new StringBuilder();
        for (int start = 0; start < segments.size();) {
            Hyperlink link = segments.get(start).link();
            int end = start;
            while (end < segments.size() && segments.get(end).link() == link) {
                end++;
            }
            List<Segment> group = segments.subList(start, end);
            if (link == null) {
                output.append(formatted(group, 0));
            } else {
                inLink = true;
                String text = formatted(group, 0);
                inLink = false;
                output.append('[').append(text).append("](").append(destination(link.target())).append(')');
            }
            start = end;
        }
        return output.toString();
    }

    /** Wraps runs of bold, then italic, then strikethrough segments; code and text are the leaves. */
    private String formatted(List<Segment> segments, int level) {
        if (level == 3) {
            return segments.stream().map(segment -> segment.raw() != null ? segment.raw() : segment.code() ? code(segment.text()) : escape(segment.text())).collect(Collectors.joining());
        }
        List<Piece> pieces = new ArrayList<>();
        for (int start = 0; start < segments.size();) {
            boolean on = segments.get(start).flag(level);
            int end = start;
            while (end < segments.size() && segments.get(end).flag(level) == on) {
                end++;
            }
            List<Segment> group = segments.subList(start, end);
            pieces.add(new Piece(formatted(group, level + 1), on, group.stream().anyMatch(segment -> segment.italic() != group.get(0).italic())));
            start = end;
        }
        StringBuilder output = new StringBuilder();
        for (int index = 0; index < pieces.size(); index++) {
            String inner = pieces.get(index).inner();
            if (!pieces.get(index).on()) {
                output.append(inner);
                continue;
            }

            // Asterisks side by side form one delimiter run, which reads as written only where one emphasis lies wholly
            // inside another (***x***): next to a neighbour's marker, or around italics that cover a part, the element.
            boolean touches = level < 2 && !inner.isEmpty() && ((inner.startsWith("*") || inner.endsWith("*")) && pieces.get(index).mixed()
                    || (!NetChar.isWhiteSpace(inner.charAt(0)) && !output.isEmpty() && output.charAt(output.length() - 1) == '*')
                    || (!NetChar.isWhiteSpace(inner.charAt(inner.length() - 1)) && index + 1 < pieces.size() && pieces.get(index + 1).inner().startsWith("*")));
            output.append(wrap(inner, level, touches));
        }
        return output.toString();
    }

    /**
     * Emphasis markers around the text, with its outer spaces outside them; where Markdown would not take the markers as
     * emphasis (punctuation at an end, a line break inside), the HTML element instead.
     */
    private static String wrap(String inner, int level, boolean element) {
        String core = MarkdownSyntax.trim(inner, " \t");
        if (core.isEmpty()) {
            return inner;
        }
        String lead = inner.substring(0, inner.indexOf(core));
        String trail = inner.substring(lead.length() + core.length());
        String marker = level == 0 ? "**" : level == 1 ? "*" : "~~";
        String tag = level == 0 ? "strong" : level == 1 ? "em" : "del";
        boolean plain = !element && isSafe(core, 0) && isSafe(core, core.length() - 1) && core.indexOf('\n') < 0;
        return plain ? lead + marker + core + marker + trail : lead + "<" + tag + ">" + core + "</" + tag + ">" + trail;
    }

    /** Nested asterisks form one delimiter run and are fine; other punctuation next to a marker, ~ too, may keep it from being emphasis. */
    private static boolean isSafe(String text, int index) {
        return text.charAt(index) == '*' || !MarkdownSyntax.isPunctuation(text, index);
    }

    private String code(String code) {
        String text = code.replace('\n', ' ').replace('\r', ' ');
        if (text.isEmpty()) {
            return "";
        }
        if (inCell && text.indexOf('|') >= 0) {
            // GFM unescapes \| in a cell before code is read, so a backslash before a pipe could not be kept in a code span.
            // Between the tags Markdown still applies (a backslash, an asterisk): the text is escaped like any other.
            return "<code>" + escape(text) + "</code>";
        }
        String ticks = "`".repeat(longestBacktickRun(text) + 1);
        boolean edge = "` ".indexOf(text.charAt(0)) >= 0 || "` ".indexOf(text.charAt(text.length() - 1)) >= 0;
        String pad = edge && !MarkdownSyntax.trim(text, " ").isEmpty() ? " " : "";
        return ticks + pad + text + pad + ticks;
    }

    /** Text with the characters Markdown would take as markup escaped; a line break as a backslash break. */
    private String escape(String text) {
        // A ! at the end could make a following link an image.
        // A lone carriage return ends a line in Markdown too: left as it is, the text after it could start a block.
        String escaped = SPECIAL.matcher(text.replace("\r\n", "\n").replace('\r', '\n')).replaceAll("\\\\$0").replace("\n", "\\\n");

        // Plain text that looks like a link stays text: an escaped character interrupts an autolink.
        escaped = inLink ? escaped : AUTOLINK_TRIGGER.matcher(escaped).replaceAll("\\\\$0");
        return inCell ? escaped.replace("|", "\\|") : escaped;
    }

    private String destination(String target) {
        boolean angle = target.chars().anyMatch(c -> c <= ' ' || "()<>\\".indexOf(c) >= 0);
        String escaped = angle ? target.replace("\\", "\\\\").replace("<", "\\<").replace(">", "\\>").replace("\n", "%0A").replace("\r", "%0D") : target;

        // A character reference in a target would be decoded when read: its & is escaped.
        escaped = ENTITY_LIKE.matcher(escaped).replaceAll("\\\\&");
        escaped = inCell ? escaped.replace("|", "\\|") : escaped;
        return angle ? "<" + escaped + ">" : escaped;
    }
}
