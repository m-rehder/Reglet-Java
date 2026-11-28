package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageFrame;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PictureWatermark;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PortableDocumentBuilder;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Watermark;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of FieldChecks (OF-C02) and PdfTemplateChecks (S04, OF-B09). */
class FieldsAndPdfTemplatesTest {
    // --- FieldChecks ---------------------------------------------------------------------------------------------

    private static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    private static final String STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";

    private static PortableDocument figure(Field field) {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Figure "), field))));
    }

    private static PortableDocument chapter(List<Field> fields) {
        List<Inline> inlines = new ArrayList<>(List.of(new Bookmark("target"), new TextRun("Chapter ")));
        for (Field field : fields) {
            inlines.add(field);
            inlines.add(new TextRun(" "));
        }
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(inlines)));
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format, ByteArrayOutputStream buffer) throws IOException {
        return DocumentWriter.write(document, buffer, format);
    }

    @Test
    void writesDocxField() {
        String document = Packages.readText(Packages.write(figure(new Field("SEQ Figure \\* ARABIC", "1")), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(document.contains("SEQ Figure") && document.contains("w:fldCharType=\"begin\"") && document.contains("w:fldCharType=\"end\"") && document.contains("<w:t>1</w:t>"));
    }

    @Test
    void keepsOdtResultAndReports() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(figure(new Field("IF 1 = 1 \"yes\" \"no\"", "yes")), DocumentFormat.ODT, buffer);
        assertTrue(Packages.readText(buffer.toByteArray(), "content.xml").contains(">yes<"));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("IF 1 = 1")));
        Paragraph paragraph = (Paragraph) Packages.read(buffer.toByteArray(), DocumentFormat.ODT).sections().get(0).blocks().get(0);
        assertEquals("Figure yes", paragraph.inlines().stream().filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining()));
        assertTrue(paragraph.inlines().stream().noneMatch(Field.class::isInstance), "the field instruction is not recovered");
    }

    @Test
    void mapsOdtFields() throws IOException {
        List<Field> fields = List.of(new Field("SEQ Figure \\* ARABIC", "1"), new Field("SEQ Table \\* ROMAN \\* MERGEFORMAT", "II"), new Field("REF target \\h", "Chapter"),
                new Field("TITLE", "Report"), new Field("AUTHOR", "Ada"), new Field("FILENAME", "report.odt"));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(chapter(fields), DocumentFormat.ODT, buffer);
        assertFalse(result.hasWarnings(), result.warnings().toString());
        XElement xml = Xml.parse(Packages.readText(buffer.toByteArray(), "content.xml"));
        List<XElement> sequences = xml.descendants(XName.of(TEXT, "sequence"));
        assertEquals(2, sequences.size());
        assertTrue("Figure".equals(sequences.get(0).attributeValue(XName.of(TEXT, "name"))) && "ooow:Figure+1".equals(sequences.get(0).attributeValue(XName.of(TEXT, "formula")))
                && "1".equals(sequences.get(0).attributeValue(XName.of(STYLE, "num-format"))) && sequences.get(0).value().equals("1"));
        assertTrue("I".equals(sequences.get(1).attributeValue(XName.of(STYLE, "num-format"))) && sequences.get(1).value().equals("II"));
        assertEquals(List.of("Figure", "Table"), xml.descendants(XName.of(TEXT, "sequence-decl")).stream().map(decl -> decl.attributeValue(XName.of(TEXT, "name"))).toList());
        List<XElement> references = xml.descendants(XName.of(TEXT, "bookmark-ref"));
        assertTrue(references.size() == 1 && "text".equals(references.get(0).attributeValue(XName.of(TEXT, "reference-format")))
                && "target".equals(references.get(0).attributeValue(XName.of(TEXT, "ref-name"))) && references.get(0).value().equals("Chapter"));
        assertEquals("Report", xml.descendants(XName.of(TEXT, "title")).get(0).value());
        assertEquals("Ada", xml.descendants(XName.of(TEXT, "initial-creator")).get(0).value());
        XElement file = xml.descendants(XName.of(TEXT, "file-name")).get(0);
        assertTrue(file.value().equals("report.odt") && "name-and-extension".equals(file.attributeValue(XName.of(TEXT, "display"))));
        Paragraph read = (Paragraph) Packages.read(buffer.toByteArray(), DocumentFormat.ODT).sections().get(0).blocks().get(0);
        List<String> readFields = read.inlines().stream().filter(Field.class::isInstance).map(Field.class::cast).map(field -> field.instruction() + "=" + field.result()).toList();
        assertEquals(List.of("SEQ Figure \\* ARABIC=1", "SEQ Table \\* ROMAN=II", "REF target \\h=Chapter", "TITLE=Report", "AUTHOR=Ada", "FILENAME=report.odt"), readFields);
        PortableDocument page = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new PageRefField("target"))));
        Paragraph pageRead = (Paragraph) Packages.read(Packages.write(page, DocumentFormat.ODT), DocumentFormat.ODT).sections().get(0).blocks().get(0);
        assertTrue(pageRead.inlines().stream().anyMatch(PageRefField.class::isInstance), "page references stay PAGEREF");
    }

    @Test
    void drawsPdfResultAndReportsUnknownCodes() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(figure(new Field("SEQ Figure \\* ARABIC", "42")), DocumentFormat.PDF, buffer);
        assertTrue(PdfStreams.decompress(buffer.toByteArray()).contains("(42) Tj"));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("SEQ Figure")));
        WriteResult unknown = write(figure(new Field("UNKNOWNCODE")), DocumentFormat.PDF, new ByteArrayOutputStream());
        assertTrue(unknown.warnings().stream().anyMatch(warning -> warning.message().contains("UNKNOWNCODE")));
        assertThrows(IllegalArgumentException.class, () -> new Field(" "));
        assertThrows(NullPointerException.class, () -> new Field(null));
    }

    // --- PdfTemplateChecks ---------------------------------------------------------------------------------------

    private static byte[] pdf(PortableDocument document, PageTemplate template) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withPageTemplate(template));
        return buffer.toByteArray();
    }

    private static PortableDocument content() {
        return PortableDocument.create().paragraph("Content").build();
    }

    @Test
    void writesWatermarks() throws IOException {
        byte[] bytes = pdf(content(), new PageTemplate().withWatermark(new Watermark("ENTWURF")));
        String content = PdfStreams.decompress(bytes);
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(content.contains("(ENTWURF) Tj") && content.contains(" gs\n") && latin.contains("/ExtGState") && latin.contains("/ca 0.1"));
        byte[] picture = pdf(content(), new PageTemplate().withPictureWatermark(new PictureWatermark(TestImages.rgbPng(40, 20, 200, 200, 200), ImageMediaType.PNG)
                .withWidth(Length.fromPoints(100)).withOpacity(0.25)));
        String pictureContent = PdfStreams.decompress(picture);
        assertTrue(pictureContent.contains("100 0 0 50 247.638 395.945 cm"), "the picture watermark is drawn centered: " + pictureContent);
        assertTrue(Pattern.compile("q\\s+/\\S+ gs\\s+q\\s+[^\\n]+ cm\\s+/\\S+ Do\\s+Q\\s+Q\\s+EMC").matcher(pictureContent).find(), "the opacity is restored before the page content");
        String pictureLatin = new String(picture, StandardCharsets.ISO_8859_1);
        assertTrue(pictureLatin.contains("/Subtype /Image") && pictureLatin.contains("/ca 0.25"));
        ByteArrayOutputStream svg = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(content(), svg, PdfWriteOptions.DEFAULT.withPageTemplate(new PageTemplate().withPictureWatermark(
                new PictureWatermark("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>".getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG))));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("SVG picture watermark")));
    }

    @Test
    void writesPageFrameAndTemplateBands() throws IOException {
        String frame = PdfStreams.decompress(pdf(content(), new PageTemplate().withPageFrame(new PageFrame().withInset(Length.fromPoints(24)))));
        assertTrue(frame.contains("24 24 547.276 793.89 re\nS\n"), frame);
        String bands = PdfStreams.decompress(pdf(content(), new PageTemplate().withHeader(new HeaderFooter(new Paragraph(new TextRun("Template header"))))
                .withFooter(new HeaderFooter(new Paragraph(new TextRun("Template footer"))))));
        assertTrue(bands.contains("(header) Tj") && bands.contains("(footer) Tj"));
        PortableDocument own = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Content"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("Ownheader")))));
        String overridden = PdfStreams.decompress(pdf(own, new PageTemplate().withHeader(new HeaderFooter(new Paragraph(new TextRun("Template header"))))));
        assertTrue(overridden.contains("Ownheader") && !overridden.contains("(Template) Tj"), "the section's own header wins");
    }

    @Test
    void drawsOnEveryPageAndReportsUnsupportedContent() throws IOException {
        PortableDocumentBuilder builder = PortableDocument.create();
        for (int index = 0; index < 120; index++) {
            builder.paragraph("Row " + index);
        }
        String content = PdfStreams.decompress(pdf(builder.build(), new PageTemplate().withWatermark(new Watermark("KOPIE")).withPageFrame(new PageFrame())));
        int watermarks = Xml.count(content, "(KOPIE) Tj");
        assertTrue(watermarks >= 2 && Xml.count(content, " re\n") == watermarks, "frame and watermark appear on every page");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(content(), buffer, PdfWriteOptions.DEFAULT.withPageTemplate(new PageTemplate().withHeader(new HeaderFooter(List.<Block>of(
                new TableBlock(List.of(new TableRow(new TableCell("Cell")))), new PageBreak())))));
        assertTrue(PdfStreams.decompress(buffer.toByteArray()).contains("(Cell) Tj"), "a table in the template header is drawn");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("PageBreak in a header or footer")));
    }
}
