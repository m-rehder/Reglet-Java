package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Collects the footnotes and endnotes of a document in document order. Internal API. */
public final class NoteScan {
    private NoteScan() {}

    /** All notes of the document (body and bands) in document order. */
    public static List<Footnote> collect(PortableDocument document) {
        return collect(document, true, true);
    }

    /** The notes of the body in document order; notes inside a header or footer are left out (see {@link #text}). */
    public static List<Footnote> collectBody(PortableDocument document) {
        return collect(document, true, false);
    }

    /** The notes of the headers and footers of all sections in document order. */
    public static List<Footnote> collectBands(PortableDocument document) {
        return collect(document, false, true);
    }

    /**
     * The text of a note in one line. A note inside a header or footer cannot be placed as a note by the
     * formats, so the writers write this text at the reference instead and report it.
     */
    public static String text(Footnote note) {
        List<String> lines = new ArrayList<>();
        lines(note.blocks(), lines);
        return String.join(" ", lines);
    }

    private static List<Footnote> collect(PortableDocument document, boolean body, boolean bands) {
        List<Footnote> notes = new ArrayList<>();
        Set<Footnote> visiting = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Section section : document.sections()) {
            if (body) {
                blocks(section.blocks(), notes, visiting);
            }
            if (bands) {
                for (HeaderFooter band : Bands.of(section)) {
                    blocks(band.blocks(), notes, visiting);
                }
            }
        }
        return notes;
    }

    private static void blocks(List<Block> blocks, List<Footnote> notes, Set<Footnote> visiting) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                inlines(paragraph.inlines(), notes, visiting);
            } else if (block instanceof Heading heading) {
                inlines(heading.inlines(), notes, visiting);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    blocks(item.blocks(), notes, visiting);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        blocks(cell.blocks(), notes, visiting);
                    }
                }
            }
        }
    }

    private static void inlines(List<Inline> inlines, List<Footnote> notes, Set<Footnote> visiting) {
        for (Inline inline : inlines) {
            if (inline instanceof Footnote note) {
                notes.add(note);
                // A note inside a note is another note in the parts; its body is collected too.
                if (visiting.add(note)) {
                    blocks(note.blocks(), notes, visiting);
                    visiting.remove(note);
                }
            } else if (inline instanceof Hyperlink hyperlink) {
                inlines(hyperlink.inlines(), notes, visiting);
            }
        }
    }

    /** The plain text of the blocks of a note, one line per paragraph or heading. */
    private static void lines(List<Block> blocks, List<String> lines) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                addLine(HeadingScan.plainText(paragraph.inlines()), lines);
            } else if (block instanceof Heading heading) {
                addLine(HeadingScan.plainText(heading.inlines()), lines);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    lines(item.blocks(), lines);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        lines(cell.blocks(), lines);
                    }
                }
            }
        }
    }

    private static void addLine(String text, List<String> lines) {
        String trimmed = NetText.trim(text);
        if (!trimmed.isEmpty()) {
            lines.add(trimmed);
        }
    }
}
