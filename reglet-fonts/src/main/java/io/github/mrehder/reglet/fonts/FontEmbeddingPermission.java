package io.github.mrehder.reglet.fonts;

/**
 * Embedding right of a font per OS/2 {@code fsType} (bits 0–3). If several bits are set, the least restrictive right
 * applies.
 */
public enum FontEmbeddingPermission {
    /** Installable: embedding without restriction allowed. */
    INSTALLABLE,
    /** Editable: embedding allowed; the document may be edited. */
    EDITABLE,
    /** Preview and print: embedding allowed; the document may only be viewed and printed. */
    PREVIEW_AND_PRINT,
    /** Restricted license: the font must not be embedded. */
    RESTRICTED,
}
