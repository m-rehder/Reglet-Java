package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteMetrics;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.stream.IntStream;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Port of the facade cases of FacadeChecks (the per-format writer behaviour is tested in the format modules). */
class DocumentWriterTest {
    private static final PortableDocument HELLO = PortableDocument.create().paragraph("Hello").build();
    private static final List<DocumentFormat> PACKAGES_AND_PDF = List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF);

    @TempDir
    Path directory;

    @Test
    void writesToPath() throws IOException {
        for (String[] pair : new String[][] {{"docx", "PK"}, {"odt", "PK"}, {"pdf", "%PDF-1.7"}, {"html", "<!DOCTYPE html>"}}) {
            Path path = directory.resolve("report." + pair[0]);
            DocumentWriter.write(HELLO, path);
            assertTrue(new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1).startsWith(pair[1]), pair[0]);
        }
        assertEquals(DocumentFormat.DOCX, DocumentWriter.formatFromPath("REPORT.DOCX"));
        assertEquals(DocumentFormat.ODT, DocumentWriter.formatFromPath("a.odt"));
        assertEquals(DocumentFormat.PDF, DocumentWriter.formatFromPath("a.pdf"));
        assertEquals(DocumentFormat.HTML, DocumentWriter.formatFromPath("dir.x/a.htm"));
        assertEquals(DocumentFormat.MARKDOWN, DocumentWriter.formatFromPath("b.MARKDOWN"));
        assertEquals(DocumentFormat.TEXT, DocumentWriter.formatFromPath("c.txt"));
        assertEquals(DocumentFormat.RTF, DocumentWriter.formatFromPath("d.rtf"));
        assertEquals(DocumentFormat.DOC, DocumentWriter.formatFromPath("e.doc"));
        assertThrows(UnsupportedFeatureException.class, () -> DocumentWriter.write(PortableDocument.create().paragraph("x").build(), new ByteArrayOutputStream(), DocumentFormat.DOC));
        assertEquals(DocumentFormat.FLAT_OPC, DocumentWriter.formatFromPath("a.xml"));
        assertThrows(UnsupportedOperationException.class, () -> DocumentWriter.formatFromPath("a.wpd"));
        assertThrows(UnsupportedFeatureException.class, () -> DocumentWriter.formatFromPath("report"));
        assertThrows(UnsupportedFeatureException.class, () -> DocumentWriter.formatFromPath("dir.docx/report"));
        UnsupportedFeatureException unknown = assertThrows(UnsupportedFeatureException.class, () -> DocumentWriter.formatFromPath("report.WPD"));
        assertEquals("Unknown file extension '.wpd'. Allowed are .docx, .odt, .pdf, .html, .md, .txt, .xml, .rtf and .doc (read only).", unknown.getMessage());

        Path existing = directory.resolve("existing.docx");
        Files.writeString(existing, "Original");
        DocumentValidationException mismatch = assertThrows(DocumentValidationException.class,
                () -> DocumentWriter.write(HELLO, existing, OdtWriteOptions.DEFAULT));
        assertTrue(mismatch.getMessage().startsWith("The options do not match the format Docx."), mismatch.getMessage());
        assertEquals("Original", Files.readString(existing), "invalid options do not overwrite a file");
    }

    @Test
    void writesToStream() throws IOException {
        boolean[] closed = {false};
        ByteArrayOutputStream pdf = new ByteArrayOutputStream() {
            @Override
            public void close() {
                closed[0] = true;
            }
        };
        DocumentWriter.write(HELLO, pdf, DocumentFormat.PDF);
        assertFalse(closed[0], "the foreign stream remains open");
        assertTrue(pdf.toString(StandardCharsets.ISO_8859_1).startsWith("%PDF-1.7"));

        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        DocumentWriter.write(HELLO, odt, DocumentFormat.ODT, OdtWriteOptions.DEFAULT);
        assertTrue(odt.size() > 0);

        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        assertThrows(IllegalArgumentException.class, () -> DocumentWriter.write(HELLO, docx, DocumentFormat.DOCX, OdtWriteOptions.DEFAULT));
        assertEquals(0, docx.size(), "foreign options write no data");
    }

    @Test
    void writesToNonSeekableStreams() throws IOException {
        PortableDocument document = PortableDocument.create().heading("Title", 1).paragraph("Streaming").build();
        ByteArrayOutputStream plain = new ByteArrayOutputStream();
        DocumentWriter.write(document, nonSeekable(plain), DocumentFormat.PDF);
        assertTrue(plain.toString(StandardCharsets.ISO_8859_1).startsWith("%PDF-1.7"));

        WriteOptions<?>[] options = {DocxWriteOptions.DEFAULT.withStreamNonSeekableOutput(true).withCollectMetrics(true),
                OdtWriteOptions.DEFAULT.withStreamNonSeekableOutput(true).withCollectMetrics(true),
                PdfWriteOptions.DEFAULT.withStreamNonSeekableOutput(true).withCollectMetrics(true)};
        String[] magic = {"PK", "PK", "%PDF-1.7"};
        for (int index = 0; index < 3; index++) {
            ByteArrayOutputStream target = new ByteArrayOutputStream();
            WriteResult result = DocumentWriter.write(document, nonSeekable(target), PACKAGES_AND_PDF.get(index), options[index]);
            assertTrue(target.toString(StandardCharsets.ISO_8859_1).startsWith(magic[index]));
            assertEquals(target.size(), result.metrics().bytes());
        }
    }

    @Test
    void reportsMetrics() throws IOException {
        WriteOptions<?>[] options = {DocxWriteOptions.DEFAULT.withCollectMetrics(true), OdtWriteOptions.DEFAULT.withCollectMetrics(true),
                PdfWriteOptions.DEFAULT.withCollectMetrics(true)};
        for (int index = 0; index < 3; index++) {
            DocumentFormat format = PACKAGES_AND_PDF.get(index);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteMetrics metrics = DocumentWriter.write(HELLO, buffer, format, options[index]).metrics();
            assertNotNull(metrics, format.toString());
            assertEquals(buffer.size(), metrics.bytes());
            assertFalse(metrics.duration().isNegative());
            if (format == DocumentFormat.PDF) {
                assertTrue(metrics.pages() >= 1);
            } else {
                assertNull(metrics.pages());
            }
        }
        assertNull(DocumentWriter.write(HELLO, new ByteArrayOutputStream(), DocumentFormat.PDF).metrics());
    }

    @Test
    void cleansInvalidXmlCharacters() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph("A\u0001B").build();
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        DocumentWriter.write(document, docx, DocumentFormat.DOCX);
        String body = entry(docx.toByteArray(), "word/document.xml");
        assertFalse(body.contains("\u0001"));
        assertTrue(body.contains("A�B"));
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        DocumentWriter.write(document, odt, DocumentFormat.ODT);
        assertFalse(entry(odt.toByteArray(), "content.xml").contains("\u0001"));
        assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(document, new ByteArrayOutputStream(), DocumentFormat.DOCX,
                DocxWriteOptions.DEFAULT.withInvalidXmlCharacters(InvalidXmlCharacterBehavior.FAIL)));
    }

    @Test
    void defaultMarginsMatchAcrossFormats() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph("x").build();
        ByteArrayOutputStream docx = new ByteArrayOutputStream();
        DocumentWriter.write(document, docx, DocumentFormat.DOCX);
        String body = entry(docx.toByteArray(), "word/document.xml");
        assertTrue(body.contains("w:left=\"1440\"") && body.contains("w:w=\"11906\""));
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        DocumentWriter.write(document, odt, DocumentFormat.ODT);
        String styles = entry(odt.toByteArray(), "styles.xml");
        assertTrue(styles.contains("fo:margin-left=\"72pt\"") && styles.contains("fo:page-width=\"595.28pt\""));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        DocumentWriter.write(document, pdf, DocumentFormat.PDF);
        assertTrue(pdf.toString(StandardCharsets.ISO_8859_1).contains("595.27559"));
    }

    /** Deep nesting is an error, not a stack overflow that ends the process. */
    @Test
    void enforcesNestingDepth() throws IOException {
        PortableDocument deep = new PortableDocument(new DocumentMetadata(), new Section(nestedTables(100_000)));
        PortableDocument inHeader = new PortableDocument(new DocumentMetadata(),
                new Section(new Paragraph(new TextRun("x"))).withHeader(new HeaderFooter(nestedTables(300))));
        Block mixed = new Paragraph(new TextRun("x"));
        for (int level = 0; level < 100; level++) {
            mixed = new ListBlock("Bullets", List.of(new ListItem(new TableBlock(List.of(new TableRow(new TableCell(
                    new Paragraph(List.of(new TextRun("n"), new Footnote(mixed))))))))));
        }
        PortableDocument throughListsAndNotes = new PortableDocument(new DocumentMetadata(), new Section(mixed));
        for (DocumentFormat format : PACKAGES_AND_PDF) {
            for (PortableDocument document : List.of(deep, inHeader, throughListsAndNotes)) {
                assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(document, new ByteArrayOutputStream(), format), format.toString());
            }
            DocumentWriter.write(new PortableDocument(new DocumentMetadata(), new Section(nestedTables(256))), new ByteArrayOutputStream(), format);
        }
    }

    @Test
    void honorsCancellation() {
        for (DocumentFormat format : PACKAGES_AND_PDF) {
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            Thread.currentThread().interrupt();
            try {
                assertThrows(CancellationException.class, () -> DocumentWriter.write(HELLO, stream, format));
            } finally {
                Thread.interrupted();
            }
            assertEquals(0, stream.size(), format + ": on cancellation no data is written");
        }
    }

    @Test
    void createsNoTemporaryFiles() throws IOException {
        DocumentWriter.write(HELLO, directory.resolve("out.docx"));
        try (var files = Files.list(directory)) {
            assertEquals(List.of("out.docx"), files.map(path -> path.getFileName().toString()).toList());
        }
        Thread.currentThread().interrupt();
        try {
            assertThrows(CancellationException.class, () -> DocumentWriter.write(HELLO, directory.resolve("cancelled.pdf")));
        } finally {
            Thread.interrupted();
        }
        try (var files = Files.list(directory)) {
            assertEquals(1, files.count(), "a cancelled write leaves nothing behind");
        }
    }

    @Test
    void writesInParallel() throws IOException {
        PortableDocument document = PortableDocument.create().metadata("Parallel", null).heading("Title", 1).paragraph(p -> p.text("Text"))
                .bulletList("a", "b").table(t -> t.header("A", "B").row("1", "2")).build();
        byte[][] expected = new byte[3][];
        for (int index = 0; index < 3; index++) {
            expected[index] = bytes(document, PACKAGES_AND_PDF.get(index));
        }
        byte[][] results = new byte[24][];
        IntStream.range(0, results.length).parallel().forEach(index -> results[index] = bytes(document, PACKAGES_AND_PDF.get(index % 3)));
        for (int index = 0; index < results.length; index++) {
            assertArrayEquals(expected[index % 3], results[index], "parallel output is identical to sequential");
        }
    }

    @Test
    void errorMessagesAvoidDocumentContent() throws IOException {
        String secret = "Confidential-XYZ-42";
        PortableDocument document = PortableDocument.create().paragraph(secret).paragraph("中文").build();
        WriteResult result = DocumentWriter.write(document, new ByteArrayOutputStream(), DocumentFormat.PDF, PdfWriteOptions.DEFAULT);
        assertTrue(result.hasWarnings());
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains(secret)));
        assertTrue(result.warnings().stream().allMatch(warning -> warning.message().startsWith("PDF:")));
    }

    @Test
    void readsBackThroughTheFacade() throws IOException {
        Path path = directory.resolve("round.odt");
        DocumentWriter.write(HELLO, path);
        Paragraph paragraph = (Paragraph) DocumentReader.read(path).document().sections().get(0).blocks().get(0);
        assertEquals("Hello", ((TextRun) paragraph.inlines().get(0)).text());
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        DocumentWriter.write(HELLO, pdf, DocumentFormat.PDF);
        assertEquals(List.of("Hello"), DocumentReader.readPdfPages(new ByteArrayInputStream(pdf.toByteArray())));
    }

    /** Every entry carries no extra field: ODF forbids one on mimetype, and .NET writes none (the JDK adds one for 1980-01-01 00:00:00). */
    @Test
    void writesZipEntriesWithoutExtraFields() throws IOException {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            byte[] zip = bytes(HELLO, format);
            try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
                for (var entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                    assertNull(entry.getExtra(), format + " " + entry.getName());
                }
            }
        }
    }

    private static Block nestedTables(int depth) {
        Block block = new Paragraph(new TextRun("x"));
        for (int level = 0; level < depth; level++) {
            block = new TableBlock(List.of(new TableRow(new TableCell(block))));
        }
        return block;
    }

    private static byte[] bytes(PortableDocument document, DocumentFormat format) {
        try {
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            DocumentWriter.write(document, stream, format);
            return stream.toByteArray();
        } catch (IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
    }

    /** A plain OutputStream: neither a file nor a byte array, so the writers treat it as not seekable. */
    private static OutputStream nonSeekable(ByteArrayOutputStream inner) {
        return new OutputStream() {
            @Override
            public void write(int b) {
                inner.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) {
                inner.write(b, off, len);
            }
        };
    }

    static String entry(byte[] zip, String name) throws IOException {
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = input.getNextEntry(); entry != null; entry = input.getNextEntry()) {
                if (entry.getName().equals(name)) {
                    return new String(input.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("Part missing: " + name);
    }
}
