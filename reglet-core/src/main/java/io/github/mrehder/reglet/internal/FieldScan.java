package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Field;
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
import java.util.ArrayList;
import java.util.List;

/** Collects the general fields ({@link Field}) of a document, in the order of the document (phase Z). Internal API. */
public final class FieldScan {
    private FieldScan() {}

    /** All general fields of the document (body, headers and footers). */
    public static List<Field> collect(PortableDocument document) {
        List<Field> result = new ArrayList<>();
        for (Section section : document.sections()) {
            blocks(section.blocks(), result);
            for (HeaderFooter band : Bands.of(section)) {
                blocks(band.blocks(), result);
            }
        }
        return result;
    }

    private static void blocks(List<Block> blocks, List<Field> result) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                inlines(paragraph.inlines(), result);
            } else if (block instanceof Heading heading) {
                inlines(heading.inlines(), result);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    blocks(item.blocks(), result);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        blocks(cell.blocks(), result);
                    }
                }
            }
        }
    }

    private static void inlines(List<Inline> inlines, List<Field> result) {
        for (Inline inline : inlines) {
            if (inline instanceof Field field) {
                result.add(field);
            } else if (inline instanceof Hyperlink hyperlink) {
                inlines(hyperlink.inlines(), result);
            }
        }
    }
}
