package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Typography;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

/** Port of the cross-format layout cases of FacadeChecks: the same model gives the same measures in DOCX, ODT and PDF. */
class CrossFormatTest {
    /** Helvetica-Bold's ascender in PdfStandardFontMetrics (package-private in reglet-pdf). */
    private static final double HELVETICA_BOLD_ASCENT = 0.905;

    @Test
    void headingSizeBaseline() throws IOException {
        assertEquals(14, Typography.headingSize(HeadingLevel.LEVEL2).points());
        assertEquals(16, Typography.headingSize(HeadingLevel.LEVEL1).points());
        PortableDocument document = PortableDocument.create().heading("Title", 2).build();
        assertTrue(DocumentWriterTest.entry(bytes(document, DocumentFormat.DOCX), "word/styles.xml").contains("w:sz w:val=\"28\""));
        assertTrue(DocumentWriterTest.entry(bytes(document, DocumentFormat.ODT), "styles.xml").contains("fo:font-size=\"14pt\""));
        String content = pdfContent(bytes(document, DocumentFormat.PDF));
        assertTrue(content.contains("/F") && content.contains(" 14 Tf"));
        Matcher position = Pattern.compile("[0-9.]+ ([0-9.]+) Td\n\\(Title\\) Tj").matcher(content);
        assertTrue(position.find(), "PDF: heading was positioned");
        double expected = PageSize.A4.height().points() - PageMargins.NORMAL.top().points() - Typography.HEADING_SPACE_BEFORE.points()
                - HELVETICA_BOLD_ASCENT * Typography.headingSize(HeadingLevel.LEVEL2).points();
        assertEquals(expected, Double.parseDouble(position.group(1)), 0.01);
    }

