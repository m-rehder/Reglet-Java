package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.pdf.PdfAConformance;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.validation.DocumentValidator;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Port of CorpusFindingChecks: faults found with real files, each in its smallest form.
 */
class CorpusFindingTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final List<DocumentFormat> PACKAGES = List.of(DocumentFormat.DOCX, DocumentFormat.ODT);

    private static String p(String text) {
        return "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static String cell(String text, String properties) {
        return "<w:tc><w:tcPr>" + properties + "</w:tcPr>" + p(text) + "</w:tc>";
    }

    private static String control(String content) {
        return "<w:sdt><w:sdtPr/><w:sdtContent>" + content + "</w:sdtContent></w:sdt>";
    }

    private static byte[] zip(String... namesAndXml) {
        List<Packages.Entry> entries = new ArrayList<>();
        for (int index = 0; index < namesAndXml.length; index += 2) {
            entries.add(new Packages.Entry(namesAndXml[index], namesAndXml[index + 1].getBytes(StandardCharsets.UTF_8)));
        }
        return Packages.zip(entries);
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static String body(String body) {
        return "<w:document xmlns:w='" + W + "'><w:body>" + body + "</w:body></w:document>";
    }

    private static PortableDocument docx(String body) throws IOException {
        return read(zip("word/document.xml", body(body)), DocumentFormat.DOCX).document();
    }

    private static ReadResult odt(String body) throws IOException {
        return odt(body, "");
    }

    private static ReadResult odt(String body, String defaults) throws IOException {
        String namespaces = " xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:style=\"urn:oasis:names:tc:opendocument:xmlns:style:1.0\""
                + " xmlns:draw=\"urn:oasis:names:tc:opendocument:xmlns:drawing:1.0\" xmlns:svg=\"urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0\""
                + " xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\""
                + " xmlns:fo=\"urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0\"";
        String styles = "<office:automatic-styles><style:style style:name=\"g\" style:family=\"graphic\"><style:graphic-properties style:wrap=\"run-through\" style:run-through=\"foreground\" style:horizontal-pos=\"from-left\" style:horizontal-rel=\"page\"/></style:style>"
                + "<style:style style:name=\"s\" style:family=\"graphic\"><style:graphic-properties draw:fill=\"solid\" draw:fill-color=\"#ff0000\"/></style:style>"
                + "<style:style style:name=\"f\" style:family=\"graphic\"><style:graphic-properties fo:border=\"2pt dashed #0000ff\" fo:background-color=\"#00ff00\"/></style:style></office:automatic-styles>";
        return read(zip("styles.xml", "<office:document-styles" + namespaces + "><office:styles>" + defaults + "</office:styles></office:document-styles>",
                "content.xml", "<office:document-content" + namespaces + ">" + styles + "<office:body><office:text>" + body + "</office:text></office:body></office:document-content>"),
                DocumentFormat.ODT);
    }

    private static void valid(byte[] bytes, String what) throws IOException {
        List<String> errors = new DocumentValidator().validate(new ByteArrayInputStream(bytes)).errors().stream().map(Object::toString).toList();
        assertEquals(List.of(), errors, what);
    }

    private static List<Block> blocks(PortableDocument document) {
        return document.sections().get(0).blocks();
    }

    private static <T> List<T> all(PortableDocument document, Class<T> type) {
        return blocks(document).stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static List<String> kinds(List<Block> blocks) {
        return blocks.stream().map(block -> block.getClass().getSimpleName()).toList();
    }

    private static String text(Block block) {
        return ((Paragraph) block).inlines().stream().map(inline -> inline instanceof TextRun run ? run.text() : "[" + inline.getClass().getSimpleName() + "]").collect(Collectors.joining());
    }

    private static Length pt(double points) {
        return Length.fromPoints(points);
    }

    private static double points(Length length) {
        return length != null ? length.points() : 0;
    }

    private static void at(DrawingShape shape, double x, double y, double width, double height, String text) {
        assertEquals(x, points(shape.offsetX()), 0.01);
        assertEquals(y, points(shape.offsetY()), 0.01);
        assertEquals(width, shape.width().points(), 0.01);
        assertEquals(height, shape.height().points(), 0.01);
        assertEquals(text, text(shape.content().get(0)));
    }

    private static PortableDocument lists(Block... blocks) {
        List<NumberingLevel> levels = List.of("%1", "%1.%2", "%1.%2.%3").stream().map(label -> new NumberingLevel().withKind(ListKind.NUMBER).withLabel(label)).toList();
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks))).withNumbering(List.of(new NumberingDefinition("N", levels)));
    }

    private static ListBlock item(String text, int level) {
        return new ListBlock("N", List.of(new ListItem(new Paragraph(new TextRun(text))))).withNestingLevel(level);
    }

    private static Paragraph picture(Inline... more) {
        List<Inline> inlines = new ArrayList<>(List.of(new InlineImage(new ImageBlock(TestImages.rgbPng(4, 4, 255, 0, 0), ImageMediaType.PNG))));
        inlines.addAll(List.of(more));
        return new Paragraph(inlines);
    }

    private static DrawingShape box(double width, double height, Block... content) {
        return new DrawingShape(ShapeKind.TEXT_BOX, pt(width), pt(height), List.of(content), null);
    }

    @Test
    void readsRowsAndCellsInContentControls() throws IOException {
        PortableDocument read = docx("<w:tbl><w:tblGrid><w:gridCol w:w='2000'/><w:gridCol w:w='2000'/></w:tblGrid><w:tr>" + cell("a", "") + control(cell("b", "")) + "</w:tr>"
                + control("<w:tr>" + cell("c", "") + "<w:customXml>" + cell("d", "") + "</w:customXml></w:tr>") + "</w:tbl>");
        assertEquals(List.of("a", "b", "c", "d"), ((TableBlock) blocks(read).get(0)).rows().stream().flatMap(row -> row.cells().stream()).map(cell -> text(cell.blocks().get(0))).toList());
    }

    @Test
    void readsOrphanMergesAndSurplusGridColumns() throws IOException {
        // A continued merge with nothing above it keeps its cell; a real one is still covered.
        PortableDocument read = docx("<w:tbl><w:tblGrid><w:gridCol w:w='2000'/><w:gridCol w:w='2000'/><w:gridCol w:w='900'/></w:tblGrid>"
                + "<w:tr>" + cell("a", "<w:vMerge/>") + cell("b", "<w:vMerge w:val='restart'/>") + "</w:tr><w:tr>" + cell("", "<w:vMerge/>") + cell("", "<w:vMerge/>") + "</w:tr></w:tbl>");
        TableBlock table = (TableBlock) blocks(read).get(0);
        assertEquals(List.of(2, 2), table.rows().get(0).cells().stream().map(TableCell::rowSpan).toList());
        assertTrue(table.rows().get(1).cells().isEmpty());
        assertEquals(2, table.columnWidths().size(), "a grid column without cells is left out");
        for (DocumentFormat format : List.of(DocumentFormat.ODT, DocumentFormat.PDF)) {
            assertTrue(Packages.write(read, format).length > 0);
        }
    }

    @Test
    void keepsPlaceholdersOfFormFields() throws IOException {
        // .NET bcce23c: Word's placeholder ("[555.555.5555]" in Microsoft's fax template) is what an empty field shows; it was
        // dropped when reading, so every other format showed an empty field.
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new FormField(FormFieldKind.TEXT, "Phone").withPlaceholder("[555.555.5555]")));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.HTML)) {
            List<FormField> fields = read(Packages.write(document, format), format).document().sections().stream().flatMap(section -> section.blocks().stream())
                    .filter(FormField.class::isInstance).map(FormField.class::cast).toList();
            assertTrue(fields.size() == 1 && "[555.555.5555]".equals(fields.get(0).placeholder()) && fields.get(0).value() == null,
                    format + " keeps the placeholder of a form field, not as a value: " + fields);
        }

        // Reglet's own stand-in for an empty field (its name) is no placeholder.
        PortableDocument plain = new PortableDocument(new DocumentMetadata(), new Section(new FormField(FormFieldKind.TEXT, "Phone")));
        FormField plainField = (FormField) read(Packages.write(plain, DocumentFormat.DOCX), DocumentFormat.DOCX).document().sections().get(0).blocks().stream()
                .filter(FormField.class::isInstance).findFirst().orElseThrow();
        assertNull(plainField.placeholder(), "DOCX: the name written for an empty field is not read as its placeholder");

        // The PDF draws it grey in the empty field; ODT has no place for it and says so.
        assertFalse(java.util.Arrays.equals(png(document), png(plain)), "PDF: the empty field shows its placeholder");
        WriteResult result = new com.maganati.reglet.odt.OdtDocumentWriter().write(document, new ByteArrayOutputStream());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("placeholder")), "ODT reports that the placeholder is not written");
    }

    private static byte[] png(PortableDocument document) throws IOException {
        return com.maganati.reglet.imaging.PdfRasterizer.renderPage(new ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF)), 1,
                new com.maganati.reglet.imaging.PdfRasterOptions().withResolution(72)).png();
    }

    @Test
    void keepsFurtherParagraphsOfListItemsInDocx() throws IOException {
        // .NET 2198646: a further paragraph of a list item has no number and the item's text indent (Word's own way, and
        // Reglet's); it was read as a paragraph after the list, so the item lost it and the list was split.
        PortableDocument document = lists(new ListBlock("N", List.of(new ListItem(List.of(new Paragraph(new TextRun("One")), new Paragraph(new TextRun("More")))),
                new ListItem(new Paragraph(new TextRun("Two"))))), new Paragraph(new TextRun("After")));
        List<Block> read = read(Packages.write(document, DocumentFormat.DOCX), DocumentFormat.DOCX).document().sections().get(0).blocks();
        assertEquals(List.of("ListBlock", "Paragraph"), kinds(read));
        ListBlock list = (ListBlock) read.get(0);
        assertEquals(2, list.items().size());
        List<Block> first = list.items().get(0).blocks();
        assertTrue(first.size() == 2 && first.get(1) instanceof Paragraph more && text(more).equals("More") && more.style().leftIndent() == null,
                "DOCX: a further paragraph of a list item stays in the item: " + first);
        assertTrue(list.items().get(1).blocks().size() == 1 && list.items().get(1).blocks().get(0) instanceof Paragraph);

        // A paragraph after the list with an indent of its own stays outside.
        PortableDocument indented = lists(new ListBlock("N", List.of(new ListItem(new Paragraph(new TextRun("One"))))),
                new Paragraph(new TextRun("Quote")).withStyle(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(72))));
        assertEquals(List.of("ListBlock", "Paragraph"), kinds(read(Packages.write(indented, DocumentFormat.DOCX), DocumentFormat.DOCX).document().sections().get(0).blocks()),
                "DOCX: an indented paragraph after a list is not taken into it");
    }

    @Test
    void readsWordBandsAsWordShowsThem() throws IOException {
        // .NET a7ec507, a Word template (compat/word-documents, OGL): every section names an even header, but the settings do
        // not turn on even pages, so Word shows the default header on all pages; the middle section names no header and shows
        // the one before it. LibreOffice showed an empty header on every second page of what Reglet wrote, and none in it.
        List<Section> sections = read(Internals.resource("word-documents/impact-assessment-template-2023-reforms.docx"), DocumentFormat.DOCX).document().sections();
        assertEquals(3, sections.size());
        assertTrue(sections.stream().allMatch(section -> section.evenHeader() == null && section.evenFooter() == null),
                "without w:evenAndOddHeaders no section has even-page bands");
        String header = new String(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(sections.get(1).header().blocks())), DocumentFormat.TEXT),
                StandardCharsets.UTF_8);
        assertTrue(header.contains("final stage impact assessment"), "a section without band references shows the bands of the section before it: " + header);
    }

    @Test
    void readsLibreOfficeTemplates() throws IOException {
        // Phase 13c, LibreOffice's own templates (.NET 25e91b0, 47c68af): a template of styles only has no content.xml (it was refused) ...
        ReadResult empty = read(zip("mimetype", "application/vnd.oasis.opendocument.text-template",
                "styles.xml", "<office:document-styles xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' office:version='1.3'/>"), DocumentFormat.ODT);
        assertEquals(1, empty.document().sections().size());
        assertTrue(empty.warnings().stream().anyMatch(warning -> warning.message().contains("no content.xml")), "a template of styles only is read as an empty document, with a warning");

        // ... a placeholder LibreOffice writes into DOCX (a temporary control showing its placeholder) became an empty form field
        // before the paragraph; it is its text in the line, as text:placeholder is in ODT.
        List<Block> blocks = docx("<w:p><w:r><w:t xml:space='preserve'>To </w:t></w:r><w:sdt><w:sdtPr><w:temporary/><w:showingPlcHdr/><w:text/></w:sdtPr>"
                + "<w:sdtContent><w:r><w:t>Recipient's name</w:t></w:r></w:sdtContent></w:sdt></w:p>").sections().get(0).blocks();
        assertEquals(1, blocks.size());
        assertEquals("To Recipient's name", ((Paragraph) blocks.get(0)).inlines().stream().filter(TextRun.class::isInstance)
                .map(inline -> ((TextRun) inline).text()).collect(java.util.stream.Collectors.joining()), "a LibreOffice placeholder is read as text in its line");

        // ... the plain text shows the value of a document variable, as the PDF does ...
        PortableDocument document = new PortableDocument(new DocumentMetadata().withVariables(Map.of("Kind", "Important!")),
                new Section(new Paragraph(new DocVariableField("Kind"))));
        assertTrue(new String(Packages.write(document, DocumentFormat.TEXT), StandardCharsets.UTF_8).contains("Important!"), "the plain text shows the value of a document variable");
        PortableDocument contents = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.<com.maganati.reglet.Inline>of(
                new TextRun("Chapter\t"), new com.maganati.reglet.PageRefField("_Toc1").withResult("7")))));
        assertTrue(new String(Packages.write(contents, DocumentFormat.TEXT), StandardCharsets.UTF_8).contains("Chapter\t7"),
                "the plain text shows the page number a page reference shows (Word's contents)");

        // ... and older templates declare svg: and fo: with the W3C namespaces; their frames had no place and were dropped.
        String frame = "<draw:frame text:anchor-type='page' svg:x='2cm' svg:y='5cm' svg:width='10cm'><draw:text-box fo:min-height='1cm'><text:p>Important!</text:p></draw:text-box></draw:frame>";
        ReadResult odf = odt(frame);
        PortableDocument aliased = read(zip(
                "styles.xml", "<office:document-styles xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0'/>",
                "content.xml", "<office:document-content xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'"
                        + " xmlns:draw='urn:oasis:names:tc:opendocument:xmlns:drawing:1.0' xmlns:svg='http://www.w3.org/2000/svg' xmlns:fo='http://www.w3.org/1999/XSL/Format'>"
                        + "<office:body><office:text>" + frame + "</office:text></office:body></office:document-content>"), DocumentFormat.ODT).document();
        List<DrawingShape> shapes = aliased.sections().get(0).blocks().stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).toList();
        assertEquals(1, shapes.size(), "a frame in the W3C svg namespace is read: " + aliased.sections().get(0).blocks());
        assertTrue(shapes.get(0).offsetX().points() > 56 && shapes.get(0).offsetX().points() < 57 && shapes.get(0).width().points() > 283 && shapes.get(0).width().points() < 284,
                "with its place: " + shapes.get(0).offsetX() + " " + shapes.get(0).width());
        assertEquals(1, odf.document().sections().get(0).blocks().stream().filter(DrawingShape.class::isInstance).count(), "the same frame in the ODF namespaces");
    }

    @Test
    void writesOdtContentsEntries() throws IOException {
        // The ODT writer built the entries from the Heading blocks and dropped the stored ones: contents over headings in styles
        // of their own came back empty, and numbers and page numbers of the entries were lost (.NET 3e7887a).
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new TableOfContents().withTitle("Contents").withEntries(List.of(new Paragraph(new TextRun("1\tChapter in its own style\t5")), new Paragraph(new TextRun("2\tSecond\t9")))),
                new Paragraph(new TextRun("Chapter in its own style")))));
        PortableDocument back = read(Packages.write(document, DocumentFormat.ODT), DocumentFormat.ODT).document();
        TableOfContents toc = back.sections().get(0).blocks().stream().filter(TableOfContents.class::isInstance).map(TableOfContents.class::cast).findFirst().orElseThrow();
        assertEquals(List.of("1\tChapter in its own style\t5", "2\tSecond\t9"), toc.entries().stream()
                .map(entry -> entry.inlines().stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(java.util.stream.Collectors.joining())).toList());
    }

    @Test
    void keepsShownDocumentDates() throws IOException {
        // A creation or save date, and a locked date, were read as today's date: the date they show was dropped (.NET 75c87c9).
        String body = "<w:p>" + dateField("CREATEDATE \\@ \"dd.MM.yy\"", "01.02.20", false) + dateField("DATE \\@ \"dd.MM.yy\"", "05.01.19", true)
                + dateField("DATE \\@ \"dd.MM.yy\"", "07.03.21", false) + "</w:p>";
        List<Inline> inlines = ((Paragraph) docx(body).sections().get(0).blocks().get(0)).inlines();
        assertEquals(3, inlines.size(), inlines.toString());
        assertEquals("01.02.20", assertInstanceOf(Field.class, inlines.get(0)).result());
        assertEquals("05.01.19", assertInstanceOf(Field.class, inlines.get(1)).result());
        assertInstanceOf(DateField.class, inlines.get(2), "DATE stays today's");
    }

    private static String dateField(String code, String shown, boolean locked) {
        return "<w:r><w:fldChar w:fldCharType='begin'" + (locked ? " w:fldLock='1'" : "") + "/></w:r><w:r><w:instrText>" + code + "</w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType='separate'/></w:r><w:r><w:t>" + shown + "</w:t></w:r><w:r><w:fldChar w:fldCharType='end'/></w:r>";
    }

    @Test
    void readsBodyOutlineLevelAsBodyText() throws IOException {
        // Word's "TOC Heading" is based on "heading 1" but states outline level 9 (body text): read as a heading, an ODT table
        // of contents listed the title of the contents itself (.NET cc12610).
        String styles = "<w:styles xmlns:w='" + W + "'>"
                + "<w:style w:type='paragraph' w:styleId='Heading1'><w:name w:val='heading 1'/><w:pPr><w:outlineLvl w:val='0'/></w:pPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='TOCHeading'><w:name w:val='TOC Heading'/><w:basedOn w:val='Heading1'/><w:pPr><w:outlineLvl w:val='9'/></w:pPr></w:style>"
                + "</w:styles>";
        String body = body("<w:p><w:pPr><w:pStyle w:val='TOCHeading'/></w:pPr><w:r><w:t>Contents</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Heading1'/></w:pPr><w:r><w:t>Chapter</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Heading1'/><w:outlineLvl w:val='9'/></w:pPr><w:r><w:t>Plain</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:outlineLvl w:val='1'/></w:pPr><w:r><w:t>Direct</w:t></w:r></w:p>");
        String rels = "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>"
                + "<Relationship Id='rS' Type='http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles' Target='styles.xml'/></Relationships>";
        List<Block> blocks = read(zip("word/document.xml", body, "word/styles.xml", styles, "word/_rels/document.xml.rels", rels), DocumentFormat.DOCX)
                .document().sections().get(0).blocks();
        assertEquals(List.of("Paragraph", "H1", "Paragraph", "H2"), blocks.stream()
                .map(block -> block instanceof Heading heading ? "H" + (heading.level().ordinal() + 1) : block.getClass().getSimpleName()).toList(),
                "outline level 9 is body text, also against the base style, and a paragraph's own level comes first");
    }

    @Test
    void readsOdtWithDamagedMeta() throws IOException {
        // LibreOffice's tdf112122.odt: a meta.xml cut off after its first tag refused the whole document (.NET 6164c66).
        byte[] odt = Packages.replacePart(Packages.write(lists(item("kept", 1)), DocumentFormat.ODT), "meta.xml", "<office:document-meta");
        ReadResult read = read(odt, DocumentFormat.ODT);
        assertTrue(new String(Packages.write(read.document(), DocumentFormat.TEXT), StandardCharsets.UTF_8).contains("kept"), "an ODT with a damaged meta.xml is read");
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("meta.xml")), "the damaged meta.xml is reported");
    }

    @Test
    void readsStrictDocuments() throws IOException {
        PortableDocument read = read(zip("word/document.xml", "<w:document xmlns:w='http://purl.oclc.org/ooxml/wordprocessingml/main' w:conformance='strict'><w:body>"
                + "<w:p><w:pPr><w:ind w:start='36pt'/><w:jc w:val='end'/></w:pPr><w:r><w:rPr><w:sz w:val='14pt'/></w:rPr><w:t>Strict</w:t></w:r></w:p>"
                + "<w:tbl><w:tblPr><w:tblW w:w='50%' w:type='pct'/></w:tblPr><w:tblGrid><w:gridCol w:w='100pt'/></w:tblGrid><w:tr>" + cell("x", "") + "</w:tr></w:tbl>"
                + "</w:body></w:document>"), DocumentFormat.DOCX).document();
        Paragraph paragraph = (Paragraph) blocks(read).get(0);
        TableBlock table = (TableBlock) blocks(read).get(1);
        assertEquals(36, paragraph.style().leftIndent().points());
        assertEquals(TextAlignment.RIGHT, paragraph.style().alignment());
        assertEquals(14, ((TextRun) paragraph.inlines().get(0)).fontSize().points());
        assertEquals(50, table.widthPercent());
        assertEquals(100, table.columnWidths().get(0).points());
        assertFalse(Packages.readText(Packages.write(read, DocumentFormat.DOCX), "word/document.xml").contains("purl.oclc.org"), "written as transitional");
    }

    private static String vmlBox(String attributes) {
        return "<w:p><w:r><w:pict xmlns:v='urn:schemas-microsoft-com:vml' xmlns:w10='urn:schemas-microsoft-com:office:word'><v:shape " + attributes + "><v:textbox><w:txbxContent>"
                + p("In the box") + "</w:txbxContent></v:textbox><w10:wrap type='square'/></v:shape></w:pict></w:r></w:p>";
    }

    @Test
    void readsVmlTextBoxes() throws IOException {
        DrawingShape box = all(docx(vmlBox("style='position:absolute;margin-left:10pt;margin-top:1in;width:200pt;height:50pt;mso-position-horizontal-relative:page' fillcolor='#9bbb59 [3206]' stroked='f'")),
                DrawingShape.class).get(0);
        assertTrue(box.kind() == ShapeKind.TEXT_BOX && box.width().points() == 200 && box.height().points() == 50 && box.wrap() == ImageWrap.SQUARE);
        assertTrue(box.offsetX().points() == 10 && box.offsetY().points() == 72 && box.horizontalRelativeTo() == HorizontalAnchor.PAGE);
        assertTrue(box.fill().equals(Color.fromHex("#9BBB59")) && box.outline() == null && box.content().size() == 1);

        // In a table cell Word places it against the cell.
        PortableDocument table = docx("<w:tbl><w:tr><w:tc>" + vmlBox("style='position:absolute;width:9pt;height:9pt;mso-position-horizontal-relative:page;mso-position-vertical-relative:page'") + "</w:tc></w:tr></w:tbl>");
        DrawingShape inCell = (DrawingShape) ((TableBlock) blocks(table).get(0)).rows().get(0).cells().get(0).blocks().stream().filter(DrawingShape.class::isInstance).findFirst().orElseThrow();
        assertTrue(inCell.horizontalRelativeTo() == HorizontalAnchor.COLUMN && inCell.verticalRelativeTo() == VerticalAnchor.PARAGRAPH);

        // Without a usable size it is reported as before, not guessed.
        ReadResult odd = read(zip("word/document.xml", body(vmlBox("style='width:x;height:'"))), DocumentFormat.DOCX);
        assertTrue(!odd.warnings().isEmpty() && all(odd.document(), DrawingShape.class).isEmpty());
    }

    @Test
    void writesOdtListsAtTheirLevel() throws IOException {
        byte[] odt = Packages.write(lists(item("a", 1), item("b", 2), item("c", 2), item("d", 3), item("e", 1), item("f", 2)), DocumentFormat.ODT);
        valid(odt, "ODT lists");
        assertEquals(List.of(1, 2, 2, 3, 1, 2), blocks(Packages.read(odt, DocumentFormat.ODT)).stream().map(block -> ((ListBlock) block).nestingLevel()).toList());
    }

    @Test
    void readsOdtListHeaders() throws IOException {
        List<Block> blocks = blocks(odt("<text:list><text:list-header><text:p>No number</text:p></text:list-header><text:list-item><text:p>One</text:p></text:list-item></text:list>").document());
        assertEquals(List.of("Paragraph", "ListBlock"), kinds(blocks));
        assertEquals(1, ((ListBlock) blocks.get(1)).items().size());
    }

    @Test
    void writesValidOdtNamesBandsAndFields() throws IOException {
        ParagraphStyle style = new ParagraphStyle().withStyleName("1 st");
        Section section = new Section(List.<Block>of(new Paragraph(new TextRun("Styled").withCharacterStyleName("1Char")).withStyle(style),
                new Paragraph(List.of(new Bookmark("Target"), new TextRun("t"), new BookmarkEnd("Target"), new Field("REF Target", "two words")))))
                .withFirstHeader(new HeaderFooter(new Paragraph(new TextRun("First")))).withEvenFooter(new HeaderFooter(new Paragraph(new TextRun("Even"))));
        byte[] odt = Packages.write(new PortableDocument(new DocumentMetadata(), section).withStyles(List.of(style)).withCharacterStyles(List.of(new CharacterStyle("1Char").withBold(true))), DocumentFormat.ODT);
        valid(odt, "ODT names, bands and fields");
        String styles = Packages.readText(odt, "styles.xml");
        assertTrue(styles.contains("style:name=\"_31_Char\" style:display-name=\"1Char\"") && styles.contains("<style:header style:display=\"false\">"));
        Section read = Packages.read(odt, DocumentFormat.ODT).sections().get(0);
        assertTrue(read.header() == null && read.firstHeader() != null && read.footer() == null && read.evenFooter() != null, "the empty general band is not read");
        assertEquals("_31_Char", ((TextRun) ((Paragraph) read.blocks().get(0)).inlines().get(0)).characterStyleName());
    }

    @Test
    void writesOdtTablesBreaksAndProperties() throws IOException {
        // The table after a page break carries a style of its own, whose width counted cells instead of columns.
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("a").withColumnSpan(2), new TableCell("b")))).withColumnWidths(List.of(pt(50), pt(60), pt(70)));
        valid(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(new TextRun("x")), new PageBreak(), table))), DocumentFormat.ODT), "ODT table after a break");

        Section section = new Section(List.of(new Paragraph(new TextRun("a")), new ColumnBreak(), new Paragraph(new DocPropertyField("Project")))).withTextColumns(2);
        byte[] odt = Packages.write(new PortableDocument(new DocumentMetadata().withCustomProperties(Map.of("Project", "R")), section), DocumentFormat.ODT);
        valid(odt, "ODT column break and property field");
        List<Block> blocks = blocks(Packages.read(odt, DocumentFormat.ODT));
        assertEquals(List.of("Paragraph", "ColumnBreak", "Paragraph"), kinds(blocks));
        assertEquals("Project", assertInstanceOf(DocPropertyField.class, ((Paragraph) blocks.get(2)).inlines().get(0)).name());

        // Tab stops among the document defaults are child elements; attributes written after them failed.
        DocumentDefaults defaults = DocumentDefaults.DEFAULT.withParagraphStyle(new ParagraphStyle().withTabStops(List.of(new TabStop(pt(90)))));
        valid(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x")))).withDefaults(defaults), DocumentFormat.ODT), "ODT tab defaults");

        // A column only rows below a merged cell reach, and a grid that is too short and too wide.
        PortableDocument read = docx("<w:tbl><w:tblGrid><w:gridCol w:w='20000'/></w:tblGrid><w:tr>" + cell("a", "<w:vMerge w:val='restart'/>") + cell("b", "") + "</w:tr><w:tr>"
                + cell("", "<w:vMerge/>") + cell("c", "") + cell("d", "") + "</w:tr></w:tbl>");
        assertEquals(3, ((TableBlock) blocks(read).get(0)).columnWidths().size());
        assertTrue(Packages.write(read, DocumentFormat.ODT).length > 0 && Packages.write(read, DocumentFormat.PDF).length > 0);
    }

    private static byte[] jpeg(boolean adobe) {
        // The size header of a four-component JPEG is enough: the PDF takes the data as it is.
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int value : new int[] {0xFF, 0xD8}) {
            data.write(value);
        }
        if (adobe) {
            for (int value : new int[] {0xFF, 0xEE, 0, 14, 'A', 'd', 'o', 'b', 'e', 0, 100, 0, 0, 0, 0, 2}) {
                data.write(value);
            }
        }
        for (int value : new int[] {0xFF, 0xC0, 0, 20, 8, 0, 4, 0, 4, 4, 1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0, 4, 0x11, 0, 0xFF, 0xD9}) {
            data.write(value);
        }
        return data.toByteArray();
    }

    @Test
    void writesCmykJpeg() throws IOException {
        PortableDocument plain = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(jpeg(false), ImageMediaType.JPEG)));
        PortableDocument adobe = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(jpeg(true), ImageMediaType.JPEG)));
        assertTrue(new String(Packages.write(plain, DocumentFormat.PDF), StandardCharsets.ISO_8859_1).contains("/DeviceCMYK /BitsPerComponent"));
        assertTrue(new String(Packages.write(adobe, DocumentFormat.PDF), StandardCharsets.ISO_8859_1).contains("/DeviceCMYK /Decode [1 0 1 0 1 0 1 0]"), "Adobe's CMYK is inverted");

        // A JPEG of two components, or a CMYK one in PDF/A that cannot be decoded, leaves its place empty and is reported.
        byte[] two = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xC0, 0, 14, 8, 0, 4, 0, 4, 2, 1, 0x11, 0, 2, 0x11, 0, (byte) 0xFF, (byte) 0xD9};
        PortableDocument twoComponents = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(two, ImageMediaType.JPEG)));
        for (var pair : List.of(Map.entry(twoComponents, PdfWriteOptions.DEFAULT), Map.entry(plain, PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B)))) {
            var output = new ByteArrayOutputStream();
            WriteResult result = new PdfDocumentWriter().write(pair.getKey(), output, pair.getValue());
            assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().startsWith("PDF: a JPEG image is left out"))
                && new String(output.toByteArray(), StandardCharsets.ISO_8859_1).contains("/Subtype /Form /BBox [0 0 1 1]"), "a JPEG that cannot be written is left out: " + result.warnings());
            assertThrows(UnsupportedFeatureException.class, () -> new PdfDocumentWriter().write(pair.getKey(), new ByteArrayOutputStream(),
                pair.getValue().withUnsupportedContent(UnsupportedContentBehavior.FAIL)));
        }
    }

    @Test
    void writesPicturesInTextBoxesAndNotes() throws IOException {
        for (DocumentFormat format : PACKAGES) {
            valid(Packages.write(lists(box(90, 60, picture())), format), "a picture in a text box as " + format);
            valid(Packages.write(lists(new Paragraph(List.of(new TextRun("x"), new Footnote(picture())))), format), "a picture in a note as " + format);
        }
    }

    @Test
    void writesNumberedHeadings() {
        // A heading as the first block of an item carries the number (it had none, and an empty numbered paragraph followed).
        PortableDocument document = lists(new ListBlock("N", List.of(new ListItem(new Heading(HeadingLevel.LEVEL1, new TextRun("One"))),
                new ListItem(new Heading(HeadingLevel.LEVEL1, new TextRun("Two"))))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.RTF)) {
            assertEquals("1\tOne\n2\tTwo\n", Imports.plain(Packages.read(Packages.write(document, format), format)), format.name());
        }
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String xml = Packages.readText(docx, "word/document.xml");
        assertEquals(3, xml.split("<w:numPr>", -1).length);
        assertEquals(3, xml.split("<w:p>", -1).length, "no empty numbered paragraph");
    }

    @Test
    void readsOdtTextInShapesAndNoteLists() throws IOException {
        ReadResult read = odt("<text:p>x<draw:rect svg:width=\"90pt\" svg:height=\"60pt\"><text:p>in shape</text:p></draw:rect><text:note text:note-class=\"footnote\"><text:note-citation>1</text:note-citation>"
                + "<text:note-body><text:list><text:list-item><text:p>in list</text:p></text:list-item></text:list></text:note-body></text:note></text:p>");
        DrawingShape shape = all(read.document(), DrawingShape.class).get(0);
        assertEquals(ShapeKind.TEXT_BOX, shape.kind());
        assertEquals("in shape", text(shape.content().get(0)));
        Footnote note = all(read.document(), Paragraph.class).stream().flatMap(paragraph -> paragraph.inlines().stream()).filter(Footnote.class::isInstance).map(Footnote.class::cast).findFirst().orElseThrow();
        assertEquals("in list", text(note.blocks().get(0)));
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("list or table in a note")));
    }

    private static String wsp(int x, int y, String text) {
        return "<wps:wsp><wps:spPr><a:xfrm><a:off x='" + x + "' y='" + y + "'/><a:ext cx='1270000' cy='635000'/></a:xfrm><a:prstGeom prst='rect'/></wps:spPr><wps:txbx><w:txbxContent><w:p><w:r><w:t>"
                + text + "</w:t></w:r></w:p></w:txbxContent></wps:txbx></wps:wsp>";
    }

    private static String drawing(String inner) {
        return "<w:p><w:r><w:drawing xmlns:a='http://schemas.openxmlformats.org/drawingml/2006/main' xmlns:wp='http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing'"
                + " xmlns:wps='http://schemas.microsoft.com/office/word/2010/wordprocessingShape' xmlns:wpg='http://schemas.microsoft.com/office/word/2010/wordprocessingGroup'>" + inner + "</w:drawing></w:r></w:p>";
    }

    private static void floats(PortableDocument document) {
        PositionedArea area = (PositionedArea) blocks(document).get(0);
        assertEquals(ImageWrap.IN_FRONT, area.wrap());
        assertEquals(HorizontalAnchor.PAGE, area.horizontalRelativeTo());
        assertEquals(VerticalAnchor.MARGIN, area.verticalRelativeTo());
        assertEquals(VerticalFloatAlignment.BOTTOM, area.verticalAlignment());
        assertEquals(10, points(area.offsetX()), 0.01);
        assertEquals(ImageWrap.NONE, area.items().get(0).wrap());
        at(area.items().get(0), 50, 50, 50, 25, "one");
        at(area.items().get(1), 0, 100, 100, 50, "two");
    }

    @Test
    void readsShapeGroups() throws IOException {
        // The group is drawn at half its own coordinates; the nested group moves and doubles its member again.
        String group = "<a:graphic><a:graphicData uri='http://schemas.microsoft.com/office/word/2010/wordprocessingGroup'><wpg:wgp><wpg:cNvGrpSpPr/>"
                + "<wpg:grpSpPr><a:xfrm><a:off x='0' y='0'/><a:ext cx='2540000' cy='2540000'/><a:chOff x='1270000' y='0'/><a:chExt cx='5080000' cy='5080000'/></a:xfrm></wpg:grpSpPr>"
                + wsp(2540000, 1270000, "one")
                + "<wpg:grpSp><wpg:grpSpPr><a:xfrm><a:off x='1270000' y='2540000'/><a:ext cx='2540000' cy='1270000'/><a:chOff x='0' y='0'/><a:chExt cx='1270000' cy='635000'/></a:xfrm></wpg:grpSpPr>"
                + wsp(0, 0, "two") + "</wpg:grpSp></wpg:wgp></a:graphicData></a:graphic>";
        String extent = "<wp:extent cx='2540000' cy='2540000'/>";
        PositionedArea inline = (PositionedArea) blocks(docx(drawing("<wp:inline>" + extent + group + "</wp:inline>"))).get(0);
        assertEquals(200, inline.width().points(), 0.1);
        at(inline.items().get(0), 50, 50, 50, 25, "one");
        at(inline.items().get(1), 0, 100, 100, 50, "two");
        for (DocumentFormat format : PACKAGES) {
            valid(Packages.write(lists(inline), format), "a shape group as " + format);
        }

        PortableDocument floating = docx(drawing("<wp:anchor behindDoc='0'><wp:positionH relativeFrom='page'><wp:posOffset>127000</wp:posOffset></wp:positionH><wp:positionV relativeFrom='margin'><wp:align>bottom</wp:align></wp:positionV>"
                + extent + "<wp:wrapNone/>" + group + "</wp:anchor>"));
        floats(floating);
        PortableDocument written = lists(blocks(floating).get(0), new Paragraph(new TextRun("x")));
        byte[] docx = Packages.write(written, DocumentFormat.DOCX);
        valid(docx, "a floating area as DOCX");
        floats(Packages.read(docx, DocumentFormat.DOCX));
        byte[] odt = Packages.write(written, DocumentFormat.ODT);
        valid(odt, "a floating area as ODT");
        assertTrue(Packages.readText(odt, "content.xml").contains("style:vertical-pos=\"bottom\"") && Packages.readText(odt, "content.xml").contains("text:anchor-type=\"paragraph\""));

        // Lines that are not broken in Word need a wider box; centred text grows to both sides, up to the group's edge.
        for (String alignment : List.of("left", "center")) {
            String unwrapped = wsp(2540000, 1270000, "10,000,000").replace("</wps:wsp>", "<wps:bodyPr wrap='none'/></wps:wsp>").replace("<w:p>", "<w:p><w:pPr><w:jc w:val='" + alignment + "'/></w:pPr>");
            DrawingShape box = ((PositionedArea) blocks(docx(drawing("<wp:inline>" + extent + group.replace(wsp(2540000, 1270000, "one"), unwrapped) + "</wp:inline>"))).get(0)).items().get(0);
            assertTrue(box.width().points() >= 75, alignment);
            assertEquals(alignment.equals("center") ? 75 : 50, points(box.offsetX()) + (alignment.equals("center") ? box.width().points() / 2 : 0), 0.01, alignment);
        }

        // Word 2007 and older.
        PositionedArea vml = (PositionedArea) blocks(docx("<w:p><w:r><w:pict xmlns:v='urn:schemas-microsoft-com:vml'><v:group style='position:absolute;margin-left:10pt;margin-top:20pt;width:200pt;height:100pt' coordorigin='100,0' coordsize='400,200'>"
                + "<v:rect style='position:absolute;left:200;top:100;width:100;height:50'><v:textbox><w:txbxContent><w:p><w:r><w:t>old</w:t></w:r></w:p></w:txbxContent></v:textbox></v:rect></v:group></w:pict></w:r></w:p>")).get(0);
        assertEquals(ImageWrap.IN_FRONT, vml.wrap());
        assertEquals(10, points(vml.offsetX()), 0.01);
        assertEquals(20, points(vml.offsetY()), 0.01);
        at(vml.items().get(0), 50, 50, 50, 25, "old");
    }

    /** The area is the box around the members (10 to 120 pt, 20 to 90 pt); the nested group is flattened. */
    private static void holds(PositionedArea area) {
        assertEquals(110, area.width().points(), 0.1);
        assertEquals(70, area.height().points(), 0.1);
        assertEquals("alt", area.altText());
        assertEquals(List.of(ShapeKind.TEXT_BOX, ShapeKind.FREEFORM, ShapeKind.RECTANGLE), area.items().stream().map(DrawingShape::kind).toList());
        double[][] places = {{20, 30}, {0, 0}, {85, 45}};
        for (int index = 0; index < places.length; index++) {
            assertEquals(places[index][0], points(area.items().get(index).offsetX()), 0.1);
            assertEquals(places[index][1], points(area.items().get(index).offsetY()), 0.1);
        }
        assertEquals("one", text(area.items().get(0).content().get(0)));
        assertEquals("#FF0000", area.items().get(0).fill().toString());
        assertEquals(90, area.items().get(2).rotation(), 0.1);
    }

    private static String odtGroup(String anchor) {
        return "<text:p>x</text:p><text:p><draw:g draw:style-name=\"g\" text:anchor-type=\"" + anchor + "\"><svg:title>alt</svg:title>"
                + "<draw:custom-shape draw:style-name=\"s\" svg:x=\"30pt\" svg:y=\"50pt\" svg:width=\"90pt\" svg:height=\"40pt\"><text:p>one</text:p>"
                + "<draw:enhanced-geometry draw:type=\"rectangle\" draw:enhanced-path=\"M 0 0\"/></draw:custom-shape>"
                + "<draw:g><draw:line svg:x1=\"10pt\" svg:y1=\"90pt\" svg:x2=\"40pt\" svg:y2=\"20pt\"/>"
                + "<draw:rect svg:width=\"20pt\" svg:height=\"10pt\" draw:transform=\"rotate (-1.5707963) translate (110pt 60pt)\"/></draw:g></draw:g></text:p>";
    }

    @Test
    void readsOdtShapeGroups() throws IOException {
        PositionedArea inline = (PositionedArea) blocks(odt(odtGroup("as-char")).document()).get(1);
        assertEquals(ImageWrap.NONE, inline.wrap());
        holds(inline);
        ReadResult read = odt(odtGroup("paragraph"));
        PositionedArea floating = (PositionedArea) blocks(read.document()).get(1);
        assertTrue(floating.wrap() == ImageWrap.IN_FRONT && floating.horizontalRelativeTo() == HorizontalAnchor.PAGE && read.warnings().isEmpty(), read.warnings().toString());
        assertEquals(10, points(floating.offsetX()), 0.1);
        assertEquals(20, points(floating.offsetY()), 0.1);
        holds(floating);

        // The same group through every format that has groups, and a control and a picture in an area.
        PositionedArea mixed = new PositionedArea(pt(100), pt(50), List.of(box(40, 20, new FormField(FormFieldKind.TEXT, "name")), box(40, 20, picture()).withOffsetX(pt(60)).withOffsetY(pt(30))));
        for (DocumentFormat format : PACKAGES) {
            byte[] bytes = Packages.write(lists(new Paragraph(new TextRun("x")), floating, mixed), format);
            valid(bytes, "an ODT group as " + format);
            List<PositionedArea> again = all(Packages.read(bytes, format), PositionedArea.class);
            assertEquals(2, again.size());
            holds(again.get(0));
            assertEquals(2, again.get(1).items().size());
        }
    }

    private static DrawingShape shape(String element) throws IOException {
        return all(odt("<text:p>" + element + "</text:p>").document(), DrawingShape.class).get(0);
    }

    private static DrawingShape custom(String path, String more, String equations) throws IOException {
        return shape("<draw:custom-shape draw:style-name=\"s\" svg:width=\"100pt\" svg:height=\"50pt\"><draw:enhanced-geometry svg:viewBox=\"0 0 200 100\" " + more + " draw:enhanced-path=\"" + path + "\">"
                + equations + "</draw:enhanced-geometry></draw:custom-shape>");
    }

    private static String steps(DrawingShape shape) {
        return shape.path().stream().map(step -> switch (step.command()) {
            case CLOSE -> "Z";
            case CUBIC_TO -> "C" + Arrays.stream(new Length[] {step.x1(), step.y1(), step.x2(), step.y2(), step.x(), step.y()}).map(length -> Long.toString(Math.round(length.points()))).collect(Collectors.joining(","));
            default -> step.command().name().charAt(0) + "" + Math.round(step.x().points()) + "," + Math.round(step.y().points());
        }).collect(Collectors.joining(" "));
    }

    @Test
    void readsOdtOutlines() throws IOException {
        String equations = "<draw:equation draw:name=\"a\" draw:formula=\"$0 *2+-(right-190)\"/><draw:equation draw:name=\"b\" draw:formula=\"if(?a -50,min(?a ,80),0)/2\"/>";
        assertEquals("M35,0 L100,18 L0,50 Z", steps(custom("M ?a 0 L right ?b left bottom Z N", "draw:modifiers=\"40\"", equations)));
        assertEquals("M100,0 L80,10", steps(custom("M 0 0 L 40 20 N", "draw:mirror-horizontal=\"true\"", "")));
        assertEquals("M0,50 C28,50,50,28,50,0", steps(custom("M 0 100 X 100 0 N", "", "")));
        assertEquals("M100,25 C100,39,78,50,50,50", steps(custom("U 100 50 100 50 0 90 N", "", "")));
        assertEquals("M100,25 C100,39,78,50,50,50", steps(custom("V 0 0 200 100 200 50 100 100 N", "", "")));
        assertNotNull(custom("M 0 0 L 40 20 N", "", "").fill());
        assertNull(custom("M 0 0 L 40 20 F N", "", "").fill());
        assertEquals("M1,1 L3,1 L4,1 L4,3 C4,4,5,5,6,5 C7,5,7,4,7,3 Z",
                steps(shape("<draw:path svg:width=\"10pt\" svg:height=\"10pt\" svg:viewBox=\"0 0 10 10\" svg:d=\"m1 1l2 0h1v2c0 1 1 2 2 2s1-1 1-2z\"/>")));
        assertEquals("M0,0 L10,0 L5,10 Z", steps(shape("<draw:polygon svg:width=\"10pt\" svg:height=\"10pt\" svg:viewBox=\"0 0 100 100\" draw:points=\"0,0 100,0 50,100\"/>")));

        // The way of a connector counts in hundredths of a millimetre from its start (1 pt = 35.28).
        DrawingShape connector = shape("<draw:connector text:anchor-type=\"paragraph\" svg:x1=\"100pt\" svg:y1=\"50pt\" svg:x2=\"60pt\" svg:y2=\"90pt\" svg:d=\"M3528 1764v706h-1411v705\"/>");
        assertEquals("M40,0 L40,20 L0,20 L0,40", steps(connector));
        assertEquals(60, connector.offsetX().points(), 0.1);
        assertEquals(50, connector.offsetY().points(), 0.1);

        // An equation that refers to itself and a path with an unknown command are reported, not followed.
        for (String[] bad : new String[][] {{"M ?a 0 L 1 1 N", "?a +1"}, {"M 0 0 G 1 1 1 1 N", "1"}, {"M ?a 0 L 1 1 N", "(".repeat(100_000)}}) {
            ReadResult read = odt("<text:p>x<draw:custom-shape svg:width=\"100pt\" svg:height=\"50pt\"><draw:enhanced-geometry svg:viewBox=\"0 0 200 100\" draw:enhanced-path=\"" + bad[0]
                    + "\"><draw:equation draw:name=\"a\" draw:formula=\"" + bad[1] + "\"/></draw:enhanced-geometry></draw:custom-shape></text:p>");
            assertEquals(List.of("Paragraph"), kinds(blocks(read.document())));
            assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("outline of a shape")));
        }
    }

    @Test
    void readsGrowingOdtFrames() throws IOException {
        // A frame of LibreOffice states its least height; a table in it stays a table.
        ReadResult read = odt("<text:p>x<draw:frame svg:width=\"100pt\"><draw:text-box fo:min-height=\"20pt\"><text:p>" + "word ".repeat(40).strip() + "</text:p>"
                + "<table:table><table:table-column/><table:table-row><table:table-cell><text:p>cell</text:p></table:table-cell></table:table-row></table:table>"
                + "</draw:text-box></draw:frame></text:p><text:p>y<draw:frame><draw:text-box fo:min-height=\"90pt\" fo:min-width=\"1pt\"><text:p>short</text:p></draw:text-box></draw:frame></text:p>");
        assertEquals(List.of("Paragraph", "DrawingShape", "Paragraph", "DrawingShape"), kinds(blocks(read.document())));
        DrawingShape grown = (DrawingShape) blocks(read.document()).get(1);
        DrawingShape narrow = (DrawingShape) blocks(read.document()).get(3);
        assertEquals(100, grown.width().points(), 0.1);
        // The least height stays the height; the box grows with its text (it was an estimate of the grown height).
        assertTrue(grown.growsWithText() && grown.content().get(0) instanceof Paragraph && grown.content().get(1) instanceof TableBlock cellTable
                && cellTable.rows().size() == 1 && cellTable.rows().get(0).cells().size() == 1 && text(cellTable.rows().get(0).cells().get(0).blocks().get(0)).equals("cell"),
                grown.content().toString());
        assertEquals(20, grown.height().points(), 0.1);
        assertTrue(narrow.growsWithText() && narrow.width().points() > 25 && narrow.width().points() < 60, narrow.width().toString());
        assertEquals(90, narrow.height().points(), 0.1);
        ReadResult zero = odt("<text:p>x<draw:frame svg:width=\"100pt\"><draw:text-box fo:min-height=\"0cm\"><text:p>grows from nothing</text:p></draw:text-box></draw:frame></text:p>");
        List<DrawingShape> zeroShapes = blocks(zero.document()).stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).toList();
        assertTrue(zeroShapes.size() == 1 && zeroShapes.get(0).growsWithText() && zeroShapes.get(0).height().points() > 0,
                "a frame with a least height of zero is read: " + zero.warnings());
        assertTrue(read.warnings().stream().noneMatch(warning -> warning.message().contains("inside a text box")), "a table in a frame is no longer reported");

        // A frame in a list item in a frame (LibreOffice's letter template tdf131621): the inner frame gives its paragraphs,
        // so every format keeps the address; RTF dropped it, as a text box holds no box.
        PortableDocument nested = odt("<text:p>x<draw:frame svg:width=\"100pt\" svg:height=\"80pt\"><draw:text-box><text:list><text:list-item>"
                + "<text:p><draw:frame svg:width=\"60pt\" svg:height=\"20pt\"><draw:text-box><text:p>Detmolder Str.</text:p></draw:text-box></draw:frame></text:p>"
                + "</text:list-item></text:list></draw:text-box></draw:frame></text:p>").document();
        List<Block> nestedContent = blocks(nested).stream().filter(DrawingShape.class::isInstance).map(DrawingShape.class::cast).findFirst().orElseThrow().content();
        assertTrue(nestedContent.size() == 1 && nestedContent.get(0) instanceof ListBlock nestedList && nestedList.items().size() == 1
                && nestedList.items().get(0).blocks().size() == 1 && text(nestedList.items().get(0).blocks().get(0)).equals("Detmolder Str."),
                "a frame in a list item of a frame gives its paragraphs: " + nestedContent);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF)) {
            PortableDocument back = Packages.read(Packages.write(nested, format), format);
            assertTrue(new String(Packages.write(back, DocumentFormat.TEXT), StandardCharsets.UTF_8).contains("Detmolder Str."), format + " keeps the text of a list in a box");
        }
        assertThrows(IllegalArgumentException.class, () -> new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(10), Length.fromPoints(10),
                List.of(new ListBlock("N", List.of(new ListItem(new DrawingShape(ShapeKind.TEXT_BOX, Length.fromPoints(5), Length.fromPoints(5),
                        List.of(new Paragraph(new TextRun("in"))), null))))), null), "a text box holds no box, not even in a list item");

        // The border and the background of a frame; the colours of a shape among the defaults.
        DrawingShape frame = shape("<draw:frame draw:style-name=\"f\" svg:width=\"50pt\" svg:height=\"50pt\"><draw:text-box><text:p>x</text:p></draw:text-box></draw:frame>");
        assertTrue(frame.fill().toString().equals("#00FF00") && frame.outline().toString().equals("#0000FF") && frame.outlineWidth().points() == 2 && frame.dash() == ShapeDash.DASH);
        DrawingShape plain = all(odt("<text:p><draw:rect svg:width=\"50pt\" svg:height=\"50pt\"/></text:p>", "<style:default-style style:family=\"graphic\"><style:graphic-properties draw:fill-color=\"#123456\" svg:stroke-color=\"#654321\"/></style:default-style>").document(), DrawingShape.class).get(0);
        assertTrue(plain.fill().toString().equals("#123456") && plain.outline().toString().equals("#654321"));

        // The picture of a frame with a caption stands above its text, also after a write.
        List<Block> caption = all(Packages.read(Packages.write(lists(box(90, 60, picture(new TextRun("Figure")))), DocumentFormat.ODT), DocumentFormat.ODT), DrawingShape.class).get(0).content();
        assertEquals(List.of("[InlineImage]", "Figure"), caption.stream().map(CorpusFindingTest::text).toList());
    }

    private static int pdfLength(DrawingShape shape, boolean inCell) {
        Block block = inCell ? new TableBlock(List.of(new TableRow(new TableCell(List.of(shape))))) : new PositionedArea(pt(90), pt(90), List.of(shape));
        return Packages.write(lists(block), DocumentFormat.PDF).length;
    }

    @Test
    void drawsShapesInCellsAndTurnedShapesInGroups() {
        DrawingShape box = box(50, 20, new Paragraph(new TextRun("turned"))).withOutline(Color.BLACK);
        assertTrue(pdfLength(box, true) > pdfLength(new DrawingShape(ShapeKind.RECTANGLE, pt(50), pt(20)), true));
        assertTrue(pdfLength(box.withRotation(30), false) > pdfLength(box, false));
    }

    @Test
    void readsEmptyOdtParagraphs() throws IOException {
        // An empty paragraph is a line, as from DOCX; one that only holds a drawing that is not mapped and the bare one of an empty cell are not.
        PortableDocument read = odt("<text:p>a</text:p><text:p/><text:p text:style-name=\"Standard\"><text:soft-page-break/></text:p><text:p><draw:caption/></text:p><table:table><table:table-column table:number-columns-repeated=\"3\"/><table:table-row>"
                + "<table:table-cell><text:p/></table:table-cell><table:table-cell><text:p text:style-name=\"Standard\"/></table:table-cell><table:table-cell><text:p>b</text:p><text:p/></table:table-cell></table:table-row></table:table>").document();
        assertEquals(List.of("Paragraph", "Paragraph", "Paragraph", "TableBlock"), kinds(blocks(read)));
        assertTrue(text(blocks(read).get(1)).isEmpty() && text(blocks(read).get(2)).isEmpty());
        assertEquals(List.of(0, 1, 2), ((TableBlock) blocks(read).get(3)).rows().get(0).cells().stream().map(cell -> cell.blocks().size()).toList());
        for (DocumentFormat format : PACKAGES) {
            assertEquals(List.of("Paragraph", "Paragraph", "Paragraph", "TableBlock"), kinds(blocks(Packages.read(Packages.write(lists(blocks(read).toArray(Block[]::new)), format), format))), format.toString());
            // An empty numbered paragraph has its number, as in Word.
            ListBlock list = new ListBlock("N", List.of(new ListItem(new Paragraph(new TextRun("x"))), new ListItem(new Paragraph(List.<Inline>of()))));
            assertEquals(2, blocks(Packages.read(Packages.write(lists(list), format), format)).stream().mapToInt(block -> ((ListBlock) block).items().size()).sum(), format.toString());
        }
    }

    @Test
    void readsLandscapePages() throws IOException {
        // The page lies in the file as it is printed; the model keeps it upright with an orientation.
        PortableDocument landscape = docx("<w:p/><w:sectPr><w:pgSz w:w='16838' w:h='11906' w:orient='landscape'/></w:sectPr>");
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.RTF)) {
            Section section = Packages.read(Packages.write(new PortableDocument(new DocumentMetadata(), landscape.sections().get(0)), format), format).sections().get(0);
            assertEquals(PageOrientation.LANDSCAPE, section.orientation());
            assertEquals(841.9, section.pageSize().height().points(), 0.1);
            assertEquals(595.3, section.pageSize().width().points(), 0.1);
        }
        assertTrue(new String(Packages.write(landscape, DocumentFormat.PDF), StandardCharsets.ISO_8859_1).contains("/MediaBox [0 0 841.9 595.3"));
    }

    @Test
    void keepsOdtPartsWithoutMediaType() {
        byte[] odt = Packages.addPart(Packages.write(lists(item("a", 1)), DocumentFormat.ODT), "extra.bin", "x");
        assertTrue(Packages.readText(odt, "META-INF/manifest.xml").contains("manifest:media-type=\"\""));
        assertEquals("x", Packages.readText(Packages.write(Packages.read(odt, DocumentFormat.ODT), DocumentFormat.ODT), "extra.bin"));
    }

    /** A paragraph with tab stops and formatting of its own over a named style kept only the named style in ODT (.NET). */
    @Test
    void keepsFormattingWithTabStops() {
        ParagraphStyle tabs = new ParagraphStyle().withTabStops(List.of(new TabStop(pt(100), TabStopAlignment.RIGHT)));
        assertEquals(tabs, new ParagraphStyle().withTabStops(List.of(new TabStop(pt(100), TabStopAlignment.RIGHT))));
        assertNotEquals(tabs, new ParagraphStyle().withTabStops(List.of()));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("centred")).withStyle(tabs.withStyleName("Mine").withAlignment(TextAlignment.CENTER))))
                .withStyles(List.of(tabs.withStyleName("Mine")));
        PortableDocument docx = Packages.read(Packages.write(document, DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertEquals(TextAlignment.CENTER, ((Paragraph) blocks(Packages.read(Packages.write(docx, DocumentFormat.ODT), DocumentFormat.ODT)).get(0)).style().alignment());
    }
}
