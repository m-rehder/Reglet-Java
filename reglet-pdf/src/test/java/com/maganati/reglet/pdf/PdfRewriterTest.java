package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfFilter;
import com.maganati.reglet.pdf.internal.PdfStreamFilters;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.zip.Deflater;
import org.junit.jupiter.api.Test;

/** Port of PdfRewriterChecks: rewriting and extracting PDF files, and the limits of the parser. */
class PdfRewriterTest {
    private static PortableDocument document() {
        return new PortableDocument(new DocumentMetadata().withTitle("Rewritten").withAuthor("Me").withLanguage("en-US"),
                new Section(List.<Block>of(new Heading(HeadingLevel.LEVEL1, new TextRun("Heading")), new Paragraph(List.of(new Bookmark("mark"), new TextRun("Body"))))));
    }

    private static byte[] write(PortableDocument document, PdfEncryptionOptions encryption) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withEncryption(encryption));
        return buffer.toByteArray();
    }

    private static String latin(byte[] bytes) {
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    private static List<String> texts(byte[] pdf) throws IOException {
        return new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
    }

    private static byte[] build(Map<Integer, String> objects) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        Map<Integer, Integer> offsets = new TreeMap<>();
        for (Map.Entry<Integer, String> entry : new TreeMap<>(objects).entrySet()) {
            offsets.put(entry.getKey(), builder.length());
            builder.append(entry.getKey()).append(" 0 obj\n").append(entry.getValue()).append("\nendobj\n");
        }
        int size = objects.keySet().stream().mapToInt(Integer::intValue).max().orElse(0) + 1;
        int xref = builder.length();
        builder.append("xref\n0 ").append(size).append("\n0000000000 65535 f \n");
        for (int number = 1; number < size; number++) {
            builder.append(offsets.containsKey(number) ? String.format("%010d 00000 n \n", offsets.get(number)) : "0000000000 00000 f \n");
        }
        builder.append("trailer << /Size ").append(size).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return builder.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static String stream(String text) {
        return "<< /Length " + text.length() + " >>\nstream\n" + text + "\nendstream";
    }

    private static Map<Integer, String> twoPages(String firstExtra, String secondType) {
        Map<Integer, String> objects = new HashMap<>();
        objects.put(1, "<< /Type /Catalog /Pages 2 0 R >>");
        objects.put(2, "<< /Type /Pages /Kids [3 0 R 4 0 R] /Count 2 >>");
        objects.put(3, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 99 99] /Contents 5 0 R " + firstExtra + " >>");
        objects.put(4, "<< " + secondType + " /Parent 2 0 R /MediaBox [0 0 99 99] /Contents 6 0 R >>");
        objects.put(5, stream("BT (ONE) Tj ET"));
        objects.put(6, stream("BT (SECRETPAGE) Tj ET"));
        return objects;
    }

    private static Map<Integer, String> twoPages(String firstExtra) {
        return twoPages(firstExtra, "/Type /Page");
    }

    private static String extractFirst(Map<Integer, String> objects) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfPageOperations.extract(new ByteArrayInputStream(build(objects)), 1, 1, output);
        return latin(output.toByteArray());
    }

    @Test
    void preservesContentAndReplacesMetadata() throws IOException {
        byte[] source = write(document(), null);
        assertTrue(latin(source).contains("/Outlines"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(source), output);
        byte[] rewritten = output.toByteArray();
        assertTrue(latin(rewritten).contains("/Outlines"));
        assertEquals(texts(source), texts(rewritten));
        PdfFile.load(rewritten);
        ByteArrayOutputStream replaced = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(source), replaced, new DocumentMetadata().withTitle("New").withAuthor("New").withLanguage("en-US"), PdfReadOptions.DEFAULT);
        PortableDocument read = new PdfDocumentReader().read(new ByteArrayInputStream(replaced.toByteArray())).document();
        assertTrue("New".equals(read.metadata().title()) && "New".equals(read.metadata().author()));
        String text = latin(replaced.toByteArray());
        assertTrue(!text.contains("Rewritten") && text.contains("<dc:title>") && text.contains("New") && text.contains("/Outlines"));
        assertEquals(texts(source), texts(replaced.toByteArray()));
    }

    @Test
    void decryptsEncryptedSource() throws IOException {
        byte[] source = write(document(), new PdfEncryptionOptions().withUserPassword("user"));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(source), output, PdfReadOptions.DEFAULT.withPassword("user"));
        assertFalse(latin(output.toByteArray()).contains("/Encrypt"));
        List<String> text = texts(output.toByteArray());
        assertTrue(text.size() == 1 && text.get(0).contains("Body"));
    }

    @Test
    void extractLeavesOtherPagesOut() throws IOException {
        Map<Integer, String> field = twoPages("/Annots [7 0 R]");
        field.put(4, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 99 99] /Contents 6 0 R /Annots [8 0 R] >>");
        field.put(7, "<< /Type /Annot /Subtype /Widget /Rect [0 0 9 9] /Parent 9 0 R /P 3 0 R >>");
        field.put(8, "<< /Type /Annot /Subtype /Widget /Rect [0 0 9 9] /Parent 9 0 R /AP << /N 10 0 R >> >>");
        field.put(9, "<< /FT /Tx /T (name) /V (SECRETVALUE) /Kids [7 0 R 8 0 R] >>");
        field.put(10, stream("BT (SECRETLOOK) Tj ET"));
        String fromField = extractFirst(field);
        assertTrue(fromField.contains("ONE") && !fromField.contains("SECRET"), "a shared field tree stays out");
        Map<Integer, String> withoutType = twoPages("/Annots [7 0 R]", "");
        withoutType.put(7, "<< /Type /Annot /Subtype /Link /Rect [0 0 9 9] /P 4 0 R >>");
        assertFalse(extractFirst(withoutType).contains("SECRET"), "a page without /Type stays out");
        Map<Integer, String> comment = twoPages("/Annots [7 0 R]");
        comment.put(7, "<< /Type /Annot /Subtype /Text /Rect [0 0 9 9] /IRT 8 0 R >>");
        comment.put(8, "<< /Type /Annot /Subtype /Text /Rect [0 0 9 9] /Contents (SECRETNOTE) >>");
        assertFalse(extractFirst(comment).contains("SECRET"), "a comment of another page stays out");
        Map<Integer, String> popup = twoPages("/Annots [7 0 R 8 0 R]");
        popup.put(7, "<< /Type /Annot /Subtype /Text /Rect [0 0 9 9] /Popup 8 0 R >>");
        popup.put(8, "<< /Type /Annot /Subtype /Popup /Rect [0 0 9 9] /Parent 7 0 R >>");
        String linked = extractFirst(popup);
        assertTrue(linked.contains("/Popup ") && linked.contains("/Parent "), "a popup on the page stays linked");
    }

    @Test
    void survivesDeepOutlines() {
        for (int depth : new int[] {27_000, 28_000}) {
            Map<Integer, String> objects = twoPages("");
            objects.put(1, "<< /Type /Catalog /Pages 2 0 R /Outlines 7 0 R >>");
            objects.put(7, "<< /First 8 0 R >>");
            for (int index = 0; index < depth; index++) {
                objects.put(8 + index, "<< /Title (x) /Dest [3 0 R /XYZ 0 0 0]" + (index < depth - 1 ? " /First " + (9 + index) + " 0 R" : "") + " >>");
            }
            try {
                extractFirst(objects);
            } catch (DocumentValidationException | IOException expected) {
                // Too deep for this stack: a reported error instead of a dead process.
            }
        }
    }

    @Test
    void keepsForeignNamesAndNumbersAndRejectsBrokenFiles() throws IOException {
        Map<Integer, String> objects = twoPages("");
        objects.put(1, "<< /Type /Catalog /Pages 2 0 R /A 0.00000123 /B 1.7976931348623157 /C 123456789.123456 /D /N#C3#A4me /E -0.5 >>");
        objects.put(5, "<< /Length 14 /Nm /Gr#C3#B6 /Key#E4 1 >>\nstream\nBT (ONE) Tj ET\nendstream");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        PdfRewriter.rewrite(new ByteArrayInputStream(build(objects)), output);
        String text = latin(output.toByteArray());
        for (String expected : List.of("/A 0.00000123 ", "/B 1.7976931348623157 ", "/C 123456789.123456 ", "/D /N#C3#A4me ", "/E -0.5 ", "/Nm /Gr#C3#B6 ", "/Key#E4 ")) {
            assertTrue(text.contains(expected), expected);
        }
        for (Map<Integer, String> broken : List.of(Map.of(1, "[1 2 3]"), Map.of(2, "<< >>"), Map.of(1, "<< /Type /Catalog >>"))) {
            ByteArrayOutputStream rejected = new ByteArrayOutputStream();
            assertThrows(DocumentValidationException.class, () -> PdfRewriter.rewrite(new ByteArrayInputStream(build(broken)), rejected));
            assertEquals(0, rejected.size(), "a rejected file writes nothing");
        }
        Map<Integer, String> partial = twoPages("");
        partial.put(1, "<< /Type /Catalog /Pages 2 0 R /Broken 7 0 R >>");
        partial.put(7, "<< /A [ >>");
        ByteArrayOutputStream failed = new ByteArrayOutputStream();
        assertThrows(DocumentValidationException.class, () -> PdfRewriter.rewrite(new ByteArrayInputStream(build(partial)), failed));
        assertEquals(0, failed.size(), "a failed rewrite leaves the destination empty");
    }

    @Test
    void followsLongUpdateChains() throws IOException {
        StringBuilder builder = new StringBuilder(latin(build(twoPages(""))));
        int previous = Integer.parseInt(builder.toString().split("startxref\n")[1].split("\n")[0]);
        for (int section = 0; section < 200; section++) {
            int offset = builder.length();
            builder.append("xref\n0 0\ntrailer << /Size 7 /Root 1 0 R /Prev ").append(previous).append(" >>\n");
            previous = offset;
        }
        builder.append("startxref\n").append(previous).append("\n%%EOF\n");
        assertEquals(2, new PdfDocumentReader().readPageTexts(
                new ByteArrayInputStream(builder.toString().getBytes(StandardCharsets.ISO_8859_1))).size());
    }

    private static byte[] objectStreamPdf(int streams, int padding) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        Map<Integer, int[]> entries = new HashMap<>();
        java.util.function.BiConsumer<Integer, String> add = (number, body) -> {
            entries.put(number, new int[] {1, builder.length(), 0});
            builder.append(number).append(" 0 obj\n").append(body).append("\nendobj\n");
        };
        add.accept(1, "<< /Type /Catalog /Pages 2 0 R >>");
        add.accept(2, "<< /Type /Pages /Kids [] /Count 0 >>");
        for (int index = 0; index < streams; index++) {
            String head = (100 + index) + " 0 ";
            String data = head + " ".repeat(padding) + "<<>>";
            add.accept(10 + index, "<< /Type /ObjStm /N 1 /First " + (head.length() + padding) + " /Length " + data.length() + " >>\nstream\n" + data + "\nendstream");
            entries.put(100 + index, new int[] {2, 10 + index, 0});
        }
        int size = 100 + streams + 1;
        int xref = builder.length();
        entries.put(size, new int[] {1, xref, 0});
        StringBuilder table = new StringBuilder();
        for (int number = 0; number <= size; number++) {
            int[] entry = entries.getOrDefault(number, new int[3]);
            int a = entry[1];
            table.append((char) entry[0]).append((char) ((a >> 24) & 255)).append((char) ((a >> 16) & 255)).append((char) ((a >> 8) & 255)).append((char) (a & 255))
                    .append((char) (entry[2] >> 8)).append((char) (entry[2] & 255));
        }
        builder.append(size).append(" 0 obj\n<< /Type /XRef /Size ").append(size + 1).append(" /W [1 4 2] /Root 1 0 R /Length ").append(table.length()).append(" >>\nstream\n")
                .append(table).append("\nendstream\nendobj\nstartxref\n").append(xref).append("\n%%EOF\n");
        return builder.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void limitsObjectStreams() {
        PdfFile file = PdfFile.load(objectStreamPdf(2, 1000));
        file.objectStreamBudget = 1500;
        file.object(100);
        assertThrows(DocumentValidationException.class, () -> file.object(101), "the object streams exceed their common limit");
        assertInstanceOf(PdfDictionary.class, PdfFile.load(objectStreamPdf(2, 1000)).object(101));
    }

    @Test
    void reportsCorruptFlateStreams() {
        Deflater deflater = new Deflater(Deflater.BEST_COMPRESSION);
        deflater.setInput("a".repeat(500).getBytes(StandardCharsets.US_ASCII));
        deflater.finish();
        byte[] buffer = new byte[1024];
        byte[] valid = Arrays.copyOf(buffer, deflater.deflate(buffer));
        Random random = new Random(3);
        for (int round = 0; round < 20_000; round++) {
            byte[] data = valid.clone();
            for (int flips = random.nextInt(1, 4); flips > 0; flips--) {
                data[random.nextInt(data.length)] ^= (byte) random.nextInt(1, 256);
            }
            byte[] cut = Arrays.copyOf(data, random.nextInt(1, data.length + 1));
            try {
                PdfStreamFilters.decode(cut, List.of(new PdfFilter("FlateDecode", null)));
            } catch (DocumentValidationException expected) {
                // A reported error; anything else fails the test.
            }
        }
        assertDoesNotThrow(() -> PdfStreamFilters.decode(valid, List.of(new PdfFilter("FlateDecode", null))));
    }
}
