package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.Field;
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
