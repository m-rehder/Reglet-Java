package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import java.util.ArrayList;
import java.util.List;

/**
 * The indents of a list level that every writer uses: the level's own ({@link NumberingLevel#leftIndent()},
 * {@link NumberingLevel#firstLineIndent()}) or the defaults, 0.5 inch per level with the marker hanging 0.25 inch (Word:
 * {@code w:ind w:left="720" w:hanging="360"} for the first level). Internal API.
 */
public final class ListIndents {
    /** The default text indent per level, in points. */
    public static final double PER_LEVEL = 36;

    /** The default hanging of the marker, in points. */
    public static final double HANGING = 18;

    private final NumberingLookup lookup;
    private final boolean whole;

    private ListIndents(NumberingLookup lookup, boolean whole) {
        this.lookup = lookup;
        this.whole = whole;
    }

    /** Where the text of the level (0 to 8) starts, in points from the left of the text area. */
    public static double left(NumberingLevel level, int index) {
        return level != null && level.leftIndent() != null ? level.leftIndent().points() : (index + 1) * PER_LEVEL;
    }

    /** Where the level's first line (and its marker) starts, in points relative to {@link #left}. */
    public static double firstLine(NumberingLevel level) {
        return level != null && level.firstLineIndent() != null ? level.firstLineIndent().points() : -HANGING;
    }

    /**
     * Whether a level's read indents (points; null = not stated) are both the defaults, so a reader leaves them null: our
     * writers always state them.
     */
    public static boolean areDefault(Double left, Double firstLine, int index) {
        return left != null && firstLine != null && Math.abs(left - (index + 1) * PER_LEVEL) < 0.01 && Math.abs(firstLine + HANGING) < 0.01;
    }

    /** The text indent of an item's paragraph at the level: the level's and the paragraph's own on top of it. */
    public static double itemLeft(NumberingLevel level, int index, ParagraphStyle style) {
        return left(level, index) + (style.leftIndent() != null ? style.leftIndent().points() : 0);
    }

    /** The first-line indent of an item's numbered paragraph: the paragraph's own, else the level's. */
    public static double itemFirstLine(NumberingLevel level, ParagraphStyle style) {
        return style.firstLineIndent() != null ? style.firstLineIndent().points() : firstLine(level);
    }

    /**
     * The document with the indents of its list paragraphs stated whole, for a format whose paragraph indent replaces the
     * list level's instead of adding to it (ODT): a paragraph of an item that has a left or first-line indent of its own
     * gets {@link #itemLeft} and (the numbered one) {@link #itemFirstLine}. Lists in the body, headers, footers, list
     * items and table cells; without such a paragraph the document is returned itself.
     */
    public static PortableDocument whole(PortableDocument document) {
        return new ListIndents(new NumberingLookup(document.numbering()), true).restate(document);
    }

    /**
     * The reverse of {@link #whole}, for a reader of such a format: a list paragraph's left indent becomes what it adds to
     * its level's (none when that is nothing), a numbered one's first-line indent stays only where it differs from the
     * level's.
     */
    public static PortableDocument relative(PortableDocument document) {
        return new ListIndents(new NumberingLookup(document.numbering()), false).restate(document);
    }

    private PortableDocument restate(PortableDocument document) {
        List<Section> sections = new ArrayList<>(document.sections().size());
        boolean changed = false;
        for (Section section : document.sections()) {
            Section result = section;
            List<Block> blocks = blocks(section.blocks(), 0);
            if (blocks != section.blocks()) {
                result = result.withBlocks(blocks);
            }
            HeaderFooter band = band(section.header());
            result = band == section.header() ? result : result.withHeader(band);
            band = band(section.footer());
            result = band == section.footer() ? result : result.withFooter(band);
            band = band(section.firstHeader());
            result = band == section.firstHeader() ? result : result.withFirstHeader(band);
            band = band(section.firstFooter());
            result = band == section.firstFooter() ? result : result.withFirstFooter(band);
            band = band(section.evenHeader());
            result = band == section.evenHeader() ? result : result.withEvenHeader(band);
            band = band(section.evenFooter());
            result = band == section.evenFooter() ? result : result.withEvenFooter(band);
            changed |= result != section;
            sections.add(result);
        }
        return changed ? document.withSections(sections) : document;
    }

