package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.BlockTrees;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Calculates the general fields of a document and returns a new document with the results (phase AJ,
 * AJ02). The input document stays unchanged. A field whose value cannot be calculated keeps its cached result.
 */
public final class FieldResolver {
    private FieldResolver() {}

    /** Calculates the fields of the document (body, headers and footers). */
    public static PortableDocument resolve(PortableDocument document, FieldContext context) {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(context, "context");
        List<Section> sections = new ArrayList<>(document.sections().size());
        boolean changed = false;
        // A source package may contain unmodelled band XML; resolving band fields would regenerate it.
        boolean includeBands = document.sourcePackage() == null;
        for (Section section : document.sections()) {
            List<Block> blocks = resolveBlocks(section.blocks(), context);
            HeaderFooter header = includeBands ? resolveBand(section.header(), context) : section.header();
            HeaderFooter footer = includeBands ? resolveBand(section.footer(), context) : section.footer();
            HeaderFooter firstHeader = includeBands ? resolveBand(section.firstHeader(), context) : section.firstHeader();
            HeaderFooter firstFooter = includeBands ? resolveBand(section.firstFooter(), context) : section.firstFooter();
            HeaderFooter evenHeader = includeBands ? resolveBand(section.evenHeader(), context) : section.evenHeader();
            HeaderFooter evenFooter = includeBands ? resolveBand(section.evenFooter(), context) : section.evenFooter();
            Section replaced = blocks == section.blocks() && header == section.header() && footer == section.footer()
                && firstHeader == section.firstHeader() && firstFooter == section.firstFooter()
                && evenHeader == section.evenHeader() && evenFooter == section.evenFooter()
                ? section
                : section.withBlocks(blocks).withHeader(header).withFooter(footer).withFirstHeader(firstHeader)
                    .withFirstFooter(firstFooter).withEvenHeader(evenHeader).withEvenFooter(evenFooter);
            changed |= replaced != section;
            sections.add(replaced);
        }
        return changed ? document.withSections(sections) : document;
    }

    private static HeaderFooter resolveBand(HeaderFooter band, FieldContext context) {
        if (band == null) {
            return null;
        }
        List<Block> blocks = resolveBlocks(band.blocks(), context);
        return blocks == band.blocks() ? band : new HeaderFooter(blocks);
    }

    private static List<Block> resolveBlocks(List<Block> blocks, FieldContext context) {
        List<Block> result = new ArrayList<>(blocks.size());
        boolean changed = false;
        for (Block block : blocks) {
            Block replaced = resolveBlock(block, context);
            changed |= replaced != block;
            result.add(replaced);
        }
        return changed ? result : blocks;
    }

    private static Block resolveBlock(Block block, FieldContext context) {
        if (block instanceof Paragraph paragraph) {
            List<Inline> inlines = resolveInlines(paragraph.inlines(), context);
            return inlines == paragraph.inlines() ? paragraph
                : new Paragraph(inlines).withStyle(paragraph.style()).withSourceStyleBase(paragraph.sourceStyleBase());
        }
        if (block instanceof Heading heading) {
            List<Inline> inlines = resolveInlines(heading.inlines(), context);
            return inlines == heading.inlines() ? heading : new Heading(heading.level(), inlines).withStyle(heading.style());
        }
        return BlockTrees.mapInner(block, blocks -> resolveBlocks(blocks, context));
    }

    private static List<Inline> resolveInlines(List<Inline> inlines, FieldContext context) {
        List<Inline> result = new ArrayList<>(inlines.size());
        boolean changed = false;
        for (Inline inline : inlines) {
            if (inline instanceof Field field) {
                Field resolved = resolveField(field, context);
                changed |= resolved != field;
                result.add(resolved);
            } else if (inline instanceof Hyperlink hyperlink) {
                List<Inline> inner = resolveInlines(hyperlink.inlines(), context);
                changed |= inner != hyperlink.inlines();
                result.add(inner == hyperlink.inlines() ? hyperlink : new Hyperlink(hyperlink.target(), inner));
            } else {
                result.add(inline);
            }
        }
        return changed ? result : inlines;
    }

    /** A field with a cached result keeps it; a field without one gets the calculated value, if there is one. */
    private static Field resolveField(Field field, FieldContext context) {
        if (field.result() != null) {
            return field;
        }
        String value = FieldEvaluator.evaluate(field, context);
        return value == null ? field : new Field(field.instruction(), value);
    }
}
