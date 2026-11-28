package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Equation;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathNary;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathScript;
import com.maganati.reglet.MathText;
import com.maganati.reglet.MathTextStyle;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfReadOptions;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Port of PdfStructureChecks: recovering headings, lists, tables, columns, images and formulas from a PDF. */
class PdfStructureTest {
    private static final byte[] PIXEL = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==");
    private static final String PROSE = "This is a long paragraph with many words so that the line is wide enough and stays body text.";
    private static final PdfReadOptions RECOVER = PdfReadOptions.DEFAULT.withRecoverStructure(true);
    private static final PdfReadOptions FORMULAS = RECOVER.withRecoverFormulas(true);

    private static String repeat(String word) {
        return String.join(" ", Collections.nCopies(60, word));
    }

    private static NumberingDefinition all(String name, ListKind kind) {
        return new NumberingDefinition(name, Collections.nCopies(NumberingDefinition.MAX_LEVELS, new NumberingLevel().withKind(kind)));
    }

    private static PortableDocument source() {
        List<Block> blocks = List.of(new Heading(HeadingLevel.LEVEL1, new TextRun("Main title")), new Paragraph(new TextRun(repeat("Alpha"))), new Paragraph(new TextRun(repeat("Beta"))),
                new Heading(HeadingLevel.LEVEL2, new TextRun("Subsection")),
                new ListBlock("bul", List.of(new ListItem(new Paragraph(new TextRun("first item"))), new ListItem(new Paragraph(new TextRun("second item"))))),
                new ListBlock("num", List.of(new ListItem(new Paragraph(new TextRun("one"))), new ListItem(new Paragraph(new TextRun("two"))), new ListItem(new Paragraph(new TextRun("three"))))),
                new TableBlock(List.of(new TableRow(new TableCell("Name"), new TableCell("Value"), new TableCell("Unit")), new TableRow(new TableCell("Length"), new TableCell("12"),
                        new TableCell("cm")), new TableRow(new TableCell("Width"), new TableCell("7"), new TableCell("cm")))),
                new Paragraph(new TextRun("The end.")));
        return new PortableDocument(new DocumentMetadata(), new Section(blocks)).withNumbering(List.of(all("bul", ListKind.BULLET), all("num", ListKind.NUMBER)));
    }

    private static byte[] pdf(PortableDocument document) {
        return Packages.write(document, DocumentFormat.PDF);
    }

    private static ReadResult read(byte[] pdf, PdfReadOptions options) throws IOException {
        return new PdfDocumentReader().read(new ByteArrayInputStream(pdf), options);
    }

    private static List<Block> blocks(ReadResult result) {
        return result.document().sections().stream().flatMap(section -> section.blocks().stream()).toList();
    }

    private static <T> List<T> of(List<Block> blocks, Class<T> type) {
        return blocks.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static String runs(List<? extends com.maganati.reglet.Inline> inlines) {
        return inlines.stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining());
    }

    private static Stream<String> texts(Block block) {
        return switch (block) {
            case Paragraph p -> Stream.of(runs(p.inlines()));
            case Heading h -> Stream.of(runs(h.inlines()));
            case ListBlock l -> l.items().stream().flatMap(item -> item.blocks().stream().flatMap(PdfStructureTest::texts));
            case TableBlock t -> t.rows().stream().flatMap(row -> row.cells().stream().flatMap(cell -> cell.blocks().stream().flatMap(PdfStructureTest::texts)));
            default -> Stream.empty();
        };
    }

    private static String words(List<Block> blocks) {
        return blocks.stream().flatMap(PdfStructureTest::texts).flatMap(text -> Stream.of(text.split(" "))).filter(word -> !word.isEmpty()).collect(Collectors.joining(" "));
    }

    private static String allText(List<Block> blocks) {
        return of(blocks, Paragraph.class).stream().map(p -> runs(p.inlines())).collect(Collectors.joining(" "));
    }

