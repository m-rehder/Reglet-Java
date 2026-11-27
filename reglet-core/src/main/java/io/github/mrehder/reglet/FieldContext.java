package io.github.mrehder.reglet;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * The values a field calculation uses (phase AJ, AJ02): the document properties, the document variables,
 * the values of a mail merge, the text of the bookmarks, the page numbers and the date. The names are
 * compared case-insensitively, as in Word.
 */
public final class FieldContext implements Cloneable {
    /** A context without any values. */
    public static final FieldContext EMPTY = new FieldContext();

    private Map<String, Integer> sequences = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private Map<String, String> properties = Map.of();
    private Map<String, String> variables = Map.of();
    private Map<String, String> mergeValues = Map.of();
    private Map<String, String> bookmarks = Map.of();
    private Integer pageNumber;
    private Integer totalPages;
    private Integer sectionPages;
    private OffsetDateTime created;
    private OffsetDateTime saved;
    private OffsetDateTime printed;
    private OffsetDateTime now;

    /** Creates an empty context. */
    public FieldContext() {}

    /** The document properties ({@code DOCPROPERTY}). */
    public Map<String, String> properties() {
        return properties;
    }

    /** The document variables ({@code DOCVARIABLE}). */
    public Map<String, String> variables() {
        return variables;
    }

    /** The values of a mail merge ({@code MERGEFIELD}). */
    public Map<String, String> mergeValues() {
        return mergeValues;
    }

    /** The text of the bookmarks ({@code REF}). */
    public Map<String, String> bookmarks() {
        return bookmarks;
    }

    /** The current page number ({@code PAGE}); null when it is unknown. */
    public Integer pageNumber() {
        return pageNumber;
    }

    /** The total number of pages ({@code NUMPAGES}); null when it is unknown. */
    public Integer totalPages() {
        return totalPages;
    }

    /** The number of pages in the current section ({@code SECTIONPAGES}); null when unknown. */
    public Integer sectionPages() {
        return sectionPages;
    }

    /** The document creation time ({@code CREATEDATE}); null means unknown. */
    public OffsetDateTime created() {
        return created;
    }

    /** The last save time ({@code SAVEDATE}); null means unknown. */
    public OffsetDateTime saved() {
        return saved;
    }

    /** The last print time ({@code PRINTDATE}); null means unknown. */
    public OffsetDateTime printed() {
        return printed;
    }

    /** The date of the calculation ({@code DATE}); null means "now". */
    public OffsetDateTime now() {
        return now;
    }

    /** Returns a copy with {@link #properties()} set; a copy has its own sequence counters. */
    public FieldContext withProperties(Map<String, String> value) {
        FieldContext copy = fresh();
        copy.properties = snapshot(value);
        return copy;
    }

    /** Returns a copy with {@link #variables()} set. */
    public FieldContext withVariables(Map<String, String> value) {
        FieldContext copy = fresh();
        copy.variables = snapshot(value);
        return copy;
    }

    /** Returns a copy with {@link #mergeValues()} set. */
    public FieldContext withMergeValues(Map<String, String> value) {
        FieldContext copy = fresh();
        copy.mergeValues = snapshot(value);
        return copy;
    }

    /** Returns a copy with {@link #bookmarks()} set. */
    public FieldContext withBookmarks(Map<String, String> value) {
        FieldContext copy = fresh();
        copy.bookmarks = snapshot(value);
        return copy;
    }

    /** Returns a copy with {@link #pageNumber()} set. */
    public FieldContext withPageNumber(Integer value) {
        FieldContext copy = fresh();
        copy.pageNumber = value;
        return copy;
    }

    /** Returns a copy with {@link #totalPages()} set. */
    public FieldContext withTotalPages(Integer value) {
        FieldContext copy = fresh();
        copy.totalPages = value;
        return copy;
    }

    /** Returns a copy with {@link #sectionPages()} set. */
    public FieldContext withSectionPages(Integer value) {
        FieldContext copy = fresh();
        copy.sectionPages = value;
        return copy;
    }

