package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** The document outline (bookmarks of the headings) and the named destinations of the bookmarks. */
final class PdfOutline {
    private static final class Node {
        final int object;
        final String title;
        final int pageObject;
        final double y;
        final Integer parent;
        final List<Integer> children = new ArrayList<>();

        Node(int object, String title, int pageObject, double y, Integer parent) {
            this.object = object;
            this.title = title;
            this.pageObject = pageObject;
            this.y = y;
            this.parent = parent;
        }
    }

    private record Destination(int pageObject, double y) {}

    private final PdfFileWriter file;
    private final List<Node> top = new ArrayList<>();
    private final Map<Integer, Node> nodes = new LinkedHashMap<>();
    private final Deque<int[]> path = new ArrayDeque<>(); // level, object
    private final TreeMap<String, Destination> named = new TreeMap<>();
    private Integer rootObject;

    PdfOutline(PdfFileWriter file) {
        this.file = Objects.requireNonNull(file, "file");
    }

    boolean hasOutline() {
        return !top.isEmpty();
    }

    boolean hasNamedDestinations() {
        return !named.isEmpty();
    }

    int rootObject() {
        if (rootObject == null) {
            throw new IllegalStateException("No outline entries were recorded.");
        }
        return rootObject;
    }

    void addHeading(String title, int level, int pageObject, double y) {
        if (rootObject == null) {
            rootObject = file.reserveObject();
        }
        while (!path.isEmpty() && path.peek()[0] >= level) {
            path.pop();
        }
        Node node = new Node(file.reserveObject(), title, pageObject, y, path.isEmpty() ? null : path.peek()[1]);
        nodes.put(node.object, node);
        if (node.parent != null) {
            nodes.get(node.parent).children.add(node.object);
        } else {
            top.add(node);
        }
        path.push(new int[] {level, node.object});
    }

    void addBookmark(String name, int pageObject, double y) {
        named.put(name, new Destination(pageObject, y));
    }

    boolean containsBookmark(String name) {
        return named.containsKey(name);
    }

    void write() {
        if (!hasOutline()) {
            return;
        }
        for (Node node : nodes.values()) {
            file.writeObject(node.object, tokens -> writeNode(tokens, node));
        }
        file.writeObject(rootObject(), tokens -> tokens.writeDictionary(root -> {
            root.writeName("Type");
            root.writeName("Outlines");
            root.writeName("First");
            root.writeReference(top.get(0).object);
            root.writeName("Last");
            root.writeReference(top.get(top.size() - 1).object);
            root.writeName("Count");
            root.writeInteger(countTop());
        }));
    }

    int writeNames() {
        int objectNumber = file.reserveObject();
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(names -> {
            names.writeName("Names");
            names.writeArray(array -> {
                // Name tree keys must be sorted in lexical byte order (ISO 32000-1, 7.9.6).
                List<Map.Entry<String, Destination>> entries = new ArrayList<>(named.entrySet());
                entries.sort((left, right) -> Arrays.compareUnsigned(PdfTextString.encode(left.getKey()), PdfTextString.encode(right.getKey())));
                for (Map.Entry<String, Destination> entry : entries) {
                    array.writeLiteralString(entry.getKey());
                    writeDestination(array, entry.getValue().pageObject(), entry.getValue().y());
                }
            });
        }));
        return objectNumber;
    }

    private void writeNode(PdfTokenWriter tokens, Node node) {
        List<Integer> siblings = node.parent != null ? nodes.get(node.parent).children : top.stream().map(entry -> entry.object).toList();
        int index = siblings.indexOf(node.object);
        tokens.writeDictionary(dict -> {
            dict.writeName("Title");
            dict.writeLiteralString(node.title);
            dict.writeName("Parent");
            dict.writeReference(node.parent != null ? node.parent : rootObject());
            if (index > 0) {
                dict.writeName("Prev");
                dict.writeReference(siblings.get(index - 1));
            }
            if (index >= 0 && index < siblings.size() - 1) {
                dict.writeName("Next");
                dict.writeReference(siblings.get(index + 1));
            }
            dict.writeName("Dest");
            writeDestination(dict, node.pageObject, node.y);
            if (!node.children.isEmpty()) {
                dict.writeName("First");
                dict.writeReference(node.children.get(0));
                dict.writeName("Last");
                dict.writeReference(node.children.get(node.children.size() - 1));
                dict.writeName("Count");
                dict.writeInteger(countOpen(node.children));
            }
        });
    }

    private static void writeDestination(PdfTokenWriter tokens, int pageObject, double y) {
        tokens.writeArray(destination -> {
            destination.writeReference(pageObject);
            destination.writeName("XYZ");
            destination.writeNumber(0);
            destination.writeNumber(y);
            destination.writeNumber(0);
        });
    }

    private int countTop() {
        int total = 0;
        for (Node node : top) {
            total += 1 + countOpen(node.children);
        }
        return total;
    }

    private int countOpen(List<Integer> list) {
        int total = 0;
        for (int objectNumber : list) {
            total += 1 + countOpen(nodes.get(objectNumber).children);
        }
        return total;
    }
}
