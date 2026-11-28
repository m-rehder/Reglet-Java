package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageCrop;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.RegletError;
import com.maganati.reglet.Section;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxProtection;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;
import org.junit.jupiter.api.Test;

/**
 * Port of LayoutFidelityChecks: what the PDF block renderer and the DOCX package builder put on the page or into the
 * package — content that crosses a page, table geometry, line breaks and references between parts.
 */
class LayoutFidelityTest {
    private static final Color RED = Color.fromHex("FF0000");
    private static final Color YELLOW = Color.fromHex("FFFF00");
    private static final String LONG = String.join(" ", Collections.nCopies(40, "Lorem ipsum dolor sit amet consectetur"));
    private static final Pattern WORD = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) Td\\s+\\((.*?)\\) Tj");
    private static final Pattern RECTANGLE = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) re");
    private static final Pattern TD = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) Td");

    // --- helpers ------------------------------------------------------------------------------------------------

    private static Paragraph t(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static ListItem item(String text, Block... more) {
        List<Block> blocks = new ArrayList<>();
        blocks.add(t(text));
        blocks.addAll(List.of(more));
        return new ListItem(blocks);
    }

    private static Paragraph filler(double after) {
        return new Paragraph(new TextRun("Filler")).withStyle(ParagraphStyle.DEFAULT.withSpaceAfter(Length.fromPoints(after)));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(List.of(blocks)))).withNumbering(List.of(new NumberingDefinition("Num",
                List.of(new NumberingLevel().withKind(ListKind.NUMBER), new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.LOWER_LETTER)))));
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format, ByteArrayOutputStream output) {
        try {
            return DocumentWriter.write(document, output, format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static byte[] pdf(Block... blocks) {
        return Packages.write(document(blocks), DocumentFormat.PDF);
    }

    private static byte[] docx(PortableDocument document) {
        return Packages.write(document, DocumentFormat.DOCX);
    }

    private static byte[] docx(PortableDocument document, DocxWriteOptions options) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            DocumentWriter.write(document, output, DocumentFormat.DOCX, options);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static PortableDocument read(byte[] docx) {
        return Packages.read(docx, DocumentFormat.DOCX);
    }

    private static String part(byte[] pkg, String name) {
        return Packages.readText(pkg, name);
    }

    private static byte[] patch(byte[] pkg, String name, UnaryOperator<String> change) {
        return Packages.replacePart(pkg, name, change.apply(part(pkg, name)));
    }

    private static String pdfText(byte[] pdf) {
        try {
            return String.join("", DocumentReader.readPdfPages(new ByteArrayInputStream(pdf)));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static List<String> pdfPages(byte[] pdf) {
        try {
            return DocumentReader.readPdfPages(new ByteArrayInputStream(pdf));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    /** Every stream of a PDF, inflated where it is compressed, in file order (also uncompressed ones, as in C#). */
    private static List<String> streams(byte[] pdf) {
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        List<String> result = new ArrayList<>();
        Matcher matcher = Pattern.compile("stream\r?\n").matcher(text);
        while (matcher.find()) {
            if (matcher.start() >= 3 && text.startsWith("end", matcher.start() - 3)) {
                continue;
            }
            int start = matcher.end();
            int end = text.indexOf("endstream", start);
            Inflater inflater = new Inflater();
            inflater.setInput(pdf, start, end - start);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            try {
                while (!inflater.finished()) {
                    int count = inflater.inflate(chunk);
                    if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                        break;
                    }
                    output.write(chunk, 0, count);
                }
                result.add(inflater.finished() ? output.toString(StandardCharsets.ISO_8859_1) : text.substring(start, end));
            } catch (DataFormatException exception) {
                result.add(text.substring(start, end));
            } finally {
                inflater.end();
            }
        }
        return result;
    }

    /** The decoded streams of a PDF that draw a page, in file order. */
    private static List<String> pageContents(byte[] pdf) {
        Pattern drawing = Pattern.compile("\\b(BT|re|cm)\\b");
        return streams(pdf).stream().filter(content -> drawing.matcher(content).find() && !content.contains("/CIDInit")).toList();
    }

    private static String singlePage(byte[] pdf) {
        List<String> pages = pageContents(pdf);
        assertEquals(1, pages.size());
        return pages.get(0);
    }

    private static String allText(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1) + String.join("", streams(pdf));
    }

    private record Word(double x, double y, String text) {}

    private static List<Word> words(byte[] pdf) {
        List<Word> words = new ArrayList<>();
        for (String content : pageContents(pdf)) {
            Matcher matcher = WORD.matcher(content);
            while (matcher.find()) {
                words.add(new Word(Double.parseDouble(matcher.group(1)), Double.parseDouble(matcher.group(2)), matcher.group(3)));
            }
        }
        return words;
    }

    private static double y(List<Word> words, String text) {
        return words.stream().filter(word -> word.text().equals(text)).findFirst().orElseThrow(() -> new AssertionError("no word " + text)).y();
    }

    private static Word single(List<Word> words, String text) {
        List<Word> found = words.stream().filter(word -> word.text().equals(text)).toList();
        assertEquals(1, found.size(), text);
        return found.get(0);
    }

    private static Matcher find(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        assertTrue(matcher.find(), pattern.pattern());
        return matcher;
    }

    private static double number(String text) {
        return Double.parseDouble(text);
    }

    private static int count(String text, String regex) {
        return (int) Pattern.compile(regex).matcher(text).results().count();
    }

    // --- PDF ------------------------------------------------------------------------------------------------------

    @Test
    void balancesMarkedContentAcrossPages() {
        for (String content : pageContents(pdf(filler(600), t(LONG)))) {
            int depth = 0;
            Matcher matcher = Pattern.compile("\\b(BDC|BMC|EMC)\\b").matcher(content);
            while (matcher.find()) {
                depth += matcher.group().equals("EMC") ? -1 : 1;
                assertTrue(depth >= 0, "a page closes marked content it did not open.");
            }
            assertEquals(0, depth, "a page leaves marked content open.");
        }
    }

    @Test
    void keepsBackgroundAndBorderOnEachPage() {
        ParagraphBorder edge = new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), RED);
        List<String> pages = pageContents(pdf(filler(600), t(LONG).withStyle(ParagraphStyle.DEFAULT.withBackground(YELLOW)
                .withBorders(new ParagraphBorders().withTop(edge).withBottom(edge).withLeft(edge).withRight(edge)))));
        assertEquals(2, pages.size(), "the paragraph runs over two pages.");
        for (String page : pages) {
            assertTrue(page.contains("1 1 0 rg"), "a page lacks the background.");
            assertTrue(page.contains("1 0 0 RG"), "a page lacks the border.");
            Matcher rectangle = RECTANGLE.matcher(page);
            while (rectangle.find()) {
                assertTrue(number(rectangle.group(2)) >= 0, "a rectangle runs off the page.");
            }
        }
    }

    @Test
    void movesRowWithRequiredHeight() {
        List<String> pages = pdfPages(pdf(filler(640), new TableBlock(List.of(new TableRow(new TableCell("Tall")).withHeight(Length.fromPoints(150))
                .withHeightRule(TableRowHeightRule.AT_LEAST)))));
        assertTrue(pages.size() == 2 && pages.get(1).contains("Tall"), "the row moves to the next page.");
    }

    @Test
    void cutsExactRowAtPageEnd() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        WriteResult result = write(document(new TableBlock(List.of(new TableRow(new TableCell("Exact")).withHeight(Length.fromPoints(2000))
                .withHeightRule(TableRowHeightRule.EXACTLY)))), DocumentFormat.PDF, output);
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.toString().contains("cut off")), "the cut is reported.");
        for (String page : pageContents(output.toByteArray())) {
            Matcher line = Pattern.compile("(-?[\\d.]+) (-?[\\d.]+) [lm]\\b").matcher(page);
            while (line.find()) {
                assertTrue(number(line.group(2)) >= 0, "the row runs off the page.");
            }
        }
    }

    @Test
    void usesHeightOfAutomaticRow() {
        List<Word> text = words(pdf(new TableBlock(List.of(new TableRow(new TableCell("Auto")).withHeight(Length.fromPoints(100)), new TableRow(new TableCell("Next"))))));
        assertTrue(y(text, "Auto") - y(text, "Next") >= 99, "the height applies as a minimum.");
    }

    @Test
    void countsCellPaddingInRowHeight() {
        List<Word> text = words(pdf(new TableBlock(List.of(new TableRow(new TableCell("First").withPadding(Length.fromPoints(20))), new TableRow(new TableCell("Next"))))));
        assertTrue(y(text, "First") - y(text, "Next") > 30, "the next row starts below the padding.");
    }

    @Test
    void drawsHighlightBehindText() {
        String page = singlePage(pdf(new Paragraph(new TextRun("Marked").withHighlight(YELLOW).withFontSize(Length.fromPoints(24)))));
        Matcher rectangle = find(Pattern.compile("1 1 0 rg\\s+(-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) (-?[\\d.]+) re"), page);
        double bottom = number(rectangle.group(2));
        double top = bottom + number(rectangle.group(4));
        double baseline = number(find(TD, page).group(2));
        assertTrue(bottom < baseline && top > baseline + 12, "the highlight surrounds the glyphs.");
    }

    @Test
    void keepsCellTextBelowTopBorder() {
        // Helvetica capitals with an umlaut reach about 0.9 em; the AFM ascender (0.718) let them cross the border.
        String page = singlePage(pdf(new TableBlock(List.of(new TableRow(new TableCell("Ångström"))))));
        Matcher cell = find(RECTANGLE, page);
        double top = number(cell.group(2)) + number(cell.group(4));
        double baseline = number(find(TD, page).group(2));
        assertTrue(top - baseline >= 0.9 * 11, "the text starts an ascender below the border (" + (top - baseline) + " pt).");
    }

    @Test
    void hidesHiddenTextInNotes() {
        byte[] bytes = pdf(new Paragraph(List.<Inline>of(new TextRun("Text"),
                new Footnote(new Paragraph(List.<Inline>of(new TextRun("visible "), new TextRun("SECRET").withHidden(true)))))));
        assertFalse(pdfText(bytes).contains("SECRET"), "hidden text stays hidden.");
    }

    @Test
    void breaksAtLastBreakOpportunity() {
        List<Word> text = words(pdf(t("house­hold " + String.join(" ", Collections.nCopies(40, "short")))));
        assertEquals(y(text, "house"), y(text, "hold"), "the line is filled before it breaks.");
    }

    @Test
    void keepsRestAfterHyphenInsideLine() {
        String longPart = "B".repeat(59);
        List<Word> spaced = words(pdf(t("A­" + longPart + " " + "C".repeat(20))));
        assertTrue(y(spaced, longPart) > y(spaced, "C".repeat(20)), "a word after a space wraps instead of an earlier hyphen.");
        List<Word> joined = words(pdf(new Paragraph(List.<Inline>of(new TextRun("A­" + longPart), new TextRun("D".repeat(20))))));
        assertTrue(y(joined, longPart) > y(joined, "D".repeat(20)), "what does not fit after the hyphen break wraps again.");
    }

    @Test
    void keepsNoBreakSpaceTogether() {
        List<Word> words = words(pdf(t(String.join(" ", Collections.nCopies(15, "word")) + " abcdefgh 10 000 km end")));
        assertTrue(words.stream().noneMatch(word -> word.text().equals("km")), "the number and its unit stay together.");
    }

    @Test
    void restartsDeeperListLevel() {
        byte[] bytes = pdf(new ListBlock("Num", List.of(item("one", new ListBlock("Num", List.of(item("a1"), item("a2")))), item("two", new ListBlock("Num", List.of(item("b1")))))));
        assertFalse(pdfText(bytes).contains("c."), "the deeper level starts again.");
    }

    @Test
    void splitsLongWordForFirstLine() {
        List<Word> words = words(pdf(t("W".repeat(44)).withStyle(ParagraphStyle.DEFAULT.withFirstLineIndent(Length.fromPoints(100)))));
        assertTrue(words.stream().allMatch(word -> word.x() + (word.text().length() * 10.4) <= 530), "the first line stays inside the text area.");
    }

    @Test
    void appliesSpacingInCells() {
        List<Word> text = words(pdf(new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(t("One").withStyle(ParagraphStyle.DEFAULT.withSpaceAfter(Length.fromPoints(30))),
                t("Two"))))))));
        assertTrue(y(text, "One") - y(text, "Two") >= 40, "the space after applies.");
    }

    @Test
    void sharesRowSpanHeight() {
        List<Word> text = words(pdf(new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(t("L1"), t("L2"), t("L3"))).withRowSpan(3), new TableCell("r1")),
                new TableRow(new TableCell("r2")), new TableRow(new TableCell("r3"))))));
        assertTrue(y(text, "r1") - y(text, "r2") < 16, "the rows share the height of the cell.");
    }

    @Test
    void cropsAndTagsCellImage() {
        byte[] bytes = pdf(new TableBlock(List.of(new TableRow(new TableCell(new ImageBlock(TestImages.rgbPng(1, 1, 255, 0, 0), ImageMediaType.PNG).withWidth(Length.fromPoints(100))
                .withHeight(Length.fromPoints(50)).withCrop(new ImageCrop(0, 0, 0.5, 0)).withAltText("CellPicture"))))));
        String page = singlePage(bytes);
        assertTrue(Pattern.compile("\\bW n\\b").matcher(page).find(), "the crop clips the image.");
        assertTrue(page.contains("/Figure <</MCID"), "the image is a figure.");
        assertTrue(allText(bytes).contains("CellPicture"), "the alternative text is kept.");
    }

    @Test
    void usesAreaBorderWithoutTableBorder() {
        String page = singlePage(pdf(new TableBlock(List.of(new TableRow(new TableCell("Head")).withHeader(true), new TableRow(new TableCell("Body"))))
                .withStyle(new TableStyle("S").withHeaderRow(new TableStyleArea().withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(3), RED))))));
        assertTrue(page.contains("1 0 0 RG"), "the area border is drawn.");
    }

    @Test
    void alignsDecimalTab() {
        ParagraphStyle style = ParagraphStyle.DEFAULT.withTabStops(List.of(new TabStop(Length.fromPoints(200), TabStopAlignment.DECIMAL)));
        List<Word> text = words(pdf(t("\t123.45").withStyle(style), t("\t1.5").withStyle(style)));
        double digit = 11 * 0.556;
        assertEquals(2 * digit, single(text, "1.5").x() - single(text, "123.45").x(), 0.5, "the decimal points line up.");
    }

    private static int borderLines(BorderStyle style) {
        return count(singlePage(pdf(new TableBlock(List.of(new TableRow(new TableCell("x").withBorders(new ParagraphBorders()
                .withTop(new ParagraphBorder(style, Length.fromPoints(1), RED)))))))), "\\bl\\b");
    }

    @Test
    void drawsDoubleCellBorder() {
        assertEquals(borderLines(BorderStyle.SINGLE) + 1, borderLines(BorderStyle.DOUBLE), "a double border has a second line.");
    }

    @Test
    void ignoresBookmarkInLineHeight() {
        Length size = Length.fromPoints(6);
        ParagraphStyle style = ParagraphStyle.DEFAULT.withSpaceAfter(Length.ZERO);
        List<Word> text = words(pdf(new Paragraph(new TextRun("aa").withFontSize(size)).withStyle(style),
                new Paragraph(List.<Inline>of(new Bookmark("b"), new TextRun("bb").withFontSize(size))).withStyle(style), new Paragraph(new TextRun("cc").withFontSize(size))));
        assertEquals(y(text, "bb") - y(text, "cc"), y(text, "aa") - y(text, "bb"), 0.01, "a bookmark has no height.");
    }

    @Test
    void warnsAboutUnencodableCaps() {
        WriteResult result = write(document(new Paragraph(new TextRun("5 µm").withAllCaps(true))), DocumentFormat.PDF, new ByteArrayOutputStream());
        assertFalse(result.warnings().isEmpty(), "the replaced character is reported.");
    }

    @Test
    void countsTabsFromMargin() {
        List<Word> text = words(pdf(t("A\tB").withStyle(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(72)).withTabStops(List.of(new TabStop(Length.fromPoints(144)))))));
        assertEquals(216, single(text, "B").x(), 0.1, "the stop counts from the margin (72 + 144).");
    }

    @Test
    void indentsListImage() {
        String page = singlePage(pdf(new ListBlock("Num", List.of(new ListItem(List.<Block>of(t("Item"), new ImageBlock(TestImages.rgbPng(1, 1, 255, 0, 0), ImageMediaType.PNG)
                .withWidth(Length.fromPoints(50)).withHeight(Length.fromPoints(50))))))));
        assertTrue(Pattern.compile("\\b0 0 50 108 ").matcher(page).find(), "the image lines up with the text of the item.");
    }

    @Test
    void keepsCellBehindRowSpan() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A").withRowSpan(2)), new TableRow(new TableCell("B"), new TableCell("KEPT"))));
        assertTrue(pdfText(pdf(table)).contains("KEPT"), "the PDF has the cell.");
        assertTrue(part(docx(document(table)), "word/document.xml").contains("KEPT"), "the DOCX has the cell.");
        assertTrue(part(Packages.write(document(table), DocumentFormat.ODT), "content.xml").contains("KEPT"), "the ODT has the cell.");
    }

    // --- DOCX package -----------------------------------------------------------------------------------------------

    @Test
    void writesNoteHyperlinkRelationships() {
        byte[] bytes = docx(document(new Paragraph(List.<Inline>of(new TextRun("T"), new Footnote(new Paragraph(new Hyperlink("https://example.org/x", "Link")))))));
        String id = find(Pattern.compile("r:id=\"(rId\\d+)\""), part(bytes, "word/footnotes.xml")).group(1);
        assertTrue(part(bytes, "word/_rels/footnotes.xml.rels").contains("Id=\"" + id + "\""), "the notes part has the relationship.");
        assertFalse(part(bytes, "word/_rels/document.xml.rels").contains("example.org"), "the body has none.");
    }

    @Test
    void keepsSourceImageWhenInserting() {
        byte[] red = TestImages.rgbPng(1, 1, 255, 0, 0);
        byte[] blue = TestImages.rgbPng(1, 1, 0, 0, 255);
        Function<byte[], ImageBlock> image = data -> new ImageBlock(data, ImageMediaType.PNG).withWidth(Length.fromPoints(50)).withHeight(Length.fromPoints(50));
        PortableDocument read = read(docx(document(t("a"), image.apply(red), t("b"))));
        List<Block> blocks = new ArrayList<>();
        blocks.add(image.apply(blue));
        blocks.addAll(read.sections().get(0).blocks());
        byte[] bytes = docx(read.withSections(List.of(read.sections().get(0).withBlocks(blocks))));
        Map<String, String> relationships = new HashMap<>();
        for (XElement element : XDocument.parse(part(bytes, "word/_rels/document.xml.rels")).root().elements()) {
            relationships.put(element.attributeValue(XName.of("Id")), element.attributeValue(XName.of("Target")));
        }
        List<byte[]> shown = Pattern.compile("r:embed=\"(rId\\d+)\"").matcher(part(bytes, "word/document.xml")).results()
                .map(match -> Packages.readPart(bytes, "word/" + relationships.get(match.group(1)))).toList();
        assertEquals(2, shown.size());
        assertArrayEquals(blue, shown.get(0), "the inserted image keeps its content.");
        assertArrayEquals(red, shown.get(1), "the source image keeps its content.");
    }

    @Test
    void keepsSettingsOrder() {
        PortableDocument read = read(docx(document(t("a"))));
        PortableDocument changed = read.withSections(List.of(read.sections().get(0).withEvenHeader(new HeaderFooter(t("even")))));
        List<String> names = XDocument.parse(part(docx(changed, new DocxWriteOptions().withProtection(DocxProtection.READ_ONLY)), "word/settings.xml")).root()
                .elements().stream().map(element -> element.name().localName()).toList();
        assertTrue(names.indexOf("documentProtection") < names.indexOf("evenAndOddHeaders") && names.indexOf("evenAndOddHeaders") < names.indexOf("compat"),
                "the elements follow CT_Settings: " + names);
    }

    @Test
    void writesHangingIndent() {
        byte[] bytes = docx(document(t("x").withStyle(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(40)).withFirstLineIndent(Length.fromPoints(-20)))));
        assertTrue(part(bytes, "word/document.xml").contains("w:hanging=\"400\""), "a negative first line is a hanging indent.");
        assertEquals(Length.fromPoints(-20), ((Paragraph) read(bytes).sections().get(0).blocks().get(0)).style().firstLineIndent(), "it reads back.");
    }

    @Test
    void continuesColumnSpanInMergedCell() {
        String xml = part(docx(document(new TableBlock(List.of(new TableRow(new TableCell("AB").withColumnSpan(2).withRowSpan(2), new TableCell("C1")),
                new TableRow(new TableCell("C2")))))), "word/document.xml");
        String second = xml.substring(xml.indexOf("</w:tr>"));
        assertTrue(count(second, "<w:tc>") == 2 && second.contains("<w:gridSpan w:val=\"2\""), "the continuation spans both columns.");
    }

    @Test
    void keepsBookmarkReferencesConsistent() {
        String xml = part(docx(document(new Paragraph(List.<Inline>of(new Bookmark("My Target"), new Bookmark("My-Target"), new TextRun("Z"))),
                new Paragraph(List.<Inline>of(new Hyperlink("#My Target", "L"), new PageRefField("My-Target"))))), "word/document.xml");
        List<String> names = Pattern.compile("w:bookmarkStart [^>]*w:name=\"([^\"]*)\"").matcher(xml).results().map(match -> match.group(1)).toList();
        assertTrue(names.size() == 2 && !names.get(0).equals(names.get(1)), "distinct bookmarks stay distinct.");
        assertTrue(xml.contains("w:anchor=\"" + names.get(0) + "\""), "the link names the written bookmark.");
        assertTrue(xml.contains("PAGEREF " + names.get(1) + " "), "the page reference names the written bookmark.");
    }

    @Test
    void quotesFieldArguments() {
        List<Inline> inlines = ((Paragraph) read(docx(document(new Paragraph(List.<Inline>of(new DocPropertyField("My Value"), new DocVariableField("Say \"Hi\" now"))))))
                .sections().get(0).blocks().get(0)).inlines();
        assertEquals("My Value", inlines.stream().filter(DocPropertyField.class::isInstance).map(DocPropertyField.class::cast).findFirst().orElseThrow().name());
        assertEquals("Say \"Hi\" now", inlines.stream().filter(DocVariableField.class::isInstance).map(DocVariableField.class::cast).findFirst().orElseThrow().name());
    }

    @Test
    void reportsInvalidNames() {
        for (PortableDocument document : List.of(document(new Paragraph(new Field("AB\u0001"))), document(t("x").withStyle(ParagraphStyle.DEFAULT.withStyleName("S\u0001"))),
                document(new TableBlock(List.of(new TableRow(new TableCell("x")))).withStyle(new TableStyle("T\u0001"))))) {
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
                try {
                    write(document, format, new ByteArrayOutputStream());
                } catch (RuntimeException exception) {
                    assertTrue(exception instanceof RegletError, format + ": " + exception.getClass().getSimpleName() + " is a library error.");
                }
            }
        }
    }

    @Test
    void toleratesNonNumericSourceIds() {
        byte[] source = patch(docx(document(new ListBlock("Num", List.of(item("x"))), t("a"))), "word/numbering.xml", xml -> xml.replace("w:numId=\"1\"", "w:numId=\"abc\""));
        PortableDocument read = read(source);
        List<Block> blocks = new ArrayList<>(read.sections().get(0).blocks());
        blocks.add(t("new"));
        docx(read.withSections(List.of(read.sections().get(0).withBlocks(blocks))));
    }

    @Test
    void writesEachStyleIdOnce() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), List.of(new Section(new Heading(HeadingLevel.LEVEL1, new TextRun("H")))))
                .withStyles(List.of(ParagraphStyle.DEFAULT.withStyleName("Heading1").withBold(true), ParagraphStyle.DEFAULT.withStyleName("Normal")))
                .withCharacterStyles(List.of(new CharacterStyle("FootnoteReference")));
        String xml = part(docx(document), "word/styles.xml");
        List<String> ids = Pattern.compile("w:styleId=\"([^\"]*)\"").matcher(xml).results().map(match -> match.group(1)).toList();
        assertEquals(ids.size(), ids.stream().distinct().count(), "every style id exists once: " + ids);
        assertTrue(xml.contains("w:val=\"heading 1\""), "the own heading style stays a heading.");
    }

    @Test
    void keepsDefaultBandOnEvenPages() {
        Section first = new Section(t("one")).withHeader(new HeaderFooter(t("DEFAULT")));
        Section second = new Section(t("two")).withHeader(new HeaderFooter(t("OTHER"))).withEvenHeader(new HeaderFooter(t("EVEN")));
        String xml = part(docx(new PortableDocument(new DocumentMetadata(), List.of(first, second))), "word/document.xml");
        assertTrue(xml.substring(0, xml.indexOf("</w:sectPr>")).contains("w:type=\"even\""), "the first section has a band for even pages.");
    }

    @Test
    void indentsListContinuation() {
        String xml = part(docx(document(new ListBlock("Num", List.of(item("Item", t("Second")))))), "word/document.xml");
        assertTrue(Pattern.compile("<w:ind w:left=\"720\" />.*?Second").matcher(xml).find(), "a further paragraph lines up with the text.");
    }

    @Test
    void writesTableLookOfModel() {
        String xml = part(docx(document(new TableBlock(List.of(new TableRow(new TableCell("a")), new TableRow(new TableCell("b"))))
                .withStyle(new TableStyle("S").withLastRow(new TableStyleArea().withBold(true))))), "word/document.xml");
        assertTrue(xml.contains("w:firstRow=\"0\"") && xml.contains("w:lastRow=\"1\""), "the look follows the model.");
    }

    @Test
    void keepsCommentRelationship() {
        String type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments";
        byte[] source = docx(document(t("a"), t("b")));
        source = patch(source, "word/_rels/document.xml.rels", xml -> xml.replace("</Relationships>", "<Relationship Id=\"rId99\" Type=\"" + type + "\" Target=\"comments.xml\"/></Relationships>"));
        source = patch(source, "[Content_Types].xml", xml -> xml.replace("</Types>",
                "<Override PartName=\"/word/comments.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml\"/></Types>"));
        source = patch(source, "word/document.xml", xml -> xml.replace("<w:t>a</w:t></w:r>",
                "<w:t>a</w:t></w:r><w:commentRangeStart w:id=\"7\"/><w:commentRangeEnd w:id=\"7\"/><w:r><w:commentReference w:id=\"7\"/></w:r>"));
        source = Packages.addPart(source, "word/comments.xml", "<w:comments xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"/>");
        PortableDocument read = read(source);
        List<Block> blocks = new ArrayList<>(read.sections().get(0).blocks());
        blocks.add(t("new"));
        byte[] bytes = docx(read.withSections(List.of(read.sections().get(0).withBlocks(blocks))));
        assertTrue(part(bytes, "word/document.xml").contains("commentReference"), "the kept block keeps its anchor.");
        assertTrue(part(bytes, "word/_rels/document.xml.rels").contains(type), "the anchor reaches its comments.");
    }

    // --- ODT ------------------------------------------------------------------------------------------------------

    @Test
    void convertsOdtTabs() {
        PortableDocument document = document(t("A\tB").withStyle(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(72)).withTabStops(List.of(new TabStop(Length.fromPoints(216))))));
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        assertTrue(part(odt, "content.xml").contains("style:position=\"144"), "ODF counts from the indent.");
        Paragraph read = (Paragraph) Packages.read(odt, DocumentFormat.ODT).sections().get(0).blocks().get(0);
        assertEquals(216, read.style().tabStops().get(0).position().points(), 0.01, "the model counts from the margin.");
    }

    @Test
    void keepsGridOfStyledOdtCell() {
        String xml = part(Packages.write(document(new TableBlock(List.of(new TableRow(new TableCell("x").withBackground(YELLOW))))), DocumentFormat.ODT), "content.xml");
        String style = find(Pattern.compile("<style:style style:name=\"TC\\d+\".*?</style:style>", Pattern.DOTALL), xml).group();
        assertTrue(style.contains("fo:border-left") && style.contains("fo:padding-left"), "a styled cell keeps the grid and the padding.");
    }
}
