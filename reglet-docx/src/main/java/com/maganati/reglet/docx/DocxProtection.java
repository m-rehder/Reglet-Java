package com.maganati.reglet.docx;

/**
 * Editing protection of a DOCX document (phase AD, AD03), stored in {@code settings.xml} as
 * {@code w:documentProtection}. This is protection without encryption; the user can remove it.
 */
public enum DocxProtection {
    /** Leave any existing protection unchanged; add none to a new document. */
    NONE,
    /** Remove an existing protection. */
    REMOVE,
    /** Read-only: editing is blocked. */
    READ_ONLY,
    /** Only comments may be added. */
    COMMENTS,
    /** Only tracked changes are allowed. */
    TRACKED_CHANGES,
    /** Only form fields may be filled. */
    FORMS,
}
