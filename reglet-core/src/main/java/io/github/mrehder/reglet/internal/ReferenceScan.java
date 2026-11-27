package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.Block;
import io.github.mrehder.reglet.Bookmark;
import io.github.mrehder.reglet.Field;
import io.github.mrehder.reglet.Footnote;
import io.github.mrehder.reglet.HeaderFooter;
import io.github.mrehder.reglet.Heading;
import io.github.mrehder.reglet.Hyperlink;
import io.github.mrehder.reglet.Inline;
import io.github.mrehder.reglet.ListBlock;
import io.github.mrehder.reglet.ListItem;
import io.github.mrehder.reglet.PageRefField;
import io.github.mrehder.reglet.Paragraph;
import io.github.mrehder.reglet.PortableDocument;
import io.github.mrehder.reglet.Section;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Compares the internal references of a document (a {@link Hyperlink} to {@code #name}, a
 * {@link PageRefField} and a {@code REF} field) with the bookmarks the document declares. A bookmark in a
 * header or footer is not a target for DOCX and ODT; the PDF records a destination for it. A bookmark in a
 * note is a target in all three formats. The writers use this to report a reference that leads nowhere
 * (OF-C03). Internal API.
 */
public final class ReferenceScan {
    /** What an internal reference of a document refers to. */
    public enum ReferenceKind {
        /** A {@link Hyperlink} with a {@code #name} target. */
        LINK,
        /** A {@link PageRefField} that names the page of a bookmark. */
        PAGE_REFERENCE,
        /** A general {@link Field} whose code is {@code REF name}. */
        FIELD_REFERENCE,
    }

    /** Why an internal reference does not reach a bookmark. */
    public enum ReferenceProblem {
        /** No bookmark of this name is in the document. */
        MISSING,
        /** The bookmark is only in a header or a footer. */
        BAND_ONLY,
    }

    /**
     * An internal reference whose target is missing or unreachable. {@link #message()} is the sentence a
     * writer reports after its own format name, so it starts lower-case and ends with the full stop.
     */
    public record UnresolvedReference(ReferenceKind kind, String name, ReferenceProblem problem) {
        public String message() {
            if (kind == ReferenceKind.LINK && problem == ReferenceProblem.MISSING) {
                return "the link to the bookmark '" + name + "' has no target in this document; the text is written, the link leads nowhere.";
            }
            if (kind == ReferenceKind.LINK) {
                return "the link to the bookmark '" + name + "' points into a header or footer, which no link can jump to; the text is written, the link leads nowhere.";
            }
            if (kind == ReferenceKind.PAGE_REFERENCE && problem == ReferenceProblem.MISSING) {
                return "the page reference to the bookmark '" + name + "' has no target in this document; the number is not resolved.";
            }
            if (kind == ReferenceKind.FIELD_REFERENCE) {
                return "the REF field to the bookmark '" + name + "' has no target in this document; the result is not resolved.";
            }
            return "the page reference to the bookmark '" + name + "' points into a header or footer, which has no page of its own; the number is not resolved.";
        }
    }

    private enum Place { BODY, NOTE, BAND }

    private record Reference(ReferenceKind kind, String name) {}

    private ReferenceScan() {}

    /** The unresolved references (body, notes, bands) in document order; a name is reported once per kind. */
    public static List<UnresolvedReference> find(PortableDocument document) {
        return find(document, false);
    }

    /** As {@link #find(PortableDocument)}; {@code bandBookmarksAreTargets} lets links reach band bookmarks (PDF). */
    public static List<UnresolvedReference> find(PortableDocument document, boolean bandBookmarksAreTargets) {
        BookmarkNames names = new BookmarkNames();
        List<Reference> references = new ArrayList<>();
        collect(document, names, references);
        List<UnresolvedReference> unresolved = new ArrayList<>();
        Set<Reference> reported = new HashSet<>();
        for (Reference reference : references) {
            if (names.isTarget(reference.name(), reference.kind(), bandBookmarksAreTargets)) {
                continue;
            }
            ReferenceProblem problem = names.onlyInBand(reference.name()) ? ReferenceProblem.BAND_ONLY : ReferenceProblem.MISSING;
            if (reported.add(reference)) {
                unresolved.add(new UnresolvedReference(reference.kind(), reference.name(), problem));
            }
        }
        return unresolved;
    }

    /** The bookmarks that only a header or a footer declares, in name order. */
    public static List<String> bandOnlyBookmarks(PortableDocument document) {
        BookmarkNames names = new BookmarkNames();
        collect(document, names, null);
        return names.onlyInBands();
    }

    private static void collect(PortableDocument document, BookmarkNames names, List<Reference> references) {
        for (Section section : document.sections()) {
            blocks(section.blocks(), names, Place.BODY, references);
            for (HeaderFooter band : Bands.of(section)) {
                blocks(band.blocks(), names, Place.BAND, references);
            }
        }
    }

    private static void blocks(List<Block> blocks, BookmarkNames names, Place place, List<Reference> references) {
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                inlines(paragraph.inlines(), names, place, references);
            } else if (block instanceof Heading heading) {
                inlines(heading.inlines(), names, place, references);
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    blocks(item.blocks(), names, place, references);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        blocks(cell.blocks(), names, place, references);
                    }
                }
            }
        }
    }

    private static void inlines(List<Inline> inlines, BookmarkNames names, Place place, List<Reference> references) {
        for (Inline inline : inlines) {
            if (inline instanceof Bookmark bookmark) {
                names.add(bookmark.name(), place);
            } else if (inline instanceof Footnote note) {
                // A note of a header or footer stays a band note: the writers turn it into text there.
                blocks(note.blocks(), names, place == Place.BAND ? Place.BAND : Place.NOTE, references);
            } else if (inline instanceof Hyperlink hyperlink) {
                if (references != null && isInternal(hyperlink.target())) {
                    references.add(new Reference(ReferenceKind.LINK, hyperlink.target().substring(1)));
                }
                inlines(hyperlink.inlines(), names, place, references);
            } else if (inline instanceof PageRefField pageRef) {
                if (references != null) {
                    references.add(new Reference(ReferenceKind.PAGE_REFERENCE, pageRef.bookmarkName()));
                }
            } else if (inline instanceof Field field) {
                String name = refTarget(field.instruction());
                if (name != null && references != null) {
                    references.add(new Reference(ReferenceKind.FIELD_REFERENCE, name));
                }
            }
        }
    }

    private static boolean isInternal(String target) {
        return target.length() > 1 && target.charAt(0) == '#';
    }

    /** The bookmark a {@code REF} field code names, or null for another field code (the name may be quoted). */
    public static String refTarget(String instruction) {
        List<String> tokens = tokens(instruction);
        if (tokens.size() < 2 || !tokens.get(0).equalsIgnoreCase("REF")) {
            return null;
        }
        String name = tokens.get(1);
        return name.isEmpty() || name.charAt(0) == '\\' ? null : name;
    }

    /** The tokens of a field code, with quoted names as one token. */
    private static List<String> tokens(String instruction) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < instruction.length(); i++) {
            char character = instruction.charAt(i);
            if (character == '"') {
                quoted = !quoted;
                continue;
            }
            if (!quoted && NetChar.isWhiteSpace(character)) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }
            current.append(character);
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    /** The bookmarks of a document, kept apart by the place that declares them. */
    private static final class BookmarkNames {
        private final Set<String> body = new HashSet<>();
        private final Set<String> notes = new HashSet<>();
        private final Set<String> bands = new HashSet<>();

        void add(String name, Place place) {
            switch (place) {
                case BAND -> bands.add(name);
                case NOTE -> notes.add(name);
                default -> body.add(name);
            }
        }

        /** Whether a reference may point at a bookmark of that name; a REF field also reaches a band bookmark. */
        boolean isTarget(String name, ReferenceKind kind, boolean bandBookmarksAreTargets) {
            return body.contains(name) || notes.contains(name)
                || (bands.contains(name) && (bandBookmarksAreTargets || kind == ReferenceKind.FIELD_REFERENCE));
        }

        boolean onlyInBand(String name) {
            return bands.contains(name) && !body.contains(name) && !notes.contains(name);
        }

        List<String> onlyInBands() {
            TreeSet<String> names = new TreeSet<>(bands);
            names.removeAll(body);
            names.removeAll(notes);
            return List.copyOf(names);
        }
    }
}
