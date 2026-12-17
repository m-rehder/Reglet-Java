package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.Inline;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XElement;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What the import checks share: small DOCX and ODT files from XML, RTF as text, and what was read as text. */
final class Imports {
    private static final String W = "xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'";
    private static final String OFFICE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/";
    private static final String ODF = " xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'"
            + " xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0' xmlns:fo='urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0'"
            + " xmlns:number='urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0' xmlns:xlink='http://www.w3.org/1999/xlink'";

    private Imports() {}

    /** A DOCX with the content of the body and of the parts (name and content in turn: styles, numbering, settings), read. */
    static PortableDocument docx(String body, String... parts) {
        StringBuilder types = new StringBuilder("<Types xmlns='http://schemas.openxmlformats.org/package/2006/content-types'><Default Extension='rels' ContentType='application/vnd.openxmlformats-package.relationships+xml'/>"
                + "<Default Extension='xml' ContentType='application/xml'/><Override PartName='/word/document.xml' ContentType='application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml'/>");
        StringBuilder relationships = new StringBuilder("<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>");
        List<String> files = new ArrayList<>(List.of("_rels/.rels", "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'><Relationship Id='rId1' Type='" + OFFICE
                + "officeDocument' Target='word/document.xml'/></Relationships>", "word/document.xml", "<w:document " + W + "><w:body>" + body + "</w:body></w:document>"));
        for (int index = 0; index < parts.length; index += 2) {
            String name = parts[index];
            types.append("<Override PartName='/word/").append(name).append(".xml' ContentType='application/vnd.openxmlformats-officedocument.wordprocessingml.").append(name).append("+xml'/>");
            relationships.append("<Relationship Id='rId").append(index + 1).append("' Type='").append(OFFICE).append(name).append("' Target='").append(name).append(".xml'/>");
            files.addAll(List.of("word/" + name + ".xml", "<w:" + name + " " + W + ">" + parts[index + 1] + "</w:" + name + ">"));
        }
        files.addAll(List.of("[Content_Types].xml", types + "</Types>", "word/_rels/document.xml.rels", relationships + "</Relationships>"));
        return Packages.read(Packages.zip(files.toArray(String[]::new)), DocumentFormat.DOCX);
    }

    /** An ODT with the text, the styles and the automatic styles, read. */
    static PortableDocument odt(String body, String styles, String automatic) {
        return Packages.read(Packages.zip("content.xml", "<office:document-content" + ODF + "><office:automatic-styles>" + automatic + "</office:automatic-styles><office:body><office:text>" + body
                + "</office:text></office:body></office:document-content>", "styles.xml", "<office:document-styles" + ODF + "><office:styles>" + styles + "</office:styles></office:document-styles>"), DocumentFormat.ODT);
    }

    static PortableDocument rtf(String rtf) {
        return Packages.read(rtf.getBytes(StandardCharsets.ISO_8859_1), DocumentFormat.RTF);
    }

    static String writeRtf(PortableDocument document) {
        return new String(Packages.write(document, DocumentFormat.RTF), StandardCharsets.ISO_8859_1);
    }

    /** A part of the document written to DOCX (a valid package, not a copy of its source). */
    static String part(PortableDocument document, String name) {
        byte[] bytes = Packages.write(document.withSourcePackage(null), DocumentFormat.DOCX);
        assertEquals(List.of(), PackageValidators.docx(bytes), "valid package");
        return Packages.readText(bytes, name);
    }

    /** The paragraphs of the document written to DOCX. */
    static List<XElement> paragraphs(PortableDocument document) {
        return Xml.named(Xml.parsePreserving(part(document, "word/document.xml")), "p");
    }

    static String text(XElement paragraph) {
        return Xml.named(paragraph, "t").stream().map(XElement::value).collect(Collectors.joining());
    }

    /** The w:val of the first element of this name; null without one. */
    static String val(XElement element, String name) {
        return Xml.named(element, name).stream().map(each -> Xml.attribute(each, "val")).findFirst().orElse(null);
    }

    static <T> List<T> all(PortableDocument document, Class<T> type) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(type::isInstance).map(type::cast).toList();
    }

    static List<Inline> flat(List<Inline> inlines) {
        return inlines.stream().flatMap(inline -> inline instanceof Hyperlink link ? Stream.concat(Stream.of(inline), flat(link.inlines()).stream()) : Stream.of(inline)).toList();
    }

    static String text(List<Inline> inlines) {
        return flat(inlines).stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }

    static void inOrder(String text, List<String> parts) {
        int position = 0;
        for (String part : parts) {
            int found = text.indexOf(part, position);
            assertEquals(true, found >= 0, "'" + part + "' after position " + position + " in: " + text);
            position = found + part.length();
        }
    }

    /** The document as plain text. */
    static String plain(PortableDocument document) {
        return new String(Packages.write(document, DocumentFormat.TEXT), StandardCharsets.UTF_8);
    }

    static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }
}
