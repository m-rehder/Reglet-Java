package com.maganati.reglet.docx;

import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.Comment;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.NoteKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TrackedChange;
import com.maganati.reglet.internal.HeadingScan;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * Mutable state during writing of WordprocessingML content (fresh document or template): image relationships, list
 * state, drawing IDs and header/footer context.
 */
final class DocxWriteContext {
    /** A numbering definition a list uses, with its numId. */
    record UsedNumbering(NumberingDefinition definition, int numId) {}

    /** A note with the id it has in its notes part. */
    record NumberedNote(int id, Footnote note) {}

    /** The id and kind of a note reference. */
    record NoteReference(int id, NoteKind kind) {}

    private long nextDrawingId;
    private long nextBookmarkId;
    private long nextSdtId;
    private long nextRevisionId;
    private long nextFootnoteId;
    private long nextEndnoteId;
    private long nextCommentId;
    private final List<UsedNumbering> usedNumbering = new ArrayList<>();
    private final Map<String, Integer> numIds = new HashMap<>();
    private final int firstNumId;
    private final List<HeadingScan.Entry> headings = new ArrayList<>();
    private final List<NumberedNote> footnotes = new ArrayList<>();
    private final List<NumberedNote> endnotes = new ArrayList<>();
    private final Map<Footnote, NoteReference> noteIds = new IdentityHashMap<>();
    private final Set<DocxPackageBuilder.NoteId> preservedNoteIds = new HashSet<>();

    /** Relationship IDs of the images in the part currently being written. */
    Map<ImageBlock, String> imageRelationships;

    /** The relationship ids of the body's charts (ADR-0025). */
    Map<Chart, String> chartRelationships = Map.of();

    /** The parts and relationships of the body's embedded objects (ADR-0029). */
    Map<EmbeddedObject, DocxEmbeddedObjects.Parts> objectParts = Map.of();

    /** Relationship IDs of the hyperlinks (target → rId) in the part currently being written. */
    Map<String, String> hyperlinkRelationships;

    /** The values for the calculation of the general fields (AJ02); null writes the fields without a cached result. */
    FieldContext fields;

    final InvalidXmlCharacterBehavior xmlBehavior;

    final UnsupportedFeatureHandler handler;

    /** "header" or "footer" while one is being written. */
    String bandName;

    /** The named character styles of the document (ADR-0010). */
    List<CharacterStyle> characterStyles = List.of();

    /** The named paragraph styles of the document (ADR-0011). */
    List<ParagraphStyle> styles = List.of();

    /** The named paragraph styles as they were read; an edit in {@link #styles} is resolved against them (ADR-0011). */
    List<ParagraphStyle> sourceStyles = List.of();

    /** The paragraph whose runs are being written (ADR-0010); null outside a paragraph. */
    ParagraphStyle paragraph;

    /** Current list level (0 = outside a list). */
    int listLevel;

    /** Rule for the spacing after paragraphs (lists, cells, headers/footers). */
    final ParagraphSpacing spacing = new ParagraphSpacing();

    /** The numbering definitions of the document (level lookup). */
    final NumberingLookup numbering;

    /** The comments of the body (ADR-0026) with the ids they get in the comments part, replies after their parent. */
    final Map<Comment, Integer> commentWordIds = new IdentityHashMap<>();

    /** The model ids of the comments that have an explicit {@code CommentEnd}; the others are points. */
    Set<Integer> commentEnded = Set.of();

    /** The comments whose range is open: model id → comment. */
    final Map<Integer, Comment> openComments = new HashMap<>();

    /** The tracked changes of the body (ADR-0027); the ones elsewhere are reported, not written. */
    final Set<TrackedChange> revisionBody = Collections.newSetFromMap(new IdentityHashMap<>());

    /** The model ids of the tracked changes that have an explicit {@code TrackedChangeEnd}. */
    Set<Integer> revisionEnded = Set.of();

    /** The tracked changes whose range is open, outermost first. */
    final List<TrackedChange> openChanges = new ArrayList<>();

    /** Whether the {@code w:ins}/{@code w:del} elements of the open changes are currently written. */
    boolean revisionElementsOpen = true;

    private final Map<String, Integer> bookmarkIds = new HashMap<>();

    /** The names of the bookmarks that have an explicit end (a range, OF-C03). */
    Set<String> bookmarkRanges = Set.of();

    /** The bookmark ranges the protection leaves editable ({@code w:permStart}); empty when none. */
    Set<String> editableRanges = Set.of();

