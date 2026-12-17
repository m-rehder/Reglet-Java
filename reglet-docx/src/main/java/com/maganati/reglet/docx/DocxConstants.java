package com.maganati.reglet.docx;

import com.maganati.reglet.internal.xml.XmlWriter;

/** Fixed names, namespaces, content types and relationship types of the DOCX format. */
final class DocxConstants {
    static final String WORDPROCESSING_ML = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String CORE_PROPERTIES_NAMESPACE = "http://schemas.openxmlformats.org/package/2006/metadata/core-properties";
    static final String DUBLIN_CORE_NAMESPACE = "http://purl.org/dc/elements/1.1/";
    static final String DUBLIN_CORE_TERMS_NAMESPACE = "http://purl.org/dc/terms/";
    static final String XML_SCHEMA_INSTANCE_NAMESPACE = "http://www.w3.org/2001/XMLSchema-instance";
    static final String EXTENDED_PROPERTIES_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties";
    static final String DRAWING_WORDPROCESSING_NAMESPACE = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    static final String DRAWING_MAIN_NAMESPACE = "http://schemas.openxmlformats.org/drawingml/2006/main";
    static final String WORDPROCESSING_SHAPE_NAMESPACE = "http://schemas.microsoft.com/office/word/2010/wordprocessingShape";
    static final String DRAWING_PICTURE_NAMESPACE = "http://schemas.openxmlformats.org/drawingml/2006/picture";
    static final String MARKUP_COMPATIBILITY_NAMESPACE = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    static final String WORD2010_NAMESPACE = "http://schemas.microsoft.com/office/word/2010/wordml";
    static final String WORDPROCESSING_CANVAS_NAMESPACE = "http://schemas.microsoft.com/office/word/2010/wordprocessingCanvas";
    static final String WORDPROCESSING_GROUP_NAMESPACE = "http://schemas.microsoft.com/office/word/2010/wordprocessingGroup";
    static final String SVG_DRAWING_NAMESPACE = "http://schemas.microsoft.com/office/drawing/2016/SVG/main";
    static final String SVG_DRAWING_EXTENSION_URI = "{96DAC541-7B7A-43D3-8B79-37D633B846F1}";
    static final String DOCUMENT_PART = "word/document.xml";
    static final String CORE_PROPERTIES_PART = "docProps/core.xml";
    static final String APP_PROPERTIES_PART = "docProps/app.xml";
    static final String CUSTOM_PROPERTIES_PART = "docProps/custom.xml";
    static final String STYLES_PART = "word/styles.xml";
    static final String NUMBERING_PART = "word/numbering.xml";
    static final String SETTINGS_PART = "word/settings.xml";
    static final String FOOTNOTES_PART = "word/footnotes.xml";
    static final String COMMENTS_PART = "word/comments.xml";
    static final String COMMENTS_EXTENDED_PART = "word/commentsExtended.xml";
    static final String ENDNOTES_PART = "word/endnotes.xml";
    static final String WORD_COMPATIBILITY_URI = "http://schemas.microsoft.com/office/word";
    static final String COMPATIBILITY_MODE = "15";
    static final String DOCUMENT_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml";
    static final String STYLES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml";
    static final String NUMBERING_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml";
    static final String SETTINGS_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.settings+xml";
    static final String CORE_PROPERTIES_CONTENT_TYPE = "application/vnd.openxmlformats-package.core-properties+xml";
    static final String HEADER_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.header+xml";
    static final String FOOTER_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.footer+xml";
    static final String APP_PROPERTIES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.extended-properties+xml";
    static final String CUSTOM_PROPERTIES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.custom-properties+xml";
    static final String COMMENTS_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml";
    static final String COMMENTS_EXTENDED_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.commentsExtended+xml";
    static final String FOOTNOTES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.footnotes+xml";
    static final String ENDNOTES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.wordprocessingml.endnotes+xml";
    static final String CUSTOM_PROPERTIES_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/custom-properties";
    static final String VARIANT_TYPES_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";
    static final String OFFICE_DOCUMENT_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument";
    static final String CORE_PROPERTIES_RELATIONSHIP = "http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties";
    static final String APP_PROPERTIES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties";
    static final String CUSTOM_PROPERTIES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties";
    static final String STYLES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles";
    static final String NUMBERING_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering";
    static final String SETTINGS_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/settings";
    static final String IMAGE_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/image";
    static final String HYPERLINK_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/hyperlink";
    static final String HEADER_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/header";
    static final String FOOTER_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/footer";
    static final String COMMENTS_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments";
    static final String COMMENTS_EXTENDED_RELATIONSHIP = "http://schemas.microsoft.com/office/2011/relationships/commentsExtended";
    static final String FOOTNOTES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/footnotes";
    static final String ENDNOTES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/endnotes";
    static final String PNG_CONTENT_TYPE = "image/png";
    static final String JPEG_CONTENT_TYPE = "image/jpeg";
    static final String SVG_CONTENT_TYPE = "image/svg+xml";
    static final String VBA_PROJECT_PART = "word/vbaProject.bin";
    static final String VBA_PROJECT_RELATIONSHIP = "http://schemas.microsoft.com/office/2006/relationships/vbaProject";
    static final String VBA_PROJECT_CONTENT_TYPE = "application/vnd.ms-office.vbaProject";
    static final String MACRO_ENABLED_DOCUMENT_CONTENT_TYPE = "application/vnd.ms-word.document.macroEnabled.main+xml";
    static final String CUSTOM_XML_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXml";
    static final String CUSTOM_XML_PROPERTIES_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXmlProps";
    static final String CUSTOM_XML_PROPERTIES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.customXmlProperties+xml";
    static final String CUSTOM_XML_PROPERTIES_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/customXml";

    private DocxConstants() {}

    /**
     * Declares the Word 2010 extension namespaces a story part may use (w14 attributes and check boxes, wps shapes,
     * wpg groups) at its root and marks them ignorable (ECMA-376 part 3), so readers that do not know them, such as
     * Word 2007, skip that markup instead of refusing the part.
     */
    static void writeCompatibilityNamespaces(XmlWriter writer) {
        writer.writeAttributeString("xmlns", "mc", null, MARKUP_COMPATIBILITY_NAMESPACE);
        writer.writeAttributeString("xmlns", "w14", null, WORD2010_NAMESPACE);
        writer.writeAttributeString("xmlns", "wps", null, WORDPROCESSING_SHAPE_NAMESPACE);
        writer.writeAttributeString("xmlns", "wpg", null, WORDPROCESSING_GROUP_NAMESPACE);
        writer.writeAttributeString("mc", "Ignorable", MARKUP_COMPATIBILITY_NAMESPACE, "w14 wps wpg");
    }
}
