package com.maganati.reglet.pdf;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.RunFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Recovers columns, headings, lists, tables and paragraphs across pages from the text positions (ADR-0033). */
final class PdfStructureRecovery {
    private PdfStructureRecovery() {}

    /** A cell of a line: runs of words close together. */
    record Cell(double x, double end, List<PdfTextSegment> segments) {}

    private static boolean isOneRun(List<PdfTextSegment> ordered, double size) {
        double end = ordered.get(0).endX();
        for (int index = 1; index < ordered.size(); index++) {
            if (ordered.get(index).x() - end > 2 * size) {
                return false;
            }
            end = Math.max(end, ordered.get(index).endX());
        }
        return true;
    }

    static List<PdfReaderLine> buildPageLines(List<PdfTextSegment> text, double pageWidth, List<ReadWarning> warnings) {
        if (text.size() < 20) {
            return PdfDocumentReader.buildLines(text);
        }
        // Work on cells: a full-width line is one cell and crosses any gutter.
        List<PdfReaderLine> together = PdfDocumentReader.buildLines(text);
        List<Cell> cells = new ArrayList<>();
        together.forEach(line -> cells.addAll(cells(line)));
        // Prose, not a table of short cells: formulas and labels may pull the average down, so count the long cells.
        long longCells = cells.stream().filter(cell -> cell.segments().stream().mapToInt(segment -> segment.text().length()).sum() >= 25).count();
        if (cells.size() < 12 || longCells < 10) {
            return together;
        }
        // The gutter is a strip that stays empty in the lines of the columns (a "river" of white space).
        List<PdfReaderLine> textLines = together.stream().filter(line -> !line.segments.isEmpty()).toList();
        Double best = null;
        double bestScore = 0;
        double runStart = -1;
        double runScore = 0;
        double[] sizes = text.stream().mapToDouble(PdfTextSegment::size).sorted().toArray();
        double minimum = Math.max(1, sizes[text.size() / 2]);
        for (double x = pageWidth * 0.3; x <= pageWidth * 0.7 + 1; x += 1) {
            int crossing = 0;
            int bothSides = 0;
            for (PdfReaderLine line : textLines) {
                double at = x;
                if (line.segments.stream().anyMatch(segment -> segment.x() < at && segment.endX() > at)) {
                    crossing++;
                } else {
                    List<PdfTextSegment> leftPart = new ArrayList<>(line.segments.stream().filter(segment -> segment.endX() <= at).toList());
                    leftPart.sort(Comparator.comparingDouble(PdfTextSegment::x));
                    List<PdfTextSegment> rightPart = new ArrayList<>(line.segments.stream().filter(segment -> segment.x() >= at).toList());
                    rightPart.sort(Comparator.comparingDouble(PdfTextSegment::x));
                    // Prose columns: broad text on both sides, each side one run.
                    if (!leftPart.isEmpty() && !rightPart.isEmpty() && leftPart.get(leftPart.size() - 1).endX() - leftPart.get(0).x() >= pageWidth * 0.2
                            && rightPart.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow() - rightPart.get(0).x() >= pageWidth * 0.2
                            && isOneRun(leftPart, line.size) && isOneRun(rightPart, line.size)) {
                        bothSides++;
                    }
                }
            }
            boolean free = bothSides >= 8 && bothSides >= crossing;
            if (free && runStart < 0) {
                runStart = x;
                runScore = 0;
            }
            if (free) {
                runScore += bothSides - crossing;
            }
            if ((!free || x > pageWidth * 0.7) && runStart >= 0) {
                double width = x - runStart;
                // The strip that separates the most column lines wins (not just the widest one).
                if (width >= Math.max(3, minimum * 0.3) && runScore > bestScore) {
                    best = runStart + width / 2;
                    bestScore = runScore;
                }
                runStart = -1;
            }
        }
        if (best == null) {
            return PdfDocumentReader.buildLines(text);
        }
        double gutter = best;
        if (warnings.stream().noneMatch(warning -> warning.message().contains("multi-column"))) {
            warnings.add(new ReadWarning("PDF: multi-column text was read column by column."));
        }
        // Top to bottom: a line that crosses the gutter stays where it is; the lines between are one band, left first.
        List<PdfReaderLine> lines = new ArrayList<>();
        List<PdfTextSegment> band = new ArrayList<>();
        for (PdfReaderLine line : together) {
            if (line.segments.stream().anyMatch(segment -> segment.x() < gutter && segment.endX() > gutter)) {
                flushBand(lines, band, gutter);
                lines.add(line);
            } else {
                band.addAll(line.segments);
            }
        }
        flushBand(lines, band, gutter);
        return lines;
    }