    private final Map<String, String> permissionIds = new HashMap<>();
    private final Map<String, String> bookmarkNames = new HashMap<>();
    private final Set<String> usedBookmarkNames = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    /** The document that is written, for the captions and index entries of a list block. */
    private PortableDocument document;

    DocxWriteContext(Map<ImageBlock, String> imageRelationships, InvalidXmlCharacterBehavior xmlBehavior, UnsupportedFeatureHandler handler) {
        this(imageRelationships, xmlBehavior, handler, 1, 1, 0, null, null, 1, 1, 1, 1, 1);
    }

    /**
     * Creates a context.
     *
     * @param firstNumId numId of the first generated list definition (default 1)
     * @param firstDrawingId first docPr ID (default 1)
     * @param firstBookmarkId first bookmark ID (default 0)
     */
    DocxWriteContext(Map<ImageBlock, String> imageRelationships, InvalidXmlCharacterBehavior xmlBehavior, UnsupportedFeatureHandler handler,
            int firstNumId, int firstDrawingId, int firstBookmarkId, Map<String, String> hyperlinkRelationships, NumberingLookup numbering,
            int firstSdtId, int firstRevisionId, int firstFootnoteId, int firstEndnoteId, int firstCommentId) {
        this.imageRelationships = imageRelationships;
        this.xmlBehavior = xmlBehavior;
        this.handler = handler;
        this.firstNumId = firstNumId;
        this.numbering = numbering != null ? numbering : new NumberingLookup(List.of());
        this.nextDrawingId = firstDrawingId;
        this.nextBookmarkId = firstBookmarkId;
        this.nextSdtId = firstSdtId;
        this.nextRevisionId = firstRevisionId;
        this.nextFootnoteId = firstFootnoteId;
        this.nextEndnoteId = firstEndnoteId;
        this.nextCommentId = firstCommentId;
        this.hyperlinkRelationships = hyperlinkRelationships != null ? hyperlinkRelationships : Map.of();
    }

    /** The definitions a list uses, in order of first use, with their numId. */
    List<UsedNumbering> usedNumbering() {
        return usedNumbering;
    }

    /**
     * The numId of the numbering definition of the list. Lists with the same definition share it, so Word continues
     * their numbering.
     *
     * @throws DocumentValidationException the list references an unknown definition
     */
    int numId(ListBlock list) {
        NumberingDefinition definition = numbering.definition(list);
        Integer existing = numIds.get(definition.name());
        if (existing != null) {
            return existing;
        }

        int numId = firstNumId + usedNumbering.size();
        numIds.put(definition.name(), numId);
        usedNumbering.add(new UsedNumbering(definition, numId));
        return numId;
    }

    private static int next(long value, String what) {
        if (value > Integer.MAX_VALUE) {
            throw new DocumentValidationException("DOCX: no " + what + " is available.");
        }
        return (int) value;
    }

    /** Unique docPr ID per drawing, unique in the document including the headers/footers. */
    int nextDrawingId() {
        return next(nextDrawingId++, "drawing ID");
    }

    /** Unique content control ({@code w:sdt}) ID for a cloned region. */
    int nextSdtId() {
        return next(nextSdtId++, "content control ID");
    }

    /** Unique ID for a cloned tracked change ({@code w:ins}, {@code w:del}, …). */
    int nextRevisionId() {
        return next(nextRevisionId++, "tracked change ID");
    }

    /** Unique ID for a cloned footnote. */
    int nextFootnoteId() {
        return next(nextFootnoteId++, "footnote ID");
    }

    /** Unique ID for a cloned endnote. */
    int nextEndnoteId() {
        return next(nextEndnoteId++, "endnote ID");
    }

    /** Unique ID for a cloned comment. */
    int nextCommentId() {
        return next(nextCommentId++, "comment ID");
    }

    /** Starts the editable range of a bookmark and returns its permission id. */
    String openPermission(String bookmarkName) {
        String id = "perm" + (permissionIds.size() + 1);
        permissionIds.put(bookmarkName, id);
        return id;
    }

    /** The permission id of an open editable range, or null. */
    String permissionId(String bookmarkName) {
        return permissionIds.get(bookmarkName);
    }

    /** Remembers the id of a bookmark start so its end finds it. */
    void openBookmark(String name, int id) {
        bookmarkIds.put(name, id);
    }

    /** The id of an open bookmark start, or null when no start of that name was written. */
    Integer bookmarkId(String name) {
        return bookmarkIds.get(name);
    }

