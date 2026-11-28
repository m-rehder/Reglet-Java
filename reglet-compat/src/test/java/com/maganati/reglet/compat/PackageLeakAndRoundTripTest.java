package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CommentEnd;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of PackageLeakChecks (ADR-0036), DocxRoundTripChecks and RoundedTableCornerChecks. */
class PackageLeakAndRoundTripTest {
    private static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==");

    // --- PackageLeakChecks ---------------------------------------------------------------------------------------

    private static PortableDocument secret() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Paragraph(List.of(new TextRun("public"), new Footnote(new Paragraph(new TextRun("SECRET-NOTE"))))),
                new Paragraph(List.of(new Comment(0, "Ann", "SECRET-COMMENT"), new TextRun("x"), new CommentEnd(0))),
                new Paragraph(new TextRun("SECRET-BODY")), new ImageBlock(PNG, ImageMediaType.PNG),
                new Chart(ChartKind.COLUMN, List.of(new ChartSeries("SECRET-SERIES", List.of(1.0))), List.of("c"))))
                .withHeader(new HeaderFooter(new Paragraph(new TextRun("SECRET-HEADER")))));
    }

    private static PortableDocument keepFirstWord(PortableDocument read) {
        return read.withSections(List.of(new Section(new Paragraph(new TextRun("public")))));
    }

    private static List<String> leaks(byte[] zip) {
        List<String> found = new ArrayList<>();
        for (Packages.Entry entry : Packages.entries(zip)) {
            if (new String(entry.data(), StandardCharsets.UTF_8).contains("SECRET")) {
                found.add(entry.name());
            }
        }
        return found;
    }

    private record Written(byte[] bytes, List<String> warnings) {}

    private static Written write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        return new Written(buffer.toByteArray(), result.warnings().stream().map(WriteWarning::message).toList());
    }

    @Test
    void removedContentLeavesThePackage() {
        // Every part the writer did not generate was copied: a removed header, note, image or chart stayed in the file.
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            PortableDocument read = Packages.read(Packages.write(secret(), format), format);
            byte[] written = Packages.write(keepFirstWord(read), format);
            List<String> names = Packages.names(written);
            assertEquals(List.of(), leaks(written), format + ": no removed text is left");
            assertTrue(names.stream().noneMatch(name -> name.contains("media/") || name.startsWith("Pictures/")), format + ": " + names);
            assertTrue(names.stream().noneMatch(name -> name.contains("chart") || name.startsWith("Object ")), format + ": " + names);
            assertEquals(List.of(), format == DocumentFormat.ODT ? PackageValidators.odt(written) : PackageValidators.docx(written));
        }
    }

    @Test
    void foreignSourceIsNotCopied() {
        PortableDocument read = Packages.read(Packages.write(secret(), DocumentFormat.ODT), DocumentFormat.ODT);
        byte[] docx = Packages.write(keepFirstWord(read), DocumentFormat.DOCX);
        List<String> names = Packages.names(docx);
        assertTrue(!names.contains("content.xml") && !names.contains("styles.xml") && !names.contains("META-INF/manifest.xml"), names.toString());
        assertEquals(List.of(), leaks(docx));
    }

    private static byte[] withMacrosAndSignature(byte[] odt) {
        byte[] bytes = Packages.addPart(odt, "Basic/Standard/Module1.xml", "<module>Sub Main\nEnd Sub</module>");
        bytes = Packages.addPart(bytes, "Scripts/python/run.py", "import os");
        return Packages.addPart(bytes, "META-INF/documentsignatures.xml", "<document-signatures xmlns=\"urn:oasis:names:tc:opendocument:xmlns:digitalsignature:1.0\"/>");
    }

    private static boolean dropped(List<String> names) {
        return names.stream().noneMatch(name -> name.startsWith("Basic/") || name.startsWith("Scripts/") || name.contains("signatures"));
    }

    @Test
    void odtMacrosAndSignatureAreDropped() throws IOException {
        byte[] source = withMacrosAndSignature(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("signed")))), DocumentFormat.ODT));
        PortableDocument read = Packages.read(source, DocumentFormat.ODT);
        List<Block> blocks = new ArrayList<>(read.sections().get(0).blocks());
        blocks.add(new Paragraph(new TextRun("added")));
        Written written = write(read.withSections(List.of(new Section(blocks))), DocumentFormat.ODT);
        assertTrue(dropped(Packages.names(written.bytes())), Packages.names(written.bytes()).toString());
        assertTrue(written.warnings().stream().anyMatch(warning -> warning.contains("macros")) && written.warnings().stream().anyMatch(warning -> warning.contains("signature")));
        assertEquals(List.of(), PackageValidators.odt(written.bytes()));
        assertArrayEquals(source, Packages.write(read, DocumentFormat.ODT), "an unchanged document is written back unchanged");
    }

    @Test
    void metadataEditDropsSignatures() throws IOException {
        byte[] odt = withMacrosAndSignature(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("signed")))), DocumentFormat.ODT));
        PortableDocument read = Packages.read(odt, DocumentFormat.ODT);
        Written written = write(read.withMetadata(read.metadata().withTitle("Changed")), DocumentFormat.ODT);
        assertTrue(dropped(Packages.names(written.bytes())), Packages.names(written.bytes()).toString());
        assertEquals(2, written.warnings().stream().filter(warning -> warning.contains("macros") || warning.contains("signature")).count(), written.warnings().toString());
        String manifest = Packages.readText(written.bytes(), "META-INF/manifest.xml");
        assertTrue(!manifest.contains("Basic/") && !manifest.contains("signatures") && PackageValidators.odt(written.bytes()).isEmpty());

        byte[] docx = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("signed")))), DocumentFormat.DOCX);
        docx = Packages.addPart(docx, "_xmlsignatures/sig1.xml", "<Signature xmlns=\"http://www.w3.org/2000/09/xmldsig#\"/>");
        docx = Packages.addPart(docx, "_xmlsignatures/origin.sigs", "");
        String rels = Packages.readText(docx, "_rels/.rels").replace("</Relationships>",
                "<Relationship Id=\"rIdSig\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/digital-signature/origin\" Target=\"_xmlsignatures/origin.sigs\"/></Relationships>");
        docx = Packages.replacePart(docx, "_rels/.rels", rels);
        PortableDocument readDocx = Packages.read(docx, DocumentFormat.DOCX);
        Written writtenDocx = write(readDocx.withMetadata(readDocx.metadata().withTitle("Changed")), DocumentFormat.DOCX);
        assertTrue(Packages.names(writtenDocx.bytes()).stream().noneMatch(name -> name.startsWith("_xmlsignatures/"))
                && !Packages.readText(writtenDocx.bytes(), "_rels/.rels").contains("digital-signature"));
        assertTrue(writtenDocx.warnings().stream().anyMatch(warning -> warning.contains("signature")), writtenDocx.warnings().toString());
    }

    // --- DocxRoundTripChecks -------------------------------------------------------------------------------------

    private static final byte[] DOT = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");

    private static PortableDocument roundTrip(Section... sections) {
        return Packages.read(Packages.write(new PortableDocument(new DocumentMetadata(), List.of(sections)), DocumentFormat.DOCX), DocumentFormat.DOCX);
    }

    private static TableCell cell(String text) {
        return new TableCell(List.of(new Paragraph(new TextRun(text))));
    }

    private static List<TableBlock> tables(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(TableBlock.class::isInstance).map(TableBlock.class::cast).toList();
    }

    @Test
    void cellPaddingSurvives() {
        TableBlock table = new TableBlock(List.of(new TableRow(cell("own").withPadding(Length.fromPoints(1.2)),
                cell("axes").withPaddingHorizontal(Length.fromPoints(2)).withPaddingVertical(Length.fromPoints(1)), cell("plain"))));
        TableBlock padded = new TableBlock(List.of(new TableRow(cell("a"), cell("b")))).withCellPadding(Length.fromPoints(4));
        List<TableBlock> read = tables(roundTrip(new Section(List.<Block>of(table, padded))));
        List<TableCell> cells = read.get(0).rows().get(0).cells();
        assertEquals(Length.fromPoints(1.2), cells.get(0).padding());
        assertTrue(Length.fromPoints(2).equals(cells.get(1).paddingHorizontal()) && Length.fromPoints(1).equals(cells.get(1).paddingVertical()));
        assertTrue(cells.get(2).padding() == null && cells.get(2).paddingHorizontal() == null);
        assertEquals(Length.fromPoints(4), read.get(1).cellPadding());
        assertTrue(read.get(1).rows().get(0).cells().stream().allMatch(c -> c.padding() == null && c.paddingHorizontal() == null), "the table's padding stays on the table");
    }

    @Test
    void alignedPictureStaysInItsParagraph() {
        Paragraph logo = new Paragraph(new InlineImage(DOT, ImageMediaType.PNG, Length.fromPoints(40), Length.fromPoints(20)))
                .withStyle(ParagraphStyle.DEFAULT.withAlignment(TextAlignment.RIGHT));
        Block header = roundTrip(new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(logo))).sections().get(0).header().blocks().get(0);
        assertTrue(header instanceof Paragraph paragraph && paragraph.style().alignment() == TextAlignment.RIGHT && paragraph.inlines().size() == 1
                && paragraph.inlines().get(0) instanceof InlineImage, header.getClass().getSimpleName());
        assertInstanceOf(ImageBlock.class, roundTrip(new Section(new ImageBlock(DOT, ImageMediaType.PNG))).sections().get(0).blocks().get(0));
    }

    @Test
    void emptyParagraphsSurvive() {
        ParagraphStyle small = ParagraphStyle.DEFAULT.withFontSize(Length.fromPoints(8));
        TableBlock nested = new TableBlock(List.of(new TableRow(cell("inner"))));
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(List.of(new Paragraph(List.<Inline>of()).withStyle(small))),
                new TableCell(List.<Block>of()), new TableCell(List.<Block>of(nested)))));
        Section first = new Section(List.<Block>of(new Paragraph(new TextRun("Before")), new Paragraph(List.<Inline>of()).withStyle(small), new Paragraph(new TextRun("After")), table))
                .withFooter(new HeaderFooter(new TableBlock(List.of(new TableRow(cell("F"))))));
        PortableDocument read = roundTrip(first, new Section(new Paragraph(new TextRun("Next section"))));
        List<Block> blocks = read.sections().get(0).blocks();
        assertEquals(4, blocks.size(), blocks.stream().map(block -> block.getClass().getSimpleName()).toList().toString());
        assertTrue(blocks.get(1) instanceof Paragraph empty && empty.inlines().isEmpty() && Length.fromPoints(8).equals(empty.style().fontSize()));
        List<TableCell> cells = ((TableBlock) blocks.get(3)).rows().get(0).cells();
        assertTrue(cells.get(0).blocks().size() == 1 && cells.get(0).blocks().get(0) instanceof Paragraph inCell && inCell.inlines().isEmpty()
                && Length.fromPoints(8).equals(inCell.style().fontSize()), "an empty paragraph in a cell is read back");
        assertTrue(cells.get(1).blocks().isEmpty(), "a cell without blocks stays empty");
        assertTrue(cells.get(2).blocks().size() == 1 && cells.get(2).blocks().get(0) instanceof TableBlock, "the paragraph that closes a cell after a table is not a block");
        List<Block> footer = read.sections().get(0).footer().blocks();
        assertTrue(footer.size() == 1 && footer.get(0) instanceof TableBlock, "the paragraph after a footer table is not a block");
        assertTrue(read.sections().size() == 2 && read.sections().get(1).blocks().size() == 1, "a section boundary adds no paragraph");
    }

    @Test
    void emptyFirstFooterSurvives() {
        Section read = roundTrip(new Section(new Paragraph(new TextRun("Body"))).withFooter(new HeaderFooter(new Paragraph(new TextRun("Page footer"))))
                .withFirstFooter(new HeaderFooter(List.of()))).sections().get(0);
        assertTrue(read.firstFooter() != null && read.firstFooter().blocks().isEmpty() && read.footer().blocks().size() == 1);
        assertNull(roundTrip(new Section(new Paragraph(new TextRun("Body")))).sections().get(0).firstFooter());
    }

    private static Paragraph footerOf(Paragraph footer) {
        return (Paragraph) roundTrip(new Section(new Paragraph(new TextRun("Body"))).withFooter(new HeaderFooter(footer))).sections().get(0).footer().blocks().get(0);
    }

    @Test
    void paragraphFontComesBack() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(8)).withAlignment(TextAlignment.CENTER);
        Paragraph read = footerOf(new Paragraph(List.of(new TextRun("Page "), new PageNumberField(), new TextRun(" of "), new PageCountField())).withStyle(style));
        assertTrue("Arial".equals(read.style().fontFamily()) && Length.fromPoints(8).equals(read.style().fontSize()) && read.style().markFontFamily() == null
                && read.style().markFontSize() == null, read.style().fontFamily() + "/" + read.style().fontSize() + " mark " + read.style().markFontFamily() + "/" + read.style().markFontSize());
        assertTrue(read.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).allMatch(run -> run.fontFamily() == null && run.fontSize() == null));
        Length nine = Length.fromPoints(9);
        Paragraph calculation = footerOf(new Paragraph(List.of(new TextRun("Seite ").withFontSize(nine), new PageNumberField(), new TextRun(" / ").withFontSize(nine),
                new PageCountField(), new TextRun(" "))).withStyle(ParagraphStyle.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(8))));
        assertTrue(Length.fromPoints(8).equals(calculation.style().fontSize()) && "Arial".equals(calculation.style().fontFamily()) && calculation.style().markFontSize() == null
                && calculation.style().markFontFamily() == null, "mixed run sizes beside fields: the paragraph keeps 8 pt (" + calculation.style().fontSize() + ")");
        List<TextRun> runs = calculation.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertTrue(nine.equals(runs.get(0).fontSize()) && nine.equals(runs.get(1).fontSize()) && runs.get(2).fontSize() == null);
        Paragraph mixed = (Paragraph) roundTrip(new Section(new Paragraph(new TextRun("big").withFontSize(Length.fromPoints(20)))
                .withStyle(ParagraphStyle.DEFAULT.withMarkFontSize(Length.fromPoints(30))))).sections().get(0).blocks().get(0);
        assertTrue(Length.fromPoints(30).equals(mixed.style().markFontSize()) && mixed.style().fontSize() == null
                && Length.fromPoints(20).equals(((TextRun) mixed.inlines().get(0)).fontSize()), "a mark that differs from the runs stays the mark");
    }

    @Test
    void tableWithoutBorderSurvives() {
        TableBlock plain = new TableBlock(List.of(new TableRow(cell("none")))).withBorder(ParagraphBorder.NONE);
        TableBlock thick = new TableBlock(List.of(new TableRow(cell("thick")))).withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(2), null));
        List<TableBlock> read = tables(roundTrip(new Section(List.<Block>of(plain, thick, new TableBlock(List.of(new TableRow(cell("default"))))))));
        assertEquals(ParagraphBorder.NONE, read.get(0).border());
        assertTrue(read.get(1).border().style() == BorderStyle.SINGLE && Length.fromPoints(2).equals(read.get(1).border().width()));
        assertNotEquals(ParagraphBorder.NONE, read.get(2).border(), "a table with the default grid keeps a visible border");
    }

    // --- RoundedTableCornerChecks --------------------------------------------------------------------------------

    private static PortableDocument rounded(Length radius) {
        TableCell a = new TableCell("a").withBackground(Color.fromRgb(0xEE, 0xEE, 0xEE));
        TableCell b = new TableCell("b").withBackground(Color.fromRgb(0xEE, 0xEE, 0xEE));
        TableCell c = new TableCell("c").withBackground(Color.fromRgb(0xEE, 0xEE, 0xEE));
        TableCell d = new TableCell("d").withBackground(Color.fromRgb(0xEE, 0xEE, 0xEE));
        TableBlock table = new TableBlock(List.of(new TableRow(a, b), new TableRow(c, d))).withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), Color.BLACK))
                .withCornerRadius(radius);
        return new PortableDocument(new DocumentMetadata(), new Section(table));
    }

    @Test
    void roundsTableCornersInPdf() {
        assertThrows(IllegalArgumentException.class, () -> new TableBlock(List.of(new TableRow(new TableCell("a")))).withCornerRadius(Length.fromPoints(-1)));
        String content = PdfStreams.decompress(Packages.write(rounded(Length.fromPoints(6)), DocumentFormat.PDF));
        assertTrue(content.contains("h\nf\n") && content.contains(" c\n"), "the background is filled with rounded corners");
        assertEquals(4, Xml.count(content, "c\nS\n"), "only the four corner cells round");
        String large = PdfStreams.decompress(Packages.write(rounded(Length.fromPoints(1000)), DocumentFormat.PDF));
        Matcher paths = Pattern.compile("(?m)^((?:-?[0-9.]+ ){2,6})(?:m|l|c)$").matcher(large);
        int count = 0;
        while (paths.find()) {
            count++;
            for (String value : paths.group(1).trim().split(" ")) {
                double point = Double.parseDouble(value);
                assertTrue(point >= 0 && point <= 841.89, "a rounded corner extends outside the page: " + paths.group());
            }
        }
        assertTrue(count > 0, "the table path is missing");
        String square = PdfStreams.decompress(Packages.write(rounded(null), DocumentFormat.PDF));
        assertTrue(!square.contains(" c\n") && square.contains(" re\n"), "without a radius the cells stay rectangles");
    }

    @Test
    void reportsRoundedCornersInDocxAndOdt() throws IOException {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            List<String> warnings = write(rounded(Length.fromPoints(6)), format).warnings();
            assertTrue(warnings.stream().anyMatch(warning -> warning.contains("rounded table corners")), format + ": " + warnings);
        }
    }
}
