package com.maganati.reglet.internal;

import com.maganati.reglet.AlphabeticalIndex;
import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Diagram;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.Equation;
import com.maganati.reglet.FormField;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableOfFigures;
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
            || last instanceof AlphabeticalIndex || last instanceof PositionedArea area && area.wrap() != ImageWrap.NONE) {
            return true;
        }
        if (last instanceof Diagram || last instanceof PositionedArea || last instanceof Equation || last instanceof Chart || last instanceof EmbeddedObject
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
