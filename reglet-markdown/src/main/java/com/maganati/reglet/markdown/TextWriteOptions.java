package com.maganati.reglet.markdown;

import com.maganati.reglet.WriteOptions;

/** Options for the plain text writer (ADR-0053). */
public final class TextWriteOptions extends WriteOptions<TextWriteOptions> {
    /** The default options. */
    public static final TextWriteOptions DEFAULT = new TextWriteOptions();

    /** Creates options with default values. */
    public TextWriteOptions() {}
}
