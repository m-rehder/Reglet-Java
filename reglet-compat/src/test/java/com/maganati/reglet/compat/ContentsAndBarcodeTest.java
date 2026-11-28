package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Barcode;
import com.maganati.reglet.BarcodeSymbology;
import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.QrErrorCorrection;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.QrEncoder;
import com.maganati.reglet.internal.xml.XElement;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Ports of TableOfContentsChecks (Z04) and BarcodeChecks (ADR-0023). */
class ContentsAndBarcodeTest {
    // --- TableOfContentsChecks -----------------------------------------------------------------------------------

    private static PortableDocument contents() {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents().withTitle("Contents").withMaxLevel(2), new Heading(HeadingLevel.LEVEL1, new TextRun("First")),
                new Paragraph(new TextRun("body")), new Heading(HeadingLevel.LEVEL2, new TextRun("Second")), new Heading(HeadingLevel.LEVEL4, new TextRun("Deep")))));
    }

    private static List<String> pages(PortableDocument document) throws IOException {
        return DocumentReader.readPdfPages(new ByteArrayInputStream(Packages.write(document, DocumentFormat.PDF)));
    }

    @Test
    void writesTheContentsInEveryFormat() throws IOException {
        String body = Packages.readText(Packages.write(contents(), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(body.contains("w:fldChar") && body.contains("w:instrText") && body.contains("TOC") && body.contains(">First<") && body.contains(">Second<") && body.contains(">Contents<"));
        assertEquals(1, Xml.count(body, ">Deep<"), "a level above MaxLevel is excluded");
        String content = Packages.readText(Packages.write(contents(), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("<text:table-of-content") && content.contains("<text:index-body>") && content.contains(">First<") && content.contains(">Second<"));
        assertEquals(1, Xml.count(content, ">Deep<"));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(contents(), pdf, DocumentFormat.PDF);
        String drawn = PdfStreams.decompress(pdf.toByteArray());
        assertTrue(drawn.contains("(First)") && drawn.contains("(Second)") && Xml.count(drawn, "(Deep)") == 1 && drawn.contains("(1)"));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("without page numbers")));
        assertThrows(IllegalArgumentException.class, () -> new TableOfContents().withMaxLevel(0));
        assertThrows(IllegalArgumentException.class, () -> new TableOfContents().withMaxLevel(7));
    }

    @Test
    void includesTableHeadingsInOfficeIndexes() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents().withMaxLevel(2),
                new TableBlock(List.of(new TableRow(new TableCell(new Heading(HeadingLevel.LEVEL2, new TextRun("Cell heading")))))))));
        String docx = Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(Xml.parse(docx).value().contains("Cell heading") && Xml.count(docx, ">Cell heading<") == 2);
        XElement odt = Xml.parse(Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml"));
        assertTrue(Xml.named(odt, "index-body").get(0).value().contains("Cell heading"));
    }

    @Test
    void rendersTableHeadingsInPdf() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents(), new Heading(HeadingLevel.LEVEL1, new TextRun("Before")),
                new PageBreak(), new TableBlock(List.of(new TableRow(new TableCell(new Heading(HeadingLevel.LEVEL2, new TextRun("In cell")))))), new Heading(HeadingLevel.LEVEL1, new TextRun("After")))));
        String pdf = new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        List<String> pages = pages(document);
        assertTrue(pages.size() == 2 && pages.get(1).contains("In cell") && pdf.contains("/Title (In cell)") && pdf.contains("(_Toc1)"));
        assertTrue(pages.get(0).contains("In cell") && pages.get(0).contains("2"), "the contents shows the cell heading's page");

        List<TableRow> rows = new ArrayList<>();
        for (int index = 0; index < 100; index++) {
            rows.add(new TableRow(new TableCell("row")));
        }
        rows.add(new TableRow(new TableCell(new Heading(HeadingLevel.LEVEL2, new TextRun("Late heading")))));
        PortableDocument late = new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents(), new TableBlock(rows), new Heading(HeadingLevel.LEVEL1, new TextRun("Following")))));
        String latePdf = new String(Packages.write(late, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
        List<String> latePages = pages(late);
        int headingPage = 0;
        for (int index = 1; index < latePages.size(); index++) {
            if (latePages.get(index).contains("Late heading")) {
                headingPage = index;
                break;
            }
        }
        assertTrue(headingPage > 0 && latePages.get(0).contains(String.valueOf(headingPage + 1)), "the contents shows the later page");
        assertTrue(latePdf.contains("(_Toc0)") && latePdf.contains("(_Toc1)") && latePdf.contains("/Title (Late heading)") && latePdf.contains("/Title (Following)"));

        TableBlock nested = new TableBlock(List.of(new TableRow(new TableCell(new TableBlock(List.of(new TableRow(new TableCell(new Heading(HeadingLevel.LEVEL2, new TextRun("Nested"))))))))));
        PortableDocument nestedDocument = new PortableDocument(new DocumentMetadata(), new Section(List.of(new TableOfContents(), new Heading(HeadingLevel.LEVEL1, new TextRun("Before")),
                new PageBreak(), nested, new Heading(HeadingLevel.LEVEL1, new TextRun("After")))));
        assertTrue(new String(Packages.write(nestedDocument, DocumentFormat.PDF), StandardCharsets.ISO_8859_1).contains("/Title (Nested)"));
        assertTrue(pages(nestedDocument).get(0).contains("Nested"));
    }

    @Test
    void usesTheStartPageForASplitHeading() throws IOException {
        Heading heading = new Heading(HeadingLevel.LEVEL1, new TextRun("ONE TWO THREE FOUR FIVE SIX").withFontSize(Length.fromPoints(30)));
        Section section = new Section(List.<Block>of(new TableOfContents(), new PageBreak(), heading)).withPageSize(new PageSize(Length.fromPoints(200), Length.fromPoints(100)))
                .withMargins(new PageMargins(Length.fromPoints(10)));
        List<String> pages = pages(new PortableDocument(new DocumentMetadata(), section));
        int first = 0;
        for (int index = 1; index < pages.size(); index++) {
            if (pages.get(index).contains("ONE")) {
                first = index;
                break;
            }
        }
        assertTrue(first > 0 && first < pages.size() - 1, "the heading starts on one page and continues on a later one");
        String number = String.valueOf(first + 1);
        assertTrue(pages.subList(0, first).stream().anyMatch(page -> page.contains(number)), "the contents reports the page where the heading starts");
    }

    // --- BarcodeChecks -------------------------------------------------------------------------------------------

    private static final String BARCODE = "com.maganati.reglet.Barcode";

    private static String[] table(String name) {
        return (String[]) Internals.field(BARCODE, name);
    }

    /** The dark modules of a barcode shape, without the quiet zone. */
    private static String bits(DrawingShape shape, double module, int quiet) {
        char[] bits = new char[(int) Math.round(shape.width().points() / module) - 2 * quiet];
        Arrays.fill(bits, '0');
        List<ShapePathStep> steps = shape.path();
        for (int index = 0; index < steps.size(); index += 5) {
            int from = (int) Math.round(steps.get(index).x().points() / module) - quiet;
            int to = (int) Math.round(steps.get(index + 1).x().points() / module) - quiet;
            for (int x = from; x < to; x++) {
                bits[x] = '1';
            }
        }
        return new String(bits);
    }

    @Test
    void code128TableAndValues() {
        String[] table = table("CODE128_PATTERNS");
        assertEquals(107, table.length);
        for (int index = 0; index < 106; index++) {
            assertTrue(table[index].length() == 6 && table[index].chars().map(c -> c - '0').sum() == 11, "symbol " + index);
        }
        assertTrue(table[106].equals("2331112") && table[106].chars().map(c -> c - '0').sum() == 13);
        assertEquals(107, Arrays.stream(table).distinct().count());
        Object[][] cases = {{"ABC", new int[] {104, 33, 34, 35}}, {"12345678", new int[] {105, 12, 34, 56, 78}}, {"12345", new int[] {104, 17, 99, 23, 45}},
                {"ab12", new int[] {104, 65, 66, 17, 18}}, {"A\tb", new int[] {104, 33, 98, 73, 66}}, {"\tA", new int[] {103, 73, 33}},
                {"AB1234ab", new int[] {104, 33, 34, 99, 12, 34, 100, 65, 66}}};
        for (Object[] test : cases) {
            List<Integer> values = Barcode.code128Values((String) test[0]);
            int[] body = values.subList(0, values.size() - 2).stream().mapToInt(Integer::intValue).toArray();
            assertTrue(Arrays.equals((int[]) test[1], body), test[0] + ": " + Arrays.toString(body));
            int sum = body[0];
            for (int index = 1; index < body.length; index++) {
                sum += index * body[index];
            }
            assertTrue(values.get(values.size() - 2) == sum % 103 && values.get(values.size() - 1) == 106, "check symbol and stop of " + test[0]);
        }
    }

    @Test
    void eanCheckDigitsAndLayout() {
        assertEquals(1, Barcode.eanCheckDigit("400638133393"));
        assertEquals(2, Barcode.eanCheckDigit("003600029145"));
        assertEquals(4, Barcode.eanCheckDigit("9638507"));
        String[] eanL = table("EAN_L");
        String[] eanG = table("EAN_G");
        String[] eanParity = table("EAN_PARITY");
        Object[][] cases = {{BarcodeSymbology.EAN13, "4006381333931", 13}, {BarcodeSymbology.EAN13, "400638133393", 13}, {BarcodeSymbology.EAN8, "96385074", 8},
                {BarcodeSymbology.EAN8, "9638507", 8}};
        for (Object[] test : cases) {
            String text = (String) test[1];
            int length = (int) test[2];
            DrawingShape shape = Barcode.create((BarcodeSymbology) test[0], text, Length.fromPoints(1), Length.fromPoints(30), null, 9, null);
            String bits = bits(shape, 1, 9);
            int half = length / 2;
            assertEquals(length == 13 ? 95 : 67, bits.length());
            assertTrue(bits.startsWith("101") && bits.endsWith("101") && bits.substring(3 + 7 * half, 3 + 7 * half + 5).equals("01010"), "guard patterns " + length);
            String full = text.length() == length ? text : text + Barcode.eanCheckDigit(text);
            String parity = length == 13 ? eanParity[full.charAt(0) - '0'] : "LLLL";
            String digits = length == 13 ? full.substring(1) : full;
            for (int index = 0; index < length - (length == 13 ? 1 : 0); index++) {
                int at = index < half ? 3 + 7 * index : 3 + 7 * half + 5 + 7 * (index - half);
                int digit = digits.charAt(index) - '0';
                String expected = index >= half ? eanL[digit].chars().mapToObj(c -> c == '0' ? "1" : "0").collect(Collectors.joining())
                        : parity.charAt(index) == 'L' ? eanL[digit] : eanG[digit];
                assertEquals(expected, bits.substring(at, at + 7), "EAN-" + length + " digit " + index);
            }
            assertTrue(shape.altText().equals(text) && shape.kind() == ShapeKind.FREEFORM);
        }
        DrawingShape code = Barcode.create(BarcodeSymbology.CODE128, "ABC", Length.fromPoints(1), Length.fromPoints(10), null, null, null);
        assertEquals(11 * 5 + 13 + 20, code.width().points(), 1e-9, "symbols plus a quiet zone of 10 modules per side");
        assertTrue(Math.abs(code.height().points() - 10) < 1e-9 && Color.BLACK.equals(code.fill()));
    }

    @Test
    void qrCapacitiesAndLayout() {
        int[][] capacities = {{1, 17, 14, 11, 7}, {10, 271, 213, 151, 119}, {40, 2953, 2331, 1663, 1273}};
        for (int[] row : capacities) {
            for (int level = 0; level < 4; level++) {
                int bits = QrEncoder.dataCodewords(row[0], QrErrorCorrection.values()[level]) * 8 - 4 - (row[0] < 10 ? 8 : 16);
                assertEquals(row[level + 1], bits / 8, "version " + row[0] + " level " + level);
            }
        }
        Object[][] sizes = {{17, QrErrorCorrection.LOW, 21}, {18, QrErrorCorrection.LOW, 25}, {14, QrErrorCorrection.MEDIUM, 21}, {15, QrErrorCorrection.MEDIUM, 25},
                {2953, QrErrorCorrection.LOW, 177}, {1273, QrErrorCorrection.HIGH, 177}};
        for (Object[] size : sizes) {
            assertEquals(size[2], QrEncoder.encode("x".repeat((int) size[0]), (QrErrorCorrection) size[1]).length, size[0] + " bytes at " + size[1]);
        }
        assertTrue(QrEncoder.alignmentPositions(1).isEmpty());
        Object[][] alignments = {{2, "6,18"}, {7, "6,22,38"}, {14, "6,26,46,66"}, {32, "6,34,60,86,112,138"}, {40, "6,30,58,86,114,142,170"}};
        for (Object[] alignment : alignments) {
            assertEquals(alignment[1], QrEncoder.alignmentPositions((int) alignment[0]).stream().map(String::valueOf).collect(Collectors.joining(",")));
        }
        assertEquals(21, QrEncoder.encode("0123456789", QrErrorCorrection.LOW).length);
        assertEquals(21, QrEncoder.encode("HELLO WORLD", QrErrorCorrection.QUARTILE).length);
        assertEquals(21, QrEncoder.encode("héllo €", QrErrorCorrection.LOW).length);
        boolean[][] grid = QrEncoder.encode("Reglet", QrErrorCorrection.MEDIUM);
        int size = grid.length;
        for (int[] center : new int[][] {{3, 3}, {size - 4, 3}, {3, size - 4}}) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dx = -3; dx <= 3; dx++) {
                    assertEquals(Math.max(Math.abs(dx), Math.abs(dy)) != 2, grid[center[1] + dy][center[0] + dx], "finder pattern");
                }
            }
        }
        for (int index = 8; index < size - 8; index++) {
            assertTrue(grid[6][index] == (index % 2 == 0) && grid[index][6] == (index % 2 == 0), "timing pattern");
        }
        assertTrue(grid[size - 8][8], "dark module");
        DrawingShape shape = Barcode.create(BarcodeSymbology.QR_CODE, "Reglet", Length.fromPoints(2), null, null, null, QrErrorCorrection.MEDIUM);
        assertTrue(Math.abs(shape.width().points() - (size + 8) * 2) < 1e-9 && Math.abs(shape.height().points() - shape.width().points()) < 1e-9 && shape.altText().equals("Reglet"));
        assertEquals(42, Barcode.create(BarcodeSymbology.QR_CODE, "x", Length.fromPoints(2), null, null, 0, QrErrorCorrection.MEDIUM).width().points());
    }

    @Test
    void rejectsInvalidBarcodeContent() {
        List<Supplier<DrawingShape>> invalid = List.of(() -> Barcode.create(BarcodeSymbology.EAN13, "12345"), () -> Barcode.create(BarcodeSymbology.EAN13, "400638133393A"),
                () -> Barcode.create(BarcodeSymbology.EAN13, "4006381333932"), () -> Barcode.create(BarcodeSymbology.EAN8, "123456"),
                () -> Barcode.create(BarcodeSymbology.CODE128, ""), () -> Barcode.create(BarcodeSymbology.CODE128, "ä"),
                () -> Barcode.create(BarcodeSymbology.CODE128, "A", Length.ZERO, null, null, null, null), () -> Barcode.create(BarcodeSymbology.QR_CODE, ""),
                () -> Barcode.create(BarcodeSymbology.QR_CODE, "x".repeat(2954), null, null, null, null, QrErrorCorrection.LOW));
        for (Supplier<DrawingShape> make : invalid) {
            assertThrows(IllegalArgumentException.class, make::get);
        }
        assertThrows(NullPointerException.class, () -> Barcode.create(null, "A")); // C#: an undefined enum value
    }

    @Test
    void writesBarcodesInEveryFormat() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(Barcode.create(BarcodeSymbology.CODE128, "Reglet-0023"),
                Barcode.create(BarcodeSymbology.EAN13, "4006381333931"), Barcode.create(BarcodeSymbology.QR_CODE, "https://example.org/"), new Paragraph(new TextRun("after")))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = DocumentWriter.write(document, buffer, format);
            assertFalse(result.hasWarnings(), format + ": " + result.warnings());
            if (format != DocumentFormat.PDF) {
                List<DrawingShape> shapes = Packages.read(buffer.toByteArray(), format).sections().get(0).blocks().stream().filter(DrawingShape.class::isInstance)
                        .map(DrawingShape.class::cast).toList();
                assertTrue(shapes.size() == 3 && shapes.get(0).altText().equals("Reglet-0023"), format.toString());
            }
        }
    }
}