    private HeaderFooter band(HeaderFooter band) {
        if (band == null) {
            return null;
        }
        List<Block> blocks = blocks(band.blocks(), 0);
        return blocks == band.blocks() ? band : new HeaderFooter(blocks);
    }

    private List<Block> blocks(List<Block> blocks, int listLevel) {
        List<Block> result = null;
        for (int index = 0; index < blocks.size(); index++) {
            Block block = blocks.get(index);
            Block replaced = block instanceof ListBlock list ? list(list, listLevel) : block instanceof TableBlock table ? table(table) : block;
            if (replaced != block && result == null) {
                result = new ArrayList<>(blocks.subList(0, index));
            }
            if (result != null) {
                result.add(replaced);
            }
        }
        return result != null ? result : blocks;
    }

    private ListBlock list(ListBlock list, int parentLevel) {
        // The level follows the actual nesting; nestingLevel can increase it (as in the writers).
        int level = Math.max(list.nestingLevel(), parentLevel + 1);
        int index = Math.clamp(level, 1, NumberingDefinition.MAX_LEVELS) - 1;
        NumberingLevel spec = lookup.level(list, level);
        List<ListItem> items = new ArrayList<>(list.items().size());
        boolean changed = false;
        for (ListItem item : list.items()) {
            List<Block> blocks = new ArrayList<>(item.blocks().size());
            boolean itemChanged = false;
            boolean numbered = true;
            for (Block block : item.blocks()) {
                Block replaced = block;
                if (block instanceof Paragraph paragraph) {
                    ParagraphStyle style = paragraphStyle(paragraph.style(), spec, index, numbered);
                    if (!style.equals(paragraph.style())) {
                        replaced = new Paragraph(paragraph.inlines()).withStyle(style).withSourceStyleBase(paragraph.sourceStyleBase());
                    }
                    numbered = false;
                } else if (block instanceof ListBlock nested) {
                    replaced = list(nested, level);
                }
                itemChanged |= replaced != block;
                blocks.add(replaced);
            }
            changed |= itemChanged;
            items.add(itemChanged ? new ListItem(blocks) : item);
        }
        return changed ? new ListBlock(list.numberingName(), items).withNestingLevel(list.nestingLevel()) : list;
    }

    private ParagraphStyle paragraphStyle(ParagraphStyle style, NumberingLevel spec, int index, boolean numbered) {
        if (style.leftIndent() == null && (!numbered || style.firstLineIndent() == null)) {
            return style;
        }
        if (whole) {
            return style.withLeftIndent(Length.fromPoints(itemLeft(spec, index, style)))
                .withFirstLineIndent(numbered ? Length.fromPoints(itemFirstLine(spec, style)) : style.firstLineIndent());
        }
        double added = (style.leftIndent() != null ? style.leftIndent().points() : left(spec, index)) - left(spec, index);
        Length first = style.firstLineIndent();
        return style.withLeftIndent(Math.abs(added) < 0.01 ? null : Length.fromPoints(added))
            .withFirstLineIndent(numbered && first != null && Math.abs(first.points() - firstLine(spec)) < 0.01 ? null : first);
    }

    private TableBlock table(TableBlock table) {
        boolean changed = false;
        List<TableRow> rows = new ArrayList<>(table.rows().size());
        for (TableRow row : table.rows()) {
            boolean rowChanged = false;
            List<TableCell> cells = new ArrayList<>(row.cells().size());
            for (TableCell cell : row.cells()) {
                List<Block> blocks = blocks(cell.blocks(), 0);
                rowChanged |= blocks != cell.blocks();
                cells.add(blocks == cell.blocks() ? cell : cell.withBlocks(blocks));
            }
            changed |= rowChanged;
            rows.add(rowChanged ? row.withCells(cells) : row);
        }
        return changed ? table.withRows(rows) : table;
    }
}
