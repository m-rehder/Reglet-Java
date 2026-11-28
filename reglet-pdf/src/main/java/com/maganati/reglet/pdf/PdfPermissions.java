package com.maganati.reglet.pdf;

/**
 * Permissions of an encrypted PDF (ISO 32000-1, 7.6.3.2, the bits of the {@code /P} entry). They are a declaration to
 * the reader; a reader may ignore them. Combine with {@link #or(PdfPermissions)} (C# flags enum).
 *
 * @param bits the flag bits
 */
public record PdfPermissions(int bits) {
    /** No permission (the document may only be opened). */
    public static final PdfPermissions NONE = new PdfPermissions(0);
    /** Printing (bit 3). */
    public static final PdfPermissions PRINT = new PdfPermissions(1 << 2);
    /** Changing the contents (bit 4). */
    public static final PdfPermissions MODIFY_CONTENTS = new PdfPermissions(1 << 3);
    /** Copying text and graphics (bit 5). */
    public static final PdfPermissions COPY = new PdfPermissions(1 << 4);
    /** Annotations and form fields (bit 6). */
    public static final PdfPermissions ANNOTATE = new PdfPermissions(1 << 5);
    /** Filling in form fields (bit 9). */
    public static final PdfPermissions FILL_FORMS = new PdfPermissions(1 << 8);
    /** Extraction for accessibility (bit 10). */
    public static final PdfPermissions EXTRACT_FOR_ACCESSIBILITY = new PdfPermissions(1 << 9);
    /** Assembling the document (bit 11). */
    public static final PdfPermissions ASSEMBLE = new PdfPermissions(1 << 10);
    /** High-quality printing (bit 12). */
    public static final PdfPermissions PRINT_HIGH_QUALITY = new PdfPermissions(1 << 11);
    /** All permissions (default). */
    public static final PdfPermissions ALL = new PdfPermissions((1 << 2) | (1 << 3) | (1 << 4) | (1 << 5) | (1 << 8) | (1 << 9) | (1 << 10) | (1 << 11));

    /** The combination of both permission sets. */
    public PdfPermissions or(PdfPermissions other) {
        return new PdfPermissions(bits | other.bits);
    }

    /** Whether all flags of {@code flag} are set (C# {@code HasFlag}). */
    public boolean has(PdfPermissions flag) {
        return (bits & flag.bits) == flag.bits;
    }
}
