package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentStatistics;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PortableDocumentBuilder;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteProgress;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxProtection;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of DiagnosticsChecks, FontEmbeddingChecks, LargeDocumentChecks and TableConditionalFormatChecks. */
class DiagnosticsAndFontsTest {
    // --- DiagnosticsChecks ---------------------------------------------------------------------------------------

    @Test
    void countsStatistics() {
        DocumentStatistics stats = PortableDocument.create().heading("H", 1).paragraph("one two").bulletList("a", "b").table(t -> t.header("A").row("1")).build().statistics();
        assertTrue(stats.sections() == 1 && stats.headings() == 1 && stats.paragraphs() >= 1 && stats.lists() == 1 && stats.listItems() == 2);
        assertTrue(stats.tables() == 1 && stats.tableRows() == 2 && stats.tableCells() == 2 && stats.images() == 0 && stats.words() >= 6 && stats.characters() > 0, stats.toString());
    }

    @Test
    void reportsProgress() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("one"))), new Section(new Paragraph(new TextRun("two")))));
        List<WriteProgress> docx = new ArrayList<>();
        new DocxDocumentWriter().write(document, new ByteArrayOutputStream(), DocxWriteOptions.DEFAULT.withProgress(docx::add));
        assertEquals(2, docx.size());
        assertEquals(new WriteProgress("section", 2, 2), docx.get(1));
        List<WriteProgress> odt = new ArrayList<>();
        new OdtDocumentWriter().write(document, new ByteArrayOutputStream(), OdtWriteOptions.DEFAULT.withProgress(odt::add));
        assertEquals(2, odt.size());
        List<WriteProgress> pdf = new ArrayList<>();
        new PdfDocumentWriter().write(document, new ByteArrayOutputStream(), PdfWriteOptions.DEFAULT.withProgress(pdf::add));
        assertEquals(2, pdf.stream().filter(item -> item.step().equals("section")).count());
        assertEquals(List.of(1, 2), pdf.stream().filter(item -> item.step().equals("page")).map(WriteProgress::completed).toList(), "every page as it starts");
    }

    // --- FontEmbeddingChecks -------------------------------------------------------------------------------------

    private static final String KEY = "{11223344-5566-7788-99AA-BBCCDDEEFF00}";

    private static byte[] obfuscate(byte[] data, String key) {
        return (byte[]) Internals.call("com.maganati.reglet.docx.DocxFontEmbedding", "obfuscate", data, key);
    }

    private static PortableDocument helloSans() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Hello").withFontFamily("Hello Sans"))));
    }

    @Test
    void obfuscationIsItsOwnInverse() {
        byte[] data = new byte[100];
        for (int index = 0; index < data.length; index++) {
            data[index] = (byte) index;
        }
        byte[] once = obfuscate(data, KEY);
        assertFalse(Arrays.equals(once, 0, 32, data, 0, 32), "the first 32 bytes change");
        assertTrue(Arrays.equals(once, 32, 100, data, 32, 100), "the rest stays");
        assertArrayEquals(data, obfuscate(once, KEY), "XOR twice restores the file");
        assertTrue(once[0] == (byte) (data[0] ^ 0x00) && once[1] == (byte) (data[1] ^ 0xFF), "the key starts with the last byte of the GUID string");
    }

    @Test
    void embedsFontsInDocxAndOdt() throws IOException {
        byte[] font = SyntheticFont.pdfA();
        FontCollection fonts = FontCollection.EMPTY.add("Hello Sans", FontFace.load(font));
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(helloSans(), docx, DocxWriteOptions.DEFAULT.withEmbeddedFonts(fonts));
        byte[] bytes = docx.toByteArray();
        String table = Packages.readText(bytes, "word/fontTable.xml");
        assertTrue(table.contains("w:name=\"Hello Sans\"") && table.contains("embedRegular"));
        assertTrue(Packages.readText(bytes, "word/settings.xml").contains("embedTrueTypeFonts"));
        assertTrue(Packages.readText(bytes, "[Content_Types].xml").contains("obfuscatedFont"));
        assertTrue(Packages.readText(bytes, "word/_rels/fontTable.xml.rels").contains("fonts/font1.odttf"));
        Matcher key = Pattern.compile("fontKey=\"(\\{[^\"]+\\})\"").matcher(table);
        assertTrue(key.find());
        assertArrayEquals(font, obfuscate(Packages.readPart(bytes, "word/fonts/font1.odttf"), key.group(1)), "the stored file de-obfuscates to the font");

        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(helloSans(), odt, OdtWriteOptions.DEFAULT.withEmbeddedFonts(fonts));
        bytes = odt.toByteArray();
        assertTrue(Packages.readText(bytes, "content.xml").contains("Fonts/font1.ttf"));
        assertTrue(Packages.readText(bytes, "META-INF/manifest.xml").contains("full-path=\"Fonts/font1.ttf\""));
        assertArrayEquals(font, Packages.readPart(bytes, "Fonts/font1.ttf"), "the font file is stored unchanged");
        assertFalse(Packages.hasPart(Packages.write(helloSans(), DocumentFormat.DOCX), "word/fontTable.xml"), "without fonts there is no font table");
    }

    @Test
    void writesEditableRanges() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.of(new TextRun("Locked "), new Bookmark("Free"),
                new TextRun("open"), new BookmarkEnd("Free")))));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new DocxDocumentWriter().write(document, buffer, DocxWriteOptions.DEFAULT.withProtection(DocxProtection.READ_ONLY).withEditableRanges(List.of("Free", "Missing")));
        String body = Packages.readText(buffer.toByteArray(), "word/document.xml");
        int start = body.indexOf("<w:permStart");
        int end = body.indexOf("<w:permEnd");
        assertTrue(start > 0 && end > start && body.contains("w:edGrp=\"everyone\""));
        int text = body.indexOf("open", start);
        assertTrue(text > start && text < end, "the permission range contains the text");
        assertTrue(Packages.readText(buffer.toByteArray(), "word/settings.xml").contains("documentProtection"));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("'Missing'")));
    }

    // --- LargeDocumentChecks -------------------------------------------------------------------------------------

    private static final int PAGES = 10_000;

    @Test
    void writesManyPagesPdf() throws IOException {
        PortableDocumentBuilder builder = PortableDocument.create();
        for (int index = 0; index < PAGES; index++) {
            builder.pageBreak().paragraph("Page " + index);
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(builder.build(), buffer, PdfWriteOptions.DEFAULT.withCollectMetrics(true));
        assertTrue(result.metrics().pages() >= PAGES, "pages: " + result.metrics().pages());
        assertTrue(result.metrics().bytes() == buffer.size() && buffer.toString(StandardCharsets.ISO_8859_1).startsWith("%PDF-1.7"));
    }

    @Test
    void writesManyBlocksDocxAndOdt() throws IOException {
        PortableDocumentBuilder builder = PortableDocument.create();
        for (int index = 0; index < PAGES; index++) {
            builder.paragraph("Paragraph " + index);
        }
        PortableDocument document = builder.build();
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        long docxBytes = DocumentWriter.write(document, docx, DocumentFormat.DOCX, DocxWriteOptions.DEFAULT.withCollectMetrics(true)).metrics().bytes();
        assertEquals(docx.size(), docxBytes);
        assertEquals(List.of(), PackageValidators.docx(docx.toByteArray()));
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        long odtBytes = DocumentWriter.write(document, odt, DocumentFormat.ODT, OdtWriteOptions.DEFAULT.withCollectMetrics(true)).metrics().bytes();
        assertEquals(odt.size(), odtBytes);
        assertEquals(List.of(), PackageValidators.odt(odt.toByteArray()));
    }

    @Test
    void embedsLargeImage() {
        byte[] png = TestImages.rgbPng(1200, 1200, 10, 120, 200);
        PortableDocument document = PortableDocument.create().paragraph("Large image").image(png, ImageMediaType.PNG, "Large image", null, null, ImageScaleMode.ORIGINAL).build();
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        assertTrue(Packages.hasPart(docx, "word/media/image1.png"));
        assertEquals(List.of(), PackageValidators.docx(docx));
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        assertTrue(Packages.hasPart(odt, "Pictures/image1.png"));
        assertEquals(List.of(), PackageValidators.odt(odt));
        String pdf = new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-1.7") && pdf.contains("/Subtype /Image"));
    }

    // --- TableConditionalFormatChecks ----------------------------------------------------------------------------

    private static PortableDocument conditionalDocument() {
        TableStyle style = new TableStyle("Raster").withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), Color.BLACK))
                .withHeaderBackground(Color.fromHex("DDDDDD"))
                .withHeaderRow(new TableStyleArea().withBorder(new ParagraphBorder(BorderStyle.DOUBLE, Length.fromPoints(1), Color.fromHex("FF0000"))).withBold(true)
                        .withTextColor(Color.fromHex("0000FF")))
                .withBandRow(new TableStyleArea().withItalic(true)).withFirstColumn(new TableStyleArea().withBold(true))
                .withLastRow(new TableStyleArea().withTextColor(Color.fromHex("00FF00")));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("Head")))).withHeader(true),
                new TableRow(new TableCell(new Paragraph(new TextRun("Line")))), new TableRow(new TableCell(new Paragraph(new TextRun("Last")))))).withStyle(style);
        return new PortableDocument(new DocumentMetadata().withTitle("Conditional formats"), new Section(List.<Block>of(table)));
    }

    @Test
    void writesConditionalFormats() {
        String styles = Packages.readText(Packages.write(conditionalDocument(), DocumentFormat.DOCX), "word/styles.xml");
        assertTrue(styles.contains("w:type=\"table\"") && styles.contains("w:styleId=\"Raster\"") && styles.contains("<w:tblStylePr w:type=\"firstRow\"")
                && styles.contains("<w:tcBorders") && styles.contains("<w:rPr") && styles.contains("<w:b"));
        String conditional = styles.substring(styles.indexOf("<w:tblStylePr"));
        int runProperties = conditional.indexOf("<w:rPr");
        assertTrue(runProperties >= 0 && conditional.indexOf("<w:tcPr") > runProperties, "the text formatting comes before the cell properties");
        assertTrue(conditional.contains("<w:tcPr><w:tcBorders") && conditional.contains("<w:shd"));
        String content = Packages.readText(Packages.write(conditionalDocument(), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("style:family=\"table-cell\"") && content.contains("fo:border-top") && content.contains("fo:font-weight=\"bold\"")
                && content.contains("fo:font-style=\"italic\"") && content.contains("fo:color=\"#0000FF\""));
        String pdf = new String(Packages.write(conditionalDocument(), DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.contains("/BaseFont /Helvetica-Bold") && pdf.contains("/BaseFont /Helvetica-Oblique"));
    }
}
