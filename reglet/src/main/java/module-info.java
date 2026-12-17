/** Reglet: the facade with DocumentWriter, DocumentReader and the mail merge over the format modules. */
module com.maganati.reglet {
    requires transitive com.maganati.reglet.core;
    requires transitive com.maganati.reglet.fonts;
    requires transitive com.maganati.reglet.docx;
    requires transitive com.maganati.reglet.odt;
    requires transitive com.maganati.reglet.html;
    requires transitive com.maganati.reglet.markdown;
    requires transitive com.maganati.reglet.rtf;
    requires transitive com.maganati.reglet.doc;
    requires transitive com.maganati.reglet.pdf;

    exports com.maganati.reglet.facade;
}
