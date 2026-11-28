package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineNumberRestart;
import com.maganati.reglet.LineNumbering;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxEncryptionOptions;
import com.maganati.reglet.docx.DocxReadOptions;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Ports of LineNumberChecks (D) and DocxEncryptionChecks (OF-E01, with the optional msoffcrypto check). */
class LineNumbersAndDocxEncryptionTest {
    // --- LineNumberChecks ----------------------------------------------------------------------------------------

    private static PortableDocument lines(LineNumbering numbering, int paragraphs) {
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < paragraphs; index++) {
            blocks.add(new Paragraph(new TextRun(paragraphs > 3 ? "Paragraph" : "Line")));
        }
        Section section = new Section(blocks);
        return new PortableDocument(new DocumentMetadata(), numbering == null ? section : section.withLineNumbering(numbering));
    }

    @Test
    void writesLineNumbersInDocxAndOdt() {
        String document = Packages.readText(Packages.write(lines(new LineNumbering().withCountBy(5).withStart(10).withDistance(Length.fromPoints(18))
                .withRestart(LineNumberRestart.NEW_SECTION), 3), DocumentFormat.DOCX), "word/document.xml");
        assertTrue(document.contains("<w:lnNumType") && document.contains("w:countBy=\"5\"") && document.contains("w:start=\"10\"") && document.contains("w:distance=\"360\"")
                && document.contains("w:restart=\"newSection\""));
        int lineNumber = document.indexOf("<w:lnNumType");
        int pageNumber = document.indexOf("<w:pgNumType");
        assertTrue(pageNumber < 0 || lineNumber < pageNumber, "lnNumType comes before pgNumType");
        assertFalse(Packages.readText(Packages.write(lines(null, 3), DocumentFormat.DOCX), "word/document.xml").contains("<w:lnNumType"));
        String styles = Packages.readText(Packages.write(lines(new LineNumbering().withCountBy(3).withStart(1).withDistance(Length.fromPoints(12))
                .withRestart(LineNumberRestart.NEW_PAGE), 3), DocumentFormat.ODT), "styles.xml");
        assertTrue(styles.contains("<text:linenumbering-configuration") && styles.contains("text:increment=\"3\"") && styles.contains("text:offset=\"12pt\"")
                && styles.contains("text:restart-on-page=\"true\""));
        assertFalse(Packages.readText(Packages.write(lines(null, 3), DocumentFormat.ODT), "styles.xml").contains("linenumbering-configuration"));
    }

    /** The x positions of the drawn line numbers ("x y Td" before "(n) Tj"). */
    private static List<Double> lineNumberPositions(String content) {
        List<Double> positions = new ArrayList<>();
        for (int index = content.indexOf(") Tj"); index >= 0; index = content.indexOf(") Tj", index + 4)) {
            if (index > 0 && Character.isDigit(content.charAt(index - 1))) {
                int end = content.lastIndexOf(" Td", index);
                int start = end > 0 ? content.lastIndexOf('\n', end) : -1;
                if (start > 0) {
                    String[] numbers = content.substring(start + 1, end).trim().split(" +");
                    if (numbers.length == 2) {
                        try {
                            positions.add(Double.parseDouble(numbers[0]));
                        } catch (NumberFormatException ignored) {
                            // not a position
                        }
                    }
                }
            }
        }
        return positions;
    }

    @Test
    void drawsLineNumbersInPdf() {
        String content = PdfStreams.decompress(Packages.write(lines(new LineNumbering(), 3), DocumentFormat.PDF));
        assertTrue(content.contains("(1) Tj") && content.contains("(2) Tj") && content.contains("(3) Tj"));
        List<Double> positions = lineNumberPositions(content);
        assertEquals(3, positions.size(), positions.toString());
        assertTrue(positions.stream().allMatch(position -> position < 72), "the numbers stand left of the text");
        byte[] many = Packages.write(lines(new LineNumbering().withRestart(LineNumberRestart.NEW_PAGE), 120), DocumentFormat.PDF);
        String raw = new String(many, StandardCharsets.ISO_8859_1);
        int count = raw.indexOf("/Count ");
        assertTrue(count >= 0 && Integer.parseInt(raw.substring(count + "/Count ".length()).strip().split("[ \r\n]")[0]) > 1, "several pages");
        assertTrue(Xml.count(PdfStreams.decompress(many), "(1) Tj") >= 2, "the numbering restarts on every page");
        assertThrows(IllegalArgumentException.class, () -> new LineNumbering().withCountBy(0));
        assertThrows(IllegalArgumentException.class, () -> new LineNumbering().withStart(-1));
        assertThrows(IllegalArgumentException.class, () -> new LineNumbering().withDistance(Length.fromPoints(-1)));
    }

    // --- DocxEncryptionChecks ------------------------------------------------------------------------------------

    private static final String PASSWORD = "Secret123";

    private static PortableDocument secret() {
        return PortableDocument.create().paragraph("Secret").paragraph("Confidential content with special characters: äöü ß €").build();
    }

    private static byte[] write(PortableDocument document, String password, int spinCount) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(document, buffer, password == null ? DocxWriteOptions.DEFAULT
                : DocxWriteOptions.DEFAULT.withEncryption(new DocxEncryptionOptions(password).withSpinCount(spinCount)));
        return buffer.toByteArray();
    }

    private static PortableDocument read(byte[] bytes, String password) throws IOException {
        return new DocxDocumentReader().read(new ByteArrayInputStream(bytes), DocxReadOptions.DEFAULT.withPassword(password)).document();
    }

    private static String text(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream())
                .filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }

    @Test
    void roundTripsAgileEncryption() throws IOException {
        byte[] encrypted = write(secret(), PASSWORD, 1000);
        assertTrue((encrypted[0] & 0xFF) == 0xD0 && (encrypted[1] & 0xFF) == 0xCF && encrypted[2] == 0x11 && (encrypted[3] & 0xFF) == 0xE0, "a compound file");
        String text = text(read(encrypted, PASSWORD));
        assertTrue(text.contains("Secret") && text.contains("äöü ß €"), text);
        String names = new String(encrypted, StandardCharsets.UTF_16LE);
        assertTrue(names.contains("EncryptionInfo") && names.contains("EncryptedPackage"));
        assertFalse(new String(encrypted, StandardCharsets.ISO_8859_1).contains("word/document.xml"), "the part names are not readable");
        assertThrows(DocumentValidationException.class, () -> read(encrypted, "wrong"));
        assertThrows(DocumentValidationException.class, () -> read(encrypted, null));
        assertFalse(read(write(secret(), null, 0), "any").sections().get(0).blocks().isEmpty(), "a plain document ignores the password");
        ByteArrayOutputStream again = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(read(write(secret(), null, 0), null), again, DocxWriteOptions.DEFAULT.withEncryption(new DocxEncryptionOptions(PASSWORD).withSpinCount(1000)));
        assertFalse(read(again.toByteArray(), PASSWORD).sections().get(0).blocks().isEmpty(), "a preserved source can be encrypted again");
    }

    @Test
    void detectsAModifiedPayload() throws IOException {
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < 400; index++) {
            blocks.add(new Paragraph(new TextRun("Paragraph " + index)));
        }
        PortableDocument large = new PortableDocument(new DocumentMetadata(), new Section(blocks));
        byte[] plain = write(large, null, 0);
        byte[] encrypted = write(large, PASSWORD, 100);
        byte[] marker = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(plain.length).array();
        int start = -1;
        for (int offset = 64; offset + marker.length < encrypted.length; offset += 64) {
            if (Arrays.equals(encrypted, offset, offset + marker.length, marker, 0, marker.length)) {
                start = offset;
                break;
            }
        }
        assertTrue(start > 0, "the encrypted package is found in the container");
        byte[] tampered = encrypted.clone();
        tampered[start + 16] ^= (byte) 0xFF;
        assertThrows(DocumentValidationException.class, () -> read(tampered, PASSWORD));
    }

    /** OF-E04 (optional): msoffcrypto-tool decrypts the file. Set REGLET_MSOFFCRYPTO to a Python interpreter with msoffcrypto-tool. */
    @Test
    void validatesWithMsoffcryptoWhenConfigured(@TempDir Path folder) throws Exception {
        String python = System.getenv("REGLET_MSOFFCRYPTO");
        Assumptions.assumeTrue(python != null && Files.isRegularFile(Path.of(python)), "REGLET_MSOFFCRYPTO is not set");
        Path encrypted = Files.write(folder.resolve("encrypted.docx"), write(secret(), PASSWORD, 100));
        Path plain = folder.resolve("plain.docx");
        String script = String.join("\n", "import sys, msoffcrypto", "f = open(sys.argv[1], 'rb')", "office = msoffcrypto.OfficeFile(f)",
                "assert office.is_encrypted(), 'not encrypted'", "assert office.type == 'agile', office.type", "office.load_key(password=sys.argv[2], verify_password=True)",
                "out = open(sys.argv[3], 'wb')", "office.decrypt(out)", "out.close()");
        Process process = new ProcessBuilder(python, "-c", script, encrypted.toString(), PASSWORD, plain.toString()).start();
        String errors = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), "msoffcrypto cannot decrypt the file: " + errors);
        assertTrue(Packages.hasPart(Files.readAllBytes(plain), "word/document.xml"), "the decrypted package is a DOCX");
    }
}