    private static void flushBand(List<PdfReaderLine> lines, List<PdfTextSegment> band, double gutter) {
        lines.addAll(PdfDocumentReader.buildLines(new ArrayList<>(band.stream().filter(segment -> (segment.x() + segment.endX()) / 2 < gutter).toList())));
        lines.addAll(PdfDocumentReader.buildLines(new ArrayList<>(band.stream().filter(segment -> (segment.x() + segment.endX()) / 2 >= gutter).toList())));
        band.clear();
    }

    static List<Cell> cells(PdfReaderLine line) {
        return cells(line, 2);
    }

    static List<Cell> cells(PdfReaderLine line, double gapFactor) {
        List<Cell> cells = new ArrayList<>();
        List<PdfTextSegment> sorted = new ArrayList<>(line.segments);
        sorted.sort(Comparator.comparingDouble(PdfTextSegment::x));
        for (PdfTextSegment segment : sorted) {
            Cell last = cells.isEmpty() ? null : cells.get(cells.size() - 1);
            if (last != null && segment.x() - last.end() <= gapFactor * line.size) {
                last.segments().add(segment);
                cells.set(cells.size() - 1, new Cell(last.x(), Math.max(last.end(), segment.endX()), last.segments()));
            } else {
                List<PdfTextSegment> members = new ArrayList<>();
                members.add(segment);
                cells.add(new Cell(segment.x(), segment.endX(), members));
            }
        }
        return cells;
    }

    /** An open list while a page is read: its x, its block and items so far. */
    private static final class OpenList {
        final double x;
        final ListBlock block;
        final List<ListItem> items = new ArrayList<>();

        OpenList(double x, ListBlock block) {
            this.x = x;
            this.block = block;
        }
    }

    /** The cross-page structure recovery (C# {@code StructureRecovery}). */
    static final class Recovery {
        private static final int MAX_LINES_PER_PAGE = 20_000;
        // .NET's \s and \d are Unicode classes: (?U) makes Java's the same.
        private static final Pattern BULLET = Pattern.compile("(?U)^\\s*([•◦▪‣·●○■–\\-])\\s*(?=\\S)");
        private static final Pattern NUMBER = Pattern.compile("(?U)^\\s*(\\d{1,3}[.)]|[a-z][.)])\\s+(?=\\S)");
        private static final Pattern DIGITS = Pattern.compile("(?U)\\d+");

        private final List<List<PdfReaderLine>> pages;
        private final List<PageSize> sizes;
        private final List<ReadWarning> warnings;
        private final List<NumberingDefinition> numbering;
        private double body = 11;
        private double[] headingSizes = new double[0];
        private int lists;
        private final Map<String, ListKind> kinds = new HashMap<>();
        private boolean openEnd;
        private boolean startsAtMargin;
        private double lastY;

        Recovery(List<List<PdfReaderLine>> pages, List<PageSize> sizes, List<ReadWarning> warnings, List<NumberingDefinition> numbering) {
            this.pages = pages;
            this.sizes = sizes;
            this.warnings = warnings;
            this.numbering = numbering;
        }

