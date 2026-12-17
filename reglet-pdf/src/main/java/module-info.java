/** PDF (ISO 32000) writer and reader for Reglet: fonts, PDF/A, encryption, signatures, forms, page operations. */
module com.maganati.reglet.pdf {
    requires transitive com.maganati.reglet.core;
    requires transitive com.maganati.reglet.fonts;
    requires java.net.http;

    exports com.maganati.reglet.pdf;
    exports com.maganati.reglet.pdf.internal to com.maganati.reglet.imaging, com.maganati.reglet.css;
}
