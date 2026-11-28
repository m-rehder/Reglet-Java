package com.maganati.reglet.pdf;

/**
 * The window flags of the PDF viewer (OF-F02, ISO 32000-1 12.3.3); a set of flags (C# {@code [Flags] enum}).
 *
 * @param bits the flag bits
 */
public record PdfViewerPreferences(int bits) {
    /** No flag is written. */
    public static final PdfViewerPreferences NONE = new PdfViewerPreferences(0);
    /** The toolbar of the viewer is hidden. */
    public static final PdfViewerPreferences HIDE_TOOLBAR = new PdfViewerPreferences(1);
    /** The menu bar of the viewer is hidden. */
    public static final PdfViewerPreferences HIDE_MENU_BAR = new PdfViewerPreferences(2);
    /** The user interface of the viewer is hidden. */
    public static final PdfViewerPreferences HIDE_WINDOW_UI = new PdfViewerPreferences(4);
    /** The page is scaled to the window. */
    public static final PdfViewerPreferences FIT_WINDOW = new PdfViewerPreferences(8);
    /** The page is centered in the window. */
    public static final PdfViewerPreferences CENTER_WINDOW = new PdfViewerPreferences(16);
    /** The document is opened in full screen mode. */
    public static final PdfViewerPreferences FULL_SCREEN = new PdfViewerPreferences(32);

    /** The combination of both flag sets. */
    public PdfViewerPreferences or(PdfViewerPreferences other) {
        return new PdfViewerPreferences(bits | other.bits);
    }

    /** Whether all flags of {@code flag} are set. */
    public boolean has(PdfViewerPreferences flag) {
        return (bits & flag.bits) == flag.bits;
    }
}
