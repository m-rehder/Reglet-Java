package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Plans page and section breaks for ODT. A break is represented as {@code fo:break-before} (for sections additionally
 * {@code style:master-page-name}) on the next block. An own empty paragraph would otherwise stand as a blank line at
 * the top of the new page. Only if no suitable block follows (end, another break) the empty paragraph is written; then
 * Word also produces an empty line or page.
 */
final class OdtBreakPlan {
    private final Map<Block, OdtBreak> targets = new IdentityHashMap<>();
    private final Set<Block> absorbed = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Integer> mergedSections = new HashSet<>();
    private final Set<Integer> pageNumberStarts = new HashSet<>();
    private final Map<Block, Integer> occurrences = new IdentityHashMap<>();
    private final Map<TableBlock, String> tableStyles = new IdentityHashMap<>();
    private final int tableBreakStart;

    private OdtBreakPlan(int tableBreakStart) {
        this.tableBreakStart = tableBreakStart;
    }

    /** A plan without breaks (headers/footers). */
    static final OdtBreakPlan EMPTY = new OdtBreakPlan(0);

    static OdtBreakPlan create(PortableDocument document) {
        return create(document, 0);
    }

    static OdtBreakPlan create(PortableDocument document, int tableBreakStart) {
        OdtBreakPlan plan = new OdtBreakPlan(tableBreakStart);
        for (var section : document.sections()) {
            plan.count(section.blocks());
        }

        for (int index = 0; index < document.sections().size(); index++) {
            List<Block> blocks = document.sections().get(index).blocks();
            int number = index + 1;

            // The first section has no master-page switch. A page-number start still needs a paragraph or table
            // style that names the initial master page; the style then only carries the start number.
            if (index == 0) {
                Integer start = document.sections().get(0).pageNumberStart();
                if (start != null && !blocks.isEmpty()
                        && plan.tryTarget(blocks.get(0), new OdtBreak(OdtSectionNames.masterPage(1), start, true))) {
                    plan.pageNumberStarts.add(number);
                }

                plan.walk(blocks);
                continue;
            }

            // A continuous section continues on the same page: no section break with a master page is planned.
            if (document.sections().get(index).startType() == SectionStartType.CONTINUOUS) {
                plan.walk(blocks);
                continue;
            }

            if (!blocks.isEmpty() && plan.tryTarget(blocks.get(0),
                    new OdtBreak(OdtSectionNames.masterPage(number), document.sections().get(index).pageNumberStart()))) {
                plan.mergedSections.add(number);
            }

            plan.walk(blocks);
        }

        return plan;
    }

    /** The break before this block, or null. */
    OdtBreak breakBefore(Block block) {
        return targets.get(block);
    }

    /** Whether this page break is taken over by the following block. */
    boolean isAbsorbed(PageBreak pageBreak) {
        return absorbed.contains(pageBreak);
    }

    /** Whether the section break (1-based) is taken over by the first block. */
    boolean isSectionMerged(int number) {
        return mergedSections.contains(number);
    }

    /** Whether the start page number of the section (1-based) is attached to its first block. */
    boolean isPageNumberStartApplied(int number) {
        return pageNumberStarts.contains(number);
    }

    /** Name of the table style that carries the break before a table, or null. */
    String tableStyleName(TableBlock table) {
        return tableStyles.get(table);
    }

    private void walk(List<Block> blocks) {
        for (int index = 0; index < blocks.size(); index++) {
            Block block = blocks.get(index);
            if (block instanceof PageBreak pageBreak) {
                if (index + 1 < blocks.size() && tryTarget(blocks.get(index + 1), new OdtBreak(null))) {
                    absorbed.add(pageBreak);
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    walk(item.blocks());
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        walk(cell.blocks());
                    }
                }
            }
        }
    }

    private void count(List<Block> blocks) {
        for (Block block : blocks) {
            occurrences.merge(block, 1, Integer::sum);
            if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    count(item.blocks());
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        count(cell.blocks());
                    }
                }
            }
        }
    }

    private boolean tryTarget(Block block, OdtBreak value) {
        Block target = null;
        if (block instanceof Paragraph || block instanceof Heading || block instanceof ImageBlock || block instanceof TableBlock) {
            target = block;
        } else if (block instanceof ListBlock list && !list.items().isEmpty()
                && !list.items().get(0).blocks().isEmpty() && list.items().get(0).blocks().get(0) instanceof Paragraph first) {
            target = first;
        }

        // If the same block occurs multiple times or already carries a break, it stays for the empty paragraph so
        // that the break does not land in the wrong place.
        if (target == null || occurrences.getOrDefault(target, 0) != 1 || targets.containsKey(target)) {
            return false;
        }

        targets.put(target, value);
        if (target instanceof TableBlock table) {
            tableStyles.put(table, "TB" + (tableBreakStart + tableStyles.size() + 1));
        }

        return true;
    }
}
