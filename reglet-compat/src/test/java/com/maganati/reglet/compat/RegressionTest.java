package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FontException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PortableDocumentBuilder;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Typography;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.PackagePath;
import com.maganati.reglet.internal.XmlText;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Port of RegressionChecks: each test guards one bug that previously slipped through the other suites. */
class RegressionTest {
    private static final String PNG_DECODER = "com.maganati.reglet.pdf.PdfPngDecoder";

    // --- helpers ------------------------------------------------------------------------------------------------

    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(List.of(blocks))));
    }

    private static PortableDocument document(Section... sections) {
        return new PortableDocument(new DocumentMetadata(), List.of(sections));
    }

    /** A PNG with IHDR, an IDAT of {@code rawLength} zero bytes (default: the image size) and IEND; zero CRCs. */
    private static byte[] createPng(int width, int height, Integer rawLength) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(bytes, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2).array());
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed)) {
            zlib.write(new byte[rawLength != null ? rawLength : Math.max(0, height * (1 + width * 3))]);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        chunk(bytes, "IDAT", compressed.toByteArray());
        chunk(bytes, "IEND", new byte[0]);
        return bytes.toByteArray();
    }

    private static byte[] createPng(int width, int height) {
        return createPng(width, height, null);
    }

    private static void chunk(ByteArrayOutputStream target, String type, byte[] data) {
        target.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        target.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        target.writeBytes(data);
        target.writeBytes(new byte[4]);
    }

    private static String pdfContent(PortableDocument document) {
        return String.join("", pdfPageContents(document));
    }

    /** The decompressed streams of the PDF in file order (PdfPageContents of the C# check). */
    private static List<String> pdfPageContents(PortableDocument document) {
        byte[] pdf = Packages.write(document, DocumentFormat.PDF);
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        List<String> pages = new ArrayList<>();
        int index = 0;
        while ((index = latin.indexOf("/Filter /FlateDecode", index)) >= 0) {
            int start = latin.indexOf("stream\n", index) + "stream\n".length();
            int end = latin.indexOf("\nendstream", start);
            try (java.util.zip.InflaterInputStream zlib = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(pdf, start, end - start))) {
                pages.add(new String(zlib.readAllBytes(), StandardCharsets.ISO_8859_1));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            index = end;
        }
        return pages;
    }

    private static double[] textPosition(String content, String text, int occurrence) {
        Matcher matcher = Pattern.compile("(-?[0-9.]+) (-?[0-9.]+) Td\n\\(" + Pattern.quote(text) + "\\) Tj").matcher(content);
        for (int index = 0; index <= occurrence; index++) {
            assertTrue(matcher.find(), "Text '" + text + "' found in the PDF.");
        }
        return new double[] {Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2))};
    }

    private static double textX(String content, String text) {
        return textPosition(content, text, 0)[0];
    }

    private static double textY(String content, String text) {
        return textPosition(content, text, 0)[1];
    }

    private static double textY(String content, String text, int occurrence) {
        return textPosition(content, text, occurrence)[1];
    }

    private static double ascentEm(String baseFont) {
        return (double) Internals.get(Internals.construct("com.maganati.reglet.pdf.internal.PdfStandardFontMetrics", baseFont), "ascentEm");
    }

    private static int count(String text, String regex) {
        return (int) Pattern.compile(regex).matcher(text).results().count();
    }

    private record Docx(String body, String numbering) {}

    private static Docx docxParts(PortableDocument document) {
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        return new Docx(Packages.readText(docx, "word/document.xml"), Packages.readText(docx, "word/numbering.xml"));
    }

    private record Header(String xml, WriteResult result) {}

    private static Header docxHeader(PortableDocument document, DocxWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = new DocxDocumentWriter().write(document, buffer, options);
            return new Header(Packages.readText(buffer.toByteArray(), "word/header1.xml"), result);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format, ByteArrayOutputStream buffer) {
        try {
            return DocumentWriter.write(document, buffer, format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String messages(WriteResult result) {
        return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining("; "));
    }

    private static double lineHeight() {
        return DocumentDefaults.DEFAULT.fontSize().points() * Typography.LINE_HEIGHT_FACTOR;
    }

    // --- core -------------------------------------------------------------------------------------------------------

    @Test
    void xmlTextRejectsLoneSurrogates() {
        String lone = "A\uD800B";
        assertEquals("A�B", XmlText.clean(lone, InvalidXmlCharacterBehavior.REPLACE), "A single surrogate is replaced.");
        assertThrows(DocumentValidationException.class, () -> XmlText.clean(lone, InvalidXmlCharacterBehavior.FAIL));
        assertEquals("😀", XmlText.clean("😀", InvalidXmlCharacterBehavior.FAIL), "A valid pair is preserved.");
        assertTrue(Packages.write(PortableDocument.create().paragraph(lone).build(), DocumentFormat.DOCX).length > 0, "DOCX with a single surrogate is written.");
    }

    @Test
    void packagePathRejectsBackslashesAndDotSegments() {
        assertThrows(DocumentValidationException.class, () -> PackagePath.validate("word\\..\\..\\x.xml"));
        assertThrows(DocumentValidationException.class, () -> PackagePath.validate("word/./document.xml"));
    }

    @Test
    void pngMetadataRejectsNonPositiveSize() {
        assertThrows(ImageException.class, () -> ImageGuard.check(new ImageBlock(createPng(-5, 10), ImageMediaType.PNG), ResourceLimits.DEFAULT));
    }

    @Test
    void pdfPngDecoderStopsAtExpectedSize() {
        // 1×1 pixel, but IDAT decompresses to 64 MiB: read only the expected 4 bytes.
        byte[] png = createPng(1, 1, 64 * 1024 * 1024);
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        Object decoded = Internals.call(PNG_DECODER, "decode", (Object) png);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertEquals(3, ((byte[]) Internals.get(decoded, "samples")).length, "One RGB pixel decoded.");
        assertTrue(allocated < 16 * 1024 * 1024, "Decoding stays small (" + allocated + " bytes).");
        assertThrows(ImageException.class, () -> Internals.call(PNG_DECODER, "decode", (Object) createPng(4, 4, 3)));
    }

    @Test
    void trueTypeRejectsInvalidUnitsPerEm() {
        byte[] font = SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(0, 0, 0, 0, 0)), SyntheticFont.table("hhea", new byte[36]),
                SyntheticFont.table("maxp", new byte[6]), SyntheticFont.table("hmtx", new byte[4]), SyntheticFont.table("cmap", SyntheticFont.cmap4()));
        assertThrows(FontException.class, () -> TrueTypeFont.load(font));
    }

    // --- PDF ------------------------------------------------------------------------------------------------------

    @Test
    void pdfMapsSansSerifToHelvetica() {
        String fonts = "com.maganati.reglet.pdf.internal.PdfStandardFonts";
        assertEquals("Helvetica", Internals.call(fonts, "resolve", "sans-serif", false, false));
        assertEquals("Helvetica-Bold", Internals.call(fonts, "resolve", "Microsoft Sans Serif", true, false));
        assertEquals("Times-Roman", Internals.call(fonts, "resolve", "serif", false, false));
        assertEquals("Courier", Internals.call(fonts, "resolve", "Noto Sans Mono", false, false));
    }

    @Test
    void pdfTextStaysBelowPreviousBlock() {
        double y = textY(pdfContent(PortableDocument.create().paragraph("First").build()), "First");
        double top = PageSize.A4.height().points() - PageMargins.NORMAL.top().points();
        assertEquals(top - DocumentDefaults.DEFAULT.fontSize().points() * ascentEm("Helvetica"), y, 0.01, "Baseline lies at the ascender below the top margin.");
    }

    @Test
    void pdfIndentsNestedLists() {
        var nested = Lists.list(ListKind.BULLET, List.of(new ListItem(t("inner"))));
        var list = Lists.list(ListKind.BULLET, List.of(new ListItem(List.<Block>of(t("outer"), nested))));
        String content = pdfContent(Lists.document(list));
        assertTrue(textX(content, "inner") > textX(content, "outer") + 1, "Nested list is indented further.");
    }

    @Test
    void pdfListMarkerSharesBaselineWithText() {
        var item = t("Entry").withStyle(ParagraphStyle.DEFAULT.withSpaceBefore(Length.fromPoints(20)));
        String content = pdfContent(Lists.document(Lists.list(ListKind.NUMBER, List.of(new ListItem(item)))));
        assertEquals(textY(content, "Entry"), textY(content, "1."), 0.01, "Marker and text share the baseline.");
    }

    @Test
    void pdfDrawsListInHeader() {
        Section section = new Section(t("Body")).withHeader(new HeaderFooter(Lists.list(ListKind.BULLET, List.of(new ListItem(t("Headeritem"))))));
        String content = pdfContent(Lists.fix(document(section)));
        // The bullet marker is WinAnsi 0x95, written as the PDF octal escape \225.
        assertTrue(textX(content, "\\225") < textX(content, "Headeritem") - 1, "The list in the header is drawn with its marker.");
    }

    @Test
    void pdfDropsWhitespaceAtSoftWraps() {
        String text = String.join(" ", Collections.nCopies(60, "Wort"));
        String content = pdfContent(PortableDocument.create().paragraph(p -> p.text(text).style(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.RIGHT))).build());
        Map<String, List<String>> lines = new LinkedHashMap<>();
        Matcher matcher = Pattern.compile("(-?[0-9.]+) (-?[0-9.]+) Td\n\\(([^)]*)\\) Tj").matcher(content);
        while (matcher.find()) {
            lines.computeIfAbsent(matcher.group(2), key -> new ArrayList<>()).add(matcher.group(3));
        }
        assertTrue(lines.size() > 1, "Paragraph was wrapped.");
        // Whitespace at the edge of a wrapped line shifts right-aligned text.
        assertTrue(lines.values().stream().allMatch(line -> !line.get(0).trim().isEmpty()), "No line begins with whitespace.");
        assertTrue(lines.values().stream().allMatch(line -> !line.get(line.size() - 1).trim().isEmpty()), "No line ends with whitespace.");
    }

    @Test
    void pdfRendersEmptyParagraphAsBlankLine() {
        String withBlank = pdfContent(document(new Paragraph(new TextRun("")), t("After")));
        String without = pdfContent(PortableDocument.create().paragraph("After").build());
        assertEquals(lineHeight() + Typography.PARAGRAPH_SPACE_AFTER.points(), textY(without, "After") - textY(withBlank, "After"), 0.01,
                "An empty paragraph occupies one line plus paragraph spacing.");
    }

    @Test
    void pdfAlignsTableCells() {
        String content = pdfContent(document(new TableBlock(List.of(new TableRow(new TableCell("L"), new TableCell("R").withAlignment(TextAlignment.RIGHT))))));
        double columnWidth = (PageSize.A4.width().points() - 2 * PageMargins.NORMAL.left().points()) / 2;
        assertTrue(textX(content, "R") > PageMargins.NORMAL.left().points() + columnWidth * 1.5, "Right-aligned cell.");
    }

    @Test
    void pdfKeepsHeadingWithNextLine() {
        // Each fill amount pushes the heading to a different position, including exactly the page margin.
        boolean headingMovedToNextPage = false;
        for (int fill = 1; fill <= 70; fill++) {
            PortableDocumentBuilder builder = PortableDocument.create();
            for (int index = 0; index < fill; index++) {
                builder.paragraph("Filler");
            }
            List<String> pages = pdfPageContents(builder.heading("Title", 2).paragraph("Continuation").build());
            int headingPage = IntStream.range(0, pages.size()).filter(index -> pages.get(index).contains("(Title) Tj")).findFirst().orElse(-1);
            int nextPage = IntStream.range(0, pages.size()).filter(index -> pages.get(index).contains("(Continuation) Tj")).findFirst().orElse(-1);
            assertEquals(nextPage, headingPage, "Heading and following line on the same page (fill amount " + fill + ").");
            // Moved means: on the heading's page no filler text stands before it.
            String page = pages.get(headingPage);
            int filler = page.indexOf("(Filler) Tj");
            headingMovedToNextPage |= headingPage > 0 && (filler < 0 || filler > page.indexOf("(Title) Tj"));
        }
        assertTrue(headingMovedToNextPage, "At least one case pushes the heading to the next page.");
    }

    /** Word (and LibreOffice) give a horizontal border its width: rows are a border wider apart, the table ends a border lower. */
    @Test
    void horizontalBordersTakeTheirWidthLikeWord() {
        java.util.function.DoubleFunction<PortableDocument> table = border -> document(new TableBlock(List.of(new TableRow(new TableCell("Top")), new TableRow(new TableCell("Bottom"))))
                .withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(border), null)), t("After"));
        String thin = pdfContent(table.apply(0.5));
        String thick = pdfContent(table.apply(1.5));
        assertEquals(lineHeight() + 1.5, textY(thick, "Top") - textY(thick, "Bottom"), 0.01, "The row pitch is the line plus the border width.");
        assertEquals(1.0, textY(thin, "Top") - textY(thick, "Top"), 0.01, "The first row starts below the table's top border.");
        // Three bands (top, between, bottom) of 1.5 instead of 0.5 pt move the following paragraph 3 pt down.
        assertEquals(3.0, textY(thin, "After") - textY(thick, "After"), 0.01, "The table's bottom border adds to its height.");
    }

    @Test
    void usesSameTableCellPaddingInAllFormats() {
        PortableDocument document = PortableDocument.create().table(t -> t.row("Top").row("Bottom")).build();
        String body = docxParts(document).body();
        long twips = Math.round(Typography.TABLE_CELL_PADDING_HORIZONTAL.points() * 20);
        assertTrue(body.contains("<w:left w:w=\"" + twips + "\" w:type=\"dxa\" />"), "DOCX: cell padding left.");
        assertTrue(body.contains("<w:top w:w=\"0\" w:type=\"dxa\" />"), "DOCX: no cell padding at the top.");
        String pdf = pdfContent(document);
        assertEquals(Typography.TABLE_CELL_PADDING_HORIZONTAL.points(), textX(pdf, "Top") - PageMargins.NORMAL.left().points(), 0.01, "PDF: cell padding left like DOCX.");
        // As in Word, the horizontal border between the rows takes its width (the default border, 0.5 pt).
        assertEquals(lineHeight() + 2 * Typography.TABLE_CELL_PADDING_VERTICAL.points() + Typography.TABLE_BORDER_WIDTH.points(), textY(pdf, "Top") - textY(pdf, "Bottom"), 0.01,
                "PDF: line height plus the border between the rows.");
    }

    @Test
    void startsColumnsBelowAContinuousBreak() {
        // A headline across the page, then a continuous section in two columns: both columns start below the headline.
        Section head = new Section(List.<Block>of(t("Headline of the article"), t("Standfirst across the full width.")));
        List<Block> blocks = IntStream.range(0, 12).mapToObj(index -> (Block) t(String.format("Column%02d ", index) + String.join(" ", Collections.nCopies(60, "word")))).toList();
        Section columns = new Section(blocks).withTextColumns(2).withStartType(SectionStartType.CONTINUOUS);
        String page = pdfPageContents(document(head, columns)).get(0);
        double below = textY(page, "Standfirst");
        // Every text line in the right column, including the continuation of a paragraph at its top.
        List<double[]> right = Pattern.compile("(-?[0-9.]+) (-?[0-9.]+) Td\n\\(").matcher(page).results()
                .map(match -> new double[] {Double.parseDouble(match.group(1)), Double.parseDouble(match.group(2))}).filter(position -> position[0] > 280).toList();
        assertFalse(right.isEmpty(), "PDF: some text reaches the right column on the first page.");
        assertTrue(right.stream().allMatch(position -> position[1] < below), "PDF: the right column starts below the full-width text.");
    }

    private static double gap(double after) {
        String page = pdfPageContents(document(t("top").withStyle(ParagraphStyle.DEFAULT.withSpaceAfter(Length.fromPoints(after))),
                new Heading(HeadingLevel.LEVEL2, new TextRun("bottom")).withStyle(ParagraphStyle.DEFAULT.withSpaceBefore(Length.fromPoints(12))))).get(0);
        return textY(page, "top") - textY(page, "bottom");
    }

    @Test
    void takesTheLargerSpaceBetweenParagraphs() {
        // Word and LibreOffice use the larger of "after" and "before" between two paragraphs, not their sum.
        assertEquals(gap(0), gap(6), 0.01, "PDF: the gap between paragraphs is the larger space, not the sum.");
        assertTrue(gap(20) > gap(0) + 7.9, "PDF: a larger space after still counts.");
    }

    @Test
    void dropsSpaceBeforeAtTopOfContinuedPage() {
        // Word (compatibility mode 15): after a hard page break and after a section break the space before stays; only at
        // the top of a page the flow began is it dropped.
        double top = PageSize.A4.height().points() - PageMargins.NORMAL.top().points();
        double size = Typography.headingSize(HeadingLevel.LEVEL2).points();
        double before = Typography.HEADING_SPACE_BEFORE.points();
        double ascent = ascentEm("Helvetica-Bold");
        double expected = top - before - size * ascent;

        List<String> afterBreak = pdfPageContents(PortableDocument.create().paragraph("start").pageBreak().heading("Break", 2).paragraph("x").build());
        assertEquals(expected, textY(afterBreak.get(1), "Break"), 0.01, "PDF: the space before stays after a manual break.");
        List<String> breakBefore = pdfPageContents(document(t("start"), new Heading(HeadingLevel.LEVEL2, new TextRun("Before"))
                .withStyle(ParagraphStyle.DEFAULT.withPageBreakBefore(true).withSpaceBefore(Length.fromPoints(before)))));
        assertEquals(expected, textY(breakBefore.get(1), "Before"), 0.01, "PDF: the space before stays after a page break before.");
        PortableDocument sections = document(new Section(t("one")), new Section(new Heading(HeadingLevel.LEVEL2, new TextRun("Section"))));
        assertEquals(expected, textY(pdfPageContents(sections).get(1), "Section"), 0.01, "PDF: the full space before stays after a section break (like Word).");

        boolean overflowChecked = false;
        for (int fill = 30; fill <= 60 && !overflowChecked; fill++) {
            PortableDocumentBuilder builder = PortableDocument.create();
            for (int index = 0; index < fill; index++) {
                builder.paragraph("Filler");
            }
            List<String> pages = pdfPageContents(builder.heading("Overflow", 2).paragraph("y").build());
            int page = IntStream.range(0, pages.size()).filter(index -> pages.get(index).contains("(Overflow) Tj")).findFirst().orElse(-1);
            if (page > 0 && !pages.get(page).contains("(Filler) Tj")) {
                assertEquals(top - size * ascent, textY(pages.get(page), "Overflow"), 0.01, "PDF: no space before after overflow (fill amount " + fill + ").");
                overflowChecked = true;
            }
        }
        assertTrue(overflowChecked, "A fill amount puts the heading at the top of a new page.");

        // ODT: the styles at the manual break and at the section break keep the space before (like Word).
        PortableDocument odtDocument = document(new Section(List.<Block>of(t("start"), new PageBreak(), new Heading(HeadingLevel.LEVEL2, new TextRun("break")))),
                new Section(new Heading(HeadingLevel.LEVEL2, new TextRun("section"))));
        String content = Packages.readText(Packages.write(odtDocument, DocumentFormat.ODT), "content.xml");
        java.util.function.Function<String, String> styleBody = text -> {
            Matcher name = Pattern.compile("text:style-name=\"(P[0-9]+)\">" + text + "<").matcher(content);
            assertTrue(name.find(), text);
            Matcher style = Pattern.compile("style:name=\"" + name.group(1) + "\".*?</style:style>").matcher(content);
            return style.find() ? style.group() : "";
        };
        assertTrue(!styleBody.apply("break").contains("fo:margin-top=") && !styleBody.apply("section").contains("fo:margin-top="),
                "ODT: the break styles keep the space before of the heading style.");
    }

    @Test
    void usesSameTableBordersInAllFormats() {
        // Two rows, the second with only one cell (irregular table).
        PortableDocument document = document(new TableBlock(List.of(new TableRow(new TableCell("a"), new TableCell("b")), new TableRow(new TableCell("c")))));
        double border = Typography.TABLE_BORDER_WIDTH.points();
        assertTrue(docxParts(document).body().contains("<w:insideV w:val=\"single\" w:sz=\"" + Math.round(border * 8) + "\""), "DOCX: border width from Typography.");

        // ODT: always left/top, right at the last cell of a row, bottom in the last row.
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        java.util.function.Function<String, String> cellStyleOf = text -> {
            Matcher matcher = Pattern.compile("<table:table-cell table:style-name=\"(Cell[RU]*)\"[^>]*><text:p[^>]*>" + text + "<").matcher(content);
            return matcher.find() ? matcher.group(1) : "";
        };
        assertTrue(cellStyleOf.apply("a").equals("Cell") && cellStyleOf.apply("b").equals("CellR") && cellStyleOf.apply("c").equals("CellRU"), "ODT: cell styles by position.");
        String solid = "0.5pt solid #000000";
        assertTrue(Pattern.compile("style:name=\"CellRU\" style:family=\"table-cell\"[^>]*><style:table-cell-properties fo:padding-left=\"5.4pt\" fo:padding-right=\"5.4pt\" "
                + "fo:padding-top=\"0pt\" fo:padding-bottom=\"0pt\" fo:border-left=\"" + solid + "\" fo:border-top=\"" + solid + "\" fo:border-right=\"" + solid
                + "\" fo:border-bottom=\"" + solid + "\"").matcher(content).find(), "ODT: corner cell with borders all around and padding like DOCX.");
        assertTrue(Pattern.compile("style:name=\"Cell\" style:family=\"table-cell\"[^>]*><style:table-cell-properties[^>]*fo:border-right=\"none\" fo:border-bottom=\"none\"")
                .matcher(content).find(), "ODT: inner cell without double lines.");
        assertTrue(PackageValidators.odt(odt).isEmpty());

        // PDF: one rectangle per cell, with the same line width.
        String pdf = pdfContent(document);
        assertEquals(3, count(pdf, " re\nS\n"), "PDF: three cell borders.");
        assertTrue(pdf.contains("0.5 w\n"), "PDF: line width from Typography.");
        // PDF: a row across two pages is bordered on both pages.
        List<String> pages = pdfPageContents(document(new TableBlock(List.of(new TableRow(new TableCell(String.join("\n", Collections.nCopies(70, "Row"))))))));
        assertTrue(pages.size() == 2 && pages.stream().allMatch(page -> count(page, " re\nS\n") == 1), "PDF: each part of a line has a border.");
    }

    @Test
    void usesSameParagraphSpacingInAllFormats() {
        PortableDocument document = PortableDocument.create().paragraph("Paragraph one").paragraph("Paragraph two").bulletList("Point one", "Point two")
                .paragraph("After").table(t -> t.row("Cell")).build();
        double after = Typography.PARAGRAPH_SPACE_AFTER.points();

        // DOCX: default in docDefaults, compact paragraphs set 0 explicitly.
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String styles = Packages.readText(docx, "word/styles.xml");
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(styles.contains("<w:spacing w:after=\"" + Math.round(after * 20) + "\" w:line=\"240\""), "DOCX: default spacing and single line spacing.");
        assertTrue(body.contains("<w:spacing w:after=\"0\" /></w:pPr><w:r><w:t>Point one<"), "DOCX: list item compact.");
        assertTrue(body.contains("</w:numPr></w:pPr><w:r><w:t>Point two<"), "DOCX: last list item with default spacing.");
        assertTrue(body.contains("<w:spacing w:after=\"0\" /></w:pPr><w:r><w:t>Cell<"), "DOCX: cell compact.");

        // ODT: default on the default paragraph style, compact paragraphs via an automatic style.
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        assertTrue(Packages.readText(odt, "styles.xml").contains("fo:margin-bottom=\"6pt\""), "ODT: default spacing.");
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("fo:margin-bottom=\"0pt\""), "ODT: compact style present.");
        assertTrue(content.contains("<text:p text:style-name=\"P1\">Point<text:s />one</text:p>"), "ODT: list item compact.");
        assertTrue(content.contains("<text:p>Point<text:s />two</text:p>"), "ODT: last list item with default spacing.");

        // PDF: spacing between the baselines.
        String pdf = pdfContent(document);
        assertEquals(lineHeight() + after, textY(pdf, "Paragraph") - textY(pdf, "Paragraph", 1), 0.01, "PDF: paragraph spacing.");
        assertEquals(lineHeight(), textY(pdf, "Point") - textY(pdf, "Point", 1), 0.01, "PDF: list items compact.");
        assertEquals(lineHeight() + after, textY(pdf, "Point", 1) - textY(pdf, "After"), 0.01, "PDF: space after the list.");
    }

    // --- DOCX -----------------------------------------------------------------------------------------------------

    @Test
    void docxRestartsNumberingPerList() {
        Docx parts = docxParts(PortableDocument.create().numberedList("a", "b").paragraph("Text in between").numberedList("c", "d").build());
        assertTrue(parts.body().contains("w:numId w:val=\"1\"") && parts.body().contains("w:numId w:val=\"2\""), "Each list has its own numId.");
        assertTrue(parts.numbering().contains("w:abstractNumId w:val=\"1\""), "Second list has its own counting.");
        assertTrue(parts.numbering().lastIndexOf("<w:abstractNum ") < parts.numbering().indexOf("<w:num "), "All abstractNum precede the num elements.");
    }

    @Test
    void docxDerivesListLevelFromNesting() {
        var nested = Lists.list(ListKind.BULLET, List.of(new ListItem(t("inner"))));
        var list = Lists.list(ListKind.BULLET, List.of(new ListItem(List.<Block>of(t("outer"), nested))));
        assertTrue(docxParts(Lists.document(list)).body().contains("w:ilvl w:val=\"1\""), "Nested list lies at level 1.");
    }

    @Test
    void docxUsesUniqueDrawingIds() {
        ImageBlock image = new ImageBlock(createPng(4, 4), ImageMediaType.PNG);
        List<String> ids = Pattern.compile("<wp:docPr id=\"([0-9]+)\"").matcher(docxParts(document(image, image)).body()).results().map(match -> match.group(1)).toList();
        assertTrue(ids.size() == 2 && ids.stream().distinct().count() == 2, "Each drawing has its own docPr ID.");
    }

    @Test
    void docxCleansAltText() {
        String body = docxParts(document(new ImageBlock(createPng(4, 4), ImageMediaType.PNG).withAltText("Logo\u0001"))).body();
        assertTrue(body.contains("descr=\"Logo�\""), "Alternative text is sanitized.");
    }

    @Test
    void docxKeepsParagraphAlignmentInLeftCells() {
        Paragraph centered = t("middle").withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER));
        assertTrue(docxParts(document(new TableBlock(List.of(new TableRow(new TableCell(centered)))))).body().contains("<w:jc w:val=\"center\" />"), "Paragraph alignment is preserved.");
    }

    @Test
    void docxEndsCellsWithParagraph() {
        TableBlock inner = new TableBlock(List.of(new TableRow(new TableCell("inner"))));
        TableBlock outer = new TableBlock(List.of(new TableRow(new TableCell(inner))));
        assertTrue(docxParts(Lists.document(outer)).body().contains("</w:tbl><w:p /></w:tc>"), "Cell ends with a paragraph.");
    }

    @Test
    void docxEndsCellWithParagraphAfterListTable() {
        TableBlock inner = new TableBlock(List.of(new TableRow(new TableCell("inner"))));
        var list = Lists.list(ListKind.BULLET, List.of(new ListItem(List.<Block>of(t("Point"), inner))));
        TableBlock outer = new TableBlock(List.of(new TableRow(new TableCell(list))));
        assertTrue(docxParts(Lists.document(outer)).body().contains("</w:tbl><w:p /></w:tc>"), "Cell ends after a list with a table with a paragraph.");
    }

    @Test
    void docxWritesParagraphInEmptyHeader() {
        Section section = new Section(t("Text")).withHeader(new HeaderFooter(List.of()));
        assertTrue(Packages.readText(Packages.write(document(section), DocumentFormat.DOCX), "word/header1.xml").contains("<w:p />"), "Header contains a paragraph.");
    }

    @Test
    void docxWritesStructuredBlocksInHeader() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("Cell"))));
        var list = Lists.list(ListKind.NUMBER, List.of(new ListItem(t("Point"))));
        Section section = new Section(t("Text")).withHeader(new HeaderFooter(List.<Block>of(new Heading(HeadingLevel.LEVEL2, new TextRun("Title")), list, table)));
        Header header = docxHeader(Lists.fix(document(section)), DocxWriteOptions.DEFAULT);
        assertTrue(header.xml().contains("w:val=\"Heading2\""), "Heading in the header.");
        assertTrue(header.xml().contains("Point") && header.xml().contains("<w:numPr>"), "List in the header.");
        assertTrue(header.xml().contains("<w:tbl>"), "Table in the header.");
        assertTrue(header.xml().endsWith("</w:tbl><w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\" /></w:pPr></w:p></w:hdr>"),
                "Header ends with a paragraph without height.");
        assertFalse(header.result().hasWarnings(), messages(header.result()));
    }

    @Test
    void docxWritesImagesInHeaderWithOwnRelationships() {
        // The same image in the body and the header, a second only in the footer.
        ImageBlock shared = new ImageBlock(createPng(4, 4), ImageMediaType.PNG).withAltText("Logo");
        ImageBlock footerOnly = new ImageBlock(createPng(8, 4), ImageMediaType.PNG);
        Section section = new Section(shared).withHeader(new HeaderFooter(List.<Block>of(t("Header"), shared))).withFooter(new HeaderFooter(footerOnly));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(document(section), DocumentFormat.DOCX, buffer);
        byte[] docx = buffer.toByteArray();
        String header = Packages.readText(docx, "word/header1.xml");
        String footer = Packages.readText(docx, "word/footer1.xml");
        String body = Packages.readText(docx, "word/document.xml");
        String headerRels = Packages.readText(docx, "word/_rels/header1.xml.rels");
        String footerRels = Packages.readText(docx, "word/_rels/footer1.xml.rels");
        assertFalse(result.hasWarnings(), messages(result));
        assertTrue(header.contains("r:embed=\"rId1\"") && header.contains("descr=\"Logo\""), "Header references the image via its own relationship rId1.");
        assertTrue(headerRels.contains("Id=\"rId1\"") && headerRels.contains("Target=\"media/image1.png\""), "header1.xml.rels references the shared medium.");
        assertTrue(footer.contains("r:embed=\"rId1\"") && footerRels.contains("Target=\"media/image2.png\""), "Footer has its own relationship to its medium.");
        assertFalse(Packages.readText(docx, "word/_rels/document.xml.rels").contains("media/image2.png"), "document.xml.rels contains only body images.");
        assertEquals(2, Packages.names(docx).stream().filter(name -> name.startsWith("word/media/")).count(), "Each image lies exactly once under word/media.");
        List<String> ids = Pattern.compile("<wp:docPr id=\"([0-9]+)\"").matcher(body + header + footer).results().map(match -> match.group(1)).toList();
        assertTrue(ids.size() == 3 && ids.stream().distinct().count() == 3, "docPr IDs are unique across all parts.");
        List<String> errors = PackageValidators.docx(docx);
        assertTrue(errors.isEmpty(), String.join("; ", errors));
    }

    @Test
    void docxDoesNotInheritHeaderIntoLaterSection() {
        Section first = new Section(t("one")).withHeader(new HeaderFooter(t("Header 1"))).withFooter(new HeaderFooter(t("Footer 1")));
        byte[] docx = Packages.write(Lists.fix(document(first, new Section(t("two")))), DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        // Word inherits headers and footers to sections without their own reference.
        assertEquals(2, count(body, "<w:headerReference "), "Both sections reference a header.");
        assertEquals(2, count(body, "<w:footerReference "), "Both sections reference a footer.");
        assertFalse(Packages.readText(docx, "word/header2.xml").contains("Header 1"), "Second header is empty.");
        assertFalse(Packages.readText(docx, "word/footer2.xml").contains("Footer 1"), "Second footer is empty.");
    }

    @Test
    void docxReportsPageBreaksInHeader() {
        PortableDocument document = document(new Section(t("Text")).withHeader(new HeaderFooter(List.<Block>of(t("Header"), new PageBreak()))));
        Header header = docxHeader(document, DocxWriteOptions.DEFAULT);
        assertFalse(header.xml().contains("w:br"), "No page break in the header.");
        assertEquals(1, header.result().warnings().size(), "Page break is reported.");
        assertThrows(UnsupportedFeatureException.class, () -> docxHeader(document, new DocxWriteOptions().withUnsupportedContent(UnsupportedContentBehavior.FAIL)));
    }

    @Test
    void docxDeclaresCurrentCompatibilityMode() {
        // Without settings.xml Word opened every file in compatibility mode (finding from Word for Mac).
        byte[] docx = Packages.write(PortableDocument.create().paragraph("x").build(), DocumentFormat.DOCX);
        assertTrue(Packages.readText(docx, "word/settings.xml").contains(
                "<w:compatSetting w:name=\"compatibilityMode\" w:uri=\"http://schemas.microsoft.com/office/word\" w:val=\"15\" />"), "settings.xml sets compatibility level 15.");
        assertTrue(Packages.readText(docx, "word/_rels/document.xml.rels").contains("Target=\"settings.xml\""), "document.xml references settings.xml.");
        assertTrue(Packages.readText(docx, "[Content_Types].xml").contains("PartName=\"/word/settings.xml\""), "Content type for settings.xml.");
        assertTrue(PackageValidators.docx(docx).isEmpty());
    }

    @Test
    void resolvesGenericFontFamilies() {
        // Otherwise Word and Pages search for a font literally named "sans-serif".
        PortableDocument document = PortableDocument.create().paragraph(p -> p.span("a", false, false, false, null, null, "sans-serif")
                .span("b", false, false, false, null, null, "Serif").span("c", false, false, false, null, null, "monospace")
                .span("d", false, false, false, null, null, "Georgia")).build();
        String body = docxParts(document).body();
        for (String name : List.of("Arial", "Times New Roman", "Courier New", "Georgia")) {
            assertTrue(body.contains("<w:rFonts w:ascii=\"" + name + "\""), "DOCX: " + name);
        }
        assertFalse(Pattern.compile("w:ascii=\"(sans-serif|Serif|monospace)\"").matcher(body).find(), "DOCX: no generic names.");

        String content = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("<style:font-face style:name=\"Arial\" svg:font-family=\"Arial\" style:font-family-generic=\"swiss\""), "ODT: sans-serif as Arial with category swiss.");
        assertTrue(content.contains("style:name=\"Times New Roman\" svg:font-family=\"'Times New Roman'\" style:font-family-generic=\"roman\""), "ODT: serif as Times New Roman.");
        assertTrue(content.contains("style:font-family-generic=\"modern\""), "ODT: monospace with category modern.");
        assertTrue(Pattern.compile("<style:font-face style:name=\"Georgia\" svg:font-family=\"Georgia\"[^>]*/>").matcher(content).find()
                && !Pattern.compile("style:name=\"Georgia\"[^>]*font-family-generic").matcher(content).find(), "ODT: concrete names unchanged and without a category.");
        assertTrue(content.contains("style:font-name=\"Arial\""), "ODT: text style references Arial.");
        assertFalse(content.contains("sans-serif"), "ODT: no generic name any more.");
    }

    // --- ODT ------------------------------------------------------------------------------------------------------

    @Test
    void odtHeadingsKeepWithNext() {
        String styles = Packages.readText(Packages.write(PortableDocument.create().heading("Title").build(), DocumentFormat.ODT), "styles.xml");
        assertEquals(6, count(styles, "fo:keep-with-next=\"always\""), "ODT: all six heading styles keep with the following paragraph.");
    }

    @Test
    void odtWritesHeaderAndFooter() {
        ImageBlock logo = new ImageBlock(createPng(4, 4), ImageMediaType.PNG);
        Section section = new Section(new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField())))
                .withHeader(new HeaderFooter(List.<Block>of(new Paragraph(List.<Inline>of(new TextRun("Header ").withBold(true), new PageNumberField())),
                        Lists.list(ListKind.BULLET, List.of(new ListItem(t("Point")))), new TableBlock(List.of(new TableRow(new TableCell("Cell")))), logo)))
                .withFooter(new HeaderFooter(t("Footer")));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(Lists.fix(document(section)), DocumentFormat.ODT, buffer);
        byte[] odt = buffer.toByteArray();
        String styles = Packages.readText(odt, "styles.xml");
        assertFalse(result.hasWarnings(), messages(result));
        Matcher headerMatch = Pattern.compile("<style:header>(.*?)</style:header>", Pattern.DOTALL).matcher(styles);
        assertTrue(headerMatch.find());
        String header = headerMatch.group(1);
        assertTrue(header.contains("<text:page-number text:select-page=\"current\">"), "Page number in the header.");
        assertTrue(header.contains("<text:list ") && header.contains("<table:table "), "List and table in the header.");
        assertTrue(header.contains("xlink:href=\"Pictures/image1.png\""), "Image in the header.");
        assertTrue(Pattern.compile("<text:span text:style-name=\"MT1\">Header").matcher(header).find(), "Text formatting via its own style MT1.");
        assertTrue(styles.contains("<style:style style:name=\"MT1\" style:family=\"text\""), "MT1 is defined in styles.xml.");
        assertTrue(styles.contains("<style:footer>") && styles.contains(">Footer</text:p>"), "Footer written.");
        assertTrue(Packages.readText(odt, "content.xml").contains("<text:page-number "), "Page number in the body.");
        assertTrue(PackageValidators.odt(odt).isEmpty(), String.join("; ", PackageValidators.odt(odt)));
    }

    private static String pt(double value) {
        return new java.text.DecimalFormat("0.##", java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT)).format(value) + "pt";
    }

    @Test
    void odtPlacesBandsLikeDocx() {
        // Header and footer lie in the page margin, at HeaderFooterDistance from the sheet edge.
        Section section = new Section(t("Text")).withHeader(new HeaderFooter(t("Header"))).withFooter(new HeaderFooter(t("Footer")));
        String styles = Packages.readText(Packages.write(document(section), DocumentFormat.ODT), "styles.xml");
        double distance = Typography.HEADER_FOOTER_DISTANCE.points();
        double margin = PageMargins.NORMAL.top().points();
        assertTrue(styles.contains("fo:margin-top=\"" + pt(distance) + "\" fo:margin-bottom=\"" + pt(distance) + "\""), "Page margin reduced to the header/footer spacing.");
        assertTrue(styles.contains("<style:header-style><style:header-footer-properties fo:min-height=\"" + pt(margin - distance)
                + "\" fo:margin-bottom=\"0pt\" style:dynamic-spacing=\"false\""), "Header fills the remaining page margin.");
        assertTrue(styles.contains("<style:footer-style><style:header-footer-properties fo:min-height=\"" + pt(lineHeight()) + "\" fo:margin-top=\""
                + pt(margin - distance - lineHeight()) + "\" style:dynamic-spacing=\"false\""), "Footer: one line plus fixed spacing.");
    }

    @Test
    void odtAttachesBreaksToFollowingBlock() {
        Paragraph shared = t("double");
        Section first = new Section(List.<Block>of(t("start"), new PageBreak(), new Heading(HeadingLevel.LEVEL2, new TextRun("title")),
                new PageBreak(), new TableBlock(List.of(new TableRow(new TableCell("cell")))),
                new PageBreak(), Lists.list(ListKind.BULLET, List.of(new ListItem(t("point")))),
                new PageBreak(), new ImageBlock(createPng(4, 4), ImageMediaType.PNG),
                new PageBreak(), shared, shared,
                new PageBreak(), new PageBreak(), t("after double"),
                new PageBreak()));
        byte[] odt = Packages.write(Lists.fix(document(first, new Section(t("section")))), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        java.util.function.BiPredicate<String, String> breaksBefore = (styleName, masterPage) -> Pattern.compile("style:name=\"" + styleName
                + "\" style:family=\"(paragraph|table)\"" + (masterPage == null ? "" : " style:master-page-name=\"" + masterPage + "\"")
                + "[^>]*><style:(paragraph|table)-properties[^>]*fo:break-before=\"page\"").matcher(content).find();
        java.util.function.Function<String, String> styleOf = pattern -> {
            Matcher matcher = Pattern.compile(pattern).matcher(content);
            assertTrue(matcher.find(), "Element found: " + pattern);
            return matcher.group(1);
        };
        assertTrue(breaksBefore.test(styleOf.apply("<text:h text:outline-level=\"2\" text:style-name=\"(P[0-9]+)\">title"), null), "Heading carries the break.");
        assertTrue(Pattern.compile("style:name=\"P[0-9]+\" style:family=\"paragraph\" style:parent-style-name=\"Heading2\"").matcher(content).find(),
                "The heading's break style inherits the heading style.");
        assertTrue(breaksBefore.test(styleOf.apply("<table:table table:name=\"Table1\" table:style-name=\"(TB1)\""), null), "Table carries the break.");
        assertTrue(breaksBefore.test(styleOf.apply("<text:list-item><text:p text:style-name=\"(P[0-9]+)\">point"), null), "First list paragraph carries the break.");
        assertTrue(breaksBefore.test(styleOf.apply("<text:p text:style-name=\"(P[0-9]+)\"><draw:frame"), null), "Image paragraph carries the break.");
        assertTrue(breaksBefore.test(styleOf.apply("<text:p text:style-name=\"(P[0-9]+)\">after<text:s />double"), null), "Paragraph after a double break carries the second.");
        assertTrue(breaksBefore.test(styleOf.apply("<text:p text:style-name=\"(P[0-9]+)\">section"), "Standard2"), "Section break at the first paragraph.");
        // Fallbacks: instance used multiple times, double break, break before the section end.
        assertEquals(2, count(content, "<text:p>double</text:p>"), "A paragraph used multiple times stays without a break style.");
        assertEquals(3, count(content, "<text:p text:style-name=\"PageBreak\" />"), "Empty break paragraph only before the shared paragraph, at the double break and at the end.");
        assertFalse(content.contains("text:style-name=\"SectBreak2\""), "No empty section break.");
        assertTrue(PackageValidators.odt(odt).isEmpty(), String.join("; ", PackageValidators.odt(odt)));
    }

    @Test
    void odtDeclaresFontFaces() {
        byte[] odt = Packages.write(PortableDocument.create().paragraph(p -> p.span("x", false, false, false, null, null, "Times New Roman")).build(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("<style:font-face style:name=\"Times New Roman\" svg:font-family=\"'Times New Roman'\""), "content.xml declares the font.");
        assertTrue(content.indexOf("office:font-face-decls") < content.indexOf("office:automatic-styles"), "font-face-decls precede the automatic styles.");
        assertTrue(Packages.readText(odt, "styles.xml").contains("<style:font-face style:name=\"" + DocumentDefaults.DEFAULT.fontFamily() + "\""), "styles.xml declares the default font.");
    }

    @Test
    void odtAppliesCellAlignment() {
        String content = Packages.readText(Packages.write(document(new TableBlock(List.of(new TableRow(new TableCell("R").withAlignment(TextAlignment.RIGHT))))),
                DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("fo:text-align=\"end\""), "Right-aligned paragraph style present.");
        assertTrue(Pattern.compile("<table:table-cell[^>]*><text:p text:style-name=\"P1\">R</text:p>").matcher(content).find(), "Cell uses the style.");
    }

    // --- facade ---------------------------------------------------------------------------------------------------

    @Test
    void facadeDeletesPartialFileOnFailure(@TempDir Path directory) {
        Path path = directory.resolve("broken.docx");
        PortableDocument document = PortableDocument.create().paragraph("A\u0001B").build();
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(document, path, new DocxWriteOptions().withInvalidXmlCharacters(InvalidXmlCharacterBehavior.FAIL)));
        assertFalse(Files.exists(path), "No half-written file is left behind.");
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count(), "No temporary file is left behind either.");
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** A lone surrogate (from a damaged source) next to East Asian text threw in the spacing between scripts (writer fuzzing, 2026-12-07). */
    @Test
    void pdfSpacesEastAsianTextWithLoneSurrogates() {
        assertTrue(Packages.write(document(new Paragraph(List.of(new TextRun("日本\uDC00"), new TextRun("a\uD800"), new TextRun("\uDC00日"), new TextRun("\uD800")))), DocumentFormat.PDF).length > 0);
    }

    /** A label was shortened one character at a time, measuring the whole prefix each time (writer fuzzing, 2026-12-07). */
    @Test
    void pdfShortensLongChartLabelsQuickly() {
        com.maganati.reglet.Chart chart = new com.maganati.reglet.Chart(com.maganati.reglet.ChartKind.COLUMN,
                List.of(new com.maganati.reglet.ChartSeries("S", List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0))), java.util.Collections.nCopies(10, "W".repeat(20_000)));
        String content = org.junit.jupiter.api.Assertions.assertTimeout(java.time.Duration.ofSeconds(2), () -> pdfContent(document(chart)));
        // The ellipsis is WinAnsi 0x85, written as the PDF octal escape \205.
        assertTrue(java.util.regex.Pattern.compile("\\(W+\\\\205\\) Tj").matcher(content).find(), "the label is shortened with an ellipsis");
    }

    /** Numbers in content streams are written by hand as the format "0.###" writes them. */
    @Test
    void pdfWritesNumbersAsTheFormatDoes() {
        java.util.Random random = new java.util.Random(41);
        List<Double> values = new java.util.ArrayList<>(List.of(0.0, -0.0, 0.0005, -0.0005, 0.0015, 1.0005, 2.675, 999.9995, -999.9995, 0.12349999999999999, 1e-9, 841.89, 595.276, 123456789.123, 1e20));
        for (int index = 0; index < 100_000; index++) {
            int thousandths = random.nextInt(-2_000_000, 2_000_000);
            values.add(switch (index % 4) {
                case 0 -> (random.nextDouble() - 0.5) * 2000;
                case 1 -> thousandths / 1000.0;
                case 2 -> (thousandths + 0.5) / 1000.0;
                default -> thousandths / 1000.0 + (random.nextDouble() - 0.5) * 1e-9;
            });
        }
        for (double value : values) {
            String format = com.maganati.reglet.internal.NetFormat.fixed(value, 3);
            assertEquals(format.equals("-0") ? "0" : format, Internals.call("com.maganati.reglet.pdf.PdfContentWriter", "number", value), Double.toString(value));
        }
    }
}
