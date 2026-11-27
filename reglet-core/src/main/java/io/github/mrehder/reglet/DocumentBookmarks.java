package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.BlockTrees;
import io.github.mrehder.reglet.internal.BookmarkScan;
import io.github.mrehder.reglet.internal.Guard;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

/**
 * Edits a document at a bookmark: replaces the content of a bookmark range or inserts blocks after the
 * block that holds the bookmark. The model is immutable, so each call returns a new document. The body,
 * list items and table cells are searched; headers, footers and notes are not. Content taken from
 * another document keeps the styles it names; the styles of the other document are not merged.
 */
public final class DocumentBookmarks {
    private DocumentBookmarks() {}

    /**
     * Replaces what lies between a {@link Bookmark} and its {@link BookmarkEnd} with the content; a bookmark
     * without an end gets the content inserted after it.
     *
     * @throws IllegalStateException the range ends in another paragraph or in a hyperlink
     * @throws IllegalArgumentException no block holds the bookmark
     */
    public static PortableDocument replaceContent(PortableDocument document, String name, Collection<? extends Inline> content) {
        List<Inline> replacement = List.copyOf(content);
        boolean isRange = BookmarkScan.collect(document).rangeNames().contains(name);
        return edit(document, name, blocks -> editList(blocks, (block, inlines) -> {
            int start = indexOfStart(inlines, name);
            if (start < 0) {
                return null;
            }
            int end = -1;
            for (int i = start + 1; i < inlines.size(); i++) {
                if (inlines.get(i) instanceof BookmarkEnd close && close.name().equals(name)) {
                    end = i;
                    break;
                }
            }
            if (end < 0 && isRange) {
                throw new IllegalStateException("The bookmark '" + name + "' ends in another paragraph or in a hyperlink; its content cannot be replaced.");
            }
            List<Inline> result = new ArrayList<>(inlines.subList(0, start + 1));
            result.addAll(replacement);
            result.addAll(end < 0 ? inlines.subList(start + 1, inlines.size()) : inlines.subList(end, inlines.size()));
            return result;
        }));
    }

    /**
     * Inserts the blocks right after the block that holds the bookmark.
     *
     * @throws IllegalArgumentException no block holds the bookmark
     */
    public static PortableDocument insertBlocksAfter(PortableDocument document, String name, Collection<? extends Block> blocks) {
        List<Block> inserted = List.copyOf(blocks);
        return edit(document, name, list -> {
            int index = -1;
            for (int i = 0; i < list.size(); i++) {
                List<Inline> inlines = inlines(list.get(i));
                if (inlines != null && indexOfStart(inlines, name) >= 0) {
                    index = i;
                    break;
                }
            }
            if (index < 0) {
                return list;
            }
            List<Block> result = new ArrayList<>(list.subList(0, index + 1));
            result.addAll(inserted);
            result.addAll(list.subList(index + 1, list.size()));
            return result;
        });
    }

    private static PortableDocument edit(PortableDocument document, String name, UnaryOperator<List<Block>> edit) {
        Objects.requireNonNull(document, "document");
        Guard.notBlank(name, "name");
        boolean changed = false;
        List<Section> sections = new ArrayList<>(document.sections().size());
        for (Section section : document.sections()) {
            List<Block> blocks = mapLists(section.blocks(), edit);
            changed |= blocks != section.blocks();
            sections.add(blocks == section.blocks() ? section : section.withBlocks(blocks));
        }
        if (!changed) {
            throw new IllegalArgumentException("No block holds the bookmark '" + name + "'.");
        }
        return document.withSections(sections);
    }

    /** The paragraphs of a list rewritten by {@code rewrite} (null: not this one). */
    private static List<Block> editList(List<Block> blocks, BiFunction<Block, List<Inline>, List<Inline>> rewrite) {
        List<Block> result = new ArrayList<>(blocks.size());
        boolean changed = false;
        for (Block block : blocks) {
            List<Inline> inlines = inlines(block);
            List<Inline> rewritten = inlines == null ? null : rewrite.apply(block, inlines);
            if (rewritten == null) {
                result.add(block);
                continue;
            }
            changed = true;
            if (block instanceof Paragraph paragraph) {
                result.add(new Paragraph(rewritten).withStyle(paragraph.style()).withSourceStyleBase(paragraph.sourceStyleBase()));
            } else if (block instanceof Heading heading) {
                result.add(new Heading(heading.level(), rewritten).withStyle(heading.style()));
            } else {
                result.add(block);
            }
        }
        return changed ? result : blocks;
    }

    private static List<Inline> inlines(Block block) {
        return block instanceof Paragraph paragraph ? paragraph.inlines() : block instanceof Heading heading ? heading.inlines() : null;
    }

    private static int indexOfStart(List<Inline> inlines, String name) {
        for (int index = 0; index < inlines.size(); index++) {
            if (inlines.get(index) instanceof Bookmark bookmark && bookmark.name().equals(name)) {
                return index;
            }
        }
        return -1;
    }

    /** Applies {@code edit} to this list and to the lists inside list items and table cells. */
    private static List<Block> mapLists(List<Block> blocks, UnaryOperator<List<Block>> edit) {
        List<Block> inner = new ArrayList<>(blocks.size());
        boolean changed = false;
        for (Block block : blocks) {
            Block mapped = BlockTrees.mapInner(block, list -> mapLists(list, edit));
            changed |= mapped != block;
            inner.add(mapped);
        }
        return edit.apply(changed ? inner : blocks);
    }
}