        List<Block> run() {
            if (pages.stream().anyMatch(page -> page.size() > MAX_LINES_PER_PAGE)) {
                throw new DocumentValidationException("A PDF page has too many text lines.");
            }
            dropRepeated();
            body = bodySize();
            headingSizes = pages.stream().flatMap(List::stream).filter(line -> line.size >= body * 1.15).mapToDouble(line -> Math.rint(line.size * 2) / 2).distinct().boxed()
                    .sorted(Comparator.reverseOrder()).mapToDouble(Double::doubleValue).toArray();
            double minY = pages.stream().flatMap(List::stream).filter(line -> line.image == null).mapToDouble(line -> line.y).min().orElse(0);
            List<Block> result = new ArrayList<>();
            boolean previousAtBottom = false;
            boolean previousOpen = false;
            for (int index = 0; index < pages.size(); index++) {
                Cancellation.check();
                openEnd = false;
                startsAtMargin = false;
                lastY = Double.MAX_VALUE;
                List<Block> blocks = page(pages.get(index), sizes.get(index));
                if (!blocks.isEmpty() && !result.isEmpty() && previousAtBottom) {
                    // A paragraph, table or list that runs on over the page boundary is one block again.
                    Block merged = merge(result.get(result.size() - 1), blocks.get(0), previousOpen, startsAtMargin);
                    if (merged != null) {
                        result.set(result.size() - 1, merged);
                        blocks.remove(0);
                    }
                }
                result.addAll(blocks);
                if (!blocks.isEmpty() || index == 0) {
                    previousAtBottom = lastY <= minY + 3 * body;
                    previousOpen = openEnd;
                }
            }
            return result;
        }

        private double bodySize() {
            Map<Double, Integer> weights = new LinkedHashMap<>();
            for (List<PdfReaderLine> page : pages) {
                for (PdfReaderLine line : page) {
                    double key = Math.rint(line.size * 2) / 2;
                    weights.merge(key, PdfDocumentReader.textOf(line).length(), Integer::sum);
                }
            }
            if (weights.isEmpty()) {
                return 11;
            }
            Map.Entry<Double, Integer> best = null;
            for (Map.Entry<Double, Integer> entry : weights.entrySet()) {
                if (best == null || entry.getValue() > best.getValue()) {
                    best = entry;
                }
            }
            return best.getKey();
        }

        private static String key(PdfReaderLine line) {
            return DIGITS.matcher(NetText.trim(PdfDocumentReader.textOf(line))).replaceAll("#");
        }

        private static boolean edge(PdfReaderLine line, PageSize size) {
            return line.y < size.height().points() * 0.08 || line.y > size.height().points() * 0.92;
        }

        private void dropRepeated() {
            if (pages.size() < 3) {
                return;
            }
            Map<String, Integer> counts = new HashMap<>();
            for (int i = 0; i < pages.size(); i++) {
                PageSize size = sizes.get(i);
                LinkedHashSet<String> keys = new LinkedHashSet<>();
                for (PdfReaderLine line : pages.get(i)) {
                    if (edge(line, size)) {
                        String key = key(line);
                        if (!key.isEmpty()) {
                            keys.add(key);
                        }
                    }
                }
                keys.forEach(key -> counts.merge(key, 1, Integer::sum));
            }
            boolean dropped = false;
            int minimum = (pages.size() + 1) / 2;
            for (int i = 0; i < pages.size(); i++) {
                PageSize size = sizes.get(i);
                dropped |= pages.get(i).removeIf(line -> edge(line, size) && counts.getOrDefault(key(line), 0) >= minimum);
            }
            if (dropped) {
                warnings.add(new ReadWarning("PDF: repeated header and footer lines were dropped when recovering the structure."));
            }
        }

        /** The state of one page while it is read. */
        private final class PageState {
            final List<Block> blocks = new ArrayList<>();
            List<Inline> paragraph = new ArrayList<>();
            PdfReaderLine previous;
            double pitch;
            double paragraphLeft;
            int paragraphLines;
            final List<OpenList> listStack = new ArrayList<>();
            List<Inline> item;
            double itemTextX;

            void flushParagraph() {
                if (!paragraph.isEmpty()) {
                    blocks.add(new Paragraph(paragraph));
                }
                paragraph = new ArrayList<>();
                previous = null;
                paragraphLines = 0;
                pitch = 0;
            }

            void flushItem() {
                if (item != null && !item.isEmpty() && !listStack.isEmpty()) {
                    listStack.get(listStack.size() - 1).items.add(new ListItem(new Paragraph(item)));
                }
                item = null;
            }

            void flushList() {
                flushItem();
                // Close the stack from the inside: a nested list becomes part of its parent's last item.
                for (int depth = listStack.size() - 1; depth >= 0; depth--) {
                    OpenList open = listStack.get(depth);
                    ListBlock built = new ListBlock(open.block.numberingName(), open.items).withNestingLevel(open.block.nestingLevel());
                    if (depth == 0) {
                        blocks.add(built);
                    } else {
                        appendToLastItem(listStack.get(depth - 1).items, built);
                    }
                }
                listStack.clear();
            }
        }

