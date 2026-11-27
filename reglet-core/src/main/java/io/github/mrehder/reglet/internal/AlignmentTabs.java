package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.AlignmentTab;
import io.github.mrehder.reglet.AlignmentTabRelativeTo;
import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Hyperlink;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.Length;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.PageOrientation;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.ParagraphStyle;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TabStop;
import io.github.mrehder.reglet.TextRun;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns the {@link AlignmentTab}s of a document into normal tabs with matching tab stops, for the formats
 * that have no alignment tab (ODT, PDF). Paragraphs in the body, headers, footers and lists are changed;
 * the tabs in table cells and text boxes become plain tabs because their width is not known here. Without
 * alignment tabs the document is returned itself. Internal API.
 */
public final class AlignmentTabs {
    private AlignmentTabs() {}

    public static PortableDocument expand(PortableDocument document) {
        List<Section> sections = new ArrayList<>(document.sections().size());
        boolean changed = false;
        for (Section section : document.sections()) {
            double width = Math.max(1, section.pageSize().width().points() - section.margins().left().points() - section.margins().right().points());
            if (section.orientation() == PageOrientation.LANDSCAPE && section.pageSize().width().points() < section.pageSize().height().points()) {
                width = Math.max(1, section.pageSize().height().points() - section.margins().left().points() - section.margins().right().points());
            }
            List<Block> blocks = expandBlocks(section.blocks(), width);
            HeaderFooter header = expandBand(section.header(), width);
            HeaderFooter footer = expandBand(section.footer(), width);
            HeaderFooter firstHeader = expandBand(section.firstHeader(), width);
            HeaderFooter firstFooter = expandBand(section.firstFooter(), width);
            HeaderFooter evenHeader = expandBand(section.evenHeader(), width);
            HeaderFooter evenFooter = expandBand(section.evenFooter(), width);
            boolean same = blocks == section.blocks() && header == section.header() && footer == section.footer()
                && firstHeader == section.firstHeader() && firstFooter == section.firstFooter()
                && evenHeader == section.evenHeader() && evenFooter == section.evenFooter();
            changed |= !same;
            sections.add(same ? section : section.withBlocks(blocks).withHeader(header).withFooter(footer)
                .withFirstHeader(firstHeader).withFirstFooter(firstFooter).withEvenHeader(evenHeader).withEvenFooter(evenFooter));
        }
        return changed ? document.withSections(sections) : document;
    }

    private static HeaderFooter expandBand(HeaderFooter band, double width) {
        if (band == null) {
            return null;
        }
        List<Block> blocks = expandBlocks(band.blocks(), width);
        return blocks == band.blocks() ? band : new HeaderFooter(blocks);
    }

    private static List<Block> expandBlocks(List<Block> blocks, double width) {
        List<Block> result = null;
        for (int index = 0; index < blocks.size(); index++) {
            Block replaced = expandBlock(blocks.get(index), width);
            if (replaced != blocks.get(index) && result == null) {
                result = new ArrayList<>(blocks.subList(0, index));
            }
            if (result != null) {
                result.add(replaced);
            }
        }
        return result != null ? result : blocks;
    }

    private record Expanded(List<Inline> inlines, ParagraphStyle style) {}

    private static Block expandBlock(Block block, double width) {
        if (block instanceof Paragraph paragraph && hasTab(paragraph.inlines())) {
            Expanded expanded = expandInlines(paragraph.inlines(), paragraph.style(), width);
            return new Paragraph(expanded.inlines()).withStyle(expanded.style()).withSourceStyleBase(paragraph.sourceStyleBase());
        }
        if (block instanceof Heading heading && hasTab(heading.inlines())) {
            Expanded expanded = expandInlines(heading.inlines(), heading.style(), width);
            return new Heading(heading.level(), expanded.inlines()).withStyle(expanded.style());
        }
        if (block instanceof ListBlock list) {
            List<ListItem> items = new ArrayList<>(list.items().size());
            boolean changed = false;
            for (ListItem item : list.items()) {
                // The text of a list item starts at its own indent; the margin-relative stops stay valid.
                List<Block> blocks = expandBlocks(item.blocks(), width);
                changed |= blocks != item.blocks();
                items.add(blocks == item.blocks() ? item : new ListItem(blocks));
            }
            return changed ? new ListBlock(list.numberingName(), items).withNestingLevel(list.nestingLevel()) : list;
        }
        return block;
    }

    private static boolean hasTab(List<Inline> inlines) {
        for (Inline inline : inlines) {
            if (inline instanceof AlignmentTab || inline instanceof Hyperlink link && hasTab(link.inlines())) {
                return true;
            }
        }
        return false;
    }

    private static Expanded expandInlines(List<Inline> inlines, ParagraphStyle style, double width) {
        List<TabStop> stops = style.tabStops() != null ? new ArrayList<>(style.tabStops()) : new ArrayList<>();
        double left = style.leftIndent() != null ? style.leftIndent().points() : 0;
        double right = style.rightIndent() != null ? style.rightIndent().points() : 0;
        boolean[] added = {false};
        List<Inline> walked = walk(inlines, stops, left, right, width, added);
        return new Expanded(walked, added[0] ? style.withTabStops(stops) : style);
    }

    private static List<Inline> walk(List<Inline> source, List<TabStop> stops, double left, double right, double width, boolean[] added) {
        List<Inline> result = new ArrayList<>(source.size());
        for (Inline inline : source) {
            if (inline instanceof AlignmentTab tab) {
                double start = tab.relativeTo() == AlignmentTabRelativeTo.INDENT ? left : 0;
                double end = tab.relativeTo() == AlignmentTabRelativeTo.INDENT ? width - right : width;
                double position = switch (tab.alignment()) {
                    case RIGHT -> end;
                    case CENTER -> start + ((end - start) / 2);
                    default -> start;
                };
                TabStop stop = new TabStop(Length.fromPoints(Math.max(0, position)), tab.alignment(), tab.leader());
                if (!stops.contains(stop)) {
                    stops.add(stop);
                    added[0] = true;
                }
                result.add(new TextRun("\t"));
            } else if (inline instanceof Hyperlink link && hasTab(link.inlines())) {
                result.add(new Hyperlink(link.target(), walk(link.inlines(), stops, left, right, width, added)));
            } else {
                result.add(inline);
            }
        }
        return result;
    }
}
