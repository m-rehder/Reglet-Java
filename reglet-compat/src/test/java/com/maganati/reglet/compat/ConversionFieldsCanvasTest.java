package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Field;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.FieldResolver;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageInfo;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.PdfCanvasPage;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfInspectedFont;
import com.maganati.reglet.pdf.PdfInspection;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.TextAnchor;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of ConversionChecks, FieldPolicyChecks (OF-C04) and CanvasChecks. */
class ConversionFieldsCanvasTest {
    // --- ConversionChecks ----------------------------------------------------------------------------------------

    private static PortableDocument source() {
        return PortableDocument.create().heading("Title", 1).paragraph("Bodytext").build();
    }

    @Test
    void convertsBetweenFormats() {
        String odt = Packages.readText(Packages.write(Packages.read(Packages.write(source(), DocumentFormat.DOCX), DocumentFormat.DOCX), DocumentFormat.ODT), "content.xml");
        assertTrue(odt.contains("Title") && odt.contains("Bodytext"), "DOCX to ODT");
        String docx = Packages.readText(Packages.write(Packages.read(Packages.write(source(), DocumentFormat.ODT), DocumentFormat.ODT), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(docx.contains("Title") && docx.contains("Bodytext"), "ODT to DOCX");
        String fromPdf = Packages.readText(Packages.write(Packages.read(Packages.write(source(), DocumentFormat.PDF), DocumentFormat.PDF), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(fromPdf.contains("Bodytext"), "PDF to DOCX");
    }

    @Test
    void extractsPdfPages() throws IOException {
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Pageone")), new PageBreak(),
                new Paragraph(new TextRun("Pagetwo"))))), DocumentFormat.PDF);
        List<String> pages = DocumentReader.readPdfPages(new ByteArrayInputStream(pdf));
        assertTrue(pages.size() == 2 && pages.get(0).contains("Pageone") && pages.get(1).contains("Pagetwo"));
        byte[] lines = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("Lineone")),
                new Paragraph(new TextRun("Linetwo"))))), DocumentFormat.PDF);
        List<String> one = DocumentReader.readPdfPages(new ByteArrayInputStream(lines));
        assertTrue(one.size() == 1 && one.get(0).contains("Lineone\nLinetwo"), one.toString());
    }

    @Test
    void preservesUnknownParts() throws IOException {
        byte[] bytes = Packages.write(PortableDocument.create().paragraph("Hi {{Name}}").build(), DocumentFormat.DOCX);
        List<Packages.Entry> entries = new ArrayList<>(Packages.entries(bytes));
        entries.add(new Packages.Entry("custom/extra.txt", "preserved".getBytes(StandardCharsets.UTF_8)));
        bytes = Packages.zip(entries);
        DocumentTemplate template = DocumentTemplate.fromBytes(bytes).bindText("Name", "Ada");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of())), buffer, DocumentFormat.DOCX, DocxWriteOptions.DEFAULT.withTemplate(template));
        assertTrue(Packages.readText(buffer.toByteArray(), "word/document.xml").contains("Ada"));
        assertTrue(Packages.hasPart(buffer.toByteArray(), "custom/extra.txt"), "an unknown part is preserved");
    }

    // --- FieldPolicyChecks ---------------------------------------------------------------------------------------

    private static DocumentMetadata fieldMetadata() {
        Map<String, String> variables = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        variables.put("Author", "Short");
        return new DocumentMetadata().withTitle("Report").withCreated(OffsetDateTime.of(2024, 5, 6, 0, 0, 0, 0, ZoneOffset.UTC)).withVariables(variables);
    }

    private static String docxText(PortableDocument document) {
        Matcher matcher = Pattern.compile("<w:t(?: [^>]*)?>(.*?)</w:t>").matcher(Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml"));
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            text.append(matcher.group(1));
        }
        return text.toString();
    }

    private static String odtText(PortableDocument document) {
        String part = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        int start = part.indexOf("<office:body>");
        Matcher matcher = Pattern.compile(">([^<>]+)<").matcher(start >= 0 ? part.substring(start) : part);
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            text.append(matcher.group(1));
        }
        return text.toString();
    }

    private static String pdfText(PortableDocument document) {
        return PdfStreams.decompress(Packages.write(document, DocumentFormat.PDF));
    }

    @Test
    void cachedResultWinsEverywhere() {
        PortableDocument document = new PortableDocument(fieldMetadata(), new Section(new Paragraph(new Field(" DOCPROPERTY Title ", "cached"))));
        for (String text : List.of(docxText(document), odtText(document), pdfText(document))) {
            assertTrue(text.contains("cached") && !text.contains("Report"), text);
        }
    }

    @Test
    void sameVisibleResultInAllFormats() {
        List<Block> paragraphs = List.of(new Paragraph(new Field(" DOCPROPERTY Title ")), new Paragraph(new Field(" DOCVARIABLE Author ")),
                new Paragraph(new Field(" CREATEDATE \\@ \"yyyy-MM-dd\" ")), new Paragraph(new Field(" SEQ Figure ")), new Paragraph(new Field(" SEQ Figure ")),
                new Paragraph(new Field(" IF 1 = 1 \"yes\" \"no\" ")));
        PortableDocument document = new PortableDocument(fieldMetadata(), new Section(paragraphs));
        for (String text : List.of(docxText(document), odtText(document), pdfText(document))) {
            int position = 0;
            for (String value : List.of("Report", "Short", "2024-05-06", "1", "2", "yes")) {
                int found = text.indexOf(value, position);
                assertTrue(found >= 0, "'" + value + "' in order: " + text);
                position = found + value.length();
            }
        }
    }

    @Test
    void fieldWithoutValueStaysEmpty() throws IOException {
        PortableDocument document = new PortableDocument(fieldMetadata(), new Section(new Paragraph(List.of(new TextRun("before"), new Field(" MERGEFIELD Name "), new TextRun("after")))));
        String odt = odtText(document);
        assertTrue(odt.contains("before") && odt.contains("after") && !odt.contains("Name"), odt);
        String pdf = pdfText(document);
        assertTrue(pdf.contains("(before) Tj") && pdf.contains("(after) Tj") && !pdf.contains("Name"), pdf);
        assertTrue(new PdfDocumentWriter().write(document, new ByteArrayOutputStream()).warnings().stream().anyMatch(warning -> warning.message().contains("MERGEFIELD Name")));
        String docx = docxText(document);
        assertTrue(docx.contains("before") && docx.contains("after"));
    }

    @Test
    void resolveKeepsThePolicy() {
        PortableDocument document = new PortableDocument(fieldMetadata(), new Section(new Paragraph(List.<Inline>of(new Field(" DOCPROPERTY Title ", "cached"),
                new Field(" DOCPROPERTY Title "), new Field(" MERGEFIELD Name ")))));
        PortableDocument resolved = FieldResolver.resolve(document, FieldContext.fromMetadata(fieldMetadata()));
        List<Field> fields = ((Paragraph) resolved.sections().get(0).blocks().get(0)).inlines().stream().filter(Field.class::isInstance).map(Field.class::cast).toList();
        assertEquals("cached", fields.get(0).result());
        assertEquals("Report", fields.get(1).result(), "a missing result is calculated");
        assertNull(fields.get(2).result(), "an unknown value keeps the field without a result");
        assertNull(((Field) ((Paragraph) document.sections().get(0).blocks().get(0)).inlines().get(1)).result(), "the input document is unchanged");
    }

    // --- CanvasChecks --------------------------------------------------------------------------------------------

    private static final PdfCanvasFont HELLO = new PdfCanvasFont("Hello Sans");

    private static PdfCanvas canvas() {
        return new PdfCanvas(PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.add("Hello Sans", FontFace.load(SyntheticFont.pdfA()))
                .add("Subset Sans", FontFace.load(SyntheticFont.subset(false)))));
    }

    private static byte[] write(PdfCanvas canvas) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        canvas.write(buffer);
        return buffer.toByteArray();
    }

    private static List<double[]> moves(byte[] pdf) {
        Matcher matcher = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) Td").matcher(PdfStreams.decompressPages(pdf).get(0));
        List<double[]> moves = new ArrayList<>();
        while (matcher.find()) {
            moves.add(new double[] {Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))});
        }
        return moves;
    }

    @Test
    void drawsExtractableTextWithEmbeddedFont() throws IOException {
        PdfCanvas canvas = canvas();
        PdfCanvasPage first = canvas.addPage(PageSize.A3, PageOrientation.LANDSCAPE);
        first.drawRectangle(0, 0, 120, 20, Color.fromRgb(220, 220, 220), Color.BLACK, 0.5);
        first.drawLine(0, 20, 120, 20, 0.5, Color.BLACK);
        first.drawText("Hello", HELLO, 8, 2, 10, TextAnchor.CENTER_LEFT, Color.BLACK);
        first.drawText("AB", new PdfCanvasFont("Subset Sans", true, false), 8, 2, 40);
        canvas.addPage(PageSize.A4).drawText("Hola", HELLO, 8, 10, 10);
        byte[] pdf = write(canvas);
        List<String> texts = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
        assertTrue(texts.size() == 2 && texts.get(0).contains("Hello"), texts.toString());
        PdfInspection inspection = PdfInspection.read(new ByteArrayInputStream(pdf));
        assertEquals(2, inspection.pages().size());
        assertEquals(1190.55, inspection.pages().get(0).width(), 0.1, "A3 landscape is 420 x 297 mm");
        assertEquals(841.89, inspection.pages().get(0).height(), 0.1);
        List<PdfInspectedFont> fonts = inspection.pages().get(0).fonts();
        assertTrue(fonts.size() == 2 && fonts.stream().allMatch(PdfInspectedFont::isEmbedded), fonts.toString());
        assertEquals(List.of("SubsetTest"), fonts.stream().filter(PdfInspectedFont::isSubset).map(PdfInspectedFont::baseName).toList(), "a subset font is reported without its prefix");
    }

    @Test
    void anchorsAndMeasurementPlaceTextExactly() throws IOException {
        PdfCanvas canvas = canvas();
        PdfCanvasPage page = canvas.addPage(PageSize.A4);
        // The synthetic font: 1000 units per em, ascender 800, descender 200.
        page.drawText("Hello", HELLO, 10, 50, 100, TextAnchor.TOP_LEFT, Color.BLACK);
        page.drawText("Hello", HELLO, 10, 50, 100, TextAnchor.CENTER_LEFT, Color.BLACK);
        page.drawText("Hello", HELLO, 10, 50, 100, TextAnchor.BASELINE_LEFT, Color.BLACK);
        page.drawText("Hello", HELLO, 10, 300, 100, TextAnchor.BASELINE_RIGHT, Color.BLACK);
        double width = canvas.measureText("Hello", HELLO, 10);
        assertTrue(width > 0 && Math.abs(width - page.measureText("Hello", HELLO, 10)) < 1e-9, "canvas and page measure alike");
        List<double[]> moves = moves(write(canvas));
        double height = page.height();
        assertEquals(4, moves.size());
        assertEquals(height - 108, moves.get(0)[1], 0.01, "TopLeft: the baseline lies one ascender below the point");
        assertEquals(height - 103, moves.get(1)[1], 0.01, "CenterLeft: (ascender - descender) / 2 below the point");
        assertEquals(height - 100, moves.get(2)[1], 0.01, "BaselineLeft: on the point");
        assertEquals(300, moves.get(3)[0] + width, 0.01, "right-aligned text ends at the point");
    }

    @Test
    void embedsTheSameImageOnce() throws IOException {
        PdfCanvas canvas = canvas();
        byte[] png = TestImages.rgbPng(40, 20, 255, 0, 0);
        PdfCanvasPage page = canvas.addPage(PageSize.A4);
        page.drawImage(png, 10, 10, 100, 50);
        page.drawImage(png.clone(), 10, 100, 40, 20);
        canvas.addPage(PageSize.A4).drawImage(png, 0, 0, 10, 10);
        byte[] pdf = write(canvas);
        assertEquals(1, Xml.count(new String(pdf, StandardCharsets.ISO_8859_1), "/Subtype /Image"), "equal bytes are embedded once");
        PdfInspection inspection = PdfInspection.read(new ByteArrayInputStream(pdf));
        assertTrue(inspection.pages().get(0).images().size() == 1 && inspection.pages().get(1).images().size() == 1);
        assertTrue(inspection.pages().get(0).images().stream().allMatch(image -> image.pixelWidth() == 40 && image.pixelHeight() == 20));
    }

    @Test
    void restoresTheOrigin() throws IOException {
        PdfCanvas canvas = canvas();
        PdfCanvasPage page = canvas.addPage(PageSize.A4);
        page.translate(20, 30);
        page.saveState();
        page.translate(100, 100);
        page.restoreState();
        page.drawText("Hello", HELLO, 10, 0, 0);
        double[] move = moves(write(canvas)).get(0);
        assertEquals(20, move[0], 0.01);
        assertEquals(page.height() - 30, move[1], 0.01);
        assertThrows(IllegalStateException.class, page::restoreState, "restoreState without saveState is rejected");
        assertThrows(IllegalStateException.class, () -> write(new PdfCanvas()), "a canvas without pages is rejected");
    }

    @Test
    void exposesFontMetricsAndImageInfo() {
        FontFace face = FontFace.load(SyntheticFont.pdfA());
        assertTrue(face.unitsPerEm() == 1000 && face.ascent() == 800 && face.descent() == 200 && face.lineGap() == 0, "the descent is positive");
        ImageInfo png = ImageInfo.read(TestImages.rgbPng(7, 3, 0, 0, 0));
        assertTrue(png.mediaType() == ImageMediaType.PNG && png.pixelWidth() == 7 && png.pixelHeight() == 3 && png.dpiX() == null);
        assertThrows(ImageException.class, () -> ImageInfo.read(new byte[] {1, 2, 3}));
    }

    @Test
    void writesCreator() throws IOException {
        PdfCanvas canvas = canvas();
        canvas.setMetadata(new DocumentMetadata().withTitle("Sheet").withCreator("Planning tool 26.11"));
        canvas.addPage(PageSize.A4);
        byte[] pdf = write(canvas);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("/Creator (Planning tool 26.11)") && text.contains("<xmp:CreatorTool>Planning tool 26.11</xmp:CreatorTool>"));
        assertEquals("Planning tool 26.11", new PdfDocumentReader().read(new ByteArrayInputStream(pdf)).document().metadata().creator());
    }
}
