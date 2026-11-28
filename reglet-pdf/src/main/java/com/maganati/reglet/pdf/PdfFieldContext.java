package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.FieldContext;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** The values fields draw from while the PDF is laid out: metadata, bookmark pages, document properties. */
final class PdfFieldContext {
    private final DocumentMetadata metadata;
    private final Map<String, Integer> bookmarkPages;
    private final Map<String, Integer> collectedBookmarkPages;
    private final Set<String> bandBookmarks;
    private final FieldContext context;
    PdfListMarks lists;

    PdfFieldContext(DocumentMetadata metadata, Map<String, Integer> bookmarkPages, Map<String, Integer> collectedBookmarkPages) {
        this(metadata, bookmarkPages, collectedBookmarkPages, null, null);
    }

    PdfFieldContext(DocumentMetadata metadata, Map<String, Integer> bookmarkPages, Map<String, Integer> collectedBookmarkPages, List<String> bandBookmarks,
            Map<String, String> bookmarkTexts) {
        this.metadata = Objects.requireNonNull(metadata, "metadata");
        this.bookmarkPages = bookmarkPages;
        this.collectedBookmarkPages = collectedBookmarkPages;
        this.bandBookmarks = bandBookmarks == null || bandBookmarks.isEmpty() ? Set.of() : new HashSet<>(bandBookmarks);
        // OF-C03: a REF field shows the text of its bookmark.
        this.context = bookmarkTexts == null ? FieldContext.fromMetadata(metadata) : FieldContext.fromMetadata(metadata).withBookmarks(bookmarkTexts);
    }

    FieldContext context() {
        return context;
    }

    PdfListMarks lists() {
        return lists;
    }

    Map<String, Integer> collectedBookmarkPages() {
        return collectedBookmarkPages;
    }

    boolean hasBookmarkPages() {
        return bookmarkPages != null;
    }

    boolean isBandBookmark(String name) {
        return bandBookmarks.contains(name);
    }

    void recordBookmark(String name, int page) {
        if (collectedBookmarkPages != null) {
            collectedBookmarkPages.putIfAbsent(name, page);
        }
    }

    Integer bookmarkPage(String name) {
        return bookmarkPages != null ? bookmarkPages.get(name) : null;
    }

    String documentProperty(String name) {
        String builtIn = switch (name.toUpperCase(Locale.ROOT)) {
            case "TITLE" -> metadata.title();
            case "SUBJECT" -> metadata.subject();
            case "AUTHOR" -> metadata.author();
            case "KEYWORDS" -> metadata.keywords() != null && !metadata.keywords().isEmpty() ? String.join(", ", metadata.keywords()) : null;
            case "CREATETIME" -> metadata.created() != null ? metadata.created().format(DateTimeFormatter.ofPattern("yyyy-MM-dd")) : null;
            default -> null;
        };
        return builtIn != null ? builtIn : lookup(metadata.customProperties(), name);
    }

    String documentVariable(String name) {
        return lookup(metadata.variables(), name);
    }

    private static String lookup(Map<String, String> values, String name) {
        if (values == null) {
            return null;
        }
        String exact = values.get(name);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }
}
