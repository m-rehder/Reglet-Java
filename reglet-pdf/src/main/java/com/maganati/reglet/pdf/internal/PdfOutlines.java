package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.internal.ReaderGuard;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reads the outline and the named destinations of a PDF. */
public final class PdfOutlines {
    private PdfOutlines() {}

    /** An outline entry; its page object is -1 where it leads to no page. */
    public record OutlineNode(String title, int pageObject, double y, List<OutlineNode> children) {}

    /** The outline (bookmarks) as a tree. */
    public static List<OutlineNode> readOutlineTree(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        if (catalog == null || !(catalog.get("Outlines") instanceof PdfReference outlineReference)) {
            return List.of();
        }
        PdfDictionary outline = file.dictionary(outlineReference);
        return outline == null ? List.of() : readOutlineSiblings(file, outline.get("First"), new HashSet<>());
    }

    private static List<OutlineNode> readOutlineSiblings(PdfFile file, PdfValue value, Set<Integer> visited) {
        ReaderGuard.ensureStack();
        List<OutlineNode> result = new ArrayList<>();
        int guard = 0;
        while (value instanceof PdfReference reference && visited.add(reference.objectNumber()) && guard++ < 100_000) {
            PdfDictionary node = file.dictionary(reference);
            if (node == null) {
                break;
            }
            Destination destination = outlineDestination(file, node);
            result.add(new OutlineNode(outlineTitle(node), destination != null ? destination.pageObject() : -1, destination != null ? destination.y() : 0,
                    readOutlineSiblings(file, node.get("First"), visited)));
            value = node.get("Next");
        }
        return result;
    }

    private record Destination(int pageObject, double y) {}

    private static Destination outlineDestination(PdfFile file, PdfDictionary node) {
        PdfValue destination = node.get("Dest");
        if (destination == null) {
            PdfDictionary action = file.dictionary(node.get("A"));
            if (action != null && "GoTo".equals(file.name(action.get("S")))) {
                destination = action.get("D");
            }
        }
        return pageDestination(file, destination);
    }

    private static Destination pageDestination(PdfFile file, PdfValue value) {
        PdfArray array = file.array(value);
        if (array == null || array.items().isEmpty() || !(array.items().get(0) instanceof PdfReference page)) {
            return null;
        }
        Double y = array.items().size() > 3 ? file.number(array.items().get(3)) : null;
        return new Destination(page.objectNumber(), y != null ? y : 0);
    }

    /** A named place: a page object and the height on it. */
    public record NamedDestination(String name, int pageObject, double y) {}

    /** The named destinations that lead to a page. */
    public static List<NamedDestination> collectNamedDestinations(PdfFile file) {
        List<NamedDestination> items = new ArrayList<>();
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        PdfDictionary names = catalog != null ? file.dictionary(catalog.get("Names")) : null;
        if (names != null) {
            collectNameTree(file, names.get("Dests"), items, new HashSet<>());
        }
        return items;
    }

    private static void collectNameTree(PdfFile file, PdfValue value, List<NamedDestination> items, Set<Integer> visited) {
        ReaderGuard.ensureStack();
        PdfDictionary tree = file.dictionary(value);
        if (tree == null) {
            return;
        }
        PdfArray array = file.array(tree.get("Names"));
        if (array != null) {
            for (int index = 0; index + 1 < array.items().size(); index += 2) {
                Destination destination = array.items().get(index) instanceof PdfString ? pageDestination(file, array.items().get(index + 1)) : null;
                if (destination != null) {
                    items.add(new NamedDestination(PdfTextString.decode(((PdfString) array.items().get(index)).bytes()), destination.pageObject(), destination.y()));
                }
            }
        }
        PdfArray kids = file.array(tree.get("Kids"));
        if (kids != null) {
            for (PdfValue kid : kids.items()) {
                if (kid instanceof PdfReference reference && visited.add(reference.objectNumber())) {
                    collectNameTree(file, reference, items, visited);
                }
            }
        }
    }

    private static String outlineTitle(PdfDictionary node) {
        return node.get("Title") instanceof PdfString text ? PdfTextString.decode(text.bytes()) : "";
    }
}
