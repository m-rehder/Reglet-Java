package com.maganati.reglet.pdf;

import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import com.maganati.reglet.pdf.internal.PdfTag;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Consumer;

/** The logical structure tree of a tagged PDF (phase Q): structure elements, marked-content references and parent tree. */
final class PdfStructureTree {
    private static final class Element {
        final int object;
        final String role;
        final String alt;
        final int parent;
        final int page;

        /** The scope of a header cell, written as {@code /A <</O /Table /Scope ...>>}, or null. */
        final String scope;

        /** The kids of an element of a {@link PdfTag}: elements, marked content and annotations, written by key, then as they came. */
        final List<Kid> ordered = new ArrayList<>();
        final List<Integer> children = new ArrayList<>();
        int[] content; // page, mcid
        /** The annotation this element stands for (an object reference, OBJR) and its page. */
        int[] reference; // annotation, page

        Element(int object, String role, String alt, int parent, int page) {
            this(object, role, alt, parent, page, null);
        }

        Element(int object, String role, String alt, int parent, int page, String scope) {
            this.object = object;
            this.role = role;
            this.alt = alt;
            this.parent = parent;
            this.page = page;
            this.scope = scope;
        }
    }

    private record Kid(long key, Consumer<PdfTokenWriter> write) {}

    private final PdfFileWriter file;
    private final int rootObject;
    private final Element document;
    private final Map<Integer, Element> elements = new LinkedHashMap<>();
    private final Deque<Element> stack = new ArrayDeque<>();
    private final Map<Integer, List<Integer>> parentTree = new LinkedHashMap<>();

    /** The parent tree entries of annotations: their /StructParent key and their element. */
    private final Map<Integer, Integer> annotationKeys = new LinkedHashMap<>();
    private int nextKey;

    /** The elements of the tags drawn so far, and those of the annotations of tags not yet written. */
    private final Map<PdfTag, Element> tagged = new IdentityHashMap<>();
    private final Map<Integer, Element> taggedAnnotations = new HashMap<>();

    /** An element for an annotation and the /StructParent key the annotation takes. */
    record Annotation(int element, int key) {}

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

    /**
     * Adds an element for an annotation (a form field's widget, ISO 32000-1 14.7.4.3) at the current place of the reading
     * order and returns its element and the /StructParent key the annotation takes; {@link #setReference} names the
     * annotation once it is written, {@link #remove} takes the element back when it is not.
     */
    Annotation addAnnotation(String role, String alt, int pageObject) {
        Element parent = stack.peek();
        Element element = new Element(file.reserveObject(), role, alt, parent.object, pageObject);
        elements.put(element.object, element);
        parent.children.add(element.object);
        int key = nextKey++;
        annotationKeys.put(key, element.object);
        return new Annotation(element.object, key);
    }

    /** Names the annotation an element of {@link #addAnnotation} stands for. */
    void setReference(int element, int annotation, int pageObject) {
        elements.get(element).reference = new int[] {annotation, pageObject};
    }

    /** Takes back an element of {@link #addAnnotation} whose annotation was not written. */
    void remove(int element, int key) {
        // shortcut: .NET's Dictionary reuses the freed slot for the next element, so after a removal C# writes the elements
        // in another file order (same objects); upgrade only if a parity case with a skipped field needs it.
        Element removed = elements.remove(element);
        if (removed != null && elements.get(removed.parent) instanceof Element parent) {
            parent.children.remove(Integer.valueOf(element));
        }
        annotationKeys.remove(key);
    }

    /** The element of a tag, made with those of its parents when content is first drawn for it. */
    private Element tagged(PdfTag tag, int pageObject) {
        // The parents first, without recursion (a deep document).
        Deque<PdfTag> missing = new ArrayDeque<>();
        for (PdfTag current = tag; current != null && !tagged.containsKey(current); current = current.parent()) {
            missing.push(current);
        }
        while (!missing.isEmpty()) {
            PdfTag next = missing.pop();
            Element parent = next.parent() == null ? document : tagged.get(next.parent());
            Element element = new Element(file.reserveObject(), next.role(), next.alt(), parent.object, pageObject, next.scope());
            elements.put(element.object, element);
            tagged.put(next, element);
            parent.ordered.add(new Kid(next.key(), kids -> kids.writeReference(element.object)));
        }
        return tagged.get(tag);
    }

