package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentRevisions;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.TrackedChangeKind;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.MarkScan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Applies a {@link PdfRevisionMode} to the document before it is laid out (ADR-0027). */
final class PdfRevisions {
    private static final List<Color> PALETTE = List.of(Color.fromHex("#C00000"), Color.fromHex("#0070C0"), Color.fromHex("#00A050"), Color.fromHex("#7030A0"),
            Color.fromHex("#ED7D31"), Color.fromHex("#008B8B"));

    private PdfRevisions() {}

    static PortableDocument apply(PortableDocument document, PdfRevisionMode mode, ResourceLimits limits) {
        // The scan recurses: the nesting limit comes first (the builder checks it again later).
        DocumentLimits.enforce(document, limits);
        if (MarkScan.revisions(document).body().isEmpty()) {
            return document;
        }
        switch (mode) {
            case ORIGINAL -> {
                return DocumentRevisions.rejectAll(document);
            }
            case MARKUP -> {
                Map<String, Color> colors = new HashMap<>();
                return DocumentRevisions.markup(document, (run, change) -> {
                    Color color = colors.computeIfAbsent(change.author(), author -> PALETTE.get(colors.size() % PALETTE.size()));
                    return change.kind() == TrackedChangeKind.INSERTION
                            ? DocumentSearch.copy(run, run.text(), TextUnderlineStyle.SINGLE, run.strikethrough(), color)
                            : DocumentSearch.copy(run, run.text(), run.underlineStyle(), TextStrikethrough.SINGLE, color);
                });
            }
            default -> {
                return DocumentRevisions.acceptAll(document);
            }
        }
    }
}
