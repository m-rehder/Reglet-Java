package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.Footnote;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.ResourceLimits;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TextRun;
import java.util.List;

/**
 * Checks a document against the configured {@link ResourceLimits} (blocks, table cells, text length,
 * nesting depth), including headers and footers. Protects server processes from oversized input. Internal API.
 */
public final class DocumentLimits {
    private int blocks;
    private int cells;
    private final ResourceLimits limits;

    private DocumentLimits(ResourceLimits limits) {
        this.limits = limits;
    }

    public static void enforce(PortableDocument document, ResourceLimits limits) {
        DocumentLimits walk = new DocumentLimits(limits);
        for (Section section : document.sections()) {
            walk.walk(section.blocks(), 0);
            for (HeaderFooter band : Bands.of(section)) {
                walk.walk(band.blocks(), 0);
            }
        }
    }

    private void walk(List<Block> list, int depth) {
        // Checked before descending, so this walk stays as shallow as the limit.
        if (depth > limits.maxNestingDepth()) {
            throw new DocumentValidationException("Tables, lists and notes are nested deeper than " + limits.maxNestingDepth() + " levels.");
        }
        for (Block block : list) {
            blocks++;
            if (blocks > limits.maxBlocks()) {
                throw new DocumentValidationException("The document exceeds the limit of " + limits.maxBlocks() + " blocks.");
            }
            if (block instanceof Paragraph paragraph) {
                checkInlines(paragraph.inlines(), depth);
            } else if (block instanceof Heading heading) {
                checkInlines(heading.inlines(), depth);
            } else if (block instanceof ListBlock listBlock) {
                for (ListItem item : listBlock.items()) {
                    walk(item.blocks(), depth + 1);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        cells++;
                        if (cells > limits.maxTableCells()) {
                            throw new DocumentValidationException("The document exceeds the limit of " + limits.maxTableCells() + " table cells.");
                        }
                        walk(cell.blocks(), depth + 1);
                    }
                }
            }
        }
    }

    private void checkInlines(List<Inline> inlines, int depth) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run && run.text().length() > limits.maxTextLength()) {
                throw new DocumentValidationException("A text run exceeds the limit of " + limits.maxTextLength() + " characters.");
            }
            if (inline instanceof Footnote note) {
                walk(note.blocks(), depth + 1);
            }
        }
    }
}