    @Test
    void colorMappingMatchesAcrossFormats() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("x", false, false, false, Color.fromHex("#1A2B3C"), null, null)).build();
        assertTrue(DocumentWriterTest.entry(bytes(document, DocumentFormat.DOCX), "word/document.xml").contains("w:color w:val=\"1A2B3C\""));
        assertTrue(DocumentWriterTest.entry(bytes(document, DocumentFormat.ODT), "content.xml").contains("fo:color=\"#1A2B3C\""));
        Matcher color = Pattern.compile("([0-9.]+) ([0-9.]+) ([0-9.]+) rg").matcher(pdfContent(bytes(document, DocumentFormat.PDF)));
        assertTrue(color.find());
        int[] channels = {0x1A, 0x2B, 0x3C};
        for (int index = 0; index < 3; index++) {
            assertEquals(channels[index] / 255.0, Double.parseDouble(color.group(index + 1)), 0.0005);
        }
    }

    @Test
    void imageScaleMatchesAcrossFormats() throws IOException {
        byte[] png = MailMergeTemplatesTest.rgbPng(96, 48, 0, 0, 0);
        Object[][] cases = {{ImageScaleMode.ORIGINAL, null, null, 72.0, 36.0}, {ImageScaleMode.FIT_WIDTH, Length.fromPoints(144), null, 144.0, 72.0},
                {ImageScaleMode.CONTAIN, Length.fromPoints(100), Length.fromPoints(30), 60.0, 30.0}};
        for (Object[] test : cases) {
            double width = (double) test[3];
            double height = (double) test[4];
            PortableDocument document = PortableDocument.create().image(png, ImageMediaType.PNG, null, (Length) test[1], (Length) test[2], (ImageScaleMode) test[0]).build();
            String body = DocumentWriterTest.entry(bytes(document, DocumentFormat.DOCX), "word/document.xml");
            assertTrue(body.contains("cx=\"" + (long) (width * 12700) + "\"") && body.contains("cy=\"" + (long) (height * 12700) + "\""), test[0] + " DOCX");
            String content = DocumentWriterTest.entry(bytes(document, DocumentFormat.ODT), "content.xml");
            assertTrue(content.contains("svg:width=\"" + NetFormat.fixed(width * 2.54 / 72, 3) + "cm\"") && content.contains("svg:height=\"" + NetFormat.fixed(height * 2.54 / 72, 3) + "cm\""),
                    test[0] + " ODT");
            assertTrue(pdfContent(bytes(document, DocumentFormat.PDF)).contains(netDouble(width) + " 0 0 " + netDouble(height) + " "), test[0] + " PDF");
        }
    }

    @Test
    void tableWidthsMatchAcrossFormats() throws IOException {
        PortableDocument document = PortableDocument.create().page(new PageSize(Length.fromPoints(300), Length.fromPoints(300)), new PageMargins(Length.fromPoints(10)))
                .table(table -> table.row("A", "B", "C").columnWidths(Length.fromPoints(80))).build();
        String body = DocumentWriterTest.entry(bytes(document, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(body.contains("gridCol w:w=\"1600\"") && body.split("gridCol w:w=\"2000\"", -1).length - 1 == 2);
        String content = DocumentWriterTest.entry(bytes(document, DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("style:column-width=\"2.822cm\"") && content.contains("style:column-width=\"3.528cm\""));
        String pdf = pdfContent(bytes(document, DocumentFormat.PDF));
        double padding = Typography.TABLE_CELL_PADDING_HORIZONTAL.points();
        Map<String, Double> expected = Map.of("A", 10 + padding, "B", 90 + padding, "C", 190 + padding);
        for (Map.Entry<String, Double> cell : expected.entrySet()) {
            Matcher position = Pattern.compile("([0-9.]+) [0-9.]+ Td\n\\(" + cell.getKey() + "\\) Tj").matcher(pdf);
            assertTrue(position.find(), "PDF: cell " + cell.getKey());
            assertEquals(cell.getValue(), Double.parseDouble(position.group(1)), 0.01);
        }
    }

    @Test
    void reportsUnsupportedFeatures() throws IOException {
        // Underline is drawn as a line; it produces no warning.
        PortableDocument underlined = PortableDocument.create().paragraph(p -> p.span("x", false, false, true, null, null, null)).build();
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        assertFalse(DocumentWriter.write(underlined, pdf, DocumentFormat.PDF, PdfWriteOptions.DEFAULT).hasWarnings());
        String content = pdfContent(pdf.toByteArray());
        assertTrue(content.contains("m\n") && content.contains("S\n"), "PDF draws the underline");
        DocumentWriter.write(underlined, new ByteArrayOutputStream(), DocumentFormat.PDF, PdfWriteOptions.DEFAULT.withUnsupportedContent(UnsupportedContentBehavior.FAIL));

        // A page break in the ODT header cannot be rendered and is reported.
        Section section = new Section(new Paragraph(new TextRun("x"))).withHeader(new HeaderFooter(List.<Block>of(
                new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField())), new PageBreak())));
        WriteResult odt = DocumentWriter.write(new PortableDocument(new DocumentMetadata(), section), new ByteArrayOutputStream(), DocumentFormat.ODT, OdtWriteOptions.DEFAULT);
        assertEquals(1, odt.warnings().size(), odt.warnings().toString());
        assertTrue(odt.warnings().get(0).message().contains("page breaks in the header"));

        ByteArrayOutputStream image = new ByteArrayOutputStream();
        WriteResult imageResult = DocumentWriter.write(PortableDocument.create().image(MailMergeTemplatesTest.rgbPng(2, 1, 0, 0, 0), ImageMediaType.PNG, "Chart", null, null, ImageScaleMode.ORIGINAL).build(),
                image, DocumentFormat.PDF);
        assertTrue(imageResult.warnings().stream().noneMatch(warning -> warning.message().contains("Alternative text")));
        String imageContent = pdfContent(image.toByteArray());
        assertTrue(imageContent.contains("BDC") && imageContent.contains("EMC"), "PDF encloses the image with marked content");

        PortableDocument chinese = PortableDocument.create().paragraph("中文").build();
        assertTrue(DocumentWriter.write(chinese, new ByteArrayOutputStream(), DocumentFormat.PDF).warnings().stream().anyMatch(warning -> warning.message().contains("WinAnsi")));
        assertThrows(UnsupportedOperationException.class, () -> DocumentWriter.write(chinese, new ByteArrayOutputStream(), DocumentFormat.PDF,
                PdfWriteOptions.DEFAULT.withUnsupportedContent(UnsupportedContentBehavior.FAIL)));

        byte[] font = syntheticFont();
        PortableDocument missingGlyph = PortableDocument.create().paragraph(p -> p.span("AB", false, false, false, null, null, "TestFont")).build();
        assertTrue(DocumentWriter.write(missingGlyph, new ByteArrayOutputStream(), DocumentFormat.PDF, PdfWriteOptions.DEFAULT.withFonts(Map.of("TestFont", font)))
                .warnings().stream().anyMatch(warning -> warning.message().contains("glyphs")), "PDF reports missing glyphs of an embedded font");
        PortableDocument bold = PortableDocument.create().paragraph(p -> p.span("A", true, false, false, null, null, "TestFont")).build();
        ByteArrayOutputStream boldPdf = new ByteArrayOutputStream();
        WriteResult boldResult = DocumentWriter.write(bold, boldPdf, DocumentFormat.PDF, PdfWriteOptions.DEFAULT.withFonts(Map.of("TestFont", font)));
        assertTrue(boldResult.warnings().stream().noneMatch(warning -> warning.message().contains("embedded fonts")));
        assertTrue(pdfContent(boldPdf.toByteArray()).contains("2 Tr"), "PDF uses render mode 2 for synthetic bold");

        Section header = new Section(new Paragraph(new TextRun("x"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("中文"))));
        assertTrue(DocumentWriter.write(new PortableDocument(new DocumentMetadata(), header), new ByteArrayOutputStream(), DocumentFormat.PDF)
                .warnings().stream().anyMatch(warning -> warning.message().contains("replaced with '?'")));
    }

    @Test
    void reportsNoWarningsForSupportedContent() throws IOException {
        assertFalse(DocumentWriter.write(PortableDocument.create().paragraph("x").build(), new ByteArrayOutputStream(), DocumentFormat.PDF, PdfWriteOptions.DEFAULT).hasWarnings());
        assertTrue(WriteResult.EMPTY.warnings().isEmpty());
    }

    @Test
    void enforcesImageAndDocumentLimits() {
        PortableDocument image = PortableDocument.create().image(MailMergeTemplatesTest.rgbPng(96, 48, 0, 0, 0), ImageMediaType.PNG).build();
        assertThrows(ImageException.class, () -> DocumentWriter.write(image, new ByteArrayOutputStream(), DocumentFormat.DOCX,
                DocxWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxImageBytes(1))));
        assertThrows(ImageException.class, () -> DocumentWriter.write(image, new ByteArrayOutputStream(), DocumentFormat.PDF,
                PdfWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxImagePixels(1))));
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(PortableDocument.create().paragraph("a").paragraph("b").build(), new ByteArrayOutputStream(),
                DocumentFormat.ODT, OdtWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxBlocks(1))));
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(PortableDocument.create().table(t -> t.row("a", "b")).build(), new ByteArrayOutputStream(),
                DocumentFormat.PDF, PdfWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxTableCells(1))));
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(PortableDocument.create().paragraph("x".repeat(10)).build(), new ByteArrayOutputStream(),
                DocumentFormat.DOCX, DocxWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxTextLength(3))));
    }

    @Test
    void passesFormatOptions() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("AA", false, false, false, null, null, "TestFont")).build();
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        DocumentWriter.write(document, pdf, DocumentFormat.PDF, PdfWriteOptions.DEFAULT.withFonts(Map.of("TestFont", syntheticFont())));
        String text = pdf.toString(StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("/Subtype /Type0") && text.contains("/FontFile2") && text.contains("/Encoding /Identity-H"));
    }

    // --- helpers -------------------------------------------------------------------------------------------------

    private static byte[] bytes(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        DocumentWriter.write(document, stream, format);
        return stream.toByteArray();
    }

    /** "72" for 72.0, as .NET prints a whole double. */
    private static String netDouble(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }

    /** The inflated Flate streams of a PDF, joined (FacadeChecks.ReadPdfContent). */
    private static String pdfContent(byte[] pdf) throws IOException {
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        StringBuilder output = new StringBuilder();
        int index = 0;
        while ((index = latin.indexOf("/Filter /FlateDecode", index)) >= 0) {
            int start = latin.indexOf("stream\n", index) + "stream\n".length();
            int end = latin.indexOf("\nendstream", start);
            try (InflaterInputStream zlib = new InflaterInputStream(new java.io.ByteArrayInputStream(pdf, start, end - start))) {
                output.append(new String(zlib.readAllBytes(), StandardCharsets.ISO_8859_1));
            }
            index = end;
        }
        return output.toString();
    }

    /** SyntheticTrueTypeFont.Build(head, hhea, maxp, hmtx, cmap4): one glyph for 'A'. */
    private static byte[] syntheticFont() {
        byte[] head = new byte[54];
        ByteBuffer.wrap(head).putShort(18, (short) 1000).putShort(36, (short) 0).putShort(38, (short) 0).putShort(40, (short) 500).putShort(42, (short) 800);
        byte[] hhea = new byte[36];
        ByteBuffer.wrap(hhea).putShort(4, (short) 800).putShort(6, (short) -200).putShort(8, (short) 0).putShort(34, (short) 1);
        byte[] maxp = new byte[6];
        ByteBuffer.wrap(maxp).putShort(4, (short) 5);
        byte[] hmtx = new byte[4];
        ByteBuffer.wrap(hmtx).putShort(0, (short) 500).putShort(2, (short) 0);
        byte[] cmap = new byte[46];
        ByteBuffer.wrap(cmap).putShort(2, (short) 1).putShort(4, (short) 3).putShort(6, (short) 1).putInt(8, 12).putShort(12, (short) 4).putShort(14, (short) 34)
                .putShort(18, (short) 4).putShort(26, (short) 'A').putShort(28, (short) 0xFFFF).putShort(32, (short) 'A').putShort(34, (short) 0xFFFF)
                .putShort(38, (short) 1).putShort(40, (short) 4).putShort(44, (short) 3);
        String[] tags = {"head", "hhea", "maxp", "hmtx", "cmap"};
        byte[][] tables = {head, hhea, maxp, hmtx, cmap};
        int size = 12 + tables.length * 16;
        for (byte[] table : tables) {
            size += table.length;
        }
        ByteBuffer font = ByteBuffer.allocate(size);
        font.putInt(0, 0x00010000).putShort(4, (short) tables.length);
        int offset = 12 + tables.length * 16;
        for (int index = 0; index < tables.length; index++) {
            int record = 12 + index * 16;
            font.put(record, tags[index].getBytes(StandardCharsets.US_ASCII)).putInt(record + 8, offset).putInt(record + 12, tables[index].length);
            font.put(offset, tables[index]);
            offset += tables[index].length;
        }
        return font.array();
    }
}
