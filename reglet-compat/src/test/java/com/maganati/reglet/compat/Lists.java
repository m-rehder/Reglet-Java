package com.maganati.reglet.compat;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.internal.ListScan;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** TestLists: lists with their own numbering definition, added to the document that contains them. */
final class Lists {
    private static final Map<ListBlock, NumberingDefinition> OWN = java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    private static final AtomicInteger COUNTER = new AtomicInteger();

    private Lists() {}

    static ListBlock list(ListKind kind, Collection<ListItem> items) {
        return list(kind, items, ListNumberFormat.DECIMAL, 1, null, false, 1);
    }

    static ListBlock list(ListKind kind, Collection<ListItem> items, ListNumberFormat format, int start, Color numberColor, boolean numberBold, int nestingLevel) {
        String name = "Numbering" + COUNTER.incrementAndGet();
        NumberingDefinition definition = new NumberingDefinition(name, List.of(new NumberingLevel().withKind(kind).withFormat(format).withStart(start)
                .withNumberColor(numberColor).withNumberBold(numberBold)));
        ListBlock list = new ListBlock(name, items).withNestingLevel(nestingLevel);
        OWN.put(list, definition);
        return list;
    }

    /** Adds the definitions of all lists the document contains. */
    static PortableDocument fix(PortableDocument document) {
        List<NumberingDefinition> added = new ArrayList<>();
        for (Section section : document.sections()) {
            List<ListBlock> lists = new ArrayList<>(ListScan.collect(section.blocks()));
            lists.addAll(ListScan.collect(band(section.header())));
            lists.addAll(ListScan.collect(band(section.footer())));
            for (ListBlock list : lists) {
                NumberingDefinition definition = OWN.get(list);
                if (definition != null) {
                    added.add(definition);
                }
            }
        }
        if (added.isEmpty()) {
            return document;
        }
        List<NumberingDefinition> numbering = new ArrayList<>(document.numbering());
        numbering.addAll(added);
        return document.withNumbering(numbering);
    }

    static PortableDocument document(DocumentMetadata metadata, Section... sections) {
        return fix(new PortableDocument(metadata, List.of(sections)));
    }

    static PortableDocument document(Block block) {
        return document(new DocumentMetadata(), new Section(block));
    }

    static PortableDocument document(Collection<? extends Block> blocks) {
        return document(new DocumentMetadata(), new Section(blocks));
    }

    static PortableDocument withList(PortableDocument document, ListBlock list) {
        List<NumberingDefinition> numbering = new ArrayList<>(document.numbering());
        numbering.add(OWN.get(list));
        return document.withNumbering(numbering);
    }

    static NumberingLevel level(PortableDocument document, ListBlock list) {
        NumberingDefinition definition = document.numbering().stream().filter(entry -> entry.name().equals(list.numberingName())).findFirst().orElseThrow();
        return definition.levels().get(list.nestingLevel() - 1);
    }

    private static List<Block> band(HeaderFooter band) {
        return band == null ? List.of() : band.blocks();
    }
}
