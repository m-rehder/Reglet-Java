package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.BlockTrees;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Accepts and rejects tracked changes (ADR-0027). The model is immutable, so every call returns a new
 * document; the markers of the changes touched are gone, the content they marked is kept or removed.
 * Only the text of the body is changed. A paragraph left empty by a deletion across paragraphs is not
 * merged with its neighbour.
 */
public final class DocumentRevisions {
    private DocumentRevisions() {}

    /** Accepts every tracked change: insertions stay, deleted text is removed. */
    public static PortableDocument acceptAll(PortableDocument document) {
        return apply(document, true, null, null);
    }

    /** Rejects every tracked change: insertions are removed, deleted text stays. */
    public static PortableDocument rejectAll(PortableDocument document) {
        return apply(document, false, null, null);
    }

    /** Accepts the tracked change with this id; the document is returned unchanged if there is none. */
    public static PortableDocument accept(PortableDocument document, int id) {
        return apply(document, true, Set.of(id), null);
    }

    /** Rejects the tracked change with this id; the document is returned unchanged if there is none. */
    public static PortableDocument reject(PortableDocument document, int id) {
        return apply(document, false, Set.of(id), null);
    }

    /**
     * Internal API: marks every tracked change in the text of the body: {@code restyle} gets each run inside
     * a change together with the innermost change that covers it; the markers are removed (the markup mode
     * of the PDF).
     */
    public static PortableDocument markup(PortableDocument document, BiFunction<TextRun, TrackedChange, TextRun> restyle) {
        return apply(document, true, null, restyle);
    }

    private static PortableDocument apply(PortableDocument document, boolean accept, Set<Integer> ids,
        BiFunction<TextRun, TrackedChange, TextRun> restyle) {
        Objects.requireNonNull(document, "document");
        Walker walker = new Walker(accept, ids, restyle);
        List<Section> sections = new ArrayList<>(document.sections().size());
        boolean changed = false;
        for (Section section : document.sections()) {
            List<Block> blocks = walker.blocks(section.blocks());
            changed |= blocks != section.blocks();
            sections.add(blocks == section.blocks() ? section : section.withBlocks(blocks));
        }
        return changed ? document.withSections(sections) : document;
    }

    /** Walks the body in document order; a range can start in one paragraph and end in another. */
    private static final class Walker {
        private final boolean accept;
        private final Set<Integer> ids;
        private final BiFunction<TextRun, TrackedChange, TextRun> restyle;
        // Markup mode: the open changes, innermost last.
        private final List<TrackedChange> marking = new ArrayList<>();
        // Open ranges of selected changes whose content is removed / stays.
        private final Set<Integer> removing = new HashSet<>();
        private final Set<Integer> keeping = new HashSet<>();
        // Markers inside removed content: their counterpart is dropped too.
        private final Set<Integer> droppedChanges = new HashSet<>();
        private final Set<Integer> droppedComments = new HashSet<>();

        Walker(boolean accept, Set<Integer> ids, BiFunction<TextRun, TrackedChange, TextRun> restyle) {
            this.accept = accept;
            this.ids = ids;
            this.restyle = restyle;
        }

        List<Block> blocks(List<Block> blocks) {
            List<Block> result = new ArrayList<>(blocks.size());
            boolean changed = false;
            for (Block block : blocks) {
                Block mapped = block(block);
                changed |= mapped != block;
                result.add(mapped);
            }
            return changed ? result : blocks;
        }

        private Block block(Block block) {
            if (block instanceof Paragraph paragraph) {
                List<Inline> inlines = inlines(paragraph.inlines());
                return inlines == paragraph.inlines() ? paragraph
                    : new Paragraph(inlines).withStyle(paragraph.style()).withSourceStyleBase(paragraph.sourceStyleBase());
            }
            if (block instanceof Heading heading) {
                List<Inline> inlines = inlines(heading.inlines());
                return inlines == heading.inlines() ? heading : new Heading(heading.level(), inlines).withStyle(heading.style());
            }
            return BlockTrees.mapInner(block, this::blocks);
        }

        private List<Inline> inlines(List<Inline> inlines) {
            List<Inline> result = new ArrayList<>(inlines.size());
            boolean changed = false;
            for (Inline inline : inlines) {
                if (restyle != null && inline instanceof TrackedChange start) {
                    marking.add(start);
                    changed = true;
                } else if (restyle != null && inline instanceof TrackedChangeEnd end) {
                    changed = true;
                    marking.removeIf(open -> open.id() == end.id());
                } else if (restyle != null && inline instanceof TextRun run && !marking.isEmpty()) {
                    result.add(restyle.apply(run, marking.get(marking.size() - 1)));
                    changed = true;
                } else if (inline instanceof TrackedChange start && (ids == null || ids.contains(start.id()))) {
                    // Whether the content goes depends on the kind: accepting a deletion or rejecting an insertion removes it.
                    ((start.kind() == TrackedChangeKind.DELETION) == accept ? removing : keeping).add(start.id());
                    changed = true;
                } else if (inline instanceof TrackedChangeEnd end && (removing.remove(end.id()) || keeping.remove(end.id()))) {
                    changed = true;
                } else if (inline instanceof TrackedChange start && !removing.isEmpty()) {
                    droppedChanges.add(start.id());
                    changed = true;
                } else if (inline instanceof TrackedChangeEnd end && droppedChanges.remove(end.id())) {
                    changed = true;
                } else if (inline instanceof Comment comment && !removing.isEmpty()) {
                    droppedComments.add(comment.id());
                    changed = true;
                } else if (inline instanceof CommentEnd end && droppedComments.remove(end.id())) {
                    changed = true;
                } else if (inline instanceof Hyperlink hyperlink && removing.isEmpty()) {
                    List<Inline> inner = inlines(hyperlink.inlines());
                    changed |= inner != hyperlink.inlines();
                    result.add(inner == hyperlink.inlines() ? hyperlink : new Hyperlink(hyperlink.target(), inner));
                } else if (!removing.isEmpty()) {
                    changed = true;
                } else {
                    result.add(inline);
                }
            }
            return changed ? result : inlines;
        }
    }
}
