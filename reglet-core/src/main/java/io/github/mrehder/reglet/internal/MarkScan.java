package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Comment;
import io.github.mrehder.reglet.CommentEnd;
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
import io.github.mrehder.reglet.TrackedChange;
import io.github.mrehder.reglet.TrackedChangeEnd;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.ToIntFunction;

/**
 * Collects the comments (ADR-0026) or tracked changes (ADR-0027) of a document: the starts in the body
 * text, which the writers can place, the ids that have an end, and the number of starts elsewhere
 * (header, footer, note), which they report. Internal API.
 */
public final class MarkScan {
    /** The marks of a document. */
    public record MarkInfo<S>(List<S> body, Set<Integer> endedIds, int elsewhere) {}

    private MarkScan() {}

    /** The comments of a document (C# {@code CommentScan}). */
    public static MarkInfo<Comment> comments(PortableDocument document) {
        return collect(document, Comment.class, CommentEnd.class, CommentEnd::id);
    }

    /** The tracked changes of a document (C# {@code RevisionScan}). */
    public static MarkInfo<TrackedChange> revisions(PortableDocument document) {
        return collect(document, TrackedChange.class, TrackedChangeEnd.class, TrackedChangeEnd::id);
    }

    /** Collects the starts and ends of the body, the notes and the bands. */
    public static <S extends Inline, E extends Inline> MarkInfo<S> collect(PortableDocument document, Class<S> start, Class<E> end,
        ToIntFunction<E> endId) {
        Scan<S, E> scan = new Scan<>(start, end, endId);
        for (Section section : document.sections()) {
            scan.blocks(section.blocks(), true);
            for (HeaderFooter band : Bands.of(section)) {
                scan.blocks(band.blocks(), false);
            }
        }
        return new MarkInfo<>(scan.body, scan.ended, scan.elsewhere);
    }

    private static final class Scan<S extends Inline, E extends Inline> {
        final Class<S> start;
        final Class<E> end;
        final ToIntFunction<E> endId;
        final List<S> body = new ArrayList<>();
        final Set<Integer> ended = new HashSet<>();
        int elsewhere;

        Scan(Class<S> start, Class<E> end, ToIntFunction<E> endId) {
            this.start = start;
            this.end = end;
            this.endId = endId;
        }

        void blocks(List<Block> blocks, boolean inBody) {
            for (Block block : blocks) {
                if (block instanceof Paragraph paragraph) {
                    inlines(paragraph.inlines(), inBody);
                } else if (block instanceof Heading heading) {
                    inlines(heading.inlines(), inBody);
                } else if (block instanceof ListBlock list) {
                    for (ListItem item : list.items()) {
                        blocks(item.blocks(), inBody);
                    }
                } else if (block instanceof TableBlock table) {
                    for (TableRow row : table.rows()) {
                        for (TableCell cell : row.cells()) {
                            blocks(cell.blocks(), inBody);
                        }
                    }
                }
            }
        }

        void inlines(List<Inline> inlines, boolean inBody) {
            for (Inline inline : inlines) {
                if (start.isInstance(inline)) {
                    if (inBody) {
                        body.add(start.cast(inline));
                    } else {
                        elsewhere++;
                    }
                } else if (end.isInstance(inline)) {
                    if (inBody) {
                        ended.add(endId.applyAsInt(end.cast(inline)));
                    }
                } else if (inline instanceof Hyperlink hyperlink) {
                    inlines(hyperlink.inlines(), inBody);
                } else if (inline instanceof Footnote note) {
                    // A mark in a note has no place in the parts of the body.
                    blocks(note.blocks(), false);
                }
            }
        }
    }
}
