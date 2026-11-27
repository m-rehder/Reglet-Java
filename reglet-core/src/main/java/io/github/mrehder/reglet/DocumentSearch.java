package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Cancellation;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Searches and replaces text in the document model (phase AH). The model is immutable, so replacing
 * returns a new document; the formatting of the affected runs is kept. Interrupting the thread cancels
 * the search before the next text run.
 */
public final class DocumentSearch {
    private static final long REGEX_TIMEOUT_NANOS = 1_000_000_000L;

    private record Hit(int index, int length) {}

    private DocumentSearch() {}

    /**
     * Finds all occurrences of the query in the document, including headers and footers. A text that is
     * spread over several runs is not found.
     */
    public static List<TextMatch> find(PortableDocument document, TextQuery query) {
        Objects.requireNonNull(document, "document");
        Function<String, List<Hit>> matcher = createMatcher(Objects.requireNonNull(query, "query"));
        List<TextMatch> matches = new ArrayList<>();
        for (int sectionIndex = 0; sectionIndex < document.sections().size(); sectionIndex++) {
            Section section = document.sections().get(sectionIndex);
            for (Block block : blocksOf(section)) {
                for (TextRun run : runsOf(block)) {
                    for (Hit hit : matcher.apply(run.text())) {
                        matches.add(new TextMatch(sectionIndex, block, run, hit.index(), hit.length(),
                            run.text().substring(hit.index(), hit.index() + hit.length())));
                    }
                }
            }
        }
        return matches;
    }

