package io.github.mrehder.reglet;

/** Scaling mode of an image. */
public enum ImageScaleMode {
    /** Original size from pixels and resolution. */
    ORIGINAL,
    /** Scale to the available width (preserving the aspect ratio). */
    FIT_WIDTH,
    /** Fit into the available area (preserving the aspect ratio). */
    CONTAIN,
}
