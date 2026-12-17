package com.maganati.reglet.doc;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.internal.CompoundFile;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;

/**
 * Port of DocChecks; the file is the RTF sample saved as Word 97–2003 by LibreOffice. The reader is compared with .NET on
 * real and damaged files, see PORTING.md.
 */
class DocTest {
    private static byte[] sample() throws IOException {
        try (InputStream input = DocTest.class.getResourceAsStream("/doc/sample-libreoffice.doc")) {
            return input.readAllBytes();
        }
    }

    private static ReadResult read(byte[] bytes) {
        try {
            return new DocDocumentReader().read(new ByteArrayInputStream(bytes));
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static List<Block> blocks(byte[] bytes) {
        return read(bytes).document().sections().get(0).blocks();
    }

    private static <T> List<T> of(List<?> values, Class<T> type) {
        return values.stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static <T> T first(List<?> values, Class<T> type) {
        return of(values, type).get(0);
    }

    private static String text(List<Inline> inlines) {
        return of(inlines, TextRun.class).stream().map(TextRun::text).collect(Collectors.joining());
    }

    private static void refused(byte[] bytes, String expected) {
        String message = assertThrows(DocumentValidationException.class, () -> read(bytes)).getMessage();
        assertTrue(message.contains(expected), message);
    }

    @Test
    void readsTheSample() throws IOException {
        ReadResult result = read(sample());
        PortableDocument document = result.document();
        assertEquals(List.of(), result.warnings());
        assertEquals("RTF sample", document.metadata().title());
        assertEquals(2, document.sections().size());
        assertEquals(PageOrientation.LANDSCAPE, document.sections().get(1).orientation());
        assertNull(document.sections().get(1).header());
        Section section = document.sections().get(0);
        assertEquals(1, section.header().blocks().size());
        first(((Paragraph) section.header().blocks().get(0)).inlines(), PageNumberField.class);
        assertEquals(Length.fromCentimeters(2).points(), section.margins().left().points(), 0.5);
        List<Block> blocks = section.blocks();
        assertEquals("Report title", text(((Heading) blocks.get(0)).inlines()));
        Paragraph styled = (Paragraph) blocks.get(1);
        assertTrue(text(styled.inlines()).contains("Grüße – Ελληνικά 日本語 😀"), text(styled.inlines()));
        List<TextRun> runs = of(styled.inlines(), TextRun.class);
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("bold") && run.bold()));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("red 14pt") && Color.fromHex("#CC0000").equals(run.color()) && run.fontSize().points() == 14));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("mono") && "Courier New".equals(run.fontFamily())));
        assertTrue(runs.stream().anyMatch(run -> run.text().equals("2") && run.baseline() == TextBaseline.SUPERSCRIPT));
        assertEquals(TextAlignment.JUSTIFY, styled.style().alignment());
        assertEquals(18, styled.style().leftIndent().points(), 0.1);
        List<Inline> links = ((Paragraph) blocks.get(2)).inlines();
        assertEquals("https://example.com/a?b=1", first(links, Hyperlink.class).target());
        assertTrue(text(((Paragraph) first(links, Footnote.class).blocks().get(0)).inlines()).contains("The footnote text."));
        assertEquals("target", first(links, Bookmark.class).name());
        assertEquals(3, first(blocks, ListBlock.class).items().size());
        TableBlock table = first(blocks, TableBlock.class);
        assertTrue(table.rows().size() == 3 && table.rows().get(0).isHeader());
        assertEquals(2, table.rows().get(1).cells().get(0).columnSpan());
        assertEquals(2, table.rows().get(1).cells().get(1).rowSpan());
        assertEquals(Color.fromHex("#FFEE88"), table.rows().get(1).cells().get(0).background());
        assertTrue(table.rows().get(2).cells().stream().anyMatch(cell -> !of(cell.blocks(), TableBlock.class).isEmpty()), "the nested table");
        assertTrue(of(blocks, Paragraph.class).stream().anyMatch(paragraph -> !of(paragraph.inlines(), InlineImage.class).isEmpty()), "the picture");
        List<Inline> review = of(blocks, Paragraph.class).stream().filter(paragraph -> text(paragraph.inlines()).startsWith("Reviewed")).findFirst().orElseThrow().inlines();
        assertEquals("Ann Example [Check this.]", first(review, Comment.class).author() + " " + first(review, Comment.class).paragraphs());
        assertEquals(List.of(TrackedChangeKind.INSERTION, TrackedChangeKind.DELETION), of(review, TrackedChange.class).stream().map(TrackedChange::kind).toList());
    }

    @Test
    void refusesWhatItCannotRead() throws IOException {
        byte[] source = sample();
        int fib = 512;
        while (source[fib] != (byte) 0xEC || source[fib + 1] != (byte) 0xA5) {
            fib += 512;
        }
        byte[] encrypted = source.clone();
        encrypted[fib + 11] |= 0x01;
        refused(encrypted, "encrypted");
        byte[] word95 = source.clone();
        word95[fib + 2] = 0x65;
        word95[fib + 3] = 0;
        refused(word95, "Word 6");
        refused("{\\rtf1 not a doc}".getBytes(StandardCharsets.US_ASCII), "compound file");
        byte[] version4 = source.clone();
        version4[30] = 12;
        refused(version4, "version 4");
    }

    /** Damaged copies: read, or refused with a {@link DocumentValidationException}; most must still be read. */
    @Test
    void survivesDamagedFiles() throws IOException {
        byte[] source = sample();
        int[] readable = {0};
        for (int seed = 0; seed < 1500; seed++) {
            Random random = new Random(seed);
            byte[] bytes = source.clone();
            for (int change = random.nextInt(1, 8); change > 0; change--) {
                int at = random.nextInt(512, bytes.length);
                switch (random.nextInt(3)) {
                    case 0 -> bytes[at] = (byte) random.nextInt(256);
                    case 1 -> bytes[at] ^= (byte) (1 << random.nextInt(8));
                    default -> Arrays.fill(bytes, at, Math.min(at + random.nextInt(1, 64), bytes.length), (byte) 0xFF);
                }
            }
            byte[] damaged = random.nextInt(10) == 0 ? Arrays.copyOf(bytes, random.nextInt(512, bytes.length)) : bytes;
            assertTimeout(Duration.ofSeconds(5), () -> {
                try {
                    read(damaged);
                    readable[0]++;
                } catch (DocumentValidationException refused) {
                    // That is the other allowed outcome.
                }
            }, "damaged file, seed " + seed);
        }
        assertTrue(readable[0] > 500, "only " + readable[0] + " damaged copies read");
    }

    // A note's text range that starts at CP 0 holds the main text and its own reference: without a guard the note would
    // be written inside itself until the stack runs out.
    @Test
    void survivesANoteThatHoldsItsReference() throws IOException {
        byte[] source = sample();
        byte[] word = CompoundFile.read(source, "WordDocument");
        byte[] table = CompoundFile.read(source, "1Table");
        int counts = 34 + DocFile.u16(word, 32) * 2;
        int pairs = counts + 2 + DocFile.u16(word, counts) * 4 + 2;
        put32(table, DocFile.i32(word, pairs + 3 * 8), -DocFile.i32(word, counts + 2 + 3 * 4));
        assertFalse(blocks(compound(word, table, CompoundFile.read(source, "Data"))).isEmpty());
    }

    private static byte[] compound(byte[] word, byte[] table, byte[] data) {
        List<CompoundFile.Stream> streams = new ArrayList<>(List.of(new CompoundFile.Stream("WordDocument", word), new CompoundFile.Stream("1Table", table)));
        if (data != null) {
            streams.add(new CompoundFile.Stream("Data", data));
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try {
            CompoundFile.write(streams, output);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        return output.toByteArray();
    }

    private static void put16(byte[] data, int at, int value) {
        data[at] = (byte) value;
        data[at + 1] = (byte) (value >> 8);
    }

    private static void put32(byte[] data, int at, int value) {
        put16(data, at, value);
        put16(data, at + 2, value >> 16);
    }

    /** Little-endian bytes: a Short gives two, an Integer four, a byte array itself. */
    private static byte[] bytes(Object... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (Object part : parts) {
            byte[] data;
            if (part instanceof byte[] array) {
                data = array;
            } else if (part instanceof Short value) {
                data = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(value).array();
            } else {
                data = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((Integer) part).array();
            }
            output.writeBytes(data);
        }
        return output.toByteArray();
    }

    private static byte[] hex(String hex) {
        return HexFormat.of().parseHex(hex.replace(" ", ""));
    }

    private record Properties(int cp, byte[] grpprl) {}

    /**
     * A minimal DOC built for a check: compressed text pieces, character and paragraph properties on one FKP page each,
     * FIB table entries and a Data stream.
     */
    private static final class TestDoc {
        final StringBuilder text = new StringBuilder();
        final List<int[]> pieces = new ArrayList<>();
        final List<byte[]> prcs = new ArrayList<>();
        final List<Properties> chpx = new ArrayList<>();
        final List<Properties> papx = new ArrayList<>();
        final Map<Integer, byte[]> tables = new TreeMap<>();
        byte[] data;
        int footnotes;

        TestDoc piece(String content, int prm) {
            pieces.add(new int[] {text.length(), prm});
            text.append(content);
            return this;
        }

        byte[] build() {
            byte[] characters = text.toString().getBytes(StandardCharsets.ISO_8859_1);
            int length = characters.length;
            byte[] word = new byte[1024 + length + 512 + 1024];
            System.arraycopy(characters, 0, word, 1024, length);
            put16(word, 0, 0xA5EC);
            put16(word, 2, 0xC1);
            put16(word, 10, 0x0200);
            put16(word, 32, 14);
            put16(word, 62, 22);
            put32(word, 76, length - footnotes);
            put32(word, 80, footnotes);
            put16(word, 152, 93);
            int pages = (1024 + length + 511) / 512;
            ByteArrayOutputStream table = new ByteArrayOutputStream();
            for (byte[] prc : prcs) {
                table.writeBytes(bytes(new byte[] {1}, (short) prc.length, prc));
            }
            table.writeBytes(bytes(new byte[] {2}, 4 * (pieces.size() + 1) + 8 * pieces.size()));
            pieces.forEach(piece -> table.writeBytes(bytes(piece[0])));
            table.writeBytes(bytes(length));
            pieces.forEach(piece -> table.writeBytes(bytes((short) 0, (1024 + piece[0]) * 2 | 0x40000000, (short) piece[1])));
            put32(word, 158 + 33 * 8, table.size());
            if (!chpx.isEmpty()) {
                int page = pages * 512;
                int at = even(4 * (chpx.size() + 1) + chpx.size());
                for (int index = 0; index < chpx.size(); index++) {
                    byte[] grpprl = chpx.get(index).grpprl();
                    put32(word, page + index * 4, 1024 + chpx.get(index).cp());
                    word[page + 4 * (chpx.size() + 1) + index] = (byte) (at / 2);
                    word[page + at] = (byte) grpprl.length;
                    System.arraycopy(grpprl, 0, word, page + at + 1, grpprl.length);
                    at = even(at + 1 + grpprl.length);
                }
                put32(word, page + chpx.size() * 4, 1024 + length);
                word[page + 511] = (byte) chpx.size();
                tables.put(12, bytes(1024 + chpx.get(0).cp(), 1024 + length, pages));
            }
            if (!papx.isEmpty()) {
                // Every paragraph needs its entry: a run reaches from the previous mark to its own.
                int page = (pages + 1) * 512;
                int at = even(4 * (papx.size() + 1) + 13 * papx.size());
                put32(word, page, 1024);
                for (int index = 0; index < papx.size(); index++) {
                    byte[] grpprl = papx.get(index).grpprl();
                    put32(word, page + (index + 1) * 4, 1024 + papx.get(index).cp() + 1);
                    word[page + 4 * (papx.size() + 1) + 13 * index] = (byte) (at / 2);
                    word[page + at + 1] = (byte) ((2 + grpprl.length + 1) / 2);
                    System.arraycopy(grpprl, 0, word, page + at + 4, grpprl.length);
                    at = even(at + 4 + grpprl.length);
                }
                word[page + 511] = (byte) papx.size();
                tables.put(13, bytes(1024, 1024 + length, pages + 1));
            }
            tables.forEach((entry, content) -> {
                put32(word, 154 + entry * 8, table.size());
                put32(word, 158 + entry * 8, content.length);
                table.writeBytes(content);
            });
            return compound(word, table.toByteArray(), data);
        }

        private static int even(int value) {
            return value + 1 & ~1;
        }
    }

    /** A PICF (68 bytes) and a compressed EMF BLIP that claims {@code size} bytes once inflated. */
    private static byte[] picture(int size) throws IOException {
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(zipped)) {
            zlib.write(new byte[100]);
        }
        byte[] blip = bytes((short) (0x3D4 << 4), (short) 0xF01A, 50 + zipped.size(), new byte[16], size, new byte[24], zipped.size(), new byte[2], zipped.toByteArray());
        byte[] picf = new byte[68];
        put32(picf, 0, 68 + blip.length);
        put16(picf, 4, 68);
        put16(picf, 6, 0x64);
        return bytes(picf, blip);
    }

    // A picture shown a thousand times is decoded once: it claims 200 MB and would otherwise be inflated each time.
    @Test
    void decodesAPictureOnceAndBoundsTheBytes() throws IOException {
        TestDoc doc = new TestDoc().piece("\u0001".repeat(1000) + "\r", 1);
        doc.data = picture(200 << 20);
        doc.prcs.add(hex("5508 01 036A 00000000"));
        assertTimeout(Duration.ofSeconds(20), () -> read(doc.build()));

        TestDoc two = new TestDoc().piece("\u0001", 1).piece("\u0001\r", 3);
        two.data = bytes(doc.data, doc.data);
        two.prcs.add(doc.prcs.get(0));
        two.prcs.add(bytes(hex("5508 01 036A"), doc.data.length));
        refused(two.build(), "decoded-size limit");
    }

    @Test
    void staysFastOnHostileTablesAndSections() {
        TestDoc rows = new TestDoc();
        for (int index = 0; index < 100_000; index++) {
            rows.piece("a\r", 0x130).piece("b\r", 0);
        }
        TestDoc breaks = new TestDoc().piece("\f".repeat(2_000_000) + "\r", 0);
        int sections = 200_000;
        ByteBuffer plc = ByteBuffer.allocate(4 + sections * 16).order(ByteOrder.LITTLE_ENDIAN).putInt(0);
        for (int index = 0; index < sections; index++) {
            plc.putInt(index == sections - 1 ? 2_000_001 : (index + 1) * 10);
        }
        for (int index = 0; index < sections; index++) {
            plc.putShort((short) 0).putInt(-1).putShort((short) 0).putInt(0);
        }
        breaks.tables.put(6, plc.array());
        for (TestDoc doc : List.of(rows, breaks)) {
            assertTimeout(Duration.ofSeconds(20), () -> {
                try {
                    read(doc.build());
                } catch (DocumentValidationException refused) {
                    // More blocks than the limit allows: refused quickly is fine.
                }
            });
        }
    }

    /** The row end of a row: in a table, a row end, and its cell edges (sprmTDefTable). */
    private static byte[] rowEnd(int cells, byte[] more) {
        byte[] definition = new byte[1 + (cells + 1) * 2 + 20 * cells];
        definition[0] = (byte) cells;
        for (int edge = 0; edge <= cells; edge++) {
            put16(definition, 1 + edge * 2, edge * 500);
        }
        return bytes(hex("1624 01 1724 01 08D6"), (short) (definition.length + 1), definition, more);
    }

    // A row end whose properties did not fit its page: the PAPX holds only sprmPHugePapx and the grpprl is in Data.
    @Test
    void readsRowPropertiesFromTheDataStream() {
        byte[] row = rowEnd(12, new byte[0]);
        TestDoc doc = new TestDoc().piece("x\u0007".repeat(12) + "\u0007after\r", 0);
        doc.data = bytes((short) row.length, row);
        for (int cell = 0; cell < 12; cell++) {
            doc.papx.add(new Properties(cell * 2 + 1, hex("1624 01")));
        }
        doc.papx.add(new Properties(24, hex("4666 00000000")));
        doc.papx.add(new Properties(30, new byte[0]));
        TableBlock table = first(blocks(doc.build()), TableBlock.class);
        assertEquals(12, table.rows().get(0).cells().size());
        // The edges are 500 twips apart: 25 points a column. Without the row's definition the reader guesses the widths.
        assertEquals(Collections.nCopies(12, Length.fromPoints(25)), table.columnWidths());
    }

    // A piece that turns bold off (Prm0 sprmCFBold, operand 0) over bold run properties.
    @Test
    void keepsAPiecePropertyOfZero() {
        TestDoc doc = new TestDoc().piece("plain\r", 0x55 << 1);
        doc.chpx.add(new Properties(0, hex("3508 01")));
        assertTrue(of(((Paragraph) blocks(doc.build()).get(0)).inlines(), TextRun.class).stream().noneMatch(run -> Boolean.TRUE.equals(run.bold())));
    }

    @Test
    void showsASymbolInItsFont() {
        TestDoc doc = new TestDoc().piece("a(\r", 0);
        ByteArrayOutputStream fonts = new ByteArrayOutputStream();
        fonts.writeBytes(bytes((short) 2, (short) 0));
        for (String name : List.of("Times New Roman", "Wingdings")) {
            byte[] characters = (name + "\0").getBytes(StandardCharsets.UTF_16LE);
            fonts.write(39 + characters.length);
            fonts.writeBytes(bytes(new byte[39], characters));
        }
        doc.tables.put(15, fonts.toByteArray());
        doc.chpx.add(new Properties(0, new byte[0]));
        doc.chpx.add(new Properties(1, hex("5508 01 096A 0100 4AF0")));
        doc.chpx.add(new Properties(2, new byte[0]));
        List<TextRun> runs = of(((Paragraph) blocks(doc.build()).get(0)).inlines(), TextRun.class);
        assertTrue(runs.stream().anyMatch(run -> "Wingdings".equals(run.fontFamily()) && run.text().equals("\uF04A")), runs.toString());
    }

    // Table borders (sprmTTableBorders80): top, left, bottom, right 12 eighths, inside 4.
    @Test
    void givesTheLastRowTheBottomBorder() {
        byte[] borders = hex("05D6 18" + "0C010000".repeat(4) + "04010000".repeat(2));
        TestDoc doc = new TestDoc().piece("x\u0007\u0007x\u0007\u0007after\r", 0);
        for (int row = 0; row < 2; row++) {
            doc.papx.add(new Properties(row * 3 + 1, hex("1624 01")));
            doc.papx.add(new Properties(row * 3 + 2, rowEnd(1, borders)));
        }
        doc.papx.add(new Properties(11, new byte[0]));
        TableBlock table = first(blocks(doc.build()), TableBlock.class);
        assertTrue(table.rows().get(0).cells().get(0).borders().bottom().width().points() < 1);
        assertTrue(table.rows().get(1).cells().get(0).borders().bottom().width().points() > 1);
    }

    // A note with a field that never ends: the field ends with the note, and the main text after it stays text.
    @Test
    void closesAFieldWithItsNote() {
        TestDoc doc = new TestDoc().piece("A\u0002 after\r", 0).piece("\u0002 \u0013X\r\r", 0);
        doc.footnotes = 6;
        doc.tables.put(2, bytes(1, 10, (short) 1));
        doc.tables.put(3, bytes(0, 5, 6));
        List<Block> blocks = blocks(doc.build());
        assertTrue(of(blocks, Paragraph.class).stream().anyMatch(paragraph -> text(paragraph.inlines()).contains("after")), blocks.toString());
    }

    // Half a surrogate pair in the text counts as one character, as the positions do.
    @Test
    void keepsPositionsAfterHalfAPair() {
        assertEquals("\uFFFDa\uFFFD", DocFile.utf16(bytes((short) 0xD83D, (short) 'a', (short) 0xDE00), 0, 3));
        assertEquals("😀", DocFile.utf16("😀".getBytes(StandardCharsets.UTF_16LE), 0, 2));
    }

    // A compound file whose first "WordDocument" entry is not among the root's children (as in an embedded object).
    @Test
    void readsOnlyTheRootsStreams() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        CompoundFile.write(List.of(new CompoundFile.Stream("WordDocument", new byte[] {1, 2, 3}), new CompoundFile.Stream("Real", new byte[] {4, 5, 6})), output);
        byte[] file = output.toByteArray();
        int directory = (DocFile.i32(file, 48) + 1) * 512;
        put32(file, directory + 76, 2);
        byte[] name = "WordDocument\0".getBytes(StandardCharsets.UTF_16LE);
        System.arraycopy(name, 0, file, directory + 256, name.length);
        put16(file, directory + 256 + 64, name.length);
        assertArrayEquals(new byte[] {4, 5, 6}, CompoundFile.read(file, "WordDocument"));
    }
}