        private static void appendToLastItem(List<ListItem> parent, ListBlock built) {
            ListItem last = !parent.isEmpty() ? parent.get(parent.size() - 1) : new ListItem(new Paragraph(new TextRun("")));
            if (!parent.isEmpty()) {
                parent.remove(parent.size() - 1);
            }
            List<Block> blocks = new ArrayList<>(last.blocks());
            blocks.add(built);
            parent.add(new ListItem(blocks));
        }

        private static double minX(PdfReaderLine line) {
            return line.segments.isEmpty() ? 0 : line.segments.stream().mapToDouble(PdfTextSegment::x).min().orElseThrow();
        }

        private static double maxEndX(PdfReaderLine line, double fallback) {
            return line.segments.isEmpty() ? fallback : line.segments.stream().mapToDouble(PdfTextSegment::endX).max().orElseThrow();
        }

        private static boolean endsSentence(String text) {
            return !text.isEmpty() && ".!?:;".indexOf(text.charAt(text.length() - 1)) >= 0;
        }

        private static String trimEnd(String text) {
            int end = text.length();
            while (end > 0 && com.maganati.reglet.internal.NetChar.isWhiteSpace(text.charAt(end - 1))) {
                end--;
            }
            return text.substring(0, end);
        }

        private static String trimStart(String text) {
            int start = 0;
            while (start < text.length() && com.maganati.reglet.internal.NetChar.isWhiteSpace(text.charAt(start))) {
                start++;
            }
            return text.substring(start);
        }

