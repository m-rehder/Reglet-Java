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

/** What a reader puts into a text box, which holds paragraphs, headings, form fields, lists and tables (ADR-0022). Internal API. */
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
     * The text of a box as blocks it can hold: a picture stands in a paragraph of its own, and a box inside the box gives
     * its blocks. The same holds inside the items of a list and the cells of a table in the box.
     */
    public static Flat flatten(List<? extends Block> blocks) {
        boolean[] changed = {false};
        List<Block> result = add(blocks, changed);
        return new Flat(result, changed[0]);
    }

    private static List<Block> add(List<? extends Block> blocks, boolean[] changed) {
        List<Block> result = new ArrayList<>();
        for (Block block : blocks) {
            if (block instanceof Paragraph || block instanceof Heading || block instanceof FormField) {
                result.add(block);
                continue;
            }
            if (block instanceof ListBlock list) {
                List<ListItem> items = new ArrayList<>();
                for (ListItem item : list.items()) {
                    items.add(new ListItem(notEmpty(add(item.blocks(), changed))));
                }
                result.add(new ListBlock(list.numberingName(), items).withNestingLevel(list.nestingLevel()));
                continue;
            }
            if (block instanceof TableBlock table) {
                List<TableRow> rows = new ArrayList<>();
                for (TableRow row : table.rows()) {
                    List<TableCell> cells = new ArrayList<>();
                    for (TableCell cell : row.cells()) {
                        cells.add(cell.withBlocks(notEmpty(add(cell.blocks(), changed))));
                    }
                    rows.add(row.withCells(cells));
                }
                result.add(table.withRows(rows));
                continue;
            }
            if (block instanceof ImageBlock image) {
                result.add(new Paragraph(List.of(new InlineImage(image))));
                continue;
            }
            if (block instanceof DrawingShape shape && shape.content() != null) {
                result.addAll(add(shape.content(), changed));
            } else if (block instanceof PositionedArea area) {
                result.addAll(add(area.items(), changed));
            }
            changed[0] = true;
        }
        return result;
    }

    private static List<Block> notEmpty(List<Block> blocks) {
        if (blocks.isEmpty()) {
            blocks.add(new Paragraph(List.<Inline>of()));
        }
        return blocks;
    }

    /** Whether blocks are what a text box holds: paragraphs, headings, form fields, and lists and tables of them. */
    public static boolean holds(List<? extends Block> blocks) {
        for (Block block : blocks) {
            boolean held = switch (block) {
                case Paragraph paragraph -> true;
                case Heading heading -> true;
                case FormField field -> true;
                case ListBlock list -> list.items().stream().allMatch(item -> holds(item.blocks()));
                case TableBlock table -> table.rows().stream().allMatch(row -> row.cells().stream().allMatch(cell -> holds(cell.blocks())));
                default -> false;
            };
            if (!held) {
                return false;
            }
        }
        return true;
    }

    /** Whether the shape is a line or freeform with a label that stands elsewhere than on the middle of its box. */
    public static boolean hasLabelPlacement(DrawingShape shape) {
        return shape.kind() != ShapeKind.TEXT_BOX && shape.content() != null
            && (shape.labelHorizontalAlignment() != HorizontalFloatAlignment.CENTER || shape.labelVerticalAlignment() != VerticalFloatAlignment.CENTER
                || shape.labelOffsetX().points() != 0 || shape.labelOffsetY().points() != 0);
    }
}
