package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import org.junit.jupiter.api.Test;

/** Port of OdtWriterChecks: package layout, parts, namespaces, sections, paragraphs, spans, lists, tables, images, breaks. */
class OdtWriterTest {
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");

    private static byte[] write(PortableDocument document) {
        return Packages.write(document, DocumentFormat.ODT);
    }

    private static byte[] simple() {
        return write(PortableDocument.create().paragraph("x").build());
    }

    private static String content(PortableDocument document) {
        return Packages.readText(write(document), "content.xml");
    }

    private static int count(String text, String part) {
        return text.split(Pattern.quote(part), -1).length - 1;
    }

    private static List<String> groups(String text, String regex) {
        List<String> found = new ArrayList<>();
        Matcher matcher = Pattern.compile(regex).matcher(text);
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    @Test
    void writesMimeType() {
        byte[] bytes = simple();
        assertTrue(bytes.length >= 30);
        ByteBuffer header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(0x04034B50, header.getInt(0), "First entry has a local file header.");
        int method = Short.toUnsignedInt(header.getShort(8));
        int compressedSize = header.getInt(18);
        int nameLength = Short.toUnsignedInt(header.getShort(26));
        int extraLength = Short.toUnsignedInt(header.getShort(28));
        assertEquals("mimetype", new String(bytes, 30, nameLength, StandardCharsets.US_ASCII));
        assertEquals(0, method, "mimetype is stored uncompressed.");
        assertEquals("application/vnd.oasis.opendocument.text", new String(bytes, 30 + nameLength + extraLength, compressedSize, StandardCharsets.US_ASCII));
        assertEquals(39, compressedSize, "mimetype has no line break.");
    }

    @Test
    void passesSubsetValidator() {
        PortableDocument document = PortableDocument.create().metadata("Title", "Author").heading("Heading", 1)
                .paragraph(p -> p.text("Text ").bold("bold")).bulletList("a", "b").table(t -> t.header("A", "B").row("1", "2"))
                .pageBreak().paragraph("End").build();
        List<String> errors = PackageValidators.odt(write(document));
        assertTrue(errors.isEmpty(), String.join("; ", errors));
    }

    @Test
    void writesManifest() {
        String manifest = Packages.readText(simple(), "META-INF/manifest.xml");
        assertTrue(manifest.contains("manifest:full-path=\"/\"") && manifest.contains("application/vnd.oasis.opendocument.text")
                && manifest.contains("manifest:version=\"1.3\""), manifest);
    }

    @Test
    void writesContentSkeleton() {
        byte[] bytes = simple();
        String content = Packages.readText(bytes, "content.xml");
        for (String part : List.of("office:document-content", "office:version=\"1.3\"", "office:automatic-styles", "office:text")) {
            assertTrue(content.contains(part), part);
        }
        assertTrue(Packages.readText(bytes, "META-INF/manifest.xml").contains("manifest:full-path=\"content.xml\""));
    }

    @Test
    void writesStylesSkeleton() {
        byte[] bytes = simple();
        String styles = Packages.readText(bytes, "styles.xml");
        for (String part : List.of("office:document-styles", "office:styles", "style:default-style", "style:page-layout", "style:master-page", "fo:page-width")) {
            assertTrue(styles.contains(part), part);
        }
        assertTrue(Packages.readText(bytes, "META-INF/manifest.xml").contains("manifest:full-path=\"styles.xml\""));
    }

    @Test
    void writesMeta() {
        byte[] bytes = write(PortableDocument.create().metadata("Title", "Author", "Subject", List.of("a", "b"), "de-DE",
                OffsetDateTime.of(2026, 9, 24, 0, 0, 0, 0, ZoneOffset.UTC)).paragraph("x").build());
        String meta = Packages.readText(bytes, "meta.xml");
        for (String part : List.of("office:document-meta", "Title", "Author", "Subject", "de-DE", "2026-09-24T00:00:00Z")) {
            assertTrue(meta.contains(part), part);
        }
        assertEquals(2, count(meta, "<meta:keyword"));
        assertTrue(Packages.readText(bytes, "META-INF/manifest.xml").contains("manifest:full-path=\"meta.xml\""));
    }

    @Test
    void writesSettings() {
        byte[] bytes = simple();
        String settings = Packages.readText(bytes, "settings.xml");
        assertTrue(settings.contains("office:document-settings") && settings.contains("ViewAreaTop") && settings.contains("ZoomValue"));
        assertTrue(Packages.readText(bytes, "META-INF/manifest.xml").contains("manifest:full-path=\"settings.xml\""));
    }

    @Test
    void writesExpectedNamespaces() throws Exception {
        Set<String> expected = Set.of("urn:oasis:names:tc:opendocument:xmlns:manifest:1.0", "urn:oasis:names:tc:opendocument:xmlns:office:1.0",
                "urn:oasis:names:tc:opendocument:xmlns:text:1.0", "urn:oasis:names:tc:opendocument:xmlns:table:1.0", "urn:oasis:names:tc:opendocument:xmlns:style:1.0",
                "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0", "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0",
                "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0", "http://www.w3.org/1999/xlink", "urn:oasis:names:tc:opendocument:xmlns:meta:1.0",
                "http://purl.org/dc/elements/1.1/", "urn:oasis:names:tc:opendocument:xmlns:config:1.0", "http://www.w3.org/XML/1998/namespace");
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
        for (Packages.Entry entry : Packages.entries(simple())) {
            if (!entry.name().endsWith(".xml")) {
                continue;
            }
            XMLStreamReader reader = factory.createXMLStreamReader(new ByteArrayInputStream(entry.data()));
            while (reader.hasNext()) {
                if (reader.next() != XMLStreamConstants.START_ELEMENT) {
                    continue;
                }
                List<String> used = new ArrayList<>();
                used.add(reader.getNamespaceURI());
                for (int index = 0; index < reader.getAttributeCount(); index++) {
                    used.add(reader.getAttributeNamespace(index));
                }
                for (String uri : used) {
                    assertTrue(uri == null || uri.isEmpty() || expected.contains(uri), "Unexpected namespace in " + entry.name() + ": " + uri);
                }
            }
        }
    }

    @Test
    void writesSectionLayouts() {
        Section first = new Section(new Paragraph(new TextRun("One"))).withPageSize(PageSize.LETTER).withOrientation(PageOrientation.LANDSCAPE);
        Section second = new Section(new Paragraph(new TextRun("Two"))).withPageSize(PageSize.A4);
        byte[] bytes = write(new PortableDocument(new DocumentMetadata(), List.of(first, second)));
        String styles = Packages.readText(bytes, "styles.xml");
        assertEquals(2, count(styles, "<style:page-layout "), "Exactly two page layouts.");
        for (String part : List.of("style:name=\"pm1\"", "style:name=\"pm2\"", "style:name=\"Standard\"", "style:name=\"Standard2\"", "fo:page-width=\"792pt\"")) {
            assertTrue(styles.contains(part), part);
        }
        String content = Packages.readText(bytes, "content.xml");
        for (String part : List.of("text:style-name=\"Sect1\"", "text:style-name=\"Sect2\"", "style:name=\"SectBreak2\"", "style:master-page-name=\"Standard2\"",
                "fo:break-before=\"page\"")) {
            assertTrue(content.contains(part), part);
        }
        // The first paragraph of section 2 carries the break and master page itself; an own empty break paragraph would
        // otherwise stand as a blank line at the top of the new page.
        Matcher firstOfSecond = Pattern.compile("<text:p text:style-name=\"(P[0-9]+)\">Two</text:p>").matcher(content);
        assertTrue(firstOfSecond.find(), "Section 2 begins with its own paragraph style.");
        assertTrue(Pattern.compile("style:name=\"" + firstOfSecond.group(1) + "\" style:family=\"paragraph\" style:master-page-name=\"Standard2\"[^>]*>"
                + "<style:paragraph-properties fo:break-before=\"page\"").matcher(content).find(), "Section 2 starts with a break and a second master page.");
        assertFalse(content.contains("text:style-name=\"SectBreak2\""), "No empty break paragraph.");

        XElement breakStyle = XDocument.parse(content).root().descendants(STYLE.name("style")).stream()
                .filter(element -> "SectBreak2".equals(element.attributeValue(STYLE.name("name")))).findFirst().orElseThrow();
        assertEquals("Standard2", breakStyle.attributeValue(STYLE.name("master-page-name")), "Master page is assigned directly to the paragraph style.");
        XElement properties = breakStyle.element(STYLE.name("paragraph-properties"));
        assertNull(properties == null ? null : properties.attribute(STYLE.name("master-page-name")), "Paragraph properties contain no master attribute.");
        assertTrue(XDocument.parse(styles).root().descendants(STYLE.name("section-properties")).stream()
                .noneMatch(element -> element.attribute(STYLE.name("master-page-name")) != null), "Section properties contain no master attribute.");
    }

    @Test
    void writesParagraphs() {
        String content = content(PortableDocument.create().paragraph("a  b").paragraph("x\ty").build());
        assertTrue(content.contains("<text:p") && content.contains("text:c=\"2\"") && content.contains("<text:tab"));
    }

    @Test
    void writesParagraphFormatting() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(10)).withSpaceAfter(Length.fromPoints(5))
                .withLeftIndent(Length.fromPoints(12)).withRightIndent(Length.fromPoints(8)).withFirstLineIndent(Length.fromPoints(-3));
        String content = content(new PortableDocument(new DocumentMetadata(), List.of(new Section(List.<Block>of(
                new Paragraph(new TextRun("One")).withStyle(style), new Paragraph(new TextRun("Two")).withStyle(style))))));
        for (String part : List.of("style:name=\"P1\"", "fo:text-align=\"center\"", "fo:margin-top=\"10pt\"", "fo:margin-bottom=\"5pt\"", "fo:margin-left=\"12pt\"",
                "fo:margin-right=\"8pt\"", "fo:text-indent=\"-3pt\"")) {
            assertTrue(content.contains(part), part);
        }
        assertEquals(2, count(content, "text:style-name=\"P1\""), "Equal paragraph styles are deduplicated.");
    }

    @Test
    void writesAutoHyphenation() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph("Hyphenation").build();
        OdtWriteOptions options = new OdtWriteOptions().withAutoHyphenation(true);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(document, buffer, options);
        assertTrue(Packages.readText(buffer.toByteArray(), "styles.xml").contains("fo:hyphenate=\"true\""), "The generated default style enables hyphenation.");
        // A source package with preserved styles is patched instead of regenerated.
        PortableDocument read = Packages.read(write(document), DocumentFormat.ODT);
        ByteArrayOutputStream rewritten = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(read, rewritten, options);
        assertTrue(Packages.readText(rewritten.toByteArray(), "styles.xml").contains("fo:hyphenate=\"true\""), "The adopted default style enables hyphenation.");
    }

    @Test
    void preservesCrLfAsOneBreak() {
        assertEquals(1, count(content(PortableDocument.create().paragraph("before\r\nafter").build()), "<text:line-break"));
    }

    @Test
    void writesHeadings() {
        byte[] bytes = write(PortableDocument.create().heading("Title", 2).build());
        String content = Packages.readText(bytes, "content.xml");
        assertTrue(content.contains("<text:h") && content.contains("text:outline-level=\"2\"") && content.contains("text:style-name=\"Heading2\""));
        String styles = Packages.readText(bytes, "styles.xml");
        assertTrue(styles.contains("style:name=\"Heading2\"") && styles.contains("fo:font-weight"));
    }

    @Test
    void writesTextSpans() {
        String content = content(PortableDocument.create().paragraph(p -> p.span("a", true, false, false, null, null, null)
                .span("b", true, false, false, null, null, null).span("c", false, true, false, null, null, null)).build());
        assertEquals(2, count(content, "style:family=\"text\""), "Exactly two deduplicated text styles.");
        assertEquals(3, count(content, "<text:span"));
        assertTrue(content.contains("fo:font-weight=\"bold\"") && content.contains("fo:font-style=\"italic\""));
    }

    @Test
    void writesLists() {
        String content = content(PortableDocument.create().bulletList("Windows", "macOS").numberedList("One", "Two").build());
        assertTrue(content.contains("<text:list"));
        // OF-B01: one list style per numbering definition, and every list references one of them.
        List<String> styles = groups(content, "text:list-style style:name=\"([^\"]+)\"");
        List<String> references = groups(content, "<text:list [^>]*text:style-name=\"([^\"]+)\"").stream().distinct().toList();
        assertTrue(styles.size() == 2 && styles.stream().distinct().count() == 2, "One list style per numbering definition: " + styles);
        assertTrue(references.size() == 2 && styles.containsAll(references), "Every list references its definition: " + references);
        assertEquals(4, count(content, "<text:list-item"));
        assertTrue(content.contains("list-level-style-bullet") && content.contains("list-level-style-number"));
    }

    @Test
    void writesTables() {
        String content = content(PortableDocument.create().table(t -> t.header("Metric", "Value").row("Documents", "42")
                .columnWidths(Length.fromCentimeters(3), Length.fromCentimeters(5))).build());
        for (String part : List.of("<table:table", "<table:table-header-rows", "<table:table-row", "<table:table-cell", "<text:p", "style:family=\"table-column\"", "Metric")) {
            assertTrue(content.contains(part), part);
        }
    }

    @Test
    void deduplicatesRoundedColumnStyles() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B")))).withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(100.01)));
        assertEquals(1, count(content(new PortableDocument(new DocumentMetadata(), List.of(new Section(table)))), "style:family=\"table-column\""),
                "Columns rounded to the same ODT width use only one style.");
    }

    @Test
    void givesTablesDistinctNames() {
        String content = content(PortableDocument.create().table(t -> t.row("A")).table(t -> t.row("B")).build());
        assertTrue(content.contains("table:name=\"Table1\"") && content.contains("table:name=\"Table2\""));
    }

    @Test
    void writesImages() {
        byte[] png = TestImages.headerOnlyPng(96, 48);
        byte[] bytes = write(PortableDocument.create().image(png, ImageMediaType.PNG).build());
        assertArrayEquals(png, Packages.readPart(bytes, "Pictures/image1.png"));
        String manifest = Packages.readText(bytes, "META-INF/manifest.xml");
        assertTrue(manifest.contains("manifest:full-path=\"Pictures/image1.png\"") && manifest.contains("image/png"));
    }

    private static String imageContent(String altText) {
        return content(PortableDocument.create().image(TestImages.headerOnlyPng(96, 48), ImageMediaType.PNG, altText, null, null, ImageScaleMode.ORIGINAL).build());
    }

    @Test
    void writesImageReferences() {
        String content = imageContent("Image");
        for (String part : List.of("<draw:frame", "<draw:image", "xlink:href=\"Pictures/image1.png\"", "svg:width=", "svg:height=")) {
            assertTrue(content.contains(part), part);
        }
    }

    /** N04: alternative text lands as svg:title and svg:desc on the draw:frame. */
    @Test
    void writesImageAltText() {
        String content = imageContent("Chart");
        assertTrue(content.contains("<svg:title>Chart</svg:title>") && content.contains("<svg:desc>Chart</svg:desc>"));
        assertTrue(content.indexOf("</draw:image>") < content.indexOf("<svg:title>"), "svg:title stands after draw:image (ODF schema).");
        assertFalse(imageContent(null).contains("svg:title"), "Without alternative text no svg:title.");
    }

    /** N01/N02: ODT cells get borders and cell padding like DOCX (styles by position). */
    @Test
    void writesTableBordersAndPadding() {
        String content = content(PortableDocument.create().table(t -> t.header("A", "B").row("1", "2")).build());
        for (String name : List.of("Cell", "CellR", "CellU", "CellRU")) {
            assertTrue(content.contains("style:name=\"" + name + "\" style:family=\"table-cell\""), name);
        }
        assertTrue(content.contains("fo:border-left=\"0.5pt solid #000000\"") && content.contains("fo:border-top=\"0.5pt solid #000000\""));
        assertTrue(content.contains("fo:border-right=\"none\""), "Inner right borders remain open.");
        assertTrue(content.contains("fo:padding-left=\"5.4pt\"") && content.contains("fo:padding-right=\"5.4pt\""));
        assertTrue(content.contains("table:style-name=\"Cell\"") && content.contains("table:style-name=\"CellR\""));
        assertFalse(content(PortableDocument.create().paragraph("nothing").build()).contains("style:family=\"table-cell\""), "Without a table no cell style.");
    }

    @Test
    void writesPageBreaks() {
        String content = content(PortableDocument.create().paragraph("before").pageBreak().paragraph("after").build());
        // The following paragraph carries the break; an empty break paragraph would otherwise stand as a blank line.
        Matcher after = Pattern.compile("<text:p text:style-name=\"(P[0-9]+)\">after</text:p>").matcher(content);
        assertTrue(after.find(), "Following paragraph references its own style.");
        assertTrue(Pattern.compile("style:name=\"" + after.group(1) + "\" style:family=\"paragraph\"[^>]*><style:paragraph-properties fo:break-before=\"page\"")
                .matcher(content).find(), "The following paragraph's style breaks before it.");
        assertFalse(content.contains("text:style-name=\"PageBreak\""), "No empty break paragraph.");
        // Without a following block the empty break paragraph remains (as Word produces an empty page).
        String trailing = content(PortableDocument.create().paragraph("before").pageBreak().build());
        assertTrue(trailing.contains("style:name=\"PageBreak\"") && trailing.contains("<text:p text:style-name=\"PageBreak\" />"));
        assertEquals(1, count(content, "style:name=\"PageBreak\""), "Style defined only once.");
    }
}
