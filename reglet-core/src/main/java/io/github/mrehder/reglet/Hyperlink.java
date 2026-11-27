package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import io.github.mrehder.reglet.internal.ReaderGuard;
import java.util.Collection;
import java.util.List;

/** A hyperlink with target and visible text. The target is a URL (http, https, mailto or a file path). */
public final class Hyperlink extends Inline {
    private final String target;
    private final List<Inline> inlines;

    /** Creates a hyperlink with plain text. */
    public Hyperlink(String target, String text) {
        this(target, List.of(new TextRun(text)));
    }

    /**
     * Creates a hyperlink with several inline elements.
     *
     * @throws IllegalArgumentException the target is empty or a script ({@code javascript:}, {@code vbscript:}, {@code data:})
     */
    public Hyperlink(String target, Collection<? extends Inline> inlines) {
        Guard.notBlank(target, "target");
        if (ReaderGuard.isScriptLinkTarget(target)) {
            throw new IllegalArgumentException("A link target must not be a script (javascript:, vbscript:, data:).");
        }
        this.target = target;
        this.inlines = List.copyOf(inlines);
    }

    /** The target (URL or path). */
    public String target() {
        return target;
    }

    /** The visible content of the hyperlink. */
    public List<Inline> inlines() {
        return inlines;
    }
}
