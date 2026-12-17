package com.maganati.reglet.css;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * The box tree split before boxes that start a page of another area width: each part is laid out in the width of the page it
 * starts on. The boxes around a split point come in both parts, as a box broken over a page is (CSS Fragmentation,
 * {@code box-decoration-break: slice}): the first part without its bottom edge, the second without its top edge, its id, string
 * assignments and list marker.
 */
final class CssSegments {
    private CssSegments() {}

    /** A root of a part, or a box a part starts before, and the name of its page (null for none). */
    record Part(CssBlock box, String name) {}

    /**
     * The roots of the parts in order, each with the name of the page it starts on (the name of the box it is split before; the
     * first part's is not used); a box that is not in the flow below the root splits nothing.
     */
    static List<Part> split(CssBlock root, List<Part> before) {
        var parts = new ArrayList<Part>();
        parts.add(new Part(root, null));
        for (var split : before) {
            var last = parts.get(parts.size() - 1);
            var path = path(last.box, split.box);
            if (path != null) {
                var halves = splitAt(path);
                parts.set(parts.size() - 1, new Part(halves[0], last.name));
                parts.add(new Part(halves[1], split.name));
            }
        }

        return parts;
    }

    /** The boxes from the root down to the box through block children, or null when it is not among them or is the root. */
    private static List<CssBlock> path(CssBlock root, CssBlock target) {
        var parents = new IdentityHashMap<CssBlock, CssBlock>();
        var stack = new ArrayDeque<CssBlock>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var node = stack.pop();
            if (node == target) {
                if (node == root) {
                    return null;
                }

                var path = new ArrayList<CssBlock>();
                for (var box = node; box != root; box = parents.get(box)) {
                    path.add(box);
                }

                path.add(root);
                Collections.reverse(path);
                return path;
            }

            for (var child : node.children) {
                parents.put(child, node);
                stack.push(child);
            }
        }

        return null;
    }

    /** The two parts of the boxes on the path: the children before the split point in the first, the rest in the second. */
    private static CssBlock[] splitAt(List<CssBlock> path) {
        CssBlock head = null;
        CssBlock tail = null;
        for (var level = path.size() - 2; level >= 0; level--) {
            var node = path.get(level);
            var index = node.children.indexOf(path.get(level + 1));
            var first = part(node, true);
            var second = part(node, false);
            first.children.addAll(node.children.subList(0, index));
            if (head == null) {
                second.children.addAll(node.children.subList(index, node.children.size()));
            } else {
                first.children.add(head);
                second.children.add(tail);
                second.children.addAll(node.children.subList(index + 1, node.children.size()));
            }

            head = first;
            tail = second;
        }

        return new CssBlock[] {head, tail};
    }

    private static CssBlock part(CssBlock box, boolean first) {
        var style = box.style.copy();
        var side = first ? 2 : 0;
        style.margin[side] = CssLength.ZERO;
        style.padding[side] = CssLength.ZERO;
        style.border[side] = CssBorder.NONE;
        style.height = CssLength.AUTO;
        style.minHeight = CssLength.ZERO;
        style.maxHeight = CssLength.NONE;
        if (first) {
            style.breakAfter = CssBreak.AUTO;
        } else {
            style.breakBefore = CssBreak.AUTO;
        }

        var part = new CssBlock(style);
        part.id = first ? box.id : null;
        part.element = box.element;
        part.image = box.image;
        part.table = box.table;
        part.tag = box.tag;
        part.inlines = box.inlines;
        part.marker = first ? box.marker : null;
        part.strings = first ? box.strings : null;
        part.continued = !first || box.continued;
        return part;
    }
}
