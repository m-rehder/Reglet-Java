/** Draws PDF pages and documents as PNG images and writes documents as XPS for Reglet. */
module com.maganati.reglet.imaging {
    requires transitive com.maganati.reglet.core;
    requires transitive com.maganati.reglet.fonts;
    requires transitive com.maganati.reglet.pdf;

    exports com.maganati.reglet.imaging;
}
