package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.Color;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Field;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.FieldEvaluator;
import com.maganati.reglet.FieldResolver;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TextQuery;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxProtection;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.SvgMetadata;
import com.maganati.reglet.internal.TableLayout;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfRewriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Port of ReviewFindingChecks (the review of 2026-09-25). JsonRejectsInvalidLiteral is in reglet MergeDataSourceTest,
 * PngChunkLengthIsValidated (package-private PdfPngDecoder) in reglet-pdf PdfMalformedInputTest.
 */
class ReviewFindingTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    // ---- PDF reader -----------------------------------------------------------------------------------------------

    @Test
    void pdfDeepNestingIsRejected() {
        String nested = "[".repeat(200_000) + "]".repeat(200_000);
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R /Deep " + nested + " >>", "<< /Type /Pages /Kids [] /Count 0 >>");
        assertThrows(DocumentValidationException.class, () -> readPdf(pdf), "Deeply nested arrays fail cleanly instead of overflowing the stack.");
    }

    @Test
    void pdfTjKerningKeepsWordsAndSpaces() throws IOException {
        assertEquals("Hello World", pages(singlePagePdf("BT /F1 12 Tf 72 700 Td [(Hel) 20 (lo) -300 (World)] TJ ET")).get(0),
                "TJ: kerning does not split words, a large gap is a space.");
    }

    @Test
    void pdfInlineImageIsSkipped() throws IOException {
        byte[] pdf = singlePagePdf("BT /F1 12 Tf 72 700 Td (Before) Tj ET q BI /W 2 /H 1 /BPC 8 /CS /G ID >>)\u0001 EI Q BT /F1 12 Tf 72 600 Td (After) Tj ET");
        assertEquals("Before\nAfter", pages(pdf).get(0), "Binary inline image data does not break the content parser.");
    }

    @Test
    void pdfFormXObjectTextIsRead() throws IOException {
        String form = "BT /F1 12 Tf 0 0 Td (InForm) Tj ET";
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> /XObject << /X1 6 0 R >> >> /Contents 4 0 R >>",
                stream("q 1 0 0 1 72 700 cm /X1 Do Q"), "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
                "<< /Type /XObject /Subtype /Form /BBox [0 0 100 100] /Length " + form.length() + " >>\nstream\n" + form + "\nendstream");
        assertEquals("InForm", pages(pdf).get(0), "Text in a form XObject is read.");
    }

    @Test
    void pdfInheritedMediaBoxIsRead() throws IOException {
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 /MediaBox [0 0 612 792] >>",
                "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>", stream("BT /F1 12 Tf 72 700 Td (x) Tj ET"));
        Section section = readPdf(pdf).document().sections().get(0);
        assertEquals(612, section.pageSize().width().points(), 1e-6);
        assertEquals(792, section.pageSize().height().points(), 1e-6);
    }

    @Test
    void pdfDanglingReferenceIsNull() throws IOException {
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /Contents 4 0 R /Annots 99 0 R >>", stream("BT /F1 12 Tf 72 700 Td (x) Tj ET"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(pdf), output);
        assertTrue(output.size() > 0 && readPdf(pdf).document().sections().size() == 1, "A reference to an undefined object is treated as null.");
    }

    @Test
    void pdfBrokenXrefIsReconstructed() throws IOException {
        String text = new String(singlePagePdf("BT /F1 12 Tf 72 700 Td (Recovered) Tj ET"), StandardCharsets.ISO_8859_1);
        // Shift every object by inserting bytes: all xref offsets are now wrong.
        byte[] shifted = text.replace("%PDF-1.7\n", "%PDF-1.7\n%padding padding padding\n").getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("Recovered", pages(shifted).get(0), "Wrong xref offsets are corrected by scanning.");
        byte[] truncated = text.substring(0, text.indexOf("xref")).getBytes(StandardCharsets.ISO_8859_1);
        assertEquals("Recovered", pages(truncated).get(0), "A missing xref table is rebuilt.");
    }

    // ---- PDF page tools -------------------------------------------------------------------------------------------

    @Test
    void pdfExtractDoesNotCopyOtherPages() throws IOException {
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>",
                "<< /Type /Page /Parent 2 0 R /Contents 5 0 R /Annots [7 0 R] >>", "<< /Type /Page /Parent 2 0 R /Contents 6 0 R >>",
                stream("BT /F1 12 Tf 72 700 Td (PageOne) Tj ET"), stream("BT /F1 12 Tf 72 700 Td (PageTwoSecret) Tj ET"),
                "<< /Type /Annot /Subtype /Link /P 3 0 R /Rect [0 0 10 10] /Dest [4 0 R /XYZ 0 0 0] >>");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(pdf), 1, 1, output);
        assertFalse(output.toString(StandardCharsets.ISO_8859_1).contains("PageTwoSecret"), "Links to other pages do not pull their content into the extract.");
        assertEquals(List.of("PageOne"), pages(output.toByteArray()), "The extract has exactly the selected page.");
    }

    @Test
    void pdfPageToolsWriteNonSeekableStreams() throws IOException {
        // C# checks a stream without seeking; every Java OutputStream is one, so this counts what a plain sink receives.
        byte[] pdf = singlePagePdf("BT /F1 12 Tf 72 700 Td (x) Tj ET");
        long[] written = {0};
        OutputStream sink = new OutputStream() {
            @Override
            public void write(int b) {
                written[0]++;
            }

            @Override
            public void write(byte[] b, int off, int len) {
                written[0] += len;
            }
        };
        PdfPageOperations.extract(new ByteArrayInputStream(pdf), 1, 1, sink);
        PdfRewriter.rewrite(new ByteArrayInputStream(pdf), sink);
        assertTrue(written[0] > 0, "Page tools write into a non-seekable stream.");
    }

    // ---- DOCX reader ----------------------------------------------------------------------------------------------

    @Test
    void docxToggleOffIsNotBold() throws IOException {
        Paragraph paragraph = (Paragraph) readDocx("<w:p><w:r><w:rPr><w:b w:val='0'/><w:i w:val='false'/></w:rPr><w:t>plain</w:t></w:r></w:p>").document().sections().get(0).blocks().get(0);
        List<TextRun> runs = paragraph.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertEquals(1, runs.size());
        assertTrue(!Boolean.TRUE.equals(runs.get(0).bold()) && !Boolean.TRUE.equals(runs.get(0).italic()), "w:val='0'/'false' switches a toggle property off.");
    }

    @Test
    void docxNumIdZeroIsNoList() throws IOException {
        List<Block> blocks = readDocx("<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='0'/></w:numPr></w:pPr><w:r><w:t>text</w:t></w:r></w:p>").document().sections().get(0).blocks();
        assertTrue(blocks.size() == 1 && blocks.get(0) instanceof Paragraph, "numId 0 removes the numbering.");
    }

    @Test
    void docxNegativeValuesAreTolerated() throws IOException {
        ReadResult result = readDocx("<w:p><w:pPr><w:spacing w:before='-40'/><w:ind w:hanging='360'/></w:pPr><w:r><w:rPr><w:sz w:val='0'/></w:rPr><w:t>x</w:t></w:r></w:p>"
                + "<w:sectPr><w:pgMar w:top='-1440' w:right='1440' w:bottom='1440' w:left='1440'/></w:sectPr>");
        Section section = result.document().sections().get(0);
        Paragraph paragraph = (Paragraph) section.blocks().get(0);
        assertEquals(72, section.margins().top().points(), 1e-6, "A negative top margin is read as its absolute value.");
        assertEquals(Length.ZERO, paragraph.style().spaceBefore(), "Negative spacing is clamped.");
        assertEquals(-18, paragraph.style().firstLineIndent() == null ? 0 : paragraph.style().firstLineIndent().points(), 1e-6, "A hanging indent is a negative first-line indent.");
    }

    @Test
    void docxLocalizedHeadingStyleIsHeading() throws IOException {
        String styles = "<w:styles xmlns:w='" + W + "'><w:style w:type='paragraph' w:styleId='berschrift2'><w:name w:val='heading 2'/></w:style>"
                + "<w:style w:type='paragraph' w:styleId='Chapter'><w:basedOn w:val='berschrift2'/></w:style></w:styles>";
        List<Block> blocks = readDocx("<w:p><w:pPr><w:pStyle w:val='berschrift2'/></w:pPr><w:r><w:t>A</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Chapter'/></w:pPr><w:r><w:t>B</w:t></w:r></w:p>", "word/styles.xml", styles).document().sections().get(0).blocks();
        assertEquals(2, blocks.size());
        for (Block block : blocks) {
            assertEquals(HeadingLevel.LEVEL2, assertInstanceOf(Heading.class, block).level(), "Localized and derived heading styles are headings.");
        }
    }

    @Test
    void docxKeywordsKeepSpaces() throws IOException {
        String core = "<cp:coreProperties xmlns:cp='http://schemas.openxmlformats.org/package/2006/metadata/core-properties'>"
                + "<cp:keywords>machine learning, data</cp:keywords></cp:coreProperties>";
        assertEquals(List.of("machine learning", "data"), readDocx("<w:p/>", "docProps/core.xml", core).document().metadata().keywords(), "Keywords are split at commas only.");
    }

    @Test
    void docxAnchorHyperlinkIsInternal() throws IOException {
        List<Inline> inlines = ((Paragraph) readDocx("<w:p><w:hyperlink w:anchor='chapter'><w:r><w:t>jump</w:t></w:r></w:hyperlink></w:p>")
                .document().sections().get(0).blocks().get(0)).inlines();
        assertEquals(1, inlines.size());
        assertEquals("#chapter", assertInstanceOf(Hyperlink.class, inlines.get(0)).target(), "w:anchor becomes an internal hyperlink.");
    }

    @Test
    void oversizedImageIsSkipped() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            entry(zip, "word/document.xml", "<w:document xmlns:w='" + W + "' xmlns:a='http://schemas.openxmlformats.org/drawingml/2006/main'"
                    + " xmlns:r='http://schemas.openxmlformats.org/officeDocument/2006/relationships'><w:body>"
                    + "<w:p><w:r><w:drawing><a:blip r:embed='rId9'/></w:drawing></w:r></w:p><w:p><w:r><w:t>after</w:t></w:r></w:p></w:body></w:document>");
            entry(zip, "word/_rels/document.xml.rels", "<Relationships xmlns='http://schemas.openxmlformats.org/package/2006/relationships'>"
                    + "<Relationship Id='rId9' Type='image' Target='media/bomb.png'/></Relationships>");
            zip.setLevel(Deflater.BEST_COMPRESSION);
            zip.putNextEntry(new ZipEntry("word/media/bomb.png"));
            byte[] zeros = new byte[1 << 20];
            for (int index = 0; index < 40; index++) {
                zip.write(zeros);
            }
        }
        ReadResult result = read(buffer.toByteArray(), DocumentFormat.DOCX);
        List<Block> blocks = result.document().sections().get(0).blocks();
        assertTrue(blocks.size() == 1 && blocks.get(0) instanceof Paragraph, "An image above the size limit is left out.");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("size limit")), "The oversized image is reported.");
    }

    @Test
    void docxNestedListKeepsSourceLevel() throws IOException {
        String numbering = "<w:numbering xmlns:w='" + W + "'><w:abstractNum w:abstractNumId='0'>"
                + "<w:lvl w:ilvl='0'><w:start w:val='1'/><w:numFmt w:val='decimal'/></w:lvl>"
                + "<w:lvl w:ilvl='1'><w:start w:val='1'/><w:numFmt w:val='upperRoman'/></w:lvl>"
                + "<w:lvl w:ilvl='2'><w:start w:val='1'/><w:numFmt w:val='lowerLetter'/></w:lvl>"
                + "</w:abstractNum><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num></w:numbering>";
        String body = "<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='1'/></w:numPr></w:pPr><w:r><w:t>A</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:numPr><w:ilvl w:val='2'/><w:numId w:val='1'/></w:numPr></w:pPr><w:r><w:t>B</w:t></w:r></w:p>";
        PortableDocument read = readDocx(body, "word/numbering.xml", numbering).document();
        ListBlock outer = (ListBlock) read.sections().get(0).blocks().get(0);
        ListBlock nested = (ListBlock) outer.items().get(0).blocks().get(1);
        assertEquals(ListNumberFormat.LOWER_LETTER, Lists.level(read, nested).format(), "A skipped list level keeps its own number format.");
    }

    @Test
    void docxReadsLevelOverrides() throws IOException {
        // OF-B01: w:lvlOverride restarts a level of a shared definition.
        String numbering = "<w:numbering xmlns:w='" + W + "'><w:abstractNum w:abstractNumId='0'>"
                + "<w:lvl w:ilvl='0'><w:start w:val='1'/><w:numFmt w:val='decimal'/></w:lvl>"
                + "</w:abstractNum><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num>"
                + "<w:num w:numId='2'><w:abstractNumId w:val='0'/><w:lvlOverride w:ilvl='0'><w:startOverride w:val='5'/></w:lvlOverride></w:num></w:numbering>";
        String body = "<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='1'/></w:numPr></w:pPr><w:r><w:t>A</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='2'/></w:numPr></w:pPr><w:r><w:t>B</w:t></w:r></w:p>";
        PortableDocument read = readDocx(body, "word/numbering.xml", numbering).document();
        List<ListBlock> lists = read.sections().get(0).blocks().stream().filter(ListBlock.class::isInstance).map(ListBlock.class::cast).toList();
        assertEquals(2, lists.size());
        assertNotEquals(lists.get(0).numberingName(), lists.get(1).numberingName(), "The override is its own definition.");
        assertEquals(1, Lists.level(read, lists.get(0)).start());
        assertEquals(5, Lists.level(read, lists.get(1)).start(), "w:startOverride restarts the level.");
    }

    @Test
    void docxProtectionAppliesToReadDocument() throws IOException {
        byte[] first = Packages.write(PortableDocument.create().paragraph("Body").build(), DocumentFormat.DOCX);
        PortableDocument read = new DocxDocumentReader().read(new ByteArrayInputStream(first)).document();
        ByteArrayOutputStream second = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(read, second, DocxWriteOptions.DEFAULT.withProtection(DocxProtection.READ_ONLY).withProtectionPassword("secret"));
        String settings = Packages.readText(second.toByteArray(), "word/settings.xml");
        assertTrue(settings.contains("documentProtection") && settings.contains("hashValue"), "Writing a read document applies the requested protection.");
    }

    // ---- ODT reader -----------------------------------------------------------------------------------------------

    @Test
    void odtLengthsInCentimetersAreRead() throws IOException {
        String styles = "<office:document-styles xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0'"
                + " xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0' xmlns:fo='urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0'>"
                + "<office:automatic-styles><style:page-layout style:name='pm1'><style:page-layout-properties fo:page-width='21.59cm'"
                + " fo:page-height='27.94cm' fo:margin-top='2cm'/></style:page-layout></office:automatic-styles>"
                + "<office:master-styles><style:master-page style:name='Standard' style:page-layout-name='pm1'/></office:master-styles></office:document-styles>";
        Section section = readOdt("<text:p>x</text:p>", styles, "").document().sections().get(0);
        assertEquals(612, section.pageSize().width().points(), 0.1, "Page lengths in cm are read (LibreOffice).");
        assertEquals(56.69, section.margins().top().points(), 0.1);
    }

    @Test
    void odtListStyleDecidesBullet() throws IOException {
        ReadResult result = readOdt("<text:list text:style-name='L1'><text:list-item><text:p>a</text:p></text:list-item></text:list>", null,
                "<text:list-style style:name='L1'><text:list-level-style-bullet text:level='1' text:bullet-char='•'/></text:list-style>");
        ListBlock list = (ListBlock) result.document().sections().get(0).blocks().get(0);
        assertEquals(ListKind.BULLET, Lists.level(result.document(), list).kind(), "The list style, not its name, decides a bullet list.");
    }

    @Test
    void odtListInTableCellIsRead() throws IOException {
        ReadResult result = readOdt("<table:table><table:table-row><table:table-cell><text:list><text:list-item><text:p>inside</text:p></text:list-item></text:list>"
                + "</table:table-cell></table:table-row></table:table>", null, "");
        TableCell cell = ((TableBlock) result.document().sections().get(0).blocks().get(0)).rows().get(0).cells().get(0);
        assertTrue(cell.blocks().size() == 1 && cell.blocks().get(0) instanceof ListBlock, "A list in a table cell is read.");
    }

    @Test
    void odtAbsorbedPageBreakIsRead() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(PortableDocument.create().paragraph("one").pageBreak().paragraph("two").build(), buffer);
        List<Block> blocks = read(buffer.toByteArray(), DocumentFormat.ODT).document().sections().get(0).blocks();
        assertEquals(3, blocks.size());
        assertTrue(blocks.get(0) instanceof Paragraph && blocks.get(1) instanceof PageBreak && blocks.get(2) instanceof Paragraph,
                "A page break written as break-before is read back.");
    }

    // ---- Templates and facade -------------------------------------------------------------------------------------

    @Test
    void templateNestedFalseConditions() throws IOException {
        DocumentTemplate template = DocumentTemplate.fromBytes(docx("<w:p><w:r><w:t>A{{If:x}}B{{If:y}}C{{EndIf}}D{{EndIf}}E</w:t></w:r></w:p>"))
                .condition("x", false).condition("y", false);
        assertEquals("AE", templateText(template), "Nested false regions are removed once (no overlapping deletions).");
    }

    @Test
    void templateSplitPlaceholderInRepeatRow() throws IOException {
        String row = "<w:tbl><w:tr><w:tc><w:p><w:r><w:t>{{Row}}{{Na</w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>me}}</w:t></w:r></w:p></w:tc></w:tr></w:tbl>";
        DocumentTemplate template = DocumentTemplate.fromBytes(docx(row)).repeatRows("Row", List.of(Map.of("Name", "Alice"), Map.of("Name", "Bob")));
        String text = templateText(template);
        assertTrue(text.contains("Alice") && text.contains("Bob") && !text.contains("{{"), "A placeholder split over runs is replaced in repeated rows (got '" + text + "').");
    }

    @Test
    void facadeKeepsExistingFileOnFailure(@TempDir Path directory) throws IOException {
        Path path = directory.resolve("reglet-review.pdf");
        Files.writeString(path, "existing");
        PortableDocument broken = new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(new byte[] {1, 2, 3}, ImageMediaType.PNG)));
        assertThrows(ImageException.class, () -> DocumentWriter.write(broken, path), "The invalid image fails.");
        assertEquals("existing", Files.readString(path), "A failed write keeps the existing file.");
        try (var files = Files.list(directory)) {
            assertEquals(List.of(path), files.toList(), "No temporary file is left behind.");
        }
        DocumentWriter.write(PortableDocument.create().paragraph("ok").build(), path);
        assertArrayEquals("%PDF-".getBytes(StandardCharsets.US_ASCII), Arrays.copyOf(Files.readAllBytes(path), 5), "A successful write replaces the file.");
    }

    // ---- Fonts and hyperlinks -------------------------------------------------------------------------------------

    @Test
    void pdfDefaultFamilyUsesEmbeddedFont() throws IOException {
        FontFace font = FontFace.load(SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 500, 800)),
                SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, 1)), SyntheticFont.table("maxp", SyntheticFont.maxp(5)),
                SyntheticFont.table("hmtx", SyntheticFont.hmtx(500, 0)), SyntheticFont.table("name", SyntheticFont.name("DefaultProbe")),
                SyntheticFont.table("cmap", SyntheticFont.cmap4())));
        PortableDocument document = PortableDocument.create().defaults(new DocumentDefaults().withFontFamily("Probe")).paragraph("A").build();
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withFontCollection(FontCollection.EMPTY.add("Probe", font)));
        assertTrue(buffer.toString(StandardCharsets.ISO_8859_1).contains("DefaultProbe"), "Text without its own family uses the embedded font of DocumentDefaults.fontFamily.");
    }

    @Test
    void internalHyperlinksJumpToBookmarks() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(List.<Inline>of(new Bookmark("zeta"), new Bookmark("alpha"), new TextRun("Target"))),
                new Paragraph(new Hyperlink("#alpha", "jump")))));
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        assertTrue(Packages.readText(docx, "word/document.xml").contains("w:anchor=\"alpha\"") && !Packages.readText(docx, "word/_rels/document.xml.rels").contains("#alpha"),
                "DOCX: an internal link uses w:anchor, not an external relationship.");
        String text = new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("/Dest (alpha)") && !text.contains("/URI (#alpha)"), "PDF: an internal link is a named destination.");
        int names = text.indexOf("/Names [");
        assertTrue(text.indexOf("(alpha)", names) < text.indexOf("(zeta)", names), "PDF: the name tree is sorted.");
        assertTrue(Pattern.compile("/Subtype /Link .*?/F 4 ", Pattern.DOTALL).matcher(text).find(), "PDF: link annotations carry the print flag (PDF/A).");
    }

    @Test
    void pdfUriIsAscii() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new Hyperlink("https://café.example/crème", "link"))));
        String text = new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("/URI (https://xn--caf-dma.example/cr%C3%A8me)"), "PDF: URIs are 7-bit ASCII (punycode, percent-encoding).");
    }

    // ---- PDF layout -----------------------------------------------------------------------------------------------

    @Test
    void pdfListInTableCellIsDrawn() throws IOException {
        ListBlock list = Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("first"))), new ListItem(new Paragraph(new TextRun("second")))));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(list))));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(Lists.document(table), pdf);
        String text = pages(pdf.toByteArray()).get(0);
        assertTrue(text.contains("1. first") && text.contains("2. second"), "PDF: a list in a table cell is drawn with its markers (got '" + text + "').");
        assertFalse(result.warnings().stream().anyMatch(warning -> warning.message().contains("ListBlock")), "PDF: no warning for a list in a cell.");
    }

    @Test
    void pdfTabStopsAlignText() throws IOException {
        Paragraph paragraph = new Paragraph(new TextRun("Name\t1"))
                .withStyle(ParagraphStyle.DEFAULT.withTabStops(List.of(new TabStop(Length.fromPoints(100), TabStopAlignment.RIGHT, TabStopLeader.DOT))));
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(paragraph)), DocumentFormat.PDF);
        double x = textX(PdfStreams.decompress(pdf), "(1)");
        assertTrue(x > 160 && x < 172, "PDF: text after a right tab ends at the tab stop (x = " + x + ").");
    }

    @Test
    void pdfTableOfContentsHasLeadersAndLinks() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents(), new PageBreak(),
                new Heading(HeadingLevel.LEVEL1, new TextRun("Chapter")))));
        byte[] pdf = Packages.write(document, DocumentFormat.PDF);
        assertTrue(textX(PdfStreams.decompress(pdf), "(2)") > 500, "PDF: the TOC page number is right-aligned at the content edge.");
        assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).contains("/Dest (_Toc0)"), "PDF: the TOC entry links to its heading.");
    }

    @Test
    void pdfTableHeaderIsRepeated() throws IOException {
        List<TableRow> rows = new ArrayList<>(List.of(new TableRow(new TableCell("HeadA"), new TableCell("HeadB")).withHeader(true)));
        for (int index = 0; index < 120; index++) {
            rows.add(new TableRow(new TableCell("r" + index), new TableCell("v" + index)));
        }
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new TableBlock(rows))), DocumentFormat.PDF);
        List<String> pages = pages(pdf);
        assertTrue(pages.size() > 1 && pages.stream().allMatch(page -> page.startsWith("HeadA HeadB")), "PDF: the header row is repeated on every page of the table.");
        assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).contains("/Artifact") || PdfStreams.decompress(pdf).contains("/Artifact"),
                "PDF: repeated header rows are artifacts (not read twice by assistive technology).");
    }

    @Test
    void pdfImagesAndNestedTablesInCells() throws IOException {
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGP4z8AAAAMBAQDJ/pLvAAAAAElFTkSuQmCC");
        TableBlock nested = new TableBlock(List.of(new TableRow(new TableCell("InnerA"), new TableCell("InnerB"))));
        TableBlock table = new TableBlock(List.of(new TableRow(
                new TableCell(List.of(new Paragraph(new TextRun("Picture")), new ImageBlock(png, ImageMediaType.PNG).withWidth(Length.fromPoints(40)).withHeight(Length.fromPoints(20)))),
                new TableCell(nested))));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(Lists.document(table), pdf);
        String content = PdfStreams.decompress(pdf.toByteArray());
        assertTrue(content.contains(" Do"), "PDF: an image in a table cell is drawn.");
        assertTrue(content.contains("(InnerA)") && content.contains("(InnerB)"), "PDF: a nested table is drawn.");
        assertFalse(result.warnings().stream().anyMatch(warning -> warning.message().contains("table cells")), "PDF: no warning for images or tables in cells.");
    }

    // ---- Search and fields ----------------------------------------------------------------------------------------

    @Test
    void searchCoversHeadersAndNestedTables() {
        ListBlock list = Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("old list")))), ListNumberFormat.DECIMAL, 1, Color.fromHex("#FF0000"), true, 1);
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("old table"))).withPadding(Length.fromPoints(3)))))
                .withWidthPercent(50.0).withCellPadding(Length.fromPoints(7));
        TableBlock nestedTable = new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("old nested"))))));
        ListBlock listWithTable = Lists.list(ListKind.BULLET, List.of(new ListItem(List.of(new Paragraph(new TextRun("item")), nestedTable))));
        PortableDocument document = Lists.fix(new PortableDocument(new DocumentMetadata(),
                new Section(List.of(new Paragraph(new TextRun("old body")), list, table, listWithTable)).withHeader(new HeaderFooter(new Paragraph(new TextRun("old header"))))));

        assertEquals(1, DocumentSearch.find(document, new TextQuery("old nested")).size(), "Find searches tables inside list items.");
        PortableDocument replaced = DocumentSearch.replace(document, new TextQuery("old"), "new");
        Section section = replaced.sections().get(0);
        assertEquals("new header", text(section.header().blocks().get(0)), "Replace changes header text.");
        NumberingLevel level = Lists.level(replaced, (ListBlock) section.blocks().get(1));
        assertTrue(Color.fromHex("#FF0000").equals(level.numberColor()) && level.numberBold(), "Replace keeps list number colour and weight.");
        TableBlock replacedTable = (TableBlock) section.blocks().get(2);
        assertEquals(50.0, replacedTable.widthPercent());
        assertEquals(Length.fromPoints(7), replacedTable.cellPadding());
        assertEquals(Length.fromPoints(3), replacedTable.rows().get(0).cells().get(0).padding(), "Replace keeps table width and cell padding.");
        assertEquals(0, DocumentSearch.find(replaced, new TextQuery("old")).size(), "Replace changes all occurrences, including nested tables and headers.");
    }

    @Test
    void noOpTransformsKeepDocument() {
        PortableDocument document = PortableDocument.create().paragraph("text").build();
        assertSame(document, DocumentSearch.replace(document, new TextQuery("missing"), "x"), "Replace without a match returns the original document.");
        assertSame(document, FieldResolver.resolve(document, FieldContext.EMPTY), "Resolve without a field returns the original document.");
    }

    @Test
    void fieldResolverKeepsListFormatting() {
        PortableDocument document = Lists.fix(new PortableDocument(new DocumentMetadata(), new Section(List.of(
                Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("one")))), ListNumberFormat.DECIMAL, 1, Color.fromHex("#00FF00"), true, 1),
                new Paragraph(new Field("QUOTE x"))))));
        PortableDocument resolved = FieldResolver.resolve(document, FieldContext.create(null, null, null, null));
        NumberingLevel level = Lists.level(resolved, (ListBlock) resolved.sections().get(0).blocks().get(0));
        assertTrue(Color.fromHex("#00FF00").equals(level.numberColor()) && level.numberBold(), "Resolve keeps list number colour and weight.");
        assertEquals("x", ((Field) ((Paragraph) resolved.sections().get(0).blocks().get(1)).inlines().get(0)).result(), "Resolve still calculates a field.");
    }

    @Test
    void unsupportedDateFieldsStayCached() {
        assertNull(FieldEvaluator.evaluate("SECTIONPAGES", FieldContext.EMPTY), "SECTIONPAGES is unknown without a section page count.");
        assertNull(FieldEvaluator.evaluate("CREATEDATE", FieldContext.EMPTY), "CREATEDATE is unknown without a creation date.");
        assertNull(FieldEvaluator.evaluate("PRINTDATE", FieldContext.EMPTY), "PRINTDATE is unknown without a print date.");

        OffsetDateTime created = OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 0, ZoneOffset.UTC);
        FieldContext context = new FieldContext().withCreated(created).withSaved(created.plusDays(1)).withPrinted(created.plusDays(2)).withSectionPages(3);
        assertEquals("3", FieldEvaluator.evaluate("SECTIONPAGES", context));
        assertEquals("2024-01-02 03:04:05", FieldEvaluator.evaluate("CREATEDATE", context));
        assertEquals("2024-01-03 03:04:05", FieldEvaluator.evaluate("SAVEDATE", context));
        assertEquals("2024-01-04 03:04:05", FieldEvaluator.evaluate("PRINTDATE", context));
        assertEquals("2024-01-02 03:04:05", FieldEvaluator.evaluate("CREATEDATE", FieldContext.fromMetadata(new DocumentMetadata().withCreated(created))),
                "CREATEDATE reads the metadata creation date.");
        assertEquals("2026-05-06 00:00:00", FieldEvaluator.evaluate("DATE", new FieldContext().withNow(OffsetDateTime.of(2026, 5, 6, 0, 0, 0, 0, ZoneOffset.UTC))),
                "DATE still uses the configured date.");
    }

    @Test
    void dateFieldKeepsItsOwnDay() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(),
                new Section(new Paragraph(new DateField(OffsetDateTime.of(2026, 1, 1, 0, 30, 0, 0, ZoneOffset.ofHours(2))))));
        String documentXml = Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(documentXml.contains("2026-01-01") && !documentXml.contains("2025-12-31"), "DOCX shows the date in the value's own offset.");
        String contentXml = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        assertTrue(contentXml.contains("2026-01-01") && contentXml.contains("+02:00"), "ODT writes the date with its real offset.");
        assertTrue(PdfStreams.extractText(Packages.write(document, DocumentFormat.PDF)).contains("2026-01-01"), "PDF shows the date in the value's own offset.");
    }

    @Test
    void evenHeaderTableStyleIsWritten() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("body")))
                .withEvenHeader(new HeaderFooter(new TableBlock(List.of(new TableRow(new TableCell(new Paragraph(new TextRun("table")))))).withStyle(new TableStyle("EvenTable")))));
        assertTrue(Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/styles.xml").contains("EvenTable"), "A table style in the even header is written to styles.xml.");
        assertEquals(1, document.statistics().tables(), "Statistics see a table in the even header.");
    }

    @Test
    void sourceSearchReplacesBandText() {
        // OF-B08: Replace covers the bands of a read document, so the header text of a read package is replaced as well.
        PortableDocument document = new PortableDocument(new DocumentMetadata(),
                new Section(new Paragraph(new TextRun("old body"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("old header")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument read = Packages.read(Packages.write(document, format), format);
            PortableDocument replaced = DocumentSearch.replace(read, new TextQuery("old"), "new");
            Section section = replaced.sections().get(0);
            assertEquals("new body", text(section.blocks().get(0)), format + ": body text is replaced in a read source.");
            assertEquals("new header", text(section.header().blocks().get(0)), format + ": band text is replaced in a read source.");
            assertEquals(1, DocumentSearch.find(read, new TextQuery("old header")).size(), format + ": Find searches the header of a read source.");
            PortableDocument readBack = Packages.read(Packages.write(replaced, format), format);
            assertEquals("new header", text(readBack.sections().get(0).header().blocks().get(0)), format + ": the replaced band text survives writing and reading.");
        }
    }

    @Test
    void fieldResolveLeavesBandsOfReadSourceUnchanged() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("body")))
                .withHeader(new HeaderFooter(new Paragraph(new Field("QUOTE header"))))).withSourcePackage(new byte[] {1});
        PortableDocument resolved = FieldResolver.resolve(document, FieldContext.create(null, null, null, null));
        assertSame(document.sections().get(0).header(), resolved.sections().get(0).header(), "A read source keeps its header when fields are resolved.");
    }

    // ---- Smaller units --------------------------------------------------------------------------------------------

    @Test
    void svgExponentIsRead() {
        SvgMetadata.Size size = SvgMetadata.read("<svg xmlns='http://www.w3.org/2000/svg' width='1e2' height='1e2'/>".getBytes(StandardCharsets.UTF_8));
        assertTrue(size != null && Math.abs(size.width() - 75) < 0.001 && Math.abs(size.height() - 75) < 0.001, "An SVG length with an exponent is read as 75pt, not 0.75pt.");
    }

    @Test
    void readerInputLimitIsEnforced() throws IOException {
        assertThrows(DocumentValidationException.class, () -> ReaderGuard.readAllBounded(new ByteArrayInputStream(new byte[8]), "Test", 4),
                "An input above the limit is rejected.");
        assertArrayEquals(new byte[] {1, 2, 3}, ReaderGuard.readAllBounded(new ByteArrayInputStream(new byte[] {1, 2, 3}), "Test", 4));
        // A stream that cannot report its size (C# CanSeek false; available() 0).
        assertThrows(DocumentValidationException.class, () -> ReaderGuard.readAllBounded(unsized(new byte[] {1, 2, 3, 4, 5}), "Test", 4),
                "A non-seekable input above the limit is rejected.");
        assertArrayEquals(new byte[] {1, 2, 3}, ReaderGuard.readAllBounded(unsized(new byte[] {1, 2, 3}), "Test", 4));
    }

    @Test
    void tableWidthPercentScalesExplicitColumns() {
        TableBlock table = twoColumns().withWidthPercent(50.0);
        assertEquals(250, Arrays.stream(TableLayout.resolveColumnWidthsWithPercent(table, 2, 500)).sum(), 0.001,
                "Percent width scales a table without explicit columns to 50% of the page.");
        TableBlock explicit = twoColumns().withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(120))).withWidthPercent(50.0);
        assertEquals(220, Arrays.stream(TableLayout.resolveColumnWidthsWithPercent(explicit, 2, 500)).sum(), 0.001,
                "Explicit column widths within the target win over the percent width.");
        TableBlock wide = twoColumns().withColumnWidths(List.of(Length.fromPoints(400), Length.fromPoints(400))).withWidthPercent(50.0);
        assertEquals(250, Arrays.stream(TableLayout.resolveColumnWidthsWithPercent(wide, 2, 500)).sum(), 0.001, "Wide explicit columns are scaled down to the percent width.");
        TableBlock partial = new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B"), new TableCell("C"))))
                .withColumnWidths(List.of(Length.fromPoints(100))).withWidthPercent(50.0);
        double[] widths = TableLayout.resolveColumnWidthsWithPercent(partial, 3, 500);
        assertArrayEquals(new double[] {100, 75, 75}, widths, 0.001, "A partial explicit width is kept and the remaining columns share the rest of the percent target.");
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(wide));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            Packages.write(document, format);
        }
    }

    // ---- Helpers --------------------------------------------------------------------------------------------------

    private static TableBlock twoColumns() {
        return new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B"))));
    }

    private static InputStream unsized(byte[] data) {
        return new FilterInputStream(new ByteArrayInputStream(data)) {
            @Override
            public int available() {
                return 0;
            }
        };
    }

    private static String text(Block block) {
        return ((Paragraph) block).inlines().stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining());
    }

    /** The x position of the text-positioning operator that precedes a shown string. */
    private static double textX(String content, String shown) {
        int index = content.indexOf(shown + " Tj");
        assertTrue(index >= 0, "PDF: " + shown + " is drawn.");
        Matcher matcher = Pattern.compile("([-\\d.]+) [-\\d.]+ Td").matcher(content.substring(0, index));
        String last = null;
        while (matcher.find()) {
            last = matcher.group(1);
        }
        return Double.parseDouble(last);
    }

    private static String templateText(DocumentTemplate template) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(PortableDocument.create().build(), output, DocxWriteOptions.DEFAULT.withTemplate(template));
        Matcher matcher = Pattern.compile("<w:t[^>]*>([^<]*)</w:t>").matcher(Packages.readText(output.toByteArray(), "word/document.xml"));
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            text.append(matcher.group(1));
        }
        return text.toString();
    }

    private static List<String> pages(byte[] pdf) throws IOException {
        return DocumentReader.readPdfPages(new ByteArrayInputStream(pdf));
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static ReadResult readPdf(byte[] pdf) throws IOException {
        return read(pdf, DocumentFormat.PDF);
    }

    private static byte[] singlePagePdf(String content) {
        return pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>", stream(content),
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
    }

    private static String stream(String content) {
        return "<< /Length " + content.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n" + content + "\nendstream";
    }

    /** A PDF with a classic xref table from the given objects (number = index + 1). */
    private static byte[] pdf(String... objects) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        int[] offsets = new int[objects.length];
        for (int index = 0; index < objects.length; index++) {
            offsets[index] = builder.length();
            builder.append(index + 1).append(" 0 obj\n").append(objects[index]).append("\nendobj\n");
        }
        int xref = builder.length();
        builder.append("xref\n0 ").append(objects.length + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) {
            builder.append(String.format("%010d 00000 n \n", offset));
        }
        builder.append("trailer\n<< /Size ").append(objects.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return builder.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    /** A DOCX of only word/document.xml with this body, plus extra parts (path, xml, path, xml …). */
    private static byte[] docx(String bodyXml, String... extraParts) {
        List<Packages.Entry> entries = new ArrayList<>();
        entries.add(new Packages.Entry("word/document.xml", ("<w:document xmlns:w='" + W + "'><w:body>" + bodyXml + "</w:body></w:document>").getBytes(StandardCharsets.UTF_8)));
        for (int index = 0; index < extraParts.length; index += 2) {
            entries.add(new Packages.Entry(extraParts[index], extraParts[index + 1].getBytes(StandardCharsets.UTF_8)));
        }
        return Packages.zip(entries);
    }

    private static ReadResult readDocx(String bodyXml, String... extraParts) throws IOException {
        return read(docx(bodyXml, extraParts), DocumentFormat.DOCX);
    }

    private static ReadResult readOdt(String bodyXml, String styles, String automaticStyles) throws IOException {
        String namespaces = " xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'"
                + " xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0' xmlns:table='urn:oasis:names:tc:opendocument:xmlns:table:1.0'";
        List<Packages.Entry> entries = new ArrayList<>();
        entries.add(new Packages.Entry("content.xml", ("<office:document-content" + namespaces + "><office:automatic-styles>" + automaticStyles + "</office:automatic-styles>"
                + "<office:body><office:text>" + bodyXml + "</office:text></office:body></office:document-content>").getBytes(StandardCharsets.UTF_8)));
        if (styles != null) {
            entries.add(new Packages.Entry("styles.xml", styles.getBytes(StandardCharsets.UTF_8)));
        }
        return read(Packages.zip(entries), DocumentFormat.ODT);
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
    }
}
