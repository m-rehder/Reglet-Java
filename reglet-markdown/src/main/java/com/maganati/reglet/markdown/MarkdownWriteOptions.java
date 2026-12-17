package com.maganati.reglet.markdown;

import com.maganati.reglet.WriteOptions;

/** Options for the Markdown writer (ADR-0053). */
public final class MarkdownWriteOptions extends WriteOptions<MarkdownWriteOptions> {
    /** The default options. */
    public static final MarkdownWriteOptions DEFAULT = new MarkdownWriteOptions();

    private boolean embedImages = true;

    /** Creates options with default values. */
    public MarkdownWriteOptions() {}

    /** Whether images are written as {@code data:} URIs (default); false drops them with a report. */
    public boolean embedImages() {
        return embedImages;
    }

    /** Returns a copy with {@link #embedImages()} set. */
    public MarkdownWriteOptions withEmbedImages(boolean value) {
        MarkdownWriteOptions copy = copy();
        copy.embedImages = value;
        return copy;
    }
}
