package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfBoolean;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfNull;
import com.maganati.reglet.pdf.internal.PdfOutlines;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfReal;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * Extracts and merges pages of PDF files without re-rendering them: the page objects and what they use are copied.
 * Signatures do not survive: their values are left out and the signature fields stay empty.
 */
public final class PdfPageOperations {
    private static final List<String> INHERITABLE_KEYS = List.of("Resources", "MediaBox", "CropBox", "Rotate");
    private static final int DROPPED = -1;

    private PdfPageOperations() {}

    private record Source(PdfFile file, List<PdfPages.PageRef> pages) {}

    /** An object of one source file (PdfFile compares by reference). */
    private record Key(PdfFile file, int number) {}

    /** Extracts the pages fromPage..toPage (1-based, inclusive). */
    public static void extract(InputStream source, int fromPage, int toPage, OutputStream destination) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(destination, "destination");
        if (fromPage < 1) {
            throw new IllegalArgumentException("fromPage must be at least 1.");
        }
        if (toPage < fromPage) {
            throw new IllegalArgumentException("toPage must be at least fromPage.");
        }
        byte[] result = ReaderGuard.run("PDF", () -> {
            PdfFile file = load(source);
            List<PdfPages.PageRef> all = PdfPages.collectPages(file);
            if (toPage > all.size()) {
                throw new DocumentValidationException("The PDF has only " + all.size() + " pages.");
            }
            return write(List.of(new Source(file, all.subList(fromPage - 1, toPage))), file, file, null);
        });
        destination.write(result);
    }

    /** Extracts the given pages (1-based) in the given order; a page may repeat. */
    public static void extract(InputStream source, List<Integer> pages, OutputStream destination) throws IOException {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(pages, "pages");
        Objects.requireNonNull(destination, "destination");
        byte[] result = ReaderGuard.run("PDF", () -> {
            PdfFile file = load(source);
            List<PdfPages.PageRef> all = PdfPages.collectPages(file);
            List<PdfPages.PageRef> selected = new ArrayList<>(pages.size());
            for (int page : pages) {
                if (page < 1 || page > all.size()) {
                    throw new DocumentValidationException("Page " + page + " is outside 1.." + all.size() + ".");
                }
                selected.add(all.get(page - 1));
            }
            return write(List.of(new Source(file, selected)), file, file, null);
        });
        destination.write(result);
    }

    /** Appends the pages of all sources in order; metadata comes from the first. */
    public static void merge(Iterable<InputStream> sources, OutputStream destination) throws IOException {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(destination, "destination");
        byte[] result = ReaderGuard.run("PDF", () -> {
            List<Source> documents = new ArrayList<>();
            for (InputStream source : sources) {
                Objects.requireNonNull(source, "source");
                PdfFile file = load(source);
                documents.add(new Source(file, PdfPages.collectPages(file)));
            }
            return write(documents, documents.isEmpty() ? null : documents.get(0).file(), null, documents.stream().map(Source::file).toList());
        });
        destination.write(result);
    }

    private static PdfFile load(InputStream source) throws IOException {
        byte[] data = ReaderGuard.readAllBounded(source, "PDF");
        PdfFile file = PdfFile.load(data);
        if (file.isEncrypted()) {
            throw new UnsupportedFeatureException("Page operations do not support encrypted PDF files; decrypt the file with PdfRewriter first.");
        }
        return file;
    }

    /** The copy state of one write: C# local functions over shared maps. */
    private static final class Copier {
        final PdfFileWriter writer;
        final Map<Key, Integer> map = new HashMap<>();
        final List<Object[]> queue = new ArrayList<>();
        final Set<Key> sourcePages = new HashSet<>();
        final Set<Key> copiedAnnotations = new HashSet<>();

        Copier(PdfFileWriter writer) {
            this.writer = writer;
        }

        int copyReference(PdfFile file, int oldNumber) {
            Key key = new Key(file, oldNumber);
            Integer existing = map.get(key);
            if (existing != null) {
                return existing;
            }
            if (sourcePages.contains(key)) {
                map.put(key, DROPPED);
                return DROPPED;
            }
            PdfValue value = file.object(oldNumber);
            // References to pages that are not copied (e.g. a link or an annotation's /P to another page) and to page tree
            // nodes are dropped; following them would pull the complete source document into the result.
            if (value instanceof PdfDictionary dictionary) {
                String type = file.name(dictionary.get("Type"));
                if ("Page".equals(type) || "Pages".equals(type)) {
                    map.put(key, DROPPED);
                    return DROPPED;
                }
            }
            int newNumber = writer.reserveObject();
            map.put(key, newNumber);
            queue.add(new Object[] {file, newNumber, value});
            return newNumber;
        }

        PdfValue remap(PdfFile file, PdfValue value) {
            ReaderGuard.ensureStack();
            if (value instanceof PdfReference reference) {
                int number = copyReference(file, reference.objectNumber());
                return number != DROPPED ? new PdfReference(number) : PdfValue.NULL;
            }
            if (value instanceof PdfArray array) {
                return new PdfArray(array.items().stream().map(item -> remap(file, item)).toList());
            }
            if (value instanceof PdfDictionary dictionary) {
                Map<String, PdfValue> entries = new LinkedHashMap<>();
                dictionary.entries().forEach((key, item) -> {
                    if (!leavesCopiedAnnotations(file, dictionary, key, item) && !isBrokenSignature(file, dictionary, key, item)) {
                        entries.put(key, remap(file, item));
                    }
                });
                return new PdfDictionary(entries);
            }
            if (value instanceof PdfStreamValue stream) {
                return new PdfStreamValue((PdfDictionary) remap(file, stream.dictionary()), stream.raw());
            }
            return value;
        }

        // A form field or comment thread links annotations across pages and would carry their data along.
        private boolean leavesCopiedAnnotations(PdfFile file, PdfDictionary dictionary, String key, PdfValue value) {
            return (key.equals("Parent") || key.equals("Popup") || key.equals("IRT")) && value instanceof PdfReference target && dictionary.get("Rect") != null
                    && dictionary.get("Subtype") != null && !copiedAnnotations.contains(new Key(file, target.objectNumber()));
        }
    }

    private record Named(String name, PdfValue value) {}

    private static byte[] write(List<Source> documents, PdfFile metadataSource, PdfFile outlineSource, List<PdfFile> mergeOutlineSources) {
        // Buffered so that a failure leaves nothing in the caller's stream.
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfFileWriter writer = new PdfFileWriter(buffer);
        int pagesObject = writer.reserveObject();
        int catalogObject = writer.reserveObject();
        Copier copier = new Copier(writer);
        Set<Integer> pageNumbers = new HashSet<>();
        List<Integer> newPages = new ArrayList<>();
        Map<Integer, Integer> outlinePageMap = new HashMap<>();
        Map<Key, Integer> mergedPageMap = new HashMap<>();
        // Every page of a source, also one without /Type: only the selected ones are copied.
        for (Source document : documents) {
            for (PdfPages.PageRef page : PdfPages.collectPages(document.file())) {
                copier.sourcePages.add(new Key(document.file(), page.page()));
            }
        }
        for (Source document : documents) {
            PdfFile file = document.file();
            for (PdfPages.PageRef page : document.pages()) {
                PdfDictionary pageDictionary = file.dictionary(file.object(page.page()));
                PdfArray annotations = pageDictionary != null ? file.array(pageDictionary.get("Annots")) : null;
                if (annotations != null) {
                    for (PdfValue annotation : annotations.items()) {
                        if (annotation instanceof PdfReference reference) {
                            copier.copiedAnnotations.add(new Key(file, reference.objectNumber()));
                        }
                    }
                }
                int newNumber = writer.reserveObject();
                pageNumbers.add(newNumber);
                newPages.add(newNumber);
                // References to a copied page (annotation /P, link destinations) point to its copy.
                copier.map.putIfAbsent(new Key(file, page.page()), newNumber);
                copier.queue.add(new Object[] {file, newNumber, buildPage(file, page.page(), page.inherited())});
                mergedPageMap.put(new Key(file, page.page()), newNumber);
                if (outlineSource != null && file == outlineSource) {
                    outlinePageMap.put(page.page(), newNumber);
                }
            }
        }
        // AF17: carry the metadata (Info dictionary and catalog XMP stream) of the reference source.
        Integer infoObject = null;
        Integer metadataObject = null;
        PdfValue outputIntents = null;
        // The copied pages lose the structure tree, so a PDF/UA claim of the metadata goes.
        boolean dropsUaClaim = false;
        if (metadataSource != null) {
            if (metadataSource.trailer().get("Info") instanceof PdfReference infoReference) {
                infoObject = copier.copyReference(metadataSource, infoReference.objectNumber());
            }
            PdfDictionary sourceCatalog = metadataSource.dictionary(metadataSource.trailer().get("Root"));
            if (sourceCatalog != null && sourceCatalog.get("Metadata") instanceof PdfReference metadataReference) {
                // A PDF/A claim survives only when every page comes from the same PDF/A part; the output intent goes with it.
                // Otherwise the metadata would promise too much.
                Integer part = PdfAIdentity.part(metadataSource);
                if (part == null || documents.stream().allMatch(document -> part.equals(PdfAIdentity.part(document.file())))) {
                    metadataObject = copier.copyReference(metadataSource, metadataReference.objectNumber());
                    dropsUaClaim = PdfAIdentity.claimsPdfUA(metadataSource);
                    PdfValue intents = sourceCatalog.get("OutputIntents");
                    if (part != null && intents != null) {
                        outputIntents = copier.remap(metadataSource, intents);
                    }
                }
            }
        }
        // AF17: carry the reference source's embedded-file name tree (filespecs + streams).
        List<Named> embeddedFiles = null;
        Integer embeddedNamesObject = null;
        PdfValue associatedFiles = null;
        if (outlineSource != null) {
            embeddedFiles = collectEmbeddedFiles(outlineSource);
            if (!embeddedFiles.isEmpty()) {
                // PDF/A-3 (6.8) links every embedded file through the catalog's /AF array.
                PdfDictionary catalog = outlineSource.dictionary(outlineSource.trailer().get("Root"));
                PdfValue af = catalog != null ? catalog.get("AF") : null;
                if (af != null) {
                    associatedFiles = copier.remap(outlineSource, af);
                }
                embeddedNamesObject = writer.reserveObject();
                for (int index = 0; index < embeddedFiles.size(); index++) {
                    embeddedFiles.set(index, new Named(embeddedFiles.get(index).name(), copier.remap(outlineSource, embeddedFiles.get(index).value())));
                }
            }
        }
        for (int index = 0; index < copier.queue.size(); index++) {
            PdfFile file = (PdfFile) copier.queue.get(index)[0];
            int newNumber = (Integer) copier.queue.get(index)[1];
            PdfValue remapped = copier.remap(file, (PdfValue) copier.queue.get(index)[2]);
            if (remapped instanceof PdfDictionary page && pageNumbers.contains(newNumber)) {
                Map<String, PdfValue> entries = new LinkedHashMap<>(page.entries());
                entries.put("Parent", new PdfReference(pagesObject));
                remapped = new PdfDictionary(entries);
            }
            if (remapped instanceof PdfStreamValue stream && dropsUaClaim && Integer.valueOf(newNumber).equals(metadataObject)) {
                // Written decoded, so a compressed XMP loses its claim too.
                Map<String, PdfValue> entries = new LinkedHashMap<>(stream.dictionary().entries());
                entries.keySet().removeAll(List.of("Filter", "DecodeParms"));
                writer.writeStreamObject(newNumber, PdfAIdentity.withoutPdfUA(file.decodeStream((PdfStreamValue) copier.queue.get(index)[2])),
                        serializeDictionary(new PdfDictionary(entries)));
            } else if (remapped instanceof PdfStreamValue stream) {
                writer.writeStreamObject(newNumber, stream.raw(), serializeDictionary(stream.dictionary()));
            } else {
                PdfValue body = remapped;
                writer.writeObject(newNumber, tokens -> writeValue(tokens, body));
            }
        }
        writer.writeObject(pagesObject, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("Pages");
            dictionary.writeName("Count");
            dictionary.writeInteger(newPages.size());
            dictionary.writeName("Kids");
            dictionary.writeArray(array -> newPages.forEach(array::writeReference));
        }));
        Integer outlineObject = outlineSource != null
                ? writeOutline(writer, filterOutline(PdfOutlines.readOutlineTree(outlineSource), page -> outlinePageMap.get(page)))
                : writeMergedOutline(writer, mergeOutlineSources, mergedPageMap);
        Integer destNamesObject = outlineSource == null ? null : writeNamedDestinations(writer, PdfOutlines.collectNamedDestinations(outlineSource), outlinePageMap);
        if (embeddedFiles != null && !embeddedFiles.isEmpty() && embeddedNamesObject != null) {
            List<Named> files = embeddedFiles;
            writer.writeObject(embeddedNamesObject, tokens -> tokens.writeDictionary(dictionary -> {
                dictionary.writeName("Names");
                dictionary.writeArray(array -> {
                    for (Named file : files) {
                        array.writeLiteralString(file.name());
                        writeValue(array, file.value());
                    }
                });
            }));
        }
        Integer metadata = metadataObject;
        PdfValue intents = outputIntents;
        PdfValue af = associatedFiles;
        Integer embeddedNames = embeddedNamesObject;
        writer.writeObject(catalogObject, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("Catalog");
            dictionary.writeName("Pages");
            dictionary.writeReference(pagesObject);
            if (metadata != null) {
                dictionary.writeName("Metadata");
                dictionary.writeReference(metadata);
            }
            if (intents != null) {
                dictionary.writeName("OutputIntents");
                writeValue(dictionary, intents);
            }
            if (af != null) {
                dictionary.writeName("AF");
                writeValue(dictionary, af);
            }
            if (outlineObject != null) {
                dictionary.writeName("Outlines");
                dictionary.writeReference(outlineObject);
            }
            if (destNamesObject != null || embeddedNames != null) {
                dictionary.writeName("Names");
                dictionary.writeDictionary(entries -> {
                    if (destNamesObject != null) {
                        entries.writeName("Dests");
                        entries.writeReference(destNamesObject);
                    }
                    if (embeddedNames != null) {
                        entries.writeName("EmbeddedFiles");
                        entries.writeReference(embeddedNames);
                    }
                });
            }
        }));
        PdfAIdentity.FileId id = metadataSource == null ? new PdfAIdentity.FileId(null, null) : PdfAIdentity.fileId(metadataSource);
        writer.complete(catalogObject, infoObject, id.original(), id.changing(), null);
        return buffer.toByteArray();
    }

    private static final class OutlineEntry {
        final int number;
        final PdfOutlines.OutlineNode node;
        final int parent;
        Integer prev;
        Integer next;
        Integer first;
        Integer last;
        int count;

        OutlineEntry(int number, PdfOutlines.OutlineNode node, int parent) {
            this.number = number;
            this.node = node;
            this.parent = parent;
        }
    }

    private record Reserved(Integer first, Integer last, int count) {}

    private static Integer writeOutline(PdfFileWriter writer, List<PdfOutlines.OutlineNode> nodes) {
        if (nodes.isEmpty()) {
            return null;
        }
        int root = writer.reserveObject();
        Map<Integer, OutlineEntry> entries = new LinkedHashMap<>();
        Reserved reserved = reserveOutline(nodes, root, writer, entries);
        for (OutlineEntry entry : entries.values()) {
            writer.writeObject(entry.number, tokens -> tokens.writeDictionary(dictionary -> {
                dictionary.writeName("Title");
                dictionary.writeLiteralString(entry.node.title());
                dictionary.writeName("Parent");
                dictionary.writeReference(entry.parent);
                if (entry.prev != null) {
                    dictionary.writeName("Prev");
                    dictionary.writeReference(entry.prev);
                }
                if (entry.next != null) {
                    dictionary.writeName("Next");
                    dictionary.writeReference(entry.next);
                }
                dictionary.writeName("Dest");
                dictionary.writeArray(destination -> {
                    destination.writeReference(entry.node.pageObject());
                    destination.writeName("XYZ");
                    destination.writeNumber(0);
                    destination.writeNumber(entry.node.y());
                    destination.writeNumber(0);
                });
                if (entry.first != null && entry.last != null) {
                    dictionary.writeName("First");
                    dictionary.writeReference(entry.first);
                    dictionary.writeName("Last");
                    dictionary.writeReference(entry.last);
                    dictionary.writeName("Count");
                    dictionary.writeInteger(entry.count);
                }
            }));
        }
        writer.writeObject(root, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Type");
            dictionary.writeName("Outlines");
            dictionary.writeName("First");
            dictionary.writeReference(reserved.first());
            dictionary.writeName("Last");
            dictionary.writeReference(reserved.last());
            dictionary.writeName("Count");
            dictionary.writeInteger(reserved.count());
        }));
        return root;
    }

    private static Reserved reserveOutline(List<PdfOutlines.OutlineNode> nodes, int parent, PdfFileWriter writer, Map<Integer, OutlineEntry> entries) {
        ReaderGuard.ensureStack();
        Integer first = null;
        Integer last = null;
        Integer previous = null;
        int count = 0;
        for (PdfOutlines.OutlineNode node : nodes) {
            int number = writer.reserveObject();
            OutlineEntry entry = new OutlineEntry(number, node, parent);
            entry.prev = previous;
            entries.put(number, entry);
            if (previous != null) {
                entries.get(previous).next = number;
            }
            if (first == null) {
                first = number;
            }
            last = number;
            count++;
            if (!node.children().isEmpty()) {
                Reserved child = reserveOutline(node.children(), number, writer, entries);
                entry.first = child.first();
                entry.last = child.last();
                entry.count = child.count();
                count += child.count();
            }
            previous = number;
        }
        return new Reserved(first, last, count);
    }

    private static List<PdfOutlines.OutlineNode> filterOutline(List<PdfOutlines.OutlineNode> nodes, IntFunction<Integer> pageMap) {
        ReaderGuard.ensureStack();
        List<PdfOutlines.OutlineNode> result = new ArrayList<>();
        for (PdfOutlines.OutlineNode node : nodes) {
            List<PdfOutlines.OutlineNode> children = filterOutline(node.children(), pageMap);
            Integer page = node.pageObject() >= 0 ? pageMap.apply(node.pageObject()) : null;
            if (page != null) {
                result.add(new PdfOutlines.OutlineNode(node.title(), page, node.y(), children));
            } else {
                result.addAll(children);
            }
        }
        return result;
    }

    private static Integer writeMergedOutline(PdfFileWriter writer, List<PdfFile> sources, Map<Key, Integer> pageMap) {
        if (sources == null) {
            return null;
        }
        List<PdfOutlines.OutlineNode> nodes = new ArrayList<>();
        for (PdfFile source : sources) {
            nodes.addAll(filterOutline(PdfOutlines.readOutlineTree(source), page -> pageMap.get(new Key(source, page))));
        }
        return writeOutline(writer, nodes);
    }

    private static List<Named> collectEmbeddedFiles(PdfFile file) {
        List<Named> items = new ArrayList<>();
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        PdfDictionary names = catalog != null ? file.dictionary(catalog.get("Names")) : null;
        if (names != null) {
            collectFilespecTree(file, names.get("EmbeddedFiles"), items, new HashSet<>());
        }
        return items;
    }

    private static void collectFilespecTree(PdfFile file, PdfValue value, List<Named> items, Set<Integer> visited) {
        ReaderGuard.ensureStack();
        PdfDictionary tree = file.dictionary(value);
        if (tree == null) {
            return;
        }
        PdfArray array = file.array(tree.get("Names"));
        if (array != null) {
            for (int index = 0; index + 1 < array.items().size(); index += 2) {
                if (array.items().get(index) instanceof PdfString name) {
                    items.add(new Named(PdfTextString.decode(name.bytes()), array.items().get(index + 1)));
                }
            }
        }
        PdfArray kids = file.array(tree.get("Kids"));
        if (kids != null) {
            for (PdfValue kid : kids.items()) {
                if (kid instanceof PdfReference reference && visited.add(reference.objectNumber())) {
                    collectFilespecTree(file, reference, items, visited);
                }
            }
        }
    }

    private static Integer writeNamedDestinations(PdfFileWriter writer, List<PdfOutlines.NamedDestination> items, Map<Integer, Integer> pageMap) {
        List<PdfOutlines.NamedDestination> kept = items.stream().filter(item -> pageMap.containsKey(item.pageObject())).toList();
        if (kept.isEmpty()) {
            return null;
        }
        int objectNumber = writer.reserveObject();
        writer.writeObject(objectNumber, tokens -> tokens.writeDictionary(dictionary -> {
            dictionary.writeName("Names");
            dictionary.writeArray(array -> {
                for (PdfOutlines.NamedDestination item : kept) {
                    array.writeLiteralString(item.name());
                    array.writeArray(destination -> {
                        destination.writeReference(pageMap.get(item.pageObject()));
                        destination.writeName("XYZ");
                        destination.writeNumber(0);
                        destination.writeNumber(item.y());
                        destination.writeNumber(0);
                    });
                }
            });
        }));
        return objectNumber;
    }

    private static PdfDictionary buildPage(PdfFile file, int pageNumber, PdfDictionary inherited) {
        PdfDictionary page = file.dictionary(file.object(pageNumber));
        if (page == null) {
            throw new DocumentValidationException("PDF page " + pageNumber + " is not a dictionary.");
        }
        Map<String, PdfValue> entries = new LinkedHashMap<>(page.entries());
        for (String key : INHERITABLE_KEYS) {
            PdfValue value = inherited.get(key);
            if (!entries.containsKey(key) && value != null) {
                entries.put(key, value);
            }
        }
        entries.put("Type", new PdfName("Page"));
        entries.remove("Parent");
        return new PdfDictionary(entries);
    }

    static String serializeDictionary(PdfDictionary dictionary) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PdfTokenWriter tokens = new PdfTokenWriter(buffer);
        dictionary.entries().forEach((key, value) -> {
            if (!key.equals("Length")) {
                tokens.writeParsedName(key);
                writeValue(tokens, value);
            }
        });
        return buffer.toString(StandardCharsets.US_ASCII);
    }

    static void writeValue(PdfTokenWriter writer, PdfValue value) {
        switch (value) {
            case PdfNull ignored -> writer.writeNull();
            case PdfBoolean bool -> writer.writeBoolean(bool.value());
            case PdfInteger integer -> writer.writeInteger(integer.value());
            case PdfReal real -> writer.writeExactNumber(real.value());
            case PdfString text -> writer.writeLiteralString(text.bytes());
            case PdfName name -> writer.writeParsedName(name.name());
            case PdfReference reference -> writer.writeReference(reference.objectNumber());
            case PdfArray array -> writer.writeArray(inner -> array.items().forEach(item -> writeValue(inner, item)));
            case PdfDictionary dictionary -> writer.writeDictionary(inner -> dictionary.entries().forEach((key, item) -> {
                inner.writeParsedName(key);
                writeValue(inner, item);
            }));
            case PdfStreamValue stream -> writeValue(writer, stream.dictionary());
            default -> {
            }
        }
    }

    /**
     * Whether an entry belongs to a signature the copy breaks: the signature value of a field (it covers the bytes of the
     * source file), the catalog's /Perms and /DSS, and the AcroForm's /SigFlags. Left out, the field stays as an empty
     * signature field; kept, viewers showed the document as tampered with.
     */
    static boolean isBrokenSignature(PdfFile file, PdfDictionary dictionary, String key, PdfValue value) {
        return switch (key) {
            case "V" -> {
                PdfDictionary target = file.dictionary(value);
                yield target != null && target.get("ByteRange") != null;
            }
            case "Perms", "DSS" -> dictionary.get("Type") instanceof PdfName type && type.name().equals("Catalog");
            case "SigFlags" -> dictionary.get("Fields") != null;
            default -> false;
        };
    }
}
