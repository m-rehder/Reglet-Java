package io.github.mrehder.reglet;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Optional document metadata. */
public final class DocumentMetadata implements Cloneable {
    private String title;
    private String author;
    private String creator;
    private String subject;
    private List<String> keywords;
    private String language;
    private OffsetDateTime created;
    private Map<String, String> customProperties;
    private Map<String, String> variables;
    private MacroProject macroProject;
    private List<CustomXmlPart> customXmlParts;

    /** Creates an instance with default values. */
    public DocumentMetadata() {}

    /** Title of the document. */
    public String title() {
        return title;
    }

    /** Returns a copy with {@link #title()} set. */
    public DocumentMetadata withTitle(String value) {
        DocumentMetadata copy = copy();
        copy.title = value;
        return copy;
    }

    /** Author or creator. */
    public String author() {
        return author;
    }

    /** Returns a copy with {@link #author()} set. */
    public DocumentMetadata withAuthor(String value) {
        DocumentMetadata copy = copy();
        copy.author = value;
        return copy;
    }

    /** The application that created the document. Written to PDF as Info {@code /Creator} and XMP {@code xmp:CreatorTool}; DOCX and ODT do not store it. */
    public String creator() {
        return creator;
    }

    /** Returns a copy with {@link #creator()} set. */
    public DocumentMetadata withCreator(String value) {
        DocumentMetadata copy = copy();
        copy.creator = value;
        return copy;
    }

    /** Subject. */
    public String subject() {
        return subject;
    }

    /** Returns a copy with {@link #subject()} set. */
    public DocumentMetadata withSubject(String value) {
        DocumentMetadata copy = copy();
        copy.subject = value;
        return copy;
    }

    /** Keywords. */
    public List<String> keywords() {
        return keywords;
    }

    /** Returns a copy with {@link #keywords()} set. */
    public DocumentMetadata withKeywords(List<String> value) {
        DocumentMetadata copy = copy();
        copy.keywords = value == null ? null : List.copyOf(value);
        return copy;
    }

    /** Language (e.g. {@code en-GB}). */
    public String language() {
        return language;
    }

    /** Returns a copy with {@link #language()} set. */
    public DocumentMetadata withLanguage(String value) {
        DocumentMetadata copy = copy();
        copy.language = value;
        return copy;
    }

    /** Creation time. */
    public OffsetDateTime created() {
        return created;
    }

    /** Returns a copy with {@link #created()} set. */
    public DocumentMetadata withCreated(OffsetDateTime value) {
        DocumentMetadata copy = copy();
        copy.created = value;
        return copy;
    }

    /** Custom properties (name → value) in insertion order. Written in DOCX as {@code docProps/custom.xml}, in ODT as {@code meta:user-defined} and in PDF as non-standard entries of the Info dictionary. */
    public Map<String, String> customProperties() {
        return customProperties;
    }

    /** Returns a copy with {@link #customProperties()} set. */
    public DocumentMetadata withCustomProperties(Map<String, String> value) {
        DocumentMetadata copy = copy();
        copy.customProperties = value == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(value));
        return copy;
    }

    /** Document variables (name → value) that {@link DocVariableField} refers to. Written in DOCX as {@code w:docVars} and in ODT as {@code text:user-field-decl}; the PDF resolves the fields with them. */
    public Map<String, String> variables() {
        return variables;
    }

    /** Returns a copy with {@link #variables()} set. */
    public DocumentMetadata withVariables(Map<String, String> value) {
        DocumentMetadata copy = copy();
        copy.variables = value == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(value));
        return copy;
    }

    /** The VBA project (DOCX only, ADR-0028). Opaque bytes, never executed; the DOCX reader fills it only with {@code DocxReadOptions.keepMacros}. Setting it makes the DOCX writer produce a macro-enabled package. */
    public MacroProject macroProject() {
        return macroProject;
    }

    /** Returns a copy with {@link #macroProject()} set. */
    public DocumentMetadata withMacroProject(MacroProject value) {
        DocumentMetadata copy = copy();
        copy.macroProject = value;
        return copy;
    }

    /** Custom XML parts, written to DOCX as {@code customXml/itemN.xml} and read back from there. ODT and PDF do not store them. */
    public List<CustomXmlPart> customXmlParts() {
        return customXmlParts;
    }

    /** Returns a copy with {@link #customXmlParts()} set. */
    public DocumentMetadata withCustomXmlParts(List<CustomXmlPart> value) {
        DocumentMetadata copy = copy();
        copy.customXmlParts = value == null ? null : List.copyOf(value);
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof DocumentMetadata other && Objects.equals(title, other.title) && Objects.equals(author, other.author) && Objects.equals(creator, other.creator) && Objects.equals(subject, other.subject) && Objects.equals(keywords, other.keywords) && Objects.equals(language, other.language) && Objects.equals(created, other.created) && Objects.equals(customProperties, other.customProperties) && Objects.equals(variables, other.variables) && Objects.equals(macroProject, other.macroProject) && Objects.equals(customXmlParts, other.customXmlParts);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, author, creator, subject, keywords, language, created, customProperties, variables, macroProject, customXmlParts);
    }

    private DocumentMetadata copy() {
        try {
            return (DocumentMetadata) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