    /** The name a bookmark has in the file; distinct model names stay distinct, Word ignores case. */
    String bookmarkName(String name) {
        String existing = bookmarkNames.get(name);
        if (existing != null) {
            return existing;
        }

        String clean = DocxPackageBuilder.docxBookmarkName(name);
        String unique = clean;
        for (int suffix = 2; !usedBookmarkNames.add(unique); suffix++) {
            unique = clean + "_" + suffix;
        }

        bookmarkNames.put(name, unique);
        return unique;
    }

    /** Returns the next unique bookmark ID. */
    int nextBookmarkId() {
        return next(nextBookmarkId++, "bookmark ID");
    }

    boolean hasFootnotes() {
        return !footnotes.isEmpty();
    }

    boolean hasEndnotes() {
        return !endnotes.isEmpty();
    }

    /** The footnotes with their assigned IDs in document order. */
    List<NumberedNote> footnotes() {
        return footnotes;
    }

    /** The endnotes with their assigned IDs in document order. */
    List<NumberedNote> endnotes() {
        return endnotes;
    }

    /**
     * The source note ids that could be kept. A preserved block may keep a note reference only when the referenced note
     * is in this set; otherwise the reference would point at another note after the notes part is regenerated.
     */
    Set<DocxPackageBuilder.NoteId> preservedNoteIds() {
        return preservedNoteIds;
    }

    /**
     * Assigns IDs to the notes (per kind). A note read from a DOCX keeps its source id when it is unique; notes without
     * one (or with a collision) get the next free id.
     */
    void prepareNotes(List<Footnote> notes) {
        Objects.requireNonNull(notes, "notes");

        Map<Footnote, Integer> footnoteIds = new IdentityHashMap<>();
        Map<Footnote, Integer> endnoteIds = new IdentityHashMap<>();
        Set<Integer> usedFootnotes = new HashSet<>();
        Set<Integer> usedEndnotes = new HashSet<>();

        // First pass: keep source ids, before new notes get ids.
        for (Footnote note : notes) {
            Integer sourceId = note.sourceId();
            if (sourceId == null || sourceId < 1) {
                continue;
            }

            if (note.kind() == NoteKind.ENDNOTE) {
                if (usedEndnotes.add(sourceId)) {
                    endnoteIds.put(note, sourceId);
                    preservedNoteIds.add(new DocxPackageBuilder.NoteId(true, sourceId));
                }
            } else if (usedFootnotes.add(sourceId)) {
                footnoteIds.put(note, sourceId);
                preservedNoteIds.add(new DocxPackageBuilder.NoteId(false, sourceId));
            }
        }

        // Second pass: assign a free id above the preserved maximum.
        int nextFootnote = usedFootnotes.isEmpty() ? 1 : Collections.max(usedFootnotes) + 1;
        int nextEndnote = usedEndnotes.isEmpty() ? 1 : Collections.max(usedEndnotes) + 1;
        for (Footnote note : notes) {
            if (note.kind() == NoteKind.ENDNOTE) {
                if (!endnoteIds.containsKey(note)) {
                    while (usedEndnotes.contains(nextEndnote)) {
                        nextEndnote++;
                    }
                    endnoteIds.put(note, nextEndnote++);
                }
            } else if (!footnoteIds.containsKey(note)) {
                while (usedFootnotes.contains(nextFootnote)) {
                    nextFootnote++;
                }
                footnoteIds.put(note, nextFootnote++);
            }
        }

        // Third pass: keep document order in the notes part.
        for (Footnote note : notes) {
            if (note.kind() == NoteKind.ENDNOTE) {
                int id = endnoteIds.get(note);
                endnotes.add(new NumberedNote(id, note));
                noteIds.put(note, new NoteReference(id, NoteKind.ENDNOTE));
            } else {
                int id = footnoteIds.get(note);
                footnotes.add(new NumberedNote(id, note));
                noteIds.put(note, new NoteReference(id, NoteKind.FOOTNOTE));
            }
        }
    }

    /** The assigned ID and kind for a note, or null if unknown. */
    NoteReference noteReference(Footnote note) {
        return noteIds.get(note);
    }

    /** The headings of the document (for a table of contents). */
    List<HeadingScan.Entry> headings() {
        return headings;
    }

    /** The document that is written. */
    PortableDocument document() {
        return document;
    }

    /** Collects the headings for a table of contents. */
    void prepareHeadings(PortableDocument document) {
        Objects.requireNonNull(document, "document");
        this.document = document;
        headings.addAll(HeadingScan.collect(document, 6));
    }
}
