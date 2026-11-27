package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.ParagraphStyle;
import io.github.mrehder.reglet.Typography;
import java.util.List;

/**
 * Shared rule of all writers for the spacing after a paragraph (see
 * {@link Typography#PARAGRAPH_SPACE_AFTER}). The writers carry a {@code ParagraphSpacing} state through
 * the blocks. Internal API.
 */
public final class ParagraphSpacing {
    private int listDepth;
    private int compactDepth;
    private Paragraph listEnd;

    /** Restores the previous state on leaving (try-with-resources). */
    @FunctionalInterface
    public interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** Whether a paragraph without an explicit space after is written compact (0) instead of with the default spacing. */
    public boolean isCompact(Paragraph paragraph) {
        return compactDepth > 0 || (listDepth > 0 && paragraph != listEnd);
    }

    /** Effective spacing after the paragraph in points. */
    public double spaceAfter(Paragraph paragraph) {
        return spaceAfter(paragraph.style(), isCompact(paragraph));
    }

    /** Effective spacing after a paragraph style in points. */
    public static double spaceAfter(ParagraphStyle style, boolean compact) {
        return style.spaceAfter() != null ? style.spaceAfter().points() : compact ? 0 : Typography.PARAGRAPH_SPACE_AFTER.points();
    }

    /** Enters a list; the outermost list determines its last paragraph. */
    public Scope enterList(ListBlock list) {
        Paragraph previous = listEnd;
        if (listDepth == 0) {
            listEnd = lastParagraph(list);
        }
        listDepth++;
        return () -> {
            listDepth--;
            listEnd = previous;
        };
    }

    /** Enters a table cell or a header/footer (always compact). */
    public Scope enterCompact() {
        compactDepth++;
        return () -> compactDepth--;
    }

    /** The paragraph that ends a list, or null (e.g. it ends with a table). */
    private static Paragraph lastParagraph(ListBlock list) {
        if (list.items().isEmpty()) {
            return null;
        }
        List<Block> blocks = list.items().get(list.items().size() - 1).blocks();
        if (blocks.isEmpty()) {
            return null;
        }
        Block last = blocks.get(blocks.size() - 1);
        return last instanceof Paragraph paragraph ? paragraph : last instanceof ListBlock nested ? lastParagraph(nested) : null;
    }
}
