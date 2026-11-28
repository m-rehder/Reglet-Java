package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.LineSpacingRule;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XmlException;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** Port of ReaderChecks (O01 to O04): the DOCX, ODT and PDF readers, their limits and odd values. */
class ReaderTest {
    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(List.of(blocks))));
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) {
        try {
            return DocumentReader.read(new ByteArrayInputStream(bytes), format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static PortableDocument roundTrip(PortableDocument document, DocumentFormat format) {
        return Packages.read(Packages.write(document, format), format);
    }

    private static byte[] patch(byte[] pkg, String part, UnaryOperator<String> edit) {
        return Packages.replacePart(pkg, part, edit.apply(Packages.readText(pkg, part)));
    }

    private static Paragraph firstParagraph(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).findFirst().orElseThrow();
    }

    private static boolean hasRun(Paragraph paragraph, String text) {
        return paragraph.inlines().stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals(text));
    }

    private static boolean bandHas(HeaderFooter band, String text) {
        return band != null && band.blocks().stream().anyMatch(block -> block instanceof Paragraph paragraph && hasRun(paragraph, text));
    }

    private static PortableDocument metadataDocument(String language, ZoneOffset offset) {
        return PortableDocument.create().metadata("Title", "Author", "Subject", List.of("one", "two"), language, OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, offset))
                .paragraph("x").build();
    }

    // --- limits and odd values ----------------------------------------------------------------------------------

    private static byte[] deepPackage(DocumentFormat format, String part, String before, String open, String close) {
        byte[] pkg = Packages.write(document(t("x")), format);
        return patch(pkg, part, xml -> {
            int at = xml.indexOf(before);
            return xml.substring(0, at) + open.repeat(20_000) + close.repeat(20_000) + xml.substring(at);
        });
    }

    @Test
    void rejectsDeepXmlQuickly() {
        byte[] docx = deepPackage(DocumentFormat.DOCX, "word/document.xml", "</w:body>", "<w:tbl><w:tr><w:tc>", "<w:p/></w:tc></w:tr></w:tbl>");
        byte[] odt = deepPackage(DocumentFormat.ODT, "content.xml", "</office:text>", "<table:table><table:table-row><table:table-cell>",
                "<text:p/></table:table-cell></table:table-row></table:table>");
        for (Map.Entry<DocumentFormat, byte[]> test : Map.of(DocumentFormat.DOCX, docx, DocumentFormat.ODT, odt).entrySet()) {
            long start = System.nanoTime();
            assertThrows(DocumentValidationException.class, () -> read(test.getValue(), test.getKey()), test.getKey() + ": deep XML was accepted.");
            assertTrue(System.nanoTime() - start < 3_000_000_000L, test.getKey() + ": deep XML is rejected quickly.");
        }
        assertEquals("a", ReaderGuard.parseXml("<a><b/></a>").root().name().localName(), "ParseXml: normal XML is read.");
        int depth = ReaderGuard.MAX_XML_DEPTH;
        assertNotNull(ReaderGuard.parseXml("<a>".repeat(depth + 1) + "</a>".repeat(depth + 1)).root(), "ParseXml: the depth limit itself is allowed.");
        assertThrows(XmlException.class, () -> ReaderGuard.parseXml("<a>".repeat(depth + 2) + "</a>".repeat(depth + 2)), "ParseXml: too deep XML is rejected.");
    }

    private static byte[] oddValuesDocument(DocumentFormat format) {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withLineSpacing(LineSpacing.exactly(Length.fromPoints(14))).withTabStops(List.of(new TabStop(Length.fromPoints(50))))
                .withBorders(new ParagraphBorders().withTop(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), null)));
        return Packages.write(document(new Paragraph(new TextRun("KeepThisText")).withStyle(style),
                new TableBlock(List.of(new TableRow(new TableCell("x").withPadding(Length.fromPoints(3))))).withCellPadding(Length.fromPoints(2))), format);
    }

    @Test
    void toleratesSingleOddValues() {
        byte[] docx = oddValuesDocument(DocumentFormat.DOCX);
        for (String[] test : new String[][] {{"w:line", "0"}, {"w:line", "-1"}, {"w:sz", "0"}, {"w:sz", "-1"}, {"w:pos", "-1"}}) {
            byte[] edited = patch(docx, "word/document.xml", xml -> xml.replaceAll(test[0] + "=\"-?\\d+\"", test[0] + "=\"" + test[1] + "\""));
            assertTrue(hasRun(firstParagraph(read(edited, DocumentFormat.DOCX).document()), "KeepThisText"), "DOCX: " + test[0] + "=" + test[1] + " keeps the document.");
        }
        byte[] odt = oddValuesDocument(DocumentFormat.ODT);
        for (String[] test : new String[][] {{"fo:line-height", "0pt"}, {"fo:line-height", "0%"}, {"fo:line-height", "-1pt"}, {"style:position", "-1pt"}, {"fo:padding", "-1pt"}}) {
            byte[] edited = patch(odt, "content.xml", xml -> xml.replaceAll(test[0] + "=\"[^\"]*\"", test[0] + "=\"" + test[1] + "\""));
            assertTrue(hasRun(firstParagraph(read(edited, DocumentFormat.ODT).document()), "KeepThisText"), "ODT: " + test[0] + "=" + test[1] + " keeps the document.");
        }
    }

    @Test
    void readsBackTinyLineSpacing() {
        for (LineSpacing spacing : List.of(LineSpacing.multiple(0.00001), LineSpacing.exactly(Length.fromPoints(0.001)), LineSpacing.atLeast(Length.fromPoints(0.001)))) {
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
                Paragraph read = firstParagraph(roundTrip(document(t("x").withStyle(ParagraphStyle.DEFAULT.withLineSpacing(spacing))), format));
                assertNotNull(read.style().lineSpacing(), format + ": a tiny line spacing is kept.");
                assertEquals(spacing.rule(), read.style().lineSpacing().rule(), format + ": a tiny line spacing keeps its rule.");
            }
        }
    }

    @Test
    void readsOdtLineSpacingFromEveryAttribute() {
        byte[] odt = oddValuesDocument(DocumentFormat.ODT);
        record Case(String attribute, String value, LineSpacingRule rule) {}
        for (Case test : List.of(new Case("fo:line-height", "150%", LineSpacingRule.MULTIPLE), new Case("fo:line-height", "14pt", LineSpacingRule.EXACTLY),
                new Case("style:line-height-at-least", "14pt", LineSpacingRule.AT_LEAST), new Case("style:line-height", "150%", LineSpacingRule.MULTIPLE))) {
            byte[] edited = patch(odt, "content.xml", xml -> xml.replaceAll("fo:line-height=\"[^\"]*\"", test.attribute() + "=\"" + test.value() + "\""));
            LineSpacing spacing = firstParagraph(read(edited, DocumentFormat.ODT).document()).style().lineSpacing();
            assertEquals(test.rule(), spacing == null ? null : spacing.rule(), "ODT: " + test.attribute() + "=" + test.value());
        }
    }

    @Test
    void reportsUnusablePageMargins() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("x")).withMargins(new PageMargins(Length.fromPoints(100000)))));
        assertThrows(DocumentValidationException.class, () -> Packages.write(document, DocumentFormat.PDF), "Margins without a content area were accepted.");
    }

    /** O01/O02: the DOCX reader returns a model with warnings and keeps the stream open. */
    @Test
    void returnsReadResultAndKeepsStreamOpen() throws IOException {
        boolean[] closed = {false};
        ByteArrayInputStream tracking = new ByteArrayInputStream(Packages.write(PortableDocument.create().paragraph("Text").build(), DocumentFormat.DOCX)) {
            @Override
            public void close() throws IOException {
                closed[0] = true;
                super.close();
            }
        };
        ReadResult result = new DocxDocumentReader().read(tracking);
        assertFalse(result.document().sections().isEmpty(), "At least one section.");
        assertFalse(closed[0], "Reader does not close the foreign stream.");
    }

    // --- DOCX -----------------------------------------------------------------------------------------------------

    /** O02: metadata (title, author, language, keywords, timestamp) is read. */
    @Test
    void readsDocxMetadata() {
        DocumentMetadata metadata = roundTrip(metadataDocument("de-DE", ZoneOffset.ofHours(2)), DocumentFormat.DOCX).metadata();
        assertEquals("Title", metadata.title());
        assertEquals("Author", metadata.author());
        assertEquals("Subject", metadata.subject());
        assertEquals("de-DE", metadata.language());
        assertEquals(List.of("one", "two"), metadata.keywords());
        assertTrue(metadata.created() != null && metadata.created().isEqual(OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.ofHours(2))), "Timestamp read (same instant).");
    }

    /** O02: formatted paragraph, page break and paragraph are read. */
    @Test
    void readsDocxBlocks() {
        PortableDocument document = PortableDocument.create().metadata("B", null)
                .paragraph(p -> p.text("Normal ").bold("bold").text(" ").span("italic", false, true, false, null, Length.fromPoints(14), null)).pageBreak().paragraph("End").build();
        List<Block> blocks = roundTrip(document, DocumentFormat.DOCX).sections().get(0).blocks();
        assertEquals(3, blocks.size(), "Three blocks (paragraph, page break, paragraph).");
        assertTrue(blocks.get(1) instanceof PageBreak, "A standalone page break becomes PageBreak.");
        List<Inline> inlines = ((Paragraph) blocks.get(0)).inlines();
        assertEquals(4, inlines.size(), "Four runs.");
        assertTrue(inlines.get(0) instanceof TextRun run && run.text().equals("Normal "), "First run with a space.");
        assertTrue(inlines.get(1) instanceof TextRun run && run.text().equals("bold") && Boolean.TRUE.equals(run.bold()), "Bold run.");
        assertTrue(inlines.get(3) instanceof TextRun run && run.text().equals("italic") && Boolean.TRUE.equals(run.italic()), "Italic run.");
        assertTrue(inlines.get(3) instanceof TextRun run && run.fontSize() != null && run.fontSize().points() == 14, "Font size read.");
    }

    /** O02: bullet lists, numbered lists and tables are read into the model. */
    @Test
    void readsDocxListsAndTables() {
        PortableDocument document = PortableDocument.create().bulletList("one", "two").numberedList("first", "second")
                .table(t -> t.header("A", "B").row("1", "2").columnWidths(Length.fromCentimeters(3), Length.fromCentimeters(5))).build();
        PortableDocument read = roundTrip(document, DocumentFormat.DOCX);
        List<Block> blocks = read.sections().get(0).blocks();
        assertEquals(3, blocks.size(), "List, numbered list, table.");
        assertTrue(blocks.get(0) instanceof ListBlock bullet && Lists.level(read, bullet).kind() == ListKind.BULLET && bullet.items().size() == 2, "Bullet list read.");
        assertTrue(blocks.get(1) instanceof ListBlock numbered && Lists.level(read, numbered).kind() == ListKind.NUMBER && numbered.items().size() == 2, "Numbering read.");
        TableBlock table = (TableBlock) blocks.get(2);
        assertEquals(2, table.rows().size(), "Table read (rows).");
        assertTrue(table.rows().get(0).isHeader(), "Header row marked.");
        assertTrue(table.rows().get(0).cells().get(0).blocks().get(0) instanceof Paragraph p && p.inlines().size() == 1
                && p.inlines().get(0) instanceof TextRun run && run.text().equals("A"), "Table cell A read.");
    }

    /** O02: a page number field in the body is read as PageNumberField. */
    @Test
    void readsDocxPageBreakAndField() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(t("Page ")),
                new Section(new Paragraph(List.<Inline>of(new TextRun("Sheet "), new PageNumberField())))));
        PortableDocument read = roundTrip(document, DocumentFormat.DOCX);
        assertEquals(2, read.sections().size(), "Two sections after a section break.");
        Paragraph second = (Paragraph) read.sections().get(1).blocks().get(0);
        assertEquals(2, second.inlines().size(), "Second section begins with a paragraph.");
        assertTrue(second.inlines().get(1) instanceof PageNumberField, "Page number field read.");
    }

    /** O02: paragraph spacing, alignment and indents are read from twips. */
    @Test
    void readsDocxParagraphSpacingAndIndents() {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.text("Paragraph").alignment(TextAlignment.JUSTIFY).spaceBefore(Length.fromPoints(12))
                .spaceAfter(Length.fromPoints(8)).leftIndent(Length.fromPoints(24)).rightIndent(Length.fromPoints(6))).build();
        ParagraphStyle style = ((Paragraph) roundTrip(document, DocumentFormat.DOCX).sections().get(0).blocks().get(0)).style();
        assertEquals(12, style.spaceBefore().points(), "Space before read (twips to points).");
        assertEquals(8, style.spaceAfter().points());
        assertEquals(24, style.leftIndent().points());
        assertEquals(6, style.rightIndent().points());
        assertEquals(TextAlignment.JUSTIFY, style.alignment());
    }

    @Test
    void readsDocxHeaderVariants() {
        Section section = new Section(t("body")).withFirstHeader(new HeaderFooter(t("first"))).withEvenFooter(new HeaderFooter(t("even")));
        Section read = roundTrip(new PortableDocument(new DocumentMetadata(), List.of(section)), DocumentFormat.DOCX).sections().get(0);
        assertTrue(bandHas(read.firstHeader(), "first"), "DOCX: the first-page header is read back.");
        assertTrue(bandHas(read.evenFooter(), "even"), "DOCX: the even-page footer is read back.");
    }

    private static void readsImage(DocumentFormat format, byte[] bytes) {
        PortableDocument read = roundTrip(document(new ImageBlock(bytes, ImageMediaType.PNG).withWidth(Length.fromPoints(50)).withHeight(Length.fromPoints(40))), format);
        ImageBlock image = read.sections().stream().flatMap(section -> section.blocks().stream()).filter(ImageBlock.class::isInstance).map(ImageBlock.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError(format + ": the image is read back."));
        assertEquals(ImageMediaType.PNG, image.mediaType(), format + ": image media type.");
        assertArrayEquals(bytes, image.data(), format + ": image bytes.");
    }

    @Test
    void readsDocxImage() {
        readsImage(DocumentFormat.DOCX, TestImages.rgbPng(2, 2, 0, 0, 255));
    }

    // --- ODT ------------------------------------------------------------------------------------------------------

    /** O03: metadata (title, author, language, timestamp) is read from ODT. */
    @Test
    void readsOdtMetadata() {
        DocumentMetadata metadata = roundTrip(metadataDocument("de-DE", ZoneOffset.ofHours(2)), DocumentFormat.ODT).metadata();
        assertEquals("Title", metadata.title());
        assertEquals("Author", metadata.author());
        assertEquals("Subject", metadata.subject());
        assertEquals("de-DE", metadata.language());
        assertEquals(List.of("one", "two"), metadata.keywords());
        assertTrue(metadata.created() != null && metadata.created().isEqual(OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.ofHours(2))), "ODT: timestamp read (same instant).");
    }

    /** O03: heading, formatted paragraph, lists and table are read from ODT. */
    @Test
    void readsOdtBlocksAndListsAndTables() {
        PortableDocument document = PortableDocument.create().heading("Heading", 1).paragraph(p -> p.text("Normal ").bold("bold").text(" ")
                .span("italic", false, true, false, null, null, null)).bulletList("one", "two").numberedList("first", "second").table(t -> t.header("A", "B").row("1", "2")).build();
        PortableDocument read = roundTrip(document, DocumentFormat.ODT);
        List<Block> blocks = read.sections().get(0).blocks();
        assertTrue(blocks.get(0) instanceof Heading heading && heading.level() == HeadingLevel.LEVEL1, "ODT: heading read.");
        assertTrue(blocks.get(1) instanceof Paragraph paragraph && paragraph.inlines().size() >= 3, "ODT: paragraph with runs.");
        assertTrue(blocks.get(2) instanceof ListBlock bullet && Lists.level(read, bullet).kind() == ListKind.BULLET && bullet.items().size() == 2, "ODT: bullet list.");
        assertTrue(blocks.get(3) instanceof ListBlock numbered && Lists.level(read, numbered).kind() == ListKind.NUMBER && numbered.items().size() == 2, "ODT: numbering.");
        assertTrue(blocks.get(4) instanceof TableBlock table && table.rows().size() == 2 && table.rows().get(0).isHeader(), "ODT: table with a header row.");
        List<Inline> inlines = ((Paragraph) blocks.get(1)).inlines();
        assertTrue(inlines.stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals("bold") && Boolean.TRUE.equals(run.bold())), "ODT: bold run.");
        assertTrue(inlines.stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals("italic") && Boolean.TRUE.equals(run.italic())), "ODT: italic run.");
    }

    @Test
    void readsOdtParagraphFormatting() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withAlignment(TextAlignment.CENTER).withSpaceBefore(Length.fromPoints(6)).withSpaceAfter(Length.fromPoints(3))
                .withLeftIndent(Length.fromPoints(12));
        ParagraphStyle read = ((Paragraph) roundTrip(document(t("x").withStyle(style)), DocumentFormat.ODT).sections().get(0).blocks().get(0)).style();
        assertEquals(TextAlignment.CENTER, read.alignment(), "AC01: alignment.");
        assertEquals(12, read.leftIndent().points(), 0.01, "AC01: left indent.");
        assertEquals(6, read.spaceBefore().points(), 0.01, "AC01: space before.");
        assertEquals(3, read.spaceAfter().points(), 0.01, "AC01: space after.");
    }

    @Test
    void readsOdtImage() {
        readsImage(DocumentFormat.ODT, TestImages.rgbPng(2, 2, 255, 0, 0));
    }

    @Test
    void readsOdtHeaderFooter() {
        Section section = new Section(t("body")).withHeader(new HeaderFooter(t("head"))).withFooter(new HeaderFooter(t("foot")));
        Section read = roundTrip(new PortableDocument(new DocumentMetadata(), List.of(section)), DocumentFormat.ODT).sections().get(0);
        assertTrue(bandHas(read.header(), "head"), "ODT: the header is read back.");
        assertTrue(bandHas(read.footer(), "foot"), "ODT: the footer is read back.");
    }

    /** O03: spaces within formatted runs are preserved when reading. */
    @Test
    void readsOdtFormattedRunWithSpaces() {
        PortableDocument document = PortableDocument.create().paragraph(p -> p.bold("hello world").span("bold italic", true, true, false, null, null, null)).build();
        List<Inline> inlines = ((Paragraph) roundTrip(document, DocumentFormat.ODT).sections().get(0).blocks().get(0)).inlines();
        assertTrue(inlines.stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals("hello world") && Boolean.TRUE.equals(run.bold())),
                "ODT: spaces in the bold run are preserved.");
        assertTrue(inlines.stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals("bold italic") && Boolean.TRUE.equals(run.bold())
                && Boolean.TRUE.equals(run.italic())), "ODT: spaces in combined formatting are preserved.");
    }

    /** O03: several sections keep their respective page size. */
    @Test
    void readsOdtSectionPageLayouts() {
        List<Section> sections = roundTrip(new PortableDocument(new DocumentMetadata(), List.of(new Section(t("A")).withPageSize(PageSize.A4),
                new Section(t("B")).withPageSize(PageSize.LETTER))), DocumentFormat.ODT).sections();
        assertEquals(2, sections.size(), "ODT: two sections read.");
        assertEquals(PageSize.A4.width().points(), sections.get(0).pageSize().width().points(), 0.01, "ODT: first section A4.");
        assertEquals(PageSize.LETTER.width().points(), sections.get(1).pageSize().width().points(), 0.01, "ODT: second section Letter.");
    }

    /** O03: foreign ODTs can inherit the master page of a section via style:parent-style-name, through content.xml and styles.xml. */
    @Test
    void readsOdtSectionMasterPageViaParentStyle() throws IOException {
        String content = """
                <?xml version="1.0" encoding="UTF-8"?>
                <office:document-content
                    xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                    xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                    office:version="1.3">
                  <office:automatic-styles>
                    <style:style style:name="Break1" style:family="paragraph" style:master-page-name="Standard"/>
                    <style:style style:name="Break2" style:family="paragraph" style:parent-style-name="BaseBreak"/>
                  </office:automatic-styles>
                  <office:body>
                    <office:text>
                      <text:section text:name="S1" text:style-name="Sect1"><text:p text:style-name="Break1">A</text:p></text:section>
                      <text:section text:name="S2" text:style-name="Sect2"><text:p text:style-name="Break2">B</text:p></text:section>
                    </office:text>
                  </office:body>
                </office:document-content>
                """;
        String styles = """
                <?xml version="1.0" encoding="UTF-8"?>
                <office:document-styles
                    xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
                    xmlns:style="urn:oasis:names:tc:opendocument:xmlns:style:1.0"
                    xmlns:fo="urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0"
                    office:version="1.3">
                  <office:styles>
                    <style:style style:name="BaseBreak" style:family="paragraph" style:master-page-name="Standard2"/>
                  </office:styles>
                  <office:automatic-styles>
                    <style:page-layout style:name="pm1">
                      <style:page-layout-properties fo:page-width="595.28pt" fo:page-height="841.89pt" fo:margin-top="72pt" fo:margin-right="72pt" fo:margin-bottom="72pt" fo:margin-left="72pt"/>
                    </style:page-layout>
                    <style:page-layout style:name="pm2">
                      <style:page-layout-properties fo:page-width="612pt" fo:page-height="792pt" fo:margin-top="72pt" fo:margin-right="72pt" fo:margin-bottom="72pt" fo:margin-left="72pt"/>
                    </style:page-layout>
                  </office:automatic-styles>
                  <office:master-styles>
                    <style:master-page style:name="Standard" style:page-layout-name="pm1"/>
                    <style:master-page style:name="Standard2" style:page-layout-name="pm2"/>
                  </office:master-styles>
                </office:document-styles>
                """;
        byte[] odt = Packages.zip("mimetype", "application/vnd.oasis.opendocument.text", "content.xml", content, "styles.xml", styles);
        List<Section> sections = new OdtDocumentReader().read(new ByteArrayInputStream(odt)).document().sections();
        assertEquals(2, sections.size(), "ODT: two sections from a synthetic package.");
        assertEquals(595.28, sections.get(0).pageSize().width().points(), 0.1, "ODT: first section via a direct master reference.");
        assertEquals(612, sections.get(1).pageSize().width().points(), 0.1, "ODT: second section via a parent style chain.");
    }

    // --- PDF ------------------------------------------------------------------------------------------------------

    private static String allText(PortableDocument document) {
        StringBuilder builder = new StringBuilder();
        for (Section section : document.sections()) {
            appendBlocks(builder, section.blocks());
        }
        return builder.toString();
    }

    private static void appendBlocks(StringBuilder builder, List<Block> blocks) {
        for (Block block : blocks) {
            switch (block) {
                case Paragraph paragraph -> appendInlines(builder, paragraph.inlines());
                case Heading heading -> appendInlines(builder, heading.inlines());
                case ListBlock list -> list.items().forEach(item -> appendBlocks(builder, item.blocks()));
                case TableBlock table -> table.rows().forEach(row -> row.cells().forEach(cell -> appendBlocks(builder, cell.blocks())));
                default -> { }
            }
        }
    }

    private static void appendInlines(StringBuilder builder, List<Inline> inlines) {
        for (Inline inline : inlines) {
            builder.append(inline instanceof TextRun run ? run.text() : inline instanceof PageNumberField ? " " : "");
        }
    }

    private static byte[] pdf(PortableDocument document, PdfWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            new com.maganati.reglet.pdf.PdfDocumentWriter().write(document, buffer, options);
            return buffer.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** O04: PDF text (WinAnsi) and metadata are extracted. */
    @Test
    void readsPdfTextAndMetadata() {
        PortableDocument source = PortableDocument.create().metadata("Title", "Author", "Subject", List.of("one", "two"), null,
                OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.UTC)).heading("Heading", 1).paragraph(p -> p.text("Hello ").bold("World")).build();
        PortableDocument document = source.withMetadata(source.metadata().withCustomProperties(Map.of("Department", "Engineering", "Review", "OK")));
        PortableDocument read = read(Packages.write(document, DocumentFormat.PDF), DocumentFormat.PDF).document();
        DocumentMetadata metadata = read.metadata();
        assertEquals("Title", metadata.title());
        assertEquals("Author", metadata.author());
        assertEquals("Subject", metadata.subject());
        assertEquals(List.of("one", "two"), metadata.keywords());
        assertTrue(metadata.created() != null && metadata.created().isEqual(OffsetDateTime.of(2026, 9, 24, 14, 30, 5, 0, ZoneOffset.UTC)), "PDF: timestamp read.");
        assertEquals("Engineering", metadata.customProperties().get("Department"));
        assertEquals("OK", metadata.customProperties().get("Review"));
        String text = allText(read);
        assertTrue(text.contains("Heading"), "PDF: Unicode text read.");
        assertTrue(text.contains("Hello World"), "PDF: formatted text read: " + text);
    }

    /** O04: Identity-H text is decoded via the ToUnicode CMap. */
    @Test
    void readsPdfEmbeddedFontViaToUnicode() throws IOException {
        byte[] font = SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 500, 800)), SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, 1)),
                SyntheticFont.table("maxp", SyntheticFont.maxp(5)), SyntheticFont.table("hmtx", SyntheticFont.hmtx(500, 0)),
                SyntheticFont.table("name", SyntheticFont.name("ReaderFont")), SyntheticFont.table("cmap", SyntheticFont.cmap4()));
        byte[] bytes = pdf(PortableDocument.create().paragraph(p -> p.span("AA", false, false, false, null, null, "Test")).build(),
                PdfWriteOptions.DEFAULT.withFonts(Map.of("Test", font)));
        assertTrue(allText(new PdfDocumentReader().read(new ByteArrayInputStream(bytes)).document()).contains("AA"), "PDF: Identity-H/ToUnicode text read.");
    }

    private static List<String> pageTexts(String text, byte[] font) throws IOException {
        byte[] bytes = pdf(PortableDocument.create().paragraph(p -> p.run(new TextRun(text).withFontFamily("Heb"))).build(), PdfWriteOptions.DEFAULT.withFonts(Map.of("Heb", font)));
        return new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(bytes));
    }

    @Test
    void readsPdfRightToLeftInLogicalOrder() throws IOException {
        int[] hmtx = new int[42];
        for (int index = 0; index < 42; index += 2) {
            hmtx[index] = 500;
        }
        int[][] mappings = {{0x0020, 16}, {0x002E, 17}, {0x0030, 6}, {0x0031, 7}, {0x0032, 8}, {0x0033, 9}, {0x0034, 10}, {0x0035, 11}, {0x0036, 12}, {0x0037, 13},
                {0x0038, 14}, {0x0039, 15}, {0x0041, 18}, {0x0042, 19}, {0x0043, 20}, {0x05D0, 3}, {0x05D1, 4}, {0x05D2, 5}};
        byte[] font = SyntheticFont.build(SyntheticFont.table("head", SyntheticFont.head(1000, 0, 0, 500, 800)), SyntheticFont.table("hhea", SyntheticFont.hhea(800, -200, 0, 21)),
                SyntheticFont.table("maxp", SyntheticFont.maxp(21)), SyntheticFont.table("hmtx", SyntheticFont.hmtx(hmtx)),
                SyntheticFont.table("name", SyntheticFont.name("HebrewFont")), SyntheticFont.table("cmap", SyntheticFont.cmap12(mappings)));

        List<String> texts = pageTexts("אבג", font);
        assertTrue(texts.size() == 1 && texts.get(0).contains("אבג"), "PDF: a right-to-left line is returned in logical order: " + texts);
        byte[] bytes = pdf(PortableDocument.create().paragraph(p -> p.run(new TextRun("אבג").withFontFamily("Heb"))).build(),
                PdfWriteOptions.DEFAULT.withFonts(Map.of("Heb", font)));
        assertTrue(allText(new PdfDocumentReader().read(new ByteArrayInputStream(bytes)).document()).contains("אבג"), "PDF: read returns the line in logical order.");
        List<String> numbers = pageTexts("אבג 12.3", font);
        assertTrue(numbers.size() == 1 && numbers.get(0).contains("אבג 12.3"), "PDF: numbers in a right-to-left line stay logical: " + numbers);
        List<String> mixed = pageTexts("אבג ABC", font);
        assertTrue(mixed.size() == 1 && mixed.get(0).contains("אבג ABC"), "PDF: mixed right-to-left and Latin text is written with ActualText: " + mixed);
    }

    /** Builds a PDF with a classic xref table from the given objects (number = index + 1). */
    private static byte[] rawPdf(String... objects) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        List<Integer> offsets = new ArrayList<>();
        for (int index = 0; index < objects.length; index++) {
            offsets.add(builder.length());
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

    private static String readRawPdf(String content) {
        byte[] pdf = rawPdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>", "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>",
                "<< /Length " + content.length() + " >>\nstream\n" + content + "\nendstream");
        return allText(read(pdf, DocumentFormat.PDF).document());
    }

    /** O04: marked content /ActualText replaces the glyphs in the extracted text. */
    @Test
    void readsPdfActualText() {
        String text = readRawPdf("/Span << /ActualText (logical) >> BDC BT /F1 12 Tf 72 700 Td (visual) Tj ET EMC");
        assertTrue(text.contains("logical") && !text.contains("visual"), "PDF: /ActualText replaces the glyph text: " + text);
    }

    /** O04: a hyphen at a line end joins the word instead of leaving "word- next". */
    @Test
    void joinsHyphenatedPdfLines() {
        String hyphenated = readRawPdf("BT /F1 12 Tf 72 700 Td (hyphen-) Tj ET BT /F1 12 Tf 72 686 Td (ation) Tj ET");
        assertTrue(hyphenated.contains("hyphenation"), "PDF: a hyphenated line break is joined: " + hyphenated);
        assertTrue(readRawPdf("BT /F1 12 Tf 72 700 Td (hello) Tj ET BT /F1 12 Tf 72 686 Td (world) Tj ET").contains("hello world"), "PDF: a normal line break keeps its space.");
        assertTrue(readRawPdf("BT /F1 12 Tf 72 686 Td (second) Tj ET BT /F1 12 Tf 72 700 Td (first) Tj ET").contains("first second"),
                "PDF: lines drawn out of order are reconstructed top to bottom.");
    }
}