        private List<Block> page(List<PdfReaderLine> lines, PageSize size) {
            PageState state = new PageState();
            if (lines.isEmpty()) {
                return state.blocks;
            }
            List<PdfReaderLine> textLines = lines.stream().filter(line -> line.image == null).toList();
            if (textLines.isEmpty()) {
                List<Block> images = new ArrayList<>();
                lines.forEach(line -> images.add(line.image));
                return images;
            }
            double right = textLines.stream().mapToDouble(line -> maxEndX(line, 0)).max().orElseThrow();
            double left = textLines.stream().mapToDouble(Recovery::minX).min().orElseThrow();
            startsAtMargin = textLines.get(0).segments.isEmpty() || minX(textLines.get(0)) - left <= textLines.get(0).size * 0.5;
            for (int index = 0; index < lines.size(); index++) {
                PdfReaderLine line = lines.get(index);
                if (line.image != null) {
                    state.flushParagraph();
                    state.flushList();
                    state.blocks.add(line.image);
                    continue;
                }
                String text = PdfDocumentReader.textOf(line);
                if (NetText.trim(text).isEmpty()) {
                    continue;
                }
                double x0 = minX(line);
                // Table: consecutive lines whose cells start at the same x positions.
                List<Cell> cells = cells(line);
                if (cells.size() >= 2) {
                    int end = index + 1;
                    while (end < lines.size() && aligned(cells, cells(lines.get(end)), line.size)) {
                        end++;
                    }
                    if (end - index >= 2) {
                        state.flushParagraph();
                        state.flushList();
                        TableBlock table = table(lines.subList(index, end));
                        if (isColumns(table)) {
                            // Rows of prose in aligned cells are columns of text: read one column after the other.
                            for (int column = 0; column < table.rows().get(0).cells().size(); column++) {
                                List<Inline> joined = new ArrayList<>();
                                for (TableRow row : table.rows()) {
                                    List<Inline> next = new ArrayList<>();
                                    for (Block block : row.cells().get(column).blocks()) {
                                        if (block instanceof Paragraph paragraph) {
                                            next.addAll(paragraph.inlines());
                                        }
                                    }
                                    joinInlines(joined, next);
                                }
                                state.blocks.add(new Paragraph(joined));
                            }
                            if (warnings.stream().noneMatch(warning -> warning.message().contains("multi-column"))) {
                                warnings.add(new ReadWarning("PDF: multi-column text was read column by column; paragraph breaks inside a column are not recovered."));
                            }
                        } else {
                            state.blocks.add(table);
                        }
                        index = end - 1;
                        continue;
                    }
                }
                // Heading.
                if (isHeading(line, text, right - left, !state.listStack.isEmpty())) {
                    state.flushParagraph();
                    state.flushList();
                    state.blocks.add(new Heading(levelOf(line), trimmed(line.runs)));
                    continue;
                }
                // List item.
                Matcher marker = BULLET.matcher(text);
                boolean found = marker.find();
                ListKind kind = ListKind.BULLET;
                String trimmedStart = trimStart(text);
                char second = trimmedStart.length() > 1 ? trimmedStart.charAt(1) : '\0';
                if (!found || ((NetText.trim(marker.group()).equals("-") || NetText.trim(marker.group()).equals("–")) && second != ' ')) {
                    marker = NUMBER.matcher(text);
                    found = marker.find();
                    kind = ListKind.NUMBER;
                }
                if (found && x0 - left < size.width().points() * 0.5) {
                    state.flushParagraph();
                    state.flushItem();
                    if (!state.listStack.isEmpty() && Math.abs(x0 - state.listStack.get(state.listStack.size() - 1).x) <= line.size * 0.5
                            && kinds.get(state.listStack.get(state.listStack.size() - 1).block.numberingName()) != kind) {
                        state.flushList();
                    }
                    while (!state.listStack.isEmpty() && x0 < state.listStack.get(state.listStack.size() - 1).x - line.size * 0.5) {
                        closeDeepest(state.listStack, state.blocks);
                    }
                    if (state.listStack.isEmpty() || x0 > state.listStack.get(state.listStack.size() - 1).x + line.size * 0.5) {
                        if (state.listStack.size() >= ListBlock.MAX_NESTING_LEVEL) {
                            closeDeepest(state.listStack, state.blocks);
                        }
                        String listName = "pdf-list" + (++lists);
                        kinds.put(listName, kind);
                        List<NumberingLevel> levels = new ArrayList<>();
                        for (int level = 0; level < NumberingDefinition.MAX_LEVELS; level++) {
                            levels.add(new NumberingLevel().withKind(kind));
                        }
                        numbering.add(new NumberingDefinition(listName, levels));
                        state.listStack.add(new OpenList(x0,
                                new ListBlock(listName, List.of(new ListItem(new Paragraph(new TextRun(""))))).withNestingLevel(state.listStack.size() + 1)));
                    }
                    state.item = stripMarker(line.runs, marker.group().length());
                    state.itemTextX = line.segments.size() > 1 ? line.segments.get(1).x() : x0 + line.size;
                    state.previous = line;
                    continue;
                }
                if (state.item != null) {
                    // Continuation of a list item at the hanging indent; anything else ends the list.
                    if (state.previous != null && state.previous.y - line.y <= 1.6 * line.size && x0 >= state.itemTextX - line.size * 0.5) {
                        appendLine(state.item, state.previous, line);
                        state.previous = line;
                        continue;
                    }
                    state.flushList();
                    state.previous = null;
                }
                // Paragraph.
                if (state.previous != null) {
                    PdfReaderLine last = state.previous;
                    double delta = last.y - line.y;
                    double lastRight = maxEndX(last, right);
                    String lastText = trimEnd(PdfDocumentReader.textOf(last));
                    boolean shortEnd = lastRight < right - 4 * last.size && endsSentence(lastText);
                    boolean breaks = Math.abs(last.size - line.size) > 0.75 || delta < 0 || delta > 1.6 * Math.max(last.size, line.size)
                            || (state.paragraphLines >= 2 && state.pitch > 0 && delta > state.pitch * 1.3) || shortEnd || state.paragraphLeft - x0 > line.size * 0.5;
                    if (breaks) {
                        state.flushParagraph();
                    }
                }
                if (state.previous == null) {
                    state.paragraphLeft = x0;
                } else if (state.paragraphLines == 1) {
                    state.pitch = state.previous.y - line.y;
                }
                // An indented first line starts a paragraph that continues at the margin.
                if (state.previous != null && x0 - state.paragraphLeft > line.size * 0.5 && state.paragraphLines >= 1) {
                    state.flushParagraph();
                    state.paragraphLeft = x0;
                }
                appendLine(state.paragraph, state.previous, line);
                state.paragraphLines++;
                state.previous = line;
            }
            if (!state.paragraph.isEmpty() && state.previous != null) {
                PdfReaderLine finalLine = state.previous;
                double finalRight = maxEndX(finalLine, right);
                String finalText = trimEnd(PdfDocumentReader.textOf(finalLine));
                openEnd = !(finalRight < right - 4 * finalLine.size && endsSentence(finalText));
            }
            lastY = textLines.stream().mapToDouble(line -> line.y).min().orElseThrow();
            state.flushParagraph();
            state.flushList();
            return state.blocks;
        }

