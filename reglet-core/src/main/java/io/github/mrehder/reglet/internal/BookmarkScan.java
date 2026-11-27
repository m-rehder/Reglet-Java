package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Bookmark;
import io.github.mrehder.reglet.BookmarkEnd;
import io.github.mrehder.reglet.Footnote;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Hyperlink;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TextRun;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Collects the bookmark ranges of a document: the text between a {@link Bookmark} and its
 * {@link BookmarkEnd} (a {@code REF} field shows it) and the names that have an explicit end. Internal API.
 */
public final class BookmarkScan {
    /**
     * The bookmark ranges and range names of a document.
     *
     * @param rangeNames the names with an explicit end
     * @param texts the text of each range, case-insensitive by name
     */
    public record BookmarkInfo(Set<String> rangeNames, Map<String, String> texts) {}

    private BookmarkScan() {}

    /** Collects the bookmark ranges of the body, the notes and the bands. */
    public static BookmarkInfo collect(PortableDocument document) {
        Set<String> ranges = new HashSet<>();
        Map<String, String> texts = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Map<String, StringBuilder> open = new LinkedHashMap<>();
        for (Section section : document.sections()) {
            blocks(section.blocks(), ranges, texts, open);
            for (HeaderFooter band : Bands.of(section)) {
                blocks(band.blocks(), ranges, texts, open);
            }
        }
        // A start without an end is a zero-width target: it contributes no text.
        return new BookmarkInfo(ranges, texts);
    }

    private static void blocks(List<Block> blocks, Set<String> ranges, Map<String, String> texts, Map<String, StringBuilder> open) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                inlines(paragraph.inlines(), ranges, texts, open);
            } else if (block instanceof Heading heading) {
                inlines(heading.inlines(), ranges, texts, open);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    blocks(item.blocks(), ranges, texts, open);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        blocks(cell.blocks(), ranges, texts, open);
                    }
                }
            }
            // Paragraphs are separated by a space in the text of an open range.
            for (StringBuilder builder : open.values()) {
                if (!builder.isEmpty() && builder.charAt(builder.length() - 1) != ' ') {
                    builder.append(' ');
                }
            }
        }
    }

    private static void inlines(List<Inline> inlines, Set<String> ranges, Map<String, String> texts, Map<String, StringBuilder> open) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                for (StringBuilder builder : open.values()) {
                    builder.append(run.text());
                }
            } else if (inline instanceof Bookmark bookmark) {
                open.put(bookmark.name(), new StringBuilder());
            } else if (inline instanceof BookmarkEnd end) {
                StringBuilder closed = open.remove(end.name());
                if (closed != null) {
                    ranges.add(end.name());
                    texts.put(end.name(), NetText.trim(closed.toString()));
                }
            } else if (inline instanceof Hyperlink hyperlink) {
                inlines(hyperlink.inlines(), ranges, texts, open);
            } else if (inline instanceof Footnote note) {
                // A note is its own text flow: its bookmarks are collected on their own.
                blocks(note.blocks(), ranges, texts, new LinkedHashMap<>());
            }
        }
    }
}
