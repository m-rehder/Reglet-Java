package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.AlphabeticalIndex;
import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Chart;
import io.github.mrehder.reglet.ColumnBreak;
import io.github.mrehder.reglet.Diagram;
import io.github.mrehder.reglet.DrawingShape;
import io.github.mrehder.reglet.EmbeddedObject;
import io.github.mrehder.reglet.Equation;
import io.github.mrehder.reglet.FormField;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.ImageBlock;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.PageBreak;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.TableOfContents;
import io.github.mrehder.reglet.TableOfFigures;
import java.util.List;

/**
 * The empty paragraph Word needs where a body, a section or a band does not end with one (after a table,
 * for example). Without it Word adds a paragraph in the default formatting when it opens the file, which
 * can push a full page onto a new one. The DOCX writer writes it as small as Word allows; the PDF sets the
 * same height, so both count the same pages. Internal API.
 */
public final class ClosingParagraph {
    /** The line height of the paragraph in twips ({@code w:line="1" w:lineRule="exact"}). */
    public static final long LINE_TWIPS = 1;
    /** The height of the paragraph in points. */
    public static final double HEIGHT = LINE_TWIPS / 20.0;

    private ClosingParagraph() {}

    /**
     * Whether the last-written element of these blocks is a {@code w:p}. In the header/footer area, breaks,
     * diagrams, equations, charts and embedded objects are not written.
     */
    public static boolean endsWithParagraph(List<Block> blocks, boolean inBand) {
        if (blocks.isEmpty()) {
            return false;
        }
        Block last = blocks.get(blocks.size() - 1);
        if (last instanceof Paragraph || last instanceof Heading || last instanceof ImageBlock || last instanceof DrawingShape
            || last instanceof FormField || last instanceof TableOfContents || last instanceof TableOfFigures
            || last instanceof AlphabeticalIndex) {
            return true;
        }
        if (last instanceof Diagram || last instanceof Equation || last instanceof Chart || last instanceof EmbeddedObject
            || last instanceof PageBreak || last instanceof ColumnBreak) {
            return !inBand;
        }
        if (last instanceof ListBlock list && !list.items().isEmpty()) {
            // An entry without a paragraph gets an empty numbered paragraph at the end.
            List<Block> itemBlocks = list.items().get(list.items().size() - 1).blocks();
            return itemBlocks.stream().noneMatch(block -> block instanceof Paragraph) || endsWithParagraph(itemBlocks, inBand);
        }
        return false;
    }
}