    /** Returns a copy with {@link #created()} set. */
    public FieldContext withCreated(OffsetDateTime value) {
        FieldContext copy = fresh();
        copy.created = value;
        return copy;
    }

    /** Returns a copy with {@link #saved()} set. */
    public FieldContext withSaved(OffsetDateTime value) {
        FieldContext copy = fresh();
        copy.saved = value;
        return copy;
    }

    /** Returns a copy with {@link #printed()} set. */
    public FieldContext withPrinted(OffsetDateTime value) {
        FieldContext copy = fresh();
        copy.printed = value;
        return copy;
    }

    /** Returns a copy with {@link #now()} set. */
    public FieldContext withNow(OffsetDateTime value) {
        FieldContext copy = fresh();
        copy.now = value;
        return copy;
    }

    /** Internal API: the context with the text of the document's bookmarks, sharing the sequence counters. */
    public FieldContext withBookmarksShared(Map<String, String> value) {
        FieldContext copy = shared();
        copy.bookmarks = snapshot(value);
        return copy;
    }

    /** The number of the next {@code SEQ} field with the name; the counter belongs to the context. */
    public int nextSequenceValue(String name) {
        Objects.requireNonNull(name, "name");
        int value = sequences.getOrDefault(name, 0);
        if (value < Integer.MAX_VALUE) {
            value++;
        }
        sequences.put(name, value);
        return value;
    }

    /** The current number of the {@code SEQ} counter, without counting on ({@code \c}). */
    public int peekSequenceValue(String name) {
        return sequences.getOrDefault(Objects.requireNonNull(name, "name"), 0);
    }

    /** Sets the number of the {@code SEQ} counter ({@code \r}). */
    public int resetSequenceValue(String name, int value) {
        sequences.put(Objects.requireNonNull(name, "name"), value);
        return value;
    }

    /**
     * A context for the given page numbers (null keeps this context's). The sequence counters are shared
     * with this context, so a {@code SEQ} field continues over several fields.
     */
    public FieldContext forPage(Integer pageNumber, Integer totalPages) {
        FieldContext copy = shared();
        if (pageNumber != null) {
            copy.pageNumber = pageNumber;
        }
        if (totalPages != null) {
            copy.totalPages = totalPages;
        }
        return copy;
    }

    /** A context with the properties and the variables of the document metadata ({@code DOCPROPERTY}, {@code DOCVARIABLE}). */
    public static FieldContext fromMetadata(DocumentMetadata metadata) {
        Map<String, String> properties = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (metadata.title() != null) {
            properties.put("Title", metadata.title());
        }
        if (metadata.subject() != null) {
            properties.put("Subject", metadata.subject());
        }
        if (metadata.author() != null) {
            properties.put("Author", metadata.author());
        }
        if (metadata.keywords() != null && !metadata.keywords().isEmpty()) {
            properties.put("Keywords", String.join(", ", metadata.keywords()));
        }
        if (metadata.created() != null) {
            properties.put("CreateTime", metadata.created().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")));
        }
        if (metadata.customProperties() != null) {
            properties.putAll(metadata.customProperties());
        }
        Map<String, String> variables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (metadata.variables() != null) {
            variables.putAll(metadata.variables());
        }
        FieldContext context = new FieldContext();
        context.properties = Collections.unmodifiableMap(properties);
        context.variables = Collections.unmodifiableMap(variables);
        context.created = metadata.created();
        return context;
    }

    /** Creates a context with the given values (null: none). */
    public static FieldContext create(Map<String, String> properties, Map<String, String> variables, Map<String, String> mergeValues,
        Map<String, String> bookmarks) {
        FieldContext context = new FieldContext();
        context.properties = snapshot(properties);
        context.variables = snapshot(variables);
        context.mergeValues = snapshot(mergeValues);
        context.bookmarks = snapshot(bookmarks);
        return context;
    }

    private static Map<String, String> snapshot(Map<String, String> value) {
        return value == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    private FieldContext shared() {
        try {
            return (FieldContext) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    private FieldContext fresh() {
        FieldContext copy = shared();
        copy.sequences = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        copy.sequences.putAll(sequences);
        return copy;
    }
}