        private static boolean isColumns(TableBlock table) {
            if (table.rows().size() < 3) {
                return false;
            }
            double total = 0;
            int count = 0;
            for (TableRow row : table.rows()) {
                for (TableCell cell : row.cells()) {
                    int length = 0;
                    for (Block block : cell.blocks()) {
                        if (block instanceof Paragraph paragraph) {
                            for (Inline inline : paragraph.inlines()) {
                                if (inline instanceof TextRun run) {
                                    length += run.text().length();
                                }
                            }
                        }
                    }
                    total += length;
                    count++;
                }
            }
            if (count == 0) {
                throw new java.util.NoSuchElementException("Sequence contains no elements");
            }
            return total / count >= 25;
        }

        private static String firstRunText(List<Inline> inlines, boolean last) {
            String text = null;
            for (Inline inline : inlines) {
                if (inline instanceof TextRun run) {
                    text = run.text();
                    if (!last) {
                        break;
                    }
                }
            }
            return text != null ? text : "";
        }

        private static void joinInlines(List<Inline> target, List<Inline> next) {
            if (!target.isEmpty() && !next.isEmpty()) {
                String tail = firstRunText(target, true);
                String head = firstRunText(next, false);
                if (tail.endsWith("-") && !head.isEmpty() && Character.isLetterOrDigit(head.charAt(0))) {
                    PdfDocumentReader.removeTrailingHyphen(target);
                } else if (!tail.endsWith(" ") && !head.startsWith(" ")) {
                    target.add(new TextRun(" "));
                }
            }
            target.addAll(next);
        }

        private Block merge(Block before, Block after, boolean open, boolean startsAtMarginNow) {
            if (before instanceof Paragraph a && after instanceof Paragraph b && open && startsAtMarginNow) {
                List<Inline> inlines = new ArrayList<>(a.inlines());
                String tail = firstRunText(inlines, true);
                String head = firstRunText(b.inlines(), false);
                if (tail.endsWith("-") && !head.isEmpty() && Character.isLetterOrDigit(head.charAt(0))) {
                    PdfDocumentReader.removeTrailingHyphen(inlines);
                } else if (!tail.endsWith(" ") && !head.startsWith(" ")) {
                    inlines.add(new TextRun(" "));
                }
                inlines.addAll(b.inlines());
                return new Paragraph(inlines).withStyle(a.style());
            }
            if (before instanceof TableBlock a && after instanceof TableBlock b && a.rows().get(a.rows().size() - 1).cells().size() == b.rows().get(0).cells().size()) {
                List<TableRow> rows = new ArrayList<>(a.rows());
                rows.addAll(b.rows());
                return new TableBlock(rows).withBorder(a.border());
            }
            if (before instanceof ListBlock a && after instanceof ListBlock b && a.nestingLevel() == b.nestingLevel()
                    && kinds.getOrDefault(a.numberingName(), ListKind.BULLET) == kinds.getOrDefault(b.numberingName(), ListKind.BULLET)) {
                List<ListItem> items = new ArrayList<>(a.items());
                items.addAll(b.items());
                return new ListBlock(a.numberingName(), items).withNestingLevel(a.nestingLevel());
            }
            return null;
        }

        private static void closeDeepest(List<OpenList> stack, List<Block> blocks) {
            OpenList open = stack.remove(stack.size() - 1);
            ListBlock built = new ListBlock(open.block.numberingName(), open.items).withNestingLevel(open.block.nestingLevel());
            if (stack.isEmpty()) {
                blocks.add(built);
                return;
            }
            appendToLastItem(stack.get(stack.size() - 1).items, built);
        }