    /**
     * Replaces all occurrences of the query with the replacement and returns the new document; the
     * original is not changed. Headers and footers are replaced as well.
     */
    public static PortableDocument replace(PortableDocument document, TextQuery query, String replacement) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(replacement, "replacement");
        Function<String, List<Hit>> matcher = createMatcher(Objects.requireNonNull(query, "query"));
        List<Section> sections = new ArrayList<>(document.sections().size());
        boolean changed = false;
        for (Section section : document.sections()) {
            Section replaced = replaceSection(section, matcher, replacement);
            changed |= replaced != section;
            sections.add(replaced);
        }
        return changed ? document.withSections(sections) : document;
    }

    /** Internal API: the blocks of a section, nested tables and list items included, then those of the bands. */
    public static List<Block> blocksOf(Section section) {
        List<Block> result = new ArrayList<>();
        for (Block block : section.blocks()) {
            blocksOfBlock(block, result);
        }
        for (HeaderFooter band : Arrays.asList(section.header(), section.footer(), section.firstHeader(), section.firstFooter(),
            section.evenHeader(), section.evenFooter())) {
            if (band != null) {
                for (Block block : band.blocks()) {
                    blocksOfBlock(block, result);
                }
            }
        }
        return result;
    }

    private static void blocksOfBlock(Block block, List<Block> result) {
        result.add(block);
        if (block instanceof TableBlock table) {
            for (TableRow row : table.rows()) {
                for (TableCell cell : row.cells()) {
                    for (Block inner : cell.blocks()) {
                        blocksOfBlock(inner, result);
                    }
                }
            }
        } else if (block instanceof ListBlock list) {
            for (ListItem item : list.items()) {
                for (Block inner : item.blocks()) {
                    blocksOfBlock(inner, result);
                }
            }
        }
    }

    /** Internal API: the text runs of a paragraph or heading, also inside hyperlinks. */
    public static List<TextRun> runsOf(Block block) {
        List<TextRun> result = new ArrayList<>();
        if (block instanceof Paragraph paragraph) {
            runsOf(paragraph.inlines(), result);
        } else if (block instanceof Heading heading) {
            runsOf(heading.inlines(), result);
        }
        return result;
    }

    private static void runsOf(List<Inline> inlines, List<TextRun> result) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                result.add(run);
            } else if (inline instanceof Hyperlink hyperlink) {
                runsOf(hyperlink.inlines(), result);
            }
        }
    }

    private static Section replaceSection(Section section, Function<String, List<Hit>> matcher, String replacement) {
        List<Block> blocks = replaceBlocks(section.blocks(), matcher, replacement);
        HeaderFooter header = replaceBand(section.header(), matcher, replacement);
        HeaderFooter footer = replaceBand(section.footer(), matcher, replacement);
        HeaderFooter firstHeader = replaceBand(section.firstHeader(), matcher, replacement);
        HeaderFooter firstFooter = replaceBand(section.firstFooter(), matcher, replacement);
        HeaderFooter evenHeader = replaceBand(section.evenHeader(), matcher, replacement);
        HeaderFooter evenFooter = replaceBand(section.evenFooter(), matcher, replacement);
        if (blocks == section.blocks() && header == section.header() && footer == section.footer()
            && firstHeader == section.firstHeader() && firstFooter == section.firstFooter()
            && evenHeader == section.evenHeader() && evenFooter == section.evenFooter()) {
            return section;
        }
        return section.withBlocks(blocks).withHeader(header).withFooter(footer).withFirstHeader(firstHeader)
            .withFirstFooter(firstFooter).withEvenHeader(evenHeader).withEvenFooter(evenFooter);
    }

    private static HeaderFooter replaceBand(HeaderFooter band, Function<String, List<Hit>> matcher, String replacement) {
        if (band == null) {
            return null;
        }
        List<Block> blocks = replaceBlocks(band.blocks(), matcher, replacement);
        return blocks == band.blocks() ? band : new HeaderFooter(blocks);
    }

    private static List<Block> replaceBlocks(List<Block> blocks, Function<String, List<Hit>> matcher, String replacement) {
        List<Block> result = new ArrayList<>(blocks.size());
        boolean changed = false;
        for (Block block : blocks) {
            Block replaced = replaceBlock(block, matcher, replacement);
            changed |= replaced != block;
            result.add(replaced);
        }
        return changed ? result : blocks;
    }

    private static Block replaceBlock(Block block, Function<String, List<Hit>> matcher, String replacement) {
        if (block instanceof Paragraph paragraph) {
            List<Inline> inlines = replaceInlines(paragraph.inlines(), matcher, replacement);
            return inlines == paragraph.inlines() ? paragraph
                : new Paragraph(inlines).withStyle(paragraph.style()).withSourceStyleBase(paragraph.sourceStyleBase());
        }
        if (block instanceof Heading heading) {
            List<Inline> inlines = replaceInlines(heading.inlines(), matcher, replacement);
            return inlines == heading.inlines() ? heading : new Heading(heading.level(), inlines).withStyle(heading.style());
        }
        if (block instanceof ListBlock list) {
            List<ListItem> items = new ArrayList<>(list.items().size());
            boolean changed = false;
            for (ListItem item : list.items()) {
                List<Block> blocks = replaceBlocks(item.blocks(), matcher, replacement);
                ListItem replaced = blocks == item.blocks() ? item : new ListItem(blocks);
                changed |= replaced != item;
                items.add(replaced);
            }
            return changed ? new ListBlock(list.numberingName(), items).withNestingLevel(list.nestingLevel()) : list;
        }
        if (block instanceof TableBlock table) {
            List<TableRow> rows = new ArrayList<>(table.rows().size());
            boolean changed = false;
            for (TableRow row : table.rows()) {
                List<TableCell> cells = new ArrayList<>(row.cells().size());
                boolean rowChanged = false;
                for (TableCell cell : row.cells()) {
                    List<Block> blocks = replaceBlocks(cell.blocks(), matcher, replacement);
                    TableCell replaced = blocks == cell.blocks() ? cell : cell.withBlocks(blocks);
                    rowChanged |= replaced != cell;
                    cells.add(replaced);
                }
                TableRow replacedRow = rowChanged ? row.withCells(cells) : row;
                changed |= replacedRow != row;
                rows.add(replacedRow);
            }
            return changed ? table.withRows(rows) : table;
        }
        return block;
    }

    private static List<Inline> replaceInlines(List<Inline> inlines, Function<String, List<Hit>> matcher, String replacement) {
        List<Inline> result = new ArrayList<>(inlines.size());
        boolean changed = false;
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                List<TextRun> replaced = replaceRun(run, matcher, replacement);
                if (replaced.size() == 1 && replaced.get(0) == run) {
                    result.add(run);
                } else {
                    changed = true;
                    result.addAll(replaced);
                }
            } else if (inline instanceof Hyperlink hyperlink) {
                List<Inline> inner = replaceInlines(hyperlink.inlines(), matcher, replacement);
                changed |= inner != hyperlink.inlines();
                result.add(inner == hyperlink.inlines() ? hyperlink : new Hyperlink(hyperlink.target(), inner));
            } else {
                result.add(inline);
            }
        }
        return changed ? result : inlines;
    }

    /** Replaces the text of a run; a run with several matches becomes several runs with the same formatting. */
    private static List<TextRun> replaceRun(TextRun run, Function<String, List<Hit>> matcher, String replacement) {
        List<Hit> matches = matcher.apply(run.text());
        if (matches.isEmpty()) {
            return List.of(run);
        }
        List<TextRun> parts = new ArrayList<>();
        int position = 0;
        for (Hit hit : matches) {
            if (hit.index() > position) {
                parts.add(copy(run, run.text().substring(position, hit.index())));
            }
            parts.add(copy(run, replacement));
            position = hit.index() + hit.length();
        }
        if (position < run.text().length()) {
            parts.add(copy(run, run.text().substring(position)));
        }
        return parts;
    }

    /** Internal API: the run with a changed text; the formatting stays. */
    public static TextRun copy(TextRun run, String text) {
        return copy(run, text, run.underlineStyle(), run.strikethrough(), run.color());
    }

    /** Internal API: the run with a changed text, underline, strikethrough and color (the revision markup of the PDF). */
    public static TextRun copy(TextRun run, String text, TextUnderlineStyle underlineStyle, TextStrikethrough strikethrough, Color color) {
        return run.withTextAndFontFamily(text, run.fontFamily()).withUnderlineStyle(underlineStyle)
            .withStrikethrough(strikethrough).withColor(color);
    }

    /** Finds the occurrences of the query in a text; checks for cancellation before each text. */
    private static Function<String, List<Hit>> createMatcher(TextQuery query) {
        if (query.isRegex()) {
            // shortcut: the limit applies to each run's matching, as in .NET per match step; cancel for a total limit.
            Pattern pattern = Pattern.compile(query.text(), query.matchCase() ? 0 : Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
            return text -> {
                Cancellation.check();
                List<Hit> result = new ArrayList<>();
                Matcher match = pattern.matcher(new DeadlineText(text, System.nanoTime() + REGEX_TIMEOUT_NANOS));
                try {
                    while (match.find()) {
                        result.add(new Hit(match.start(), match.end() - match.start()));
                    }
                } catch (DeadlineText.Expired expired) {
                    throw new DocumentValidationException("The regular expression exceeded its time limit of one second.", expired);
                }
                return result;
            };
        }
        String needle = query.text();
        return text -> {
            Cancellation.check();
            List<Hit> result = new ArrayList<>();
            int index = indexOf(text, needle, 0, query.matchCase());
            while (index >= 0) {
                if (!query.wholeWord() || isWholeWord(text, index, needle.length())) {
                    result.add(new Hit(index, needle.length()));
                }
                index = indexOf(text, needle, index + Math.max(1, needle.length()), query.matchCase());
            }
            return result;
        };
    }

    private static int indexOf(String text, String needle, int from, boolean matchCase) {
        if (matchCase) {
            return text.indexOf(needle, from);
        }
        for (int i = from; i + needle.length() <= text.length(); i++) {
            if (text.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    /** Whether the text at the position is surrounded by word boundaries. */
    private static boolean isWholeWord(String text, int index, int length) {
        if (index > 0 && isWordChar(text.charAt(index - 1))) {
            return false;
        }
        int end = index + length;
        return end >= text.length() || !isWordChar(text.charAt(end));
    }

    private static boolean isWordChar(char value) {
        return Character.isLetterOrDigit(value) || value == '_';
    }

    /** A text that stops a regular expression past its deadline (Java regex has no timeout). */
    private record DeadlineText(String text, long deadline) implements CharSequence {
        static final class Expired extends RuntimeException {
            private static final long serialVersionUID = 1L;

            Expired() {
                super("The regular expression exceeded its time limit.", null, false, false);
            }
        }

        @Override
        public char charAt(int index) {
            if (System.nanoTime() > deadline) {
                throw new Expired();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new DeadlineText(text.substring(start, end), deadline);
        }

        @Override
        public String toString() {
            return text;
        }
    }
}
