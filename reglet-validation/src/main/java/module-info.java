/** Document validator for Reglet: DOCX, XLSX and other OOXML packages, ODF packages and PDF files. */
module com.maganati.reglet.validation {
    requires transitive com.maganati.reglet.core;
    requires com.maganati.reglet.pdf;
    // javax.xml.validation checks the ECMA-376 schemas (the C# original uses System.Xml.Schema).
    requires java.xml;

    exports com.maganati.reglet.validation;
}