    /** Starts marked content of a tag's element on a page; returns its MCID. {@code key} places it among the element's kids. */
    int beginTagged(PdfTag tag, long key, int pageObject, int structParents) {
        Element element = tagged(tag, pageObject);
        List<Integer> page = parentTree.get(structParents);
        int mcid = page.size();
        page.add(element.object);
        element.ordered.add(new Kid(key, kids -> {
            if (pageObject == element.page) {
                kids.writeInteger(mcid);
            } else {
                kids.writeDictionary(reference -> {
                    reference.writeName("Type");
                    reference.writeName("MCR");
                    reference.writeName("Pg");
                    reference.writeReference(pageObject);
                    reference.writeName("MCID");
                    reference.writeInteger(mcid);
                });
            }
        }));
        return mcid;
    }

    /** The /StructParent key of an annotation of a tag's element (a link); {@link #setTaggedAnnotation} names it once written. */
    int addTaggedAnnotation(PdfTag tag, int pageObject) {
        Element element = tagged(tag, pageObject);
        int key = nextKey++;
        annotationKeys.put(key, element.object);
        taggedAnnotations.put(key, element);
        return key;
    }

    /** Adds the written annotation of {@link #addTaggedAnnotation} to its element (an object reference, OBJR). */
    void setTaggedAnnotation(int key, int annotation, int pageObject) {
        Element element = taggedAnnotations.remove(key);
        if (element != null) {
            element.ordered.add(new Kid(Long.MAX_VALUE, kids -> kids.writeDictionary(reference -> {
                reference.writeName("Type");
                reference.writeName("OBJR");
                reference.writeName("Obj");
                reference.writeReference(annotation);
                reference.writeName("Pg");
                reference.writeReference(pageObject);
            })));
        }
    }

    void end() {
        if (stack.size() > 1) {
            stack.pop();
        }
    }

    /** Whether an image (a {@code Figure}) has no alternative text, which PDF/UA forbids. */
    boolean hasFigureWithoutAlt() {
        return elements.values().stream().anyMatch(element -> element.role.equals("Figure") && (element.alt == null || element.alt.isEmpty()));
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
            if (element.scope != null) {
                dict.writeName("A");
                dict.writeDictionary(attributes -> {
                    attributes.writeName("O");
                    attributes.writeName("Table");
                    attributes.writeName("Scope");
                    attributes.writeName(element.scope);
                });
            }
            dict.writeName("K");
            if (!element.ordered.isEmpty()) {
                // The sort is stable: kids of one key stay in the order they came.
                element.ordered.sort(Comparator.comparingLong(Kid::key));
                dict.writeArray(kids -> {
                    element.ordered.forEach(kid -> kid.write.accept(kids));
                    element.children.forEach(kids::writeReference);
                });
            } else if (element.reference != null) {
                dict.writeDictionary(k -> {
                    k.writeName("Type");
                    k.writeName("OBJR");
                    k.writeName("Obj");
                    k.writeReference(element.reference[0]);
                    k.writeName("Pg");
                    k.writeReference(element.reference[1]);
                });
            } else if (element.content != null) {
                Consumer<PdfTokenWriter> marked = k -> k.writeDictionary(mcr -> {
                    mcr.writeName("Type");
                    mcr.writeName("MCR");
                    mcr.writeName("Pg");
                    mcr.writeReference(element.content[0]);
                    mcr.writeName("MCID");
                    mcr.writeInteger(element.content[1]);
                });
                if (element.children.isEmpty()) {
                    marked.accept(dict);
                } else {
                    // Content and elements in it (a form field in a table cell or text box): both are kids, or the
                    // elements would be unreachable from the tree.
                    dict.writeArray(kids -> {
                        marked.accept(kids);
                        element.children.forEach(kids::writeReference);
                    });
                }
            } else {
                dict.writeArray(kids -> element.children.forEach(kids::writeReference));
            }
        });
    }

    private void writeParentTree(PdfTokenWriter tokens) {
        tokens.writeDictionary(dict -> {
            dict.writeName("Nums");
            // The keys in ascending order (a number tree): pages map to arrays, annotations to their element.
            TreeSet<Integer> keys = new TreeSet<>(parentTree.keySet());
            keys.addAll(annotationKeys.keySet());
            dict.writeArray(nums -> {
                for (int key : keys) {
                    nums.writeInteger(key);
                    Integer annotation = annotationKeys.get(key);
                    if (annotation != null) {
                        nums.writeReference(annotation);
                        continue;
                    }
                    nums.writeArray(entry -> parentTree.get(key).forEach(entry::writeReference));
                }
            });
        });
    }
}
