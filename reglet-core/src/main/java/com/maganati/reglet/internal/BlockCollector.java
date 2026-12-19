package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.Paragraph;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Collects blocks and combines consecutive list items of the same numbering into one list. The level of an item
 * ({@code w:ilvl}) opens a nested list inside the item of the level above. Internal API.
 */
public final class BlockCollector {
    private final List<Block> blocks = new ArrayList<>();

    /** The open lists by nesting position. */
    private final List<OpenList> open = new ArrayList<>();

    /** An open list: its items, its nesting position and its level in the numbering. */
    private record OpenList(NumberingDefinition definition, int level, int sourceLevel, List<List<Block>> items) {}

    /**
     * The text indent (points) of the last list item a reader added, which a further paragraph of the item shares; null
     * after a block of its own.
     */
    public Double continuationLeft;

    public void add(Block block) {
        closeLevels(0);
        blocks.add(block);
        continuationLeft = null;
    }

    /**
     * Adds a list item. The level is the depth of the item inside the numbering; the items of a deeper level become a
     * nested list inside the last item of the level above.
     */
    public void addListItem(NumberingDefinition definition, int level, ListItem item) {
        // The item's place is the open list of its level (by w:ilvl, not by how many lists are open: a list may start
        // at a deeper level, and then each later level is one fewer open lists down); a level deeper than the open ones
        // becomes the next nesting position, one shallower than an open list ends that list.
        int target = 0;
        while (target < open.size() && open.get(target).sourceLevel() < level) {
            target++;
        }

        // The levels below the item end here.
        closeLevels(target + 1);

        if (open.size() > target && open.get(target).sourceLevel() == level && open.get(target).definition().name().equals(definition.name())) {
            open.get(target).items().add(new ArrayList<>(item.blocks()));
            return;
        }

        // A different numbering at the level: the list of the level ends here.
        closeLevels(target);

        OpenList list = new OpenList(definition, target, level, new ArrayList<>());
        list.items().add(new ArrayList<>(item.blocks()));
        open.add(list);
    }

    /** Adds a block to the last item of the innermost open list (a further paragraph of the item), or as a block of its own. */
    public void addToLastItem(Block block) {
        if (open.isEmpty() || open.get(open.size() - 1).items().isEmpty()) {
            blocks.add(block);
            return;
        }
        List<List<Block>> items = open.get(open.size() - 1).items();
        items.get(items.size() - 1).add(block);
    }

    /**
     * Replaces the last {@code count} blocks with the block {@code make} gives for them, when they are all paragraphs of
     * their own (no list open): a field result over several paragraphs, such as a table of contents with its entries.
     * False, and nothing changed, otherwise.
     */
    public boolean tryGroupParagraphs(int count, Function<List<Paragraph>, Block> make) {
        if (!open.isEmpty() || count <= 0 || count > blocks.size()) {
            return false;
        }
        List<Block> tail = blocks.subList(blocks.size() - count, blocks.size());
        if (!tail.stream().allMatch(block -> block instanceof Paragraph)) {
            return false;
        }
        Block group = make.apply(tail.stream().map(block -> (Paragraph) block).toList());
        tail.clear();
        blocks.add(group);
        return true;
    }

    /** Whether nothing has been added. */
    public boolean isEmpty() {
        return blocks.isEmpty() && open.isEmpty();
    }

    /** Whether a list is open. */
    public boolean inList() {
        return !open.isEmpty();
    }

    public List<Block> toList() {
        closeLevels(0);
        return blocks;
    }

    /**
     * Closes the levels from the given one on: their lists become nested lists inside the last item of the level
     * above, the outermost one a block of its own.
     */
    private void closeLevels(int from) {
        while (open.size() > from) {
            OpenList list = open.remove(open.size() - 1);

            List<ListItem> items = new ArrayList<>();
            for (List<Block> item : list.items()) {
                items.add(new ListItem(item));
            }
            // w:ilvl selects the level; keep it as the minimum nesting depth.
            ListBlock block = new ListBlock(list.definition().name(), items)
                    .withNestingLevel(Math.clamp(list.sourceLevel() + 1, 1, ListBlock.MAX_NESTING_LEVEL));

            if (list.level() == 0 || open.isEmpty()) {
                blocks.add(block);
                continue;
            }

            // The nested list belongs to the last item of the list above.
            OpenList parent = open.get(open.size() - 1);
            if (parent.items().isEmpty()) {
                blocks.add(block);
                continue;
            }

            parent.items().get(parent.items().size() - 1).add(block);
        }
    }
}
