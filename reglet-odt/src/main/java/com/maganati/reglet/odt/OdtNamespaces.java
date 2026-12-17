package com.maganati.reglet.odt;

/** Fixed XML namespaces and media types of the ODF package (ODF 1.3). */
final class OdtNamespaces {
    static final String MIME_TYPE = "application/vnd.oasis.opendocument.text";

    static final String MANIFEST = "urn:oasis:names:tc:opendocument:xmlns:manifest:1.0";
    static final String OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    static final String TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    static final String STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";
    static final String FO = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0";
    static final String FORM = "urn:oasis:names:tc:opendocument:xmlns:form:1.0";
    static final String DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0";
    static final String SVG = "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0";
    static final String XLINK = "http://www.w3.org/1999/xlink";
    static final String META = "urn:oasis:names:tc:opendocument:xmlns:meta:1.0";
    static final String DUBLIN_CORE = "http://purl.org/dc/elements/1.1/";
    static final String NUMBER = "urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0";
    static final String CONFIG = "urn:oasis:names:tc:opendocument:xmlns:config:1.0";

    /**
     * Reglet's own attributes, for values ODF has no place for but the reader reads back (the table's border and cell
     * padding). Foreign attributes keep a document an extended conforming one; other programs ignore them.
     */
    static final String REGLET = "urn:reglet:xmlns:odf:1.0";

    static final String XML_CONTENT_TYPE = "text/xml";
    static final String PNG_CONTENT_TYPE = "image/png";
    static final String JPEG_CONTENT_TYPE = "image/jpeg";
    static final String SVG_CONTENT_TYPE = "image/svg+xml";

    private OdtNamespaces() {}
}
