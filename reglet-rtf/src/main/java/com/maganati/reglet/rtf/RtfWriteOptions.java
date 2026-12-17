package com.maganati.reglet.rtf;

import com.maganati.reglet.WriteOptions;

/** Options for the RTF writer (ADR-0053). */
public final class RtfWriteOptions extends WriteOptions<RtfWriteOptions> {
    /** The default options. */
    public static final RtfWriteOptions DEFAULT = new RtfWriteOptions();

    /** Creates options with default values. */
    public RtfWriteOptions() {}
}
