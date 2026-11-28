package com.maganati.reglet.pdf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** The logical structure tree of a tagged PDF (phase Q): structure elements, marked-content references and parent tree. */
final class PdfStructureTree {
    private static final class Element {
        final int object;
        final String role;
        final String alt;
        final int parent;
        final int page;
        final List<Integer> children = new ArrayList<>();
        int[] content; // page, mcid

        Element(int object, String role, String alt, int parent, int page) {
            this.object = object;
            this.role = role;
            this.alt = alt;
            this.parent = parent;
            this.page = page;
        }
    }

    private final PdfFileWriter file;
    private final int rootObject;
    private final Element document;
    private final Map<Integer, Element> elements = new LinkedHashMap<>();
    private final Deque<Element> stack = new ArrayDeque<>();
    private final Map<Integer, List<Integer>> parentTree = new LinkedHashMap<>();
    private int nextKey;

    PdfStructureTree(PdfFileWriter file) {
        this.file = Objects.requireNonNull(file, "file");
        rootObject = file.reserveObject();
        int documentObject = file.reserveObject();
        document = new Element(documentObject, "Document", null, rootObject, 0);
        elements.put(documentObject, document);
        stack.push(document);
    }

    int rootObject() {
        return rootObject;
    }

    /** Starts a page and returns its key in the parent tree ({@code /StructParents}). */
    int beginPage() {
        int key = nextKey++;
        parentTree.put(key, new ArrayList<>());
        return key;
    }

    /** Starts a structure element with marked content on a page and returns its MCID. */
    int beginContent(String role, String alt, int pageObject, int structParents) {
        Element parent = stack.peek();
        Element element = new Element(file.reserveObject(), role, alt, parent.object, pageObject);
        elements.put(element.object, element);
        parent.children.add(element.object);
        List<Integer> page = parentTree.get(structParents);
        int mcid = page.size();
        page.add(element.object);
        element.content = new int[] {pageObject, mcid};
        stack.push(element);
        return mcid;
    }

    /** Starts a structure element without own content (a list, a table) whose children follow. */
    void beginContainer(String role, int pageObject) {
        Element parent = stack.peek();
        Element element = new Element(file.reserveObject(), role, null, parent.object, pageObject);
        elements.put(element.object, element);
        parent.children.add(element.object);
        stack.push(element);
    }

    void end() {
        if (stack.size() > 1) {
            stack.pop();
        }
    }

    void write() {
        for (Element element : elements.values()) {
            file.writeObject(element.object, tokens -> writeElement(tokens, element));
        }
        int parentTreeObject = file.reserveObject();
        file.writeObject(parentTreeObject, this::writeParentTree);
        file.writeObject(rootObject, tokens -> tokens.writeDictionary(root -> {
            root.writeName("Type");
            root.writeName("StructTreeRoot");
            root.writeName("K");
            root.writeArray(kids -> kids.writeReference(document.object));
            root.writeName("ParentTree");
            root.writeReference(parentTreeObject);
            root.writeName("ParentTreeNextKey");
            root.writeInteger(nextKey);
        }));
    }

    private static void writeElement(PdfTokenWriter tokens, Element element) {
        tokens.writeDictionary(dict -> {
            dict.writeName("Type");
            dict.writeName("StructElem");
            dict.writeName("S");
            dict.writeName(element.role);
            dict.writeName("P");
            dict.writeReference(element.parent);
            if (element.page > 0) {
                dict.writeName("Pg");
                dict.writeReference(element.page);
            }
            if (element.alt != null && !element.alt.isEmpty()) {
                dict.writeName("Alt");
                dict.writeLiteralString(element.alt);
            }
            dict.writeName("K");
            if (element.content != null) {
                dict.writeDictionary(k -> {
                    k.writeName("Type");
                    k.writeName("MCR");
                    k.writeName("Pg");
                    k.writeReference(element.content[0]);
                    k.writeName("MCID");
                    k.writeInteger(element.content[1]);
                });
            } else {
                dict.writeArray(kids -> element.children.forEach(kids::writeReference));
            }
        });
    }

    private void writeParentTree(PdfTokenWriter tokens) {
        tokens.writeDictionary(dict -> {
            dict.writeName("Nums");
            dict.writeArray(nums -> parentTree.forEach((key, entries) -> {
                nums.writeInteger(key);
                nums.writeArray(entry -> entries.forEach(entry::writeReference));
            }));
        });
    }
}
