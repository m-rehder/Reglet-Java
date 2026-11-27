package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import java.util.ArrayList;
import java.util.List;

/** Collects the headings of a document for a table of contents. Internal API. */
public final class HeadingScan {
    /** A heading of the table of contents. */
    public record Entry(int level, String text) {}

    private HeadingScan() {}

    /** The headings (level and plain text) in document order, up to {@code maxLevel}. */
    public static List<Entry> collect(PortableDocument document, int maxLevel) {
        List<Entry> headings = new ArrayList<>();
        for (Section section : document.sections()) {
            blocks(section.blocks(), maxLevel, headings);
        }
        return headings;
    }

    /** The headings of several block groups, up to {@code maxLevel}. */
    public static List<Entry> collect(List<? extends List<Block>> groups, int maxLevel) {
        List<Entry> headings = new ArrayList<>();
        for (List<Block> blocks : groups) {
            blocks(blocks, maxLevel, headings);
        }
        return headings;
    }

    private static void blocks(List<Block> blocks, int maxLevel, List<Entry> headings) {
        for (Block block : blocks) {
            if (block instanceof Heading heading && heading.level().value() <= maxLevel) {
                String text = plainText(heading.inlines());
                if (!text.isEmpty()) {
                    headings.add(new Entry(heading.level().value(), text));
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    blocks(item.blocks(), maxLevel, headings);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        blocks(cell.blocks(), maxLevel, headings);
                    }
                }
            }
        }
    }

    /** Plain text of inline content, trimmed like .NET {@code Trim()}. */
    public static String plainText(List<Inline> inlines) {
        StringBuilder builder = new StringBuilder();
        append(builder, inlines);
        return NetText.trim(builder.toString());
    }

    private static void append(StringBuilder builder, List<Inline> inlines) {
        for (Inline inline : inlines) {
            // shortcut: only the run's own Hidden is seen here, not one from a character style.
            if (inline instanceof TextRun run && !Boolean.TRUE.equals(run.hidden())) {
                builder.append(run.text());
            } else if (inline instanceof Hyperlink hyperlink) {
                append(builder, hyperlink.inlines());
            }
        }
    }
}