    private static byte[] handMade(String... objects) {
        StringBuilder out = new StringBuilder("%PDF-1.4\n");
        List<Integer> offsets = new ArrayList<>();
        for (int index = 0; index < objects.length; index++) {
            offsets.add(out.length());
            out.append(index + 1).append(" 0 obj\n").append(objects[index]).append("\nendobj\n");
        }
        int xref = out.length();
        out.append("xref\n0 ").append(objects.length + 1).append("\n0000000000 65535 f \n");
        offsets.forEach(offset -> out.append(String.format("%010d 00000 n \n", offset)));
        out.append("trailer\n<< /Size ").append(objects.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return out.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String stream(String dictionary, String data) {
        return "<< " + dictionary + " /Length " + data.length() + " >>\nstream\n" + data + "\nendstream";
    }

    private static byte[] onePage(String content) {
        return handMade("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>", stream("", content),
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
    }

    private static Stream<MathNode> walk(MathNode node) {
        List<MathNode> children = switch (node) {
            case MathRow row -> row.items();
            case MathFraction fraction -> List.of(fraction.numerator(), fraction.denominator());
            case MathScript script -> Stream.of(script.base(), script.superscript(), script.subscript()).filter(java.util.Objects::nonNull).toList();
            case MathRadical radical -> Stream.of(radical.radicand(), radical.degree()).filter(java.util.Objects::nonNull).toList();
            default -> List.of();
        };
        return Stream.concat(Stream.of(node), children.stream().flatMap(PdfStructureTest::walk));
    }

    private static <T> List<T> nodes(Equation equation, Class<T> type) {
        return walk(equation.root()).filter(type::isInstance).map(type::cast).toList();
    }

    private static String prose(int lines) {
        StringBuilder content = new StringBuilder();
        for (int line = 0; line < lines; line++) {
            content.append("BT /F1 10 Tf 72 ").append(780 - line * 14).append(" Td (").append(PROSE).append(") Tj ET ");
        }
        return content.toString();
    }

    @Test
    void recoversStructure() throws IOException {
        List<Block> blocks = blocks(read(pdf(source()), RECOVER));
        List<Heading> headings = of(blocks, Heading.class);
        assertTrue(headings.size() == 2 && headings.get(0).level() == HeadingLevel.LEVEL1 && headings.get(1).level() == HeadingLevel.LEVEL2);
        assertEquals(2, of(blocks, Paragraph.class).stream().filter(p -> runs(p.inlines()).length() > 100).count(), "two long paragraphs");
        assertTrue(of(blocks, ListBlock.class).size() == 2 && of(blocks, ListBlock.class).stream().mapToInt(list -> list.items().size()).sum() == 5);
        List<TableBlock> tables = of(blocks, TableBlock.class);
        assertTrue(tables.size() == 1 && tables.get(0).rows().size() == 3 && tables.get(0).rows().get(0).cells().size() == 3);
        assertTrue(blocks.get(blocks.size() - 1) instanceof Paragraph);
        byte[] docx = Packages.write(read(pdf(source()), RECOVER).document(), DocumentFormat.DOCX);
        assertTrue(docx.length > 500);
        PortableDocument back = Packages.read(docx, DocumentFormat.DOCX);
        assertEquals(words(source().sections().get(0).blocks()).replace("•", ""), words(back.sections().stream().flatMap(section -> section.blocks().stream()).toList()).replace("•", ""));
        assertFalse(blocks(read(pdf(source()), PdfReadOptions.DEFAULT)).stream().anyMatch(block -> block instanceof Heading || block instanceof ListBlock || block instanceof TableBlock),
                "the default reader stays plain");
    }

    @Test
    void dropsRepeatedFootersAndRecoversImages() throws IOException {
        List<Block> pages = new ArrayList<>();
        for (int page = 0; page < 4; page++) {
            pages.add(new Paragraph(new TextRun("Page " + page + ": " + repeat("Gamma"))));
            if (page < 3) {
                pages.add(new PageBreak());
            }
        }
        ReadResult footer = read(pdf(new PortableDocument(new DocumentMetadata(), new Section(pages).withFooter(new HeaderFooter(List.<Block>of(new Paragraph(new TextRun("Confidential"))))))),
                RECOVER);
        String text = allText(blocks(footer));
        assertTrue(!text.contains("Confidential") && text.contains("Gamma") && footer.warnings().stream().anyMatch(warning -> warning.message().contains("header and footer")));
        List<Block> blocks = blocks(read(pdf(new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(new TextRun("Before the picture")),
                new ImageBlock(PIXEL, ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(60)), new Paragraph(new TextRun("After the picture")))))), RECOVER));
        assertTrue(blocks.size() == 3 && blocks.get(0) instanceof Paragraph && blocks.get(1) instanceof ImageBlock image && image.mediaType() == ImageMediaType.PNG && blocks.get(2) instanceof Paragraph);
        ImageBlock image = (ImageBlock) blocks.get(1);
        assertTrue(Math.abs(image.width().points() - 100) < 1 && Math.abs(image.height().points() - 60) < 1);
        ImageMetadata meta = ImageMetadataReader.read(image.data(), ImageMediaType.PNG);
        assertTrue(meta.pixelWidth() == 1 && meta.pixelHeight() == 1, "the re-encoded PNG is valid");
        byte[] form = handMade("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 7 0 R >> /XObject << /Fm1 5 0 R >> >> >>",
                stream("", "BT /F1 12 Tf 72 780 Td (Text at the top) Tj ET q 1 0 0 1 100 500 cm /Fm1 Do Q"),
                stream("/Type /XObject /Subtype /Form /BBox [0 0 100 50] /Resources << /XObject << /Im1 6 0 R >> >>", "q 100 0 0 50 0 0 cm /Im1 Do Q"),
                stream("/Type /XObject /Subtype /Image /Width 1 /Height 1 /ColorSpace /DeviceRGB /BitsPerComponent 8", "ÿ\u0000\u0000"),
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
        List<Block> fromForm = blocks(read(form, RECOVER));
        assertTrue(fromForm.size() == 2 && fromForm.get(0) instanceof Paragraph && fromForm.get(1) instanceof ImageBlock formImage && formImage.mediaType() == ImageMediaType.PNG,
                "an image in a form");
    }

    @Test
    void keepsListsAndJoinsBlocksAcrossPages() throws IOException {
        PortableDocument lists = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new ListBlock("bul", List.of(new ListItem(new Paragraph(new TextRun("deep a"))), new ListItem(new Paragraph(new TextRun("deep b"))))).withNestingLevel(2),
                new ListBlock("bul", List.of(new ListItem(new Paragraph(new TextRun("flat c")))))))).withNumbering(List.of(all("bul", ListKind.BULLET)));
        String listText = of(blocks(read(pdf(lists), RECOVER)), ListBlock.class).stream().flatMap(PdfStructureTest::texts).collect(Collectors.joining());
        assertTrue(listText.contains("deep a") && listText.contains("deep b") && listText.contains("flat c"), listText);
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < 30; index++) {
            blocks.add(new Heading(HeadingLevel.LEVEL2, new TextRun("Section " + index)));
            blocks.add(new Paragraph(new TextRun(IntStream.range(0, 140 + index).mapToObj(n -> "word" + (n % 13)).collect(Collectors.joining(" ")) + ".")));
        }
        blocks.add(new TableBlock(IntStream.range(0, 70).mapToObj(r -> new TableRow(new TableCell("Line " + r), new TableCell("x"), new TableCell(String.valueOf(r)))).toList()));
        ReadResult result = read(pdf(new PortableDocument(new DocumentMetadata(), new Section(blocks))), RECOVER);
        List<Block> recovered = blocks(result);
        assertEquals(1, result.document().sections().size());
        assertEquals(30, of(recovered, Heading.class).size());
        assertEquals(30, of(recovered, Paragraph.class).size(), "paragraphs are not split at pages");
        assertTrue(of(recovered, TableBlock.class).size() == 1 && of(recovered, TableBlock.class).get(0).rows().size() == 70, "the table is joined");
        List<TableRow> prose = IntStream.range(0, 10).mapToObj(index -> new TableRow(new TableCell("Line left " + index + " with some body text"),
                new TableCell("Line right " + index + " with some body text"))).toList();
        ReadResult columns = read(pdf(new PortableDocument(new DocumentMetadata(), new Section(new TableBlock(prose).withBorder(new ParagraphBorder(BorderStyle.NONE))))), RECOVER);
        assertTrue(of(blocks(columns), TableBlock.class).isEmpty(), "columns are not a table");
        String columnText = of(blocks(columns), Paragraph.class).stream().map(p -> runs(p.inlines())).collect(Collectors.joining());
        assertTrue(columnText.lastIndexOf("left") < columnText.indexOf("right") && columns.warnings().stream().anyMatch(warning -> warning.message().contains("multi-column")));
        ReadResult scan = read(pdf(new PortableDocument(new DocumentMetadata(), new Section(new ImageBlock(PIXEL, ImageMediaType.PNG).withWidth(Length.fromPoints(200))
                .withHeight(Length.fromPoints(200))))), RECOVER);
        assertTrue(scan.warnings().stream().anyMatch(warning -> warning.message().contains("OCR")), "a scan is reported");
    }

    @Test
    void readsRealColumns() throws IOException {
        List<Block> paragraphs = IntStream.range(0, 12).mapToObj(index -> (Block) new Paragraph(new TextRun(IntStream.range(0, 70 + index * 3).mapToObj(n -> "column" + index + "x" + (n % 9))
                .collect(Collectors.joining(" ")) + ".")).withStyle(ParagraphStyle.DEFAULT.withSpaceAfter(Length.fromPoints(8)))).toList();
        ReadResult result = read(pdf(new PortableDocument(new DocumentMetadata(), new Section(paragraphs).withTextColumns(2))), RECOVER);
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("multi-column")));
        for (Paragraph paragraph : of(blocks(result), Paragraph.class)) {
            long ids = Stream.of(runs(paragraph.inlines()).split(" ")).filter(word -> !word.isEmpty()).map(word -> word.substring(0, word.indexOf('x'))).distinct().count();
            assertEquals(1, ids, "a recovered paragraph mixes source paragraphs");
        }
    }

    @Test
    void readsHandMadePages() throws IOException {
        ReadResult rotated = read(onePage("BT /F1 12 Tf 72 780 Td (Main text) Tj ET BT /F1 8 Tf 0 1 -1 0 20 400 Tm (Stamp) Tj ET"), RECOVER);
        String text = allText(blocks(rotated));
        assertTrue(text.contains("Main text") && !text.contains("Stamp") && rotated.warnings().stream().anyMatch(warning -> warning.message().contains("rotated")));
        byte[] glyphs = handMade("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
                stream("", "BT /F1 12 Tf 72 780 Td (\\013rst \\014 \\015 o\\016ce) Tj ET"),
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding << /BaseEncoding /WinAnsiEncoding /Differences [11 /fi /nu /alpha /ffi] >> >>");
        String names = allText(blocks(read(glyphs, RECOVER)));
        assertTrue(names.contains("first ν α office"), "glyph names from Differences: " + names);
        assertTrue(allText(blocks(read(onePage("BT /F1 10 Tf 72 700 Td (m) Tj ET BT /F1 6 Tf 79 697 Td (2) Tj ET BT /F1 10 Tf 90 700 Td (and more) Tj ET"), RECOVER)))
                .contains("m2 and more"), "a subscript stays in its line");
        StringBuilder wide = new StringBuilder();
        for (int line = 0; line < 24; line++) {
            int y = 780 - line * 14;
            if (line >= 10 && line < 14) {
                wide.append(String.format("BT /F1 10 Tf 72 %d Td (wide%02d aaa bbb ccc ddd eee fff ggg hhh iii jjj kkk lll mmm nnn ooo ppp qqq rrr sss ttt uuu vvv www xxx) Tj ET ", y, line));
                continue;
            }
            wide.append(String.format("BT /F1 10 Tf 72 %d Td (left%02d aaa bbb ccc ddd eee fff ggg hhh iii jjj kkk) Tj ET ", y, line));
            wide.append(String.format("BT /F1 10 Tf 306 %d Td (right%02d aaa bbb ccc ddd eee fff ggg hhh iii jjj kk) Tj ET ", y, line));
        }
        String around = allText(blocks(read(onePage(wide.toString()), RECOVER)));
        java.util.function.ToIntFunction<String> at = around::indexOf;
        assertTrue(at.applyAsInt("left09") >= 0 && at.applyAsInt("left09") < at.applyAsInt("right00") && at.applyAsInt("right09") < at.applyAsInt("wide10")
                && at.applyAsInt("wide13") < at.applyAsInt("left14") && at.applyAsInt("left23") < at.applyAsInt("right14"), "columns around a wide line");
        StringBuilder narrow = new StringBuilder();
        for (int line = 0; line < 20; line++) {
            int y = 780 - line * 14;
            narrow.append(String.format("BT /F1 10 Tf 72 %d Td (left%02d aaa bbb ccc ddd eee fff ggg hhh iii jjj kkk) Tj ET ", y, line));
            narrow.append(String.format("BT /F1 10 Tf 306 %d Td (right%02d aaa bbb ccc ddd eee fff ggg hhh iii jjj kk) Tj ET ", y, line));
        }
        List<Block> gutter = blocks(read(onePage(narrow.toString()), RECOVER));
        String gutterText = allText(gutter);
        assertTrue(of(gutter, TableBlock.class).isEmpty() && gutterText.indexOf("left19") >= 0 && gutterText.indexOf("left19") < gutterText.indexOf("right00"), "narrow gutter");
    }

    @Test
    void recoversFormulas() throws IOException {
        String content = prose(4) + "BT /F1 10 Tf 200 600 Td (x =) Tj ET 228 602 34 0.5 re f BT /F1 10 Tf 238 610 Td (a+b) Tj ET BT /F1 10 Tf 242 592 Td (2c) Tj ET "
                + "BT /F1 10 Tf 250 520 Td (y = x) Tj ET BT /F1 6 Tf 277 524 Td (2) Tj ET ";
        List<Equation> equations = of(blocks(read(onePage(content), FORMULAS)), Equation.class);
        assertEquals(2, equations.size());
        assertFalse(nodes(equations.get(0), MathFraction.class).isEmpty(), "fraction recovered");
        assertTrue(nodes(equations.get(1), MathScript.class).stream().anyMatch(script -> script.superscript() instanceof MathText text && text.text().equals("2")), "superscript");
        assertTrue(of(blocks(read(onePage(content), RECOVER)), Equation.class).isEmpty(), "formulas are opt-in");
        String chart = prose(4) + "200 470 m 200 580 l S 200 470 m 400 470 l S 196 500 m 204 500 l S 196 520 m 204 520 l S 196 540 m 204 540 l S 196 560 m 204 560 l S "
                + "210 480 m 260 560 l 330 500 l 390 570 l S BT /F1 10 Tf 212 545 Td (y = x) Tj ET BT /F1 6 Tf 239 549 Td (2) Tj ET ";
        assertTrue(of(blocks(read(onePage(chart), FORMULAS)), Equation.class).isEmpty(), "a label inside a chart is not a formula");
        String rules = prose(4) + "72 776.5 200 0.5 re f 72 738 300 0.5 re f 10 10 m 5 c 7 y S";
        assertTrue(of(blocks(read(onePage(rules), FORMULAS)), Equation.class).isEmpty(), "prose with rules stays text");
    }

    @Test
    void recoversFormulasFromOwnPdf() throws IOException {
        List<Equation> all = of(blocks(read(Internals.resource("pdf/own-formula.pdf"), FORMULAS)), Equation.class);
        assertEquals(2, all.size());
        List<MathNode> second = walk(all.get(1).root()).toList();
        assertEquals("∑∫", second.stream().filter(MathNary.class::isInstance).map(node -> String.valueOf(((MathNary) node).operator())).collect(Collectors.joining()));
        assertTrue(second.stream().anyMatch(node -> node instanceof MathRadical radical && radical.degree() instanceof MathText text && text.text().equals("3")), "cube root");
        MathFraction fraction = nodes(all.get(0), MathFraction.class).get(0);
        assertTrue(walk(fraction.numerator()).anyMatch(MathRadical.class::isInstance), "radical in the numerator");
        assertTrue(walk(fraction.numerator()).anyMatch(node -> node instanceof MathScript script && script.superscript() instanceof MathText text && text.text().equals("2")), "b squared");
        assertEquals("2a", walk(fraction.denominator()).filter(MathText.class::isInstance).map(node -> ((MathText) node).text()).collect(Collectors.joining()));
        List<Block> blocks = new ArrayList<>(List.of(new Paragraph(new TextRun(PROSE))));
        for (char op : "∑∏∫∬∮⋃⋂".toCharArray()) {
            blocks.add(new Equation(new MathRow(List.of(new MathText("y"), new MathText("="), new MathNary(op, new MathText("x"), new MathText("0"), new MathText("9"))))));
            blocks.add(new Paragraph(new TextRun(PROSE)));
        }
        blocks.add(new Equation(new MathRow(List.of(new MathText("z"), new MathText("="), new MathRadical(new MathText("w"), new MathText("3"))))));
        List<Equation> equations = of(blocks(read(pdf(new PortableDocument(new DocumentMetadata(), new Section(blocks))), FORMULAS)), Equation.class);
        List<MathNary> found = equations.stream().flatMap(equation -> nodes(equation, MathNary.class).stream()).toList();
        assertEquals("∑∏∫∬∮⋃⋂", found.stream().map(nary -> String.valueOf(nary.operator())).collect(Collectors.joining()), "operators drawn as paths");
        assertTrue(found.stream().allMatch(nary -> nary.lower() != null && nary.upper() != null), "limits of the operators");
        assertTrue(equations.stream().flatMap(equation -> nodes(equation, MathRadical.class).stream()).anyMatch(radical -> radical.degree() instanceof MathText text && text.text().equals("3")));
    }

    @Test
    void readsUnicodeMathItalics() throws IOException {
        String cmap = "/CIDInit /ProcSet findresource begin 12 dict begin begincmap /CMapName /T def 1 begincodespacerange <00> <FF> endcodespacerange 3 beginbfchar "
                + "<41> <D835DC65> <42> <0073> <43> <0069> endbfchar endcmap CMapName currentdict /CMap defineresource pop end end";
        StringBuilder content = new StringBuilder();
        for (int line = 0; line < 4; line++) {
            content.append("BT /F2 10 Tf 72 ").append(780 - line * 14).append(" Td (").append(PROSE).append(") Tj ET ");
        }
        content.append("BT /F1 10 Tf 250 600 Td (A) Tj ET BT /F2 10 Tf 258 600 Td (=) Tj ET BT /F1 10 Tf 268 600 Td (BCn) Tj ET BT /F1 10 Tf 288 600 Td (A) Tj ET");
        byte[] pdf = handMade("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R /F2 7 0 R >> >> >>", stream("", content.toString()),
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /ToUnicode 6 0 R >>", stream("", cmap), "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>");
        List<Equation> equations = of(blocks(read(pdf, FORMULAS)), Equation.class);
        assertEquals(1, equations.size(), "the Unicode math line is an equation");
        List<MathText> texts = nodes(equations.get(0), MathText.class);
        assertTrue(texts.stream().anyMatch(text -> text.text().equals("x") && text.style() == MathTextStyle.ITALIC), "𝑥 becomes x, italic");
        assertTrue(texts.stream().anyMatch(text -> text.text().contains("sin") && text.style() == MathTextStyle.NORMAL), "sin stays upright");
        assertTrue(texts.stream().noneMatch(text -> text.text().indexOf('\uD835') >= 0));
    }
}
