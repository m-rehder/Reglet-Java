/** Format-neutral document model of Reglet. */
module com.maganati.reglet.core {
    exports com.maganati.reglet;
    // Internal API for the format modules (C# InternalsVisibleTo).
    exports com.maganati.reglet.internal to com.maganati.reglet.xlsx, com.maganati.reglet.ods, com.maganati.reglet.html, com.maganati.reglet.markdown, com.maganati.reglet.rtf, com.maganati.reglet.doc, com.maganati.reglet.imaging, com.maganati.reglet.css, com.maganati.reglet.docx, com.maganati.reglet.odt, com.maganati.reglet.pdf, com.maganati.reglet.validation, com.maganati.reglet, com.maganati.reglet.mcp;
    exports com.maganati.reglet.internal.xml to com.maganati.reglet.xlsx, com.maganati.reglet.ods, com.maganati.reglet.html, com.maganati.reglet.markdown, com.maganati.reglet.rtf, com.maganati.reglet.doc, com.maganati.reglet.imaging, com.maganati.reglet.css, com.maganati.reglet.docx, com.maganati.reglet.odt, com.maganati.reglet.pdf, com.maganati.reglet.validation, com.maganati.reglet, com.maganati.reglet.mcp;
}
