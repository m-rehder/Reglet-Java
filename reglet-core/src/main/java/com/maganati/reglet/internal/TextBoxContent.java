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

    /** The height in points the content of a box needs at this width, for a box that grows with it. */
    // shortcut: estimated (half an em a character, 1.2 em a line); measure it when text in such boxes is cut off.
    public static double estimateHeight(List<? extends Block> content, double width, Length fontSize) {
        double height = 0;
        for (Block block : content) {
            List<Inline> inlines = block instanceof Paragraph paragraph ? paragraph.inlines() : block instanceof Heading heading ? heading.inlines() : List.of();
            ParagraphStyle style = block instanceof Paragraph paragraph ? paragraph.style() : block instanceof Heading heading ? heading.style() : ParagraphStyle.DEFAULT;
            double size = (style.fontSize() != null ? style.fontSize() : fontSize).points();
            double line = size;
            double text = 0;
            double pictures = 0;
            for (Inline inline : inlines) {
                if (inline instanceof TextRun run) {
                    double points = run.fontSize() != null ? run.fontSize().points() : size;
                    line = Math.max(line, points);
                    text += run.text().length() * points / 2;
                } else if (inline instanceof InlineImage picture && picture.image().height() != null) {
                    pictures += picture.image().height().points();
                }
            }
            height += Math.ceil(Math.max(1, text / Math.max(1, width))) * 1.2 * line + pictures
                + (style.spaceBefore() != null ? style.spaceBefore().points() : 0) + (style.spaceAfter() != null ? style.spaceAfter().points() : 0);
        }
        return height;
    }

    /** Whether the shape is a line or freeform with a label that stands elsewhere than on the middle of its box. */
    public static boolean hasLabelPlacement(DrawingShape shape) {
        return shape.kind() != ShapeKind.TEXT_BOX && shape.content() != null
            && (shape.labelHorizontalAlignment() != HorizontalFloatAlignment.CENTER || shape.labelVerticalAlignment() != VerticalFloatAlignment.CENTER
                || shape.labelOffsetX().points() != 0 || shape.labelOffsetY().points() != 0);
    }
}
