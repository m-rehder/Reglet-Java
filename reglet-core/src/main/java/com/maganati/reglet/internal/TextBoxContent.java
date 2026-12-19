package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.FormField;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.VerticalFloatAlignment;
import java.util.ArrayList;
import java.util.List;

/** What a reader puts into a text box, which holds paragraphs, headings and form fields only (ADR-0022). Internal API. */
public final class TextBoxContent {
    private TextBoxContent() {}

    /**
     * The text of a box as blocks it can hold.
     *
     * @param blocks the blocks
     * @param simplified whether something was flattened or left out
     */
    public record Flat(List<Block> blocks, boolean simplified) {}

    /**
     * The text of a box as blocks it can hold: a picture stands in a paragraph of its own, and a list, a table or a box
     * inside the box gives its paragraphs.
     */
    public static Flat flatten(List<? extends Block> blocks) {
        List<Block> result = new ArrayList<>();
        boolean simplified = add(blocks, result);
        return new Flat(result, simplified);
    }

    private static boolean add(List<? extends Block> blocks, List<Block> result) {
        boolean changed = false;
        for (Block block : blocks) {
            if (block instanceof Paragraph || block instanceof Heading || block instanceof FormField) {
                result.add(block);
                continue;
            }
            if (block instanceof ImageBlock image) {
                result.add(new Paragraph(List.of(new InlineImage(image))));
                continue;
            }
            if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    add(item.blocks(), result);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        add(cell.blocks(), result);
                    }
                }
            } else if (block instanceof DrawingShape shape && shape.content() != null) {
                add(shape.content(), result);
            } else if (block instanceof PositionedArea area) {
                add(area.items(), result);
            }
            changed = true;
        }
        return changed;
    }

    /** Whether the shape is a line or freeform with a label that stands elsewhere than on the middle of its box. */
    public static boolean hasLabelPlacement(DrawingShape shape) {
        return shape.kind() != ShapeKind.TEXT_BOX && shape.content() != null
            && (shape.labelHorizontalAlignment() != HorizontalFloatAlignment.CENTER || shape.labelVerticalAlignment() != VerticalFloatAlignment.CENTER
                || shape.labelOffsetX().points() != 0 || shape.labelOffsetY().points() != 0);
    }
}
