package com.maganati.reglet.html;

import com.maganati.reglet.WriteOptions;

/** Options for the HTML writer (ADR-0032). */
public final class HtmlWriteOptions extends WriteOptions<HtmlWriteOptions> {
    /** The default options. */
    public static final HtmlWriteOptions DEFAULT = new HtmlWriteOptions();

    private boolean embedImages = true;

    /** Creates options with default values. */
    public HtmlWriteOptions() {}

    /** Whether images are written as {@code data:} URIs (default); false drops them with a report. */
    public boolean embedImages() {
        return embedImages;
    }

    /** Returns a copy with {@link #embedImages()} set. */
    public HtmlWriteOptions withEmbedImages(boolean value) {
        HtmlWriteOptions copy = copy();
        copy.embedImages = value;
        return copy;
    }
}
