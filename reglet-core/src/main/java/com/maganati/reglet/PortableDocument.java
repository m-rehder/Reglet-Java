package com.maganati.reglet;

import com.maganati.reglet.internal.DocumentMetrics;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable root object of a document: metadata, default style and at least one section. A built document can be written to several formats in parallel. */
public final class PortableDocument implements Cloneable {
    private List<ParagraphStyle> styles = List.of();
    private List<CharacterStyle> characterStyles = List.of();
    private List<NumberingDefinition> numbering = List.of();
    private byte[] sourcePackage;
    private List<ParagraphStyle> sourceStyles;
    private List<CharacterStyle> sourceCharacterStyles;
    private Map<Block, Integer> sourceBlockOrigins;
    private boolean sourceHasUnmodelledContent;
    private List<String> sourceUnmodelledWarnings;

    private DocumentMetadata metadata;
    private List<Section> sections;
    private DocumentDefaults defaults = DocumentDefaults.DEFAULT;
    private DocumentDefaults sourceDefaults;
    private DocumentMetadata sourceMetadata;
    private List<Section> sourceSections;
    private boolean odfStyleNames;

    /** Creates a document with exactly one section. */
    public PortableDocument(DocumentMetadata metadata, Section section) {
        this(metadata, List.of(section));
    }