        private static List<Inline> stripMarker(List<TextRun> runs, int length) {
            List<Inline> result = new ArrayList<>();
            int remaining = length;
            for (TextRun run : runs) {
                if (remaining <= 0) {
                    result.add(run);
                } else if (run.text().length() > remaining) {
                    result.add(RunFormat.of(run).toRun(run.text().substring(remaining), run.characterStyleName()));
                    remaining = 0;
                } else {
                    remaining -= run.text().length();
                }
            }
            return result;
        }

        private static List<Inline> trimmed(List<TextRun> runs) {
            List<Inline> result = new ArrayList<>(runs);
            if (!result.isEmpty() && result.get(0) instanceof TextRun first && first.text().startsWith(" ")) {
                result.set(0, RunFormat.of(first).toRun(trimStart(first.text()), first.characterStyleName()));
            }
            return result;
        }

        private static void appendLine(List<Inline> target, PdfReaderLine previous, PdfReaderLine line) {
            if (previous != null && !target.isEmpty()) {
                String previousText = PdfDocumentReader.textOf(previous);
                String nextText = PdfDocumentReader.textOf(line);
                if (previousText.endsWith("-") && !nextText.isEmpty() && Character.isLetterOrDigit(nextText.charAt(0))) {
                    PdfDocumentReader.removeTrailingHyphen(target);
                } else if (!previousText.endsWith(" ") && !nextText.startsWith(" ")) {
                    target.add(new TextRun(" "));
                }
            }
            target.addAll(line.runs);
        }

        private boolean isHeading(PdfReaderLine line, String text, double width, boolean inList) {
            String trimmedText = NetText.trim(text);
            if (trimmedText.isEmpty() || trimmedText.length() > 120 || ".,;".indexOf(trimmedText.charAt(trimmedText.length() - 1)) >= 0 || inList) {
                return false;
            }
            double lineWidth = line.segments.isEmpty() ? 0 : maxEndX(line, 0) - minX(line);
            if (line.size >= body * 1.15) {
                return lineWidth < width * 0.9;
            }
            return line.size >= body * 0.95 && line.segments.stream().allMatch(PdfTextSegment::bold) && lineWidth < width * 0.6 && trimmedText.split(" ", -1).length <= 12;
        }

        private HeadingLevel levelOf(PdfReaderLine line) {
            if (line.size < body * 1.15) {
                return HeadingLevel.LEVEL4;
            }
            double key = Math.rint(line.size * 2) / 2;
            int rank = -1;
            for (int i = 0; i < headingSizes.length; i++) {
                if (headingSizes[i] == key) {
                    rank = i;
                    break;
                }
            }
            return HeadingLevel.of(Math.clamp(rank + 1, 1, 3));
        }

        private static boolean aligned(List<Cell> a, List<Cell> b, double size) {
            if (a.size() != b.size() || b.size() < 2) {
                return false;
            }
            for (int i = 0; i < a.size(); i++) {
                if (Math.abs(a.get(i).x() - b.get(i).x()) > size * 0.5) {
                    return false;
                }
            }
            return true;
        }

        private static List<Inline> cellInlines(List<PdfTextSegment> segments) {
            List<Inline> inlines = new ArrayList<>();
            for (int index = 0; index < segments.size(); index++) {
                if (index > 0 && PdfDocumentReader.needsSpace(segments.get(index - 1), segments.get(index))) {
                    inlines.add(new TextRun(" "));
                }
                inlines.add(new TextRun(segments.get(index).text()).withBold(segments.get(index).bold()).withItalic(segments.get(index).italic()));
            }
            return inlines;
        }

        private static TableBlock table(List<PdfReaderLine> rows) {
            List<TableRow> tableRows = new ArrayList<>();
            for (PdfReaderLine line : rows) {
                List<TableCell> cells = new ArrayList<>();
                for (Cell cell : cells(line)) {
                    cells.add(new TableCell(new Paragraph(cellInlines(cell.segments()))));
                }
                tableRows.add(new TableRow(cells));
            }
            return new TableBlock(tableRows).withBorder(new ParagraphBorder());
        }
    }
}
