/** Caller-provided TrueType fonts for Reglet. The internal package is exported to the writers once they are ported. */
module com.maganati.reglet.fonts {
    requires transitive com.maganati.reglet.core;

    exports com.maganati.reglet.fonts;
    exports com.maganati.reglet.fonts.internal to com.maganati.reglet.docx, com.maganati.reglet.imaging, com.maganati.reglet.css, com.maganati.reglet.odt, com.maganati.reglet.pdf;
}