    /**
     * Creates a document with several sections.
     *
     * @throws IllegalArgumentException there is no section
     */
    public PortableDocument(DocumentMetadata metadata, Collection<Section> sections) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.sourceMetadata = metadata;
        this.sections = checkSections(sections);
        this.sourceSections = this.sections;
    }

    /** Creates a new fluent builder for a document. */
    public static PortableDocumentBuilder create() {
        return new PortableDocumentBuilder();
    }

    /** The document metadata. */
    public DocumentMetadata metadata() {
        return metadata;
    }

    /** Returns a copy with {@link #metadata()} set, e.g. to adjust a read document. */
    public PortableDocument withMetadata(DocumentMetadata value) {
        PortableDocument copy = copy();
        copy.metadata = Objects.requireNonNull(value, "metadata");
        return copy;
    }

    /** The sections of the document (at least one). */
    public List<Section> sections() {
        return sections;
    }

    /** Returns a copy with {@link #sections()} set. */
    public PortableDocument withSections(Collection<Section> value) {
        PortableDocument copy = copy();
        copy.sections = checkSections(value);
        return copy;
    }

    /** The document-wide default values (default style). */
    public DocumentDefaults defaults() {
        return defaults;
    }

    /** Returns a copy with {@link #defaults()} set. */
    public PortableDocument withDefaults(DocumentDefaults value) {
        PortableDocument copy = copy();
        copy.defaults = Objects.requireNonNull(value, "defaults");
        if (copy.sourceDefaults == null) {
            copy.sourceDefaults = value;
        }
        return copy;
    }

    /** Internal API: the metadata as it was when the document was created or read (change detection). */
    public DocumentMetadata sourceMetadata() {
        return sourceMetadata;
    }

    /** Internal API: the defaults as they were when the document was created or read (change detection). */
    public DocumentDefaults sourceDefaults() {
        return sourceDefaults != null ? sourceDefaults : DocumentDefaults.DEFAULT;
    }

    /** Internal API: the sections list as first set (change detection: reference equality means untouched). */
    public List<Section> sourceSections() {
        return sourceSections;
    }

    /** Computes the content statistics of the document (phase AE, AE02). */
    public DocumentStatistics statistics() {
        return DocumentMetrics.collect(this);
    }

    private static List<Section> checkSections(Collection<Section> sections) {
        List<Section> snapshot = List.copyOf(sections);
        if (snapshot.isEmpty()) {
            throw new IllegalArgumentException("A document requires at least one Section.");
        }
        return snapshot;
    }

    /** Named paragraph styles defined by the document (each with {@link ParagraphStyle#styleName()} set); empty means none. DOCX and ODT write the definitions, the PDF uses them for named style references. */
    public List<ParagraphStyle> styles() {
        return styles;
    }

    /** Returns a copy with {@link #styles()} set. */
    public PortableDocument withStyles(List<ParagraphStyle> value) {
        PortableDocument copy = copy();
        copy.styles = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /** Named character styles defined by the document (see {@link CharacterStyle}); empty means none. A run references a style by name ({@link TextRun#characterStyleName()}). */
    public List<CharacterStyle> characterStyles() {
        return characterStyles;
    }

    /** Returns a copy with {@link #characterStyles()} set. */
    public PortableDocument withCharacterStyles(List<CharacterStyle> value) {
        PortableDocument copy = copy();
        copy.characterStyles = value == null ? List.of() : List.copyOf(value);
        return copy;
    }

    /** The numbering definitions of the document (empty means none). A list references one by {@link ListBlock#numberingName()}; the writers reject a name that does not resolve. */
    public List<NumberingDefinition> numbering() {
        return numbering;
    }

    /** Returns a copy with {@link #numbering()} set. */
    public PortableDocument withNumbering(List<NumberingDefinition> value) {
        List<NumberingDefinition> definitions = value == null ? List.of() : List.copyOf(value);
        Set<String> names = new HashSet<>();
        for (NumberingDefinition definition : definitions) {
            if (!names.add(definition.name())) {
                throw new DocumentValidationException("Duplicate numbering definition '" + definition.name() + "'.", "Numbering");
            }
        }
        PortableDocument copy = copy();
        copy.numbering = definitions;
        return copy;
    }

    /** Internal API: opaque bytes of the source package the model was read from, used by the writers to carry over package parts they do not generate (round-trip preservation). Null for a model created from scratch. Do not modify. */
    public byte[] sourcePackage() {
        return sourcePackage;
    }

    /** Returns a copy with {@link #sourcePackage()} set. */
    public PortableDocument withSourcePackage(byte[] value) {
        PortableDocument copy = copy();
        copy.sourcePackage = value;
        return copy;
    }

    /** Internal API: the named styles as they were read from the source package (phase AC, AC01). */
    public List<ParagraphStyle> sourceStyles() {
        return sourceStyles;
    }

    /** Returns a copy with {@link #sourceStyles()} set. */
    public PortableDocument withSourceStyles(List<ParagraphStyle> value) {
        PortableDocument copy = copy();
        copy.sourceStyles = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Internal API: the named character styles as they were read from the source package. */
    public List<CharacterStyle> sourceCharacterStyles() {
        return sourceCharacterStyles;
    }

    /** Returns a copy with {@link #sourceCharacterStyles()} set. */
    public PortableDocument withSourceCharacterStyles(List<CharacterStyle> value) {
        PortableDocument copy = copy();
        copy.sourceCharacterStyles = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Internal API: for a document read from ODT, the source {@code content.xml} element index of every top-level block, keyed by identity (AF12). */
    public Map<Block, Integer> sourceBlockOrigins() {
        return sourceBlockOrigins;
    }

    /** Returns a copy with {@link #sourceBlockOrigins()} set. */
    public PortableDocument withSourceBlockOrigins(Map<Block, Integer> value) {
        PortableDocument copy = copy();
        copy.sourceBlockOrigins = value == null ? null : Collections.unmodifiableMap(new IdentityHashMap<>(value));
        return copy;
    }

    /** Internal API: whether the source package contained content the reader does not model (phase AF, AF09). */
    public boolean sourceHasUnmodelledContent() {
        return sourceHasUnmodelledContent;
    }

    /** Returns a copy with {@link #sourceHasUnmodelledContent()} set. */
    public PortableDocument withSourceHasUnmodelledContent(boolean value) {
        PortableDocument copy = copy();
        copy.sourceHasUnmodelledContent = value;
        return copy;
    }

    /** Internal API: the reader warnings that explain which source content was not modelled. */
    public List<String> sourceUnmodelledWarnings() {
        return sourceUnmodelledWarnings;
    }

    /** Returns a copy with {@link #sourceUnmodelledWarnings()} set. */
    public PortableDocument withSourceUnmodelledWarnings(List<String> value) {
        PortableDocument copy = copy();
        copy.sourceUnmodelledWarnings = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Internal API: whether the style names are those of an ODT file (set by the ODT reader): LibreOffice's names for Word's built-in styles ("Quotations", "Footnote") then become Word's ids in DOCX; in any other document they are names of their own. */
    public boolean odfStyleNames() {
        return odfStyleNames;
    }

    /** Returns a copy with {@link #odfStyleNames()} set. */
    public PortableDocument withOdfStyleNames(boolean value) {
        PortableDocument copy = copy();
        copy.odfStyleNames = value;
        return copy;
    }

    private PortableDocument copy() {
        try {
            return (PortableDocument) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
