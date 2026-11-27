package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.PortableDocument;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

/**
 * Tracks which {@link PortableDocument} instances were returned as-is by a reader. The model is
 * immutable, so a document that is still the exact instance the reader produced cannot have been
 * modified. The DOCX writer uses this to emit the original package verbatim (lossless open+save). The
 * keys are held weakly (PortableDocument has identity equality), so registering a document does not keep
 * it alive. Internal API.
 */
public final class SourcePreservation {
    private static final Map<PortableDocument, Boolean> PRISTINE = Collections.synchronizedMap(new WeakHashMap<>());

    private SourcePreservation() {}

    /** Remembers a document as unmodified since it was read. */
    public static void markPristine(PortableDocument document) {
        PRISTINE.put(Objects.requireNonNull(document, "document"), Boolean.TRUE);
    }

    /** Whether the document is still the exact instance a reader returned. */
    public static boolean isPristine(PortableDocument document) {
        return document != null && PRISTINE.containsKey(document);
    }

    /**
     * Whether only parts a writer patches changed: the section list is untouched (reference equality), the
     * defaults are unchanged, no named styles were added and the language is the same.
     */
    public static boolean isBodyUnchanged(PortableDocument document) {
        List<?> sections = document.sourceSections();
        return sections != null && document.sections() == sections
            && document.defaults().equals(document.sourceDefaults())
            && document.styles().isEmpty()
            && NamedStyleComparer.characterStylesUnchanged(document.characterStyles(), document.sourceCharacterStyles())
            && Objects.equals(document.metadata().language(), document.sourceMetadata() == null ? null : document.sourceMetadata().language());
    }

    /** A short summary of the reader warnings for an actionable loss report, or null. */
    public static String unmodelledContentDetails(PortableDocument document) {
        List<String> warnings = document.sourceUnmodelledWarnings();
        if (!document.sourceHasUnmodelledContent() || warnings == null || warnings.isEmpty()) {
            return null;
        }
        final int max = 5;
        String summary = String.join("; ", warnings.subList(0, Math.min(max, warnings.size())));
        return warnings.size() > max ? summary + "; …" : summary;
    }
}
