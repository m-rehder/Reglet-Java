package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.AlphabeticalIndex;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Comment;
import com.maganati.reglet.CustomXmlPart;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.EmbeddedObjectKind;
import com.maganati.reglet.Field;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.MathNode;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageRefField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.UnsupportedContentBehavior;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxSignatureReader;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtEncryptionOptions;
import com.maganati.reglet.odt.OdtReadOptions;
import com.maganati.reglet.odt.OdtSignatureReader;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfReadOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

/**
 * Port of MalformedInputChecks: hostile and malformed input for the readers, real-file structures and writer limits.
 * Package-private types: reglet-pdf PdfMalformedInputTest, reglet-docx DocxMalformedInputTest, reglet-odt
 * OdtMalformedInputTest; the HTML writer limits and a block inside a link: reglet-html HtmlTest. Not ported:
 * NonSeekableOutputIsWrittenAsynchronously (Java writers have no asynchronous path; every OutputStream is non-seekable).
 */
class MalformedInputTest {
    // ---- PDF reader -----------------------------------------------------------------------------------------------

    @Test
    void pdfPageTreeCycleIsRejected() {
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [2 0 R] /Count 1 >>");
        assertThrows(DocumentValidationException.class, () -> readPdf(pdf));
    }

    @Test
    void pdfSelfContainedObjectStreamIsRejected() {
        // xref stream: object 1 lies compressed in object stream 1 (so inside itself).
        String head = "%PDF-1.7\n";
        int xrefOffset = head.length();
        head += "2 0 obj\n<< /Type /XRef /W [1 4 2] /Index [1 1] /Size 3 /Root 1 0 R /Length 7 >>\nstream\n";
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        pdf.writeBytes(head.getBytes(StandardCharsets.ISO_8859_1));
        pdf.writeBytes(new byte[] {2, 0, 0, 0, 1, 0, 0});
        pdf.writeBytes(("\nendstream\nendobj\nstartxref\n" + xrefOffset + "\n%%EOF\n").getBytes(StandardCharsets.ISO_8859_1));
        assertThrows(DocumentValidationException.class, () -> readPdf(pdf.toByteArray()));
    }

    @Test
    void pdfStrayDelimiterDoesNotHang() {
        byte[] pdf = singlePagePdf("BT } { ) ET");
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> readPdf(pdf));
    }

    @Test
    void pdfHugeBfRangeWithSurrogateTargetIsBounded() throws IOException {
        byte[] pdf = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
                stream("BT /F1 12 Tf <00000001> Tj ET"), "<< /Type /Font /Subtype /Type0 /BaseFont /X /ToUnicode 6 0 R >>",
                stream("begincmap 1 beginbfrange <0000> <FFFFFFFF> <D83DDE00> endbfrange endcmap"));
        assertEquals("😀😁", plainText(readPdf(pdf)), "bfrange with a surrogate pair target is incremented per code.");
    }

    @Test
    void pdfIncrementalUpdateUsesNewestObject() throws IOException {
        byte[] original = singlePagePdf("BT /F1 12 Tf (OLD) Tj ET");
        String text = new String(original, StandardCharsets.ISO_8859_1);
        String previous = text.substring(text.lastIndexOf("startxref") + 10).split("\n")[0];
        int objectOffset = original.length;
        StringBuilder update = new StringBuilder("4 0 obj\n" + stream("BT /F1 12 Tf (NEW) Tj ET") + "\nendobj\n");
        int xrefOffset = objectOffset + update.length();
        update.append(String.format("xref\n4 1\n%010d 00000 n \ntrailer\n<< /Size 5 /Root 1 0 R /Prev %s >>\nstartxref\n%d\n%%%%EOF\n", objectOffset, previous, xrefOffset));
        ByteArrayOutputStream updated = new ByteArrayOutputStream();
        updated.writeBytes(original);
        updated.writeBytes(update.toString().getBytes(StandardCharsets.ISO_8859_1));
        assertEquals("NEW", plainText(readPdf(updated.toByteArray())), "Incremental update: the newest object wins.");
    }

    @Test
    void pdfFlippedCtmKeepsLineOrder() throws IOException {
        byte[] pdf = singlePagePdf("1 0 0 -1 0 792 cm BT /F1 12 Tf 1 0 0 -1 72 100 Tm (First) Tj 1 0 0 -1 72 114 Tm (Second) Tj ET");
        List<Block> blocks = readPdf(pdf).document().sections().get(0).blocks();
        assertEquals(1, blocks.size());
        assertEquals("First Second", plainText(blocks.get(0)), "Trm = Tm × CTM: a mirrored coordinate system yields a paragraph in the correct order.");
    }

    @Test
    void pdfWrittenAtStreamOffsetIsReadable() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.writeBytes(new byte[100]);
        DocumentWriter.write(PortableDocument.create().paragraph("hello").build(), output, DocumentFormat.PDF);
        byte[] all = output.toByteArray();
        byte[] pdf = java.util.Arrays.copyOfRange(all, 100, all.length);
        assertEquals("hello", plainText(readPdf(pdf)), "PDF offsets count from the start of the PDF in the stream.");
    }

    @Test
    void garbageInputRaisesValidationException() {
        byte[] garbage = "this is not a document".getBytes(StandardCharsets.US_ASCII);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            assertThrows(DocumentValidationException.class, () -> DocumentReader.read(new ByteArrayInputStream(garbage), format), format.toString());
        }
        byte[] broken = pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] >>", "<< /Type /Page /Contents [ 99999999999 0 R ] >>");
        assertThrows(DocumentValidationException.class, () -> readPdf(broken));
    }

    @Test
    void hugeMediaBoxDoesNotStallRecovery() throws IOException {
        // Found by fuzzing: one digit in /MediaBox turned 595.27559 into 595027559. The structure recovery looks for a
        // column gutter in steps of one point across the page, so it ran for hours on a two-column page.
        List<Block> blocks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            blocks.add(new Paragraph(new TextRun("Paragraph " + i + " " + String.join(" ", java.util.Collections.nCopies(15, "column text")))));
        }
        byte[] pdf = write(new PortableDocument(new DocumentMetadata(), new Section(blocks).withTextColumns(2)), DocumentFormat.PDF);
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        assertTrue(text.contains("595.27559"), "Test setup: the page width is in the file.");
        byte[] damaged = text.replace("595.27559", "595027559").getBytes(StandardCharsets.ISO_8859_1);
        long start = System.nanoTime();
        ReadResult read = new PdfDocumentReader().read(new ByteArrayInputStream(damaged), PdfReadOptions.DEFAULT.withRecoverStructure(true));
        assertTrue(System.nanoTime() - start < 30_000_000_000L, "PDF: a huge MediaBox does not stall the recovery.");
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("MediaBox")), "PDF: the invalid MediaBox is reported.");
        assertTrue(read.document().sections().get(0).pageSize().width().points() < 1000, "PDF: A4 is used instead.");
    }

    // ---- DOCX reader ----------------------------------------------------------------------------------------------

    @Test
    void docxWithHeaderIsReadable() throws IOException {
        Section section = new Section(new Paragraph(new TextRun("body"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("head"))));
        ReadResult result = read(write(new PortableDocument(new DocumentMetadata(), List.of(section)), DocumentFormat.DOCX), DocumentFormat.DOCX);
        HeaderFooter header = result.document().sections().get(0).header();
        assertTrue(header != null && header.blocks().stream().anyMatch(block -> block instanceof Paragraph p
                && p.inlines().stream().anyMatch(inline -> inline instanceof TextRun run && run.text().equals("head"))), "DOCX with a header is read and the header is mapped.");
    }

    @Test
    void docxReadsTextInRunContainersAndBreaks() throws IOException {
        ReadResult result = readDocxBody(
                "<w:p><w:r><w:t xml:space='preserve'>Visit </w:t></w:r><w:hyperlink><w:r><w:t>example.com</w:t></w:r></w:hyperlink>"
                        + "<w:ins><w:r><w:t xml:space='preserve'> now</w:t></w:r></w:ins><w:del><w:r><w:delText>gone</w:delText></w:r></w:del></w:p>"
                        + "<w:p><w:r><w:br w:type='page'/><w:t>After break</w:t></w:r></w:p>"
                        + "<w:p><w:r><w:t>a</w:t><w:tab/><w:t>b</w:t><w:br/><w:t>c</w:t><w:drawing/></w:r></w:p>"
                        + "<w:sdt><w:sdtContent><w:p><w:r><w:t>In control</w:t></w:r></w:p></w:sdtContent></w:sdt>");
        List<Block> blocks = result.document().sections().get(0).blocks();
        assertEquals(5, blocks.size());
        assertEquals("Visit example.com nowgone", plainText(blocks.get(0)), "Text in a hyperlink, an insertion and a deletion is read (the changes as markers).");
        assertInstanceOf(PageBreak.class, blocks.get(1));
        assertEquals("After break", plainText(blocks.get(2)));
        assertEquals("a\tb\nc", plainText(blocks.get(3)));
        assertEquals("In control", plainText(blocks.get(4)));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("drawing")), "A drawing without a media part is reported.");
    }

    @Test
    void docxPageFieldWithCachedResultIsNotDuplicated() throws IOException {
        ReadResult result = readDocxBody("<w:p><w:r><w:t xml:space='preserve'>Page </w:t></w:r>"
                + "<w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText> PAGE </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType='separate'/></w:r><w:r><w:t>1</w:t></w:r><w:r><w:fldChar w:fldCharType='end'/></w:r>"
                + "<w:r><w:t xml:space='preserve'> of </w:t></w:r>"
                + "<w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText> NUMPAGES </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType='separate'/></w:r><w:r><w:t>5</w:t></w:r><w:r><w:fldChar w:fldCharType='end'/></w:r></w:p>");
        Paragraph paragraph = (Paragraph) result.document().sections().get(0).blocks().get(0);
        assertEquals(1, paragraph.inlines().stream().filter(PageNumberField.class::isInstance).count());
        assertEquals(1, paragraph.inlines().stream().filter(PageCountField.class::isInstance).count());
        assertEquals("Page  of ", plainText(paragraph), "The cached PAGE and NUMPAGES results are dropped (the fields represent them).");
    }

    @Test
    void docxFlatListHasNoNestingWarning() throws IOException {
        ReadResult result = read(write(PortableDocument.create().bulletList("a", "b", "c").build(), DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertEquals(List.of(), result.warnings());
        List<Block> blocks = result.document().sections().get(0).blocks();
        assertEquals(1, blocks.size());
        assertEquals(3, ((ListBlock) blocks.get(0)).items().size());
    }

    private static final String NUMBERED = "<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='1'/></w:numPr></w:pPr><w:r><w:t>x</w:t></w:r></w:p>";

    @Test
    void docxDuplicateNumIdIsTolerated() throws IOException {
        String numbering = "<w:numbering xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'>"
                + "<w:abstractNum w:abstractNumId='0'><w:lvl w:ilvl='0'><w:numFmt w:val='bullet'/></w:lvl></w:abstractNum>"
                + "<w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num></w:numbering>";
        ReadResult result = readDocxBody(NUMBERED, "word/numbering.xml", numbering);
        ListBlock list = result.document().sections().get(0).blocks().stream().filter(ListBlock.class::isInstance).map(ListBlock.class::cast).findFirst().orElseThrow();
        assertEquals(ListKind.BULLET, Lists.level(result.document(), list).kind(), "A duplicate numId does not abort reading.");
    }

    @Test
    void docxNumberingWithTenLevelsIsRead() throws IOException {
        StringBuilder levels = new StringBuilder();
        for (int level = 0; level < 10; level++) {
            levels.append("<w:lvl w:ilvl='").append(level).append("'><w:numFmt w:val='").append(level == 9 ? "bullet" : "decimal").append("'/></w:lvl>");
        }
        String numbering = "<w:numbering xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:abstractNum w:abstractNumId='0'>"
                + levels + "</w:abstractNum><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num></w:numbering>";
        ReadResult result = readDocxBody(NUMBERED, "word/numbering.xml", numbering);
        assertEquals(1, result.document().numbering().size());
        assertTrue(result.document().numbering().get(0).levels().stream().allMatch(level -> level.kind() == ListKind.NUMBER),
                "A definition with ten levels is read; the tenth is dropped.");
    }

    @Test
    void docxReportsDanglingNumberingId() throws IOException {
        ReadResult result = readDocxBody(NUMBERED.replace("w:val='1'", "w:val='4'"));
        List<Block> blocks = result.document().sections().get(0).blocks();
        assertTrue(blocks.size() == 1 && blocks.get(0) instanceof Paragraph, "A dangling numbering id is read as text.");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("numbering id '4'")), "A dangling numbering id is reported.");
    }

    // ---- ODT reader -----------------------------------------------------------------------------------------------

    @Test
    void odtWithoutSectionsIsRead() throws IOException {
        // LibreOffice puts content directly into office:text, without text:section.
        ReadResult result = read(odt("<text:sequence-decls/><text:h text:outline-level='1'>Title</text:h><text:p>Paragraph</text:p>"), DocumentFormat.ODT);
        assertEquals(1, result.document().sections().size());
        List<Block> blocks = result.document().sections().get(0).blocks();
        assertTrue(blocks.size() == 2 && blocks.get(0) instanceof Heading && blocks.get(1) instanceof Paragraph, "ODT without text:section: content forms a section.");
    }

    @Test
    void odtHugeSpaceCountIsRejected() {
        byte[] odt = odt("<text:p>a<text:s text:c='2000000000'/>b</text:p>");
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> read(odt, DocumentFormat.ODT));
        assertTrue(exception.getMessage().contains("limit"), exception.getMessage());
    }

    @Test
    void odtAnnotationsAndImagesAreNotInlined() throws IOException {
        ReadResult result = read(odt("<text:p>Body<office:annotation><text:p>Comment</text:p></office:annotation>"
                + "<draw:frame><draw:image/></draw:frame><text:a>link<text:s text:c='2'/>text</text:a></text:p>"), DocumentFormat.ODT);
        Paragraph paragraph = (Paragraph) result.document().sections().get(0).blocks().get(0);
        assertEquals("Bodylink  text", plainText(paragraph), "Comment text is not adopted into the paragraph; spaces in links are preserved.");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("image")), "An image without a part is reported.");
        assertFalse(result.warnings().stream().anyMatch(warning -> warning.message().contains("comment")));
        assertEquals(1, paragraph.inlines().stream().filter(Comment.class::isInstance).count(), "A comment is modelled as a comment, not reported.");
    }

    @Test
    void encryptedOdtIsBounded() throws IOException {
        // The decryption copied every entry of an encrypted ODT without a bound: a small file could fill the memory.
        ByteArrayOutputStream encrypted = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("secret")))), encrypted,
                OdtWriteOptions.DEFAULT.withEncryption(new OdtEncryptionOptions("pw").withIterationCount(1000)));
        ByteArrayOutputStream bomb = new ByteArrayOutputStream();
        try (ZipOutputStream target = new ZipOutputStream(bomb)) {
            for (Packages.Entry entry : Packages.entries(encrypted.toByteArray())) {
                if (entry.name().equals("mimetype")) {
                    target.setLevel(Deflater.NO_COMPRESSION);
                }
                target.putNextEntry(new ZipEntry(entry.name()));
                target.write(entry.data());
                target.setLevel(Deflater.DEFAULT_COMPRESSION);
            }
            target.setLevel(Deflater.BEST_COMPRESSION);
            target.putNextEntry(new ZipEntry("zeros.bin"));
            byte[] chunk = new byte[1 << 20];
            for (int i = 0; i < ReaderGuard.MAX_DECODED_BYTES / chunk.length + 8; i++) {
                target.write(chunk);
            }
        }
        assertThrows(DocumentValidationException.class,
                () -> new OdtDocumentReader().read(new ByteArrayInputStream(bomb.toByteArray()), OdtReadOptions.DEFAULT.withPassword("pw")));
    }

    // ---- Budgets and limits across the formats --------------------------------------------------------------------

    @Test
    void foreignXmlPartsUseTheXmlGuard() throws IOException {
        // Chart parts, ODT objects and custom XML were loaded without the guard: a DTD was accepted and the depth was
        // unbounded (loading time grows with the square of the depth, so a deep part blocks a thread for hours).
        int depth = ReaderGuard.MAX_XML_DEPTH + 100;
        List<String> payloads = List.of("<!DOCTYPE x [<!ENTITY e \"text\">]><x>&e;</x>", "<x>".repeat(depth) + "</x>".repeat(depth));
        PortableDocument withChart = new PortableDocument(new DocumentMetadata(), new Section(chart()));
        PortableDocument withCustomXml = new PortableDocument(new DocumentMetadata().withCustomXmlParts(List.of(new CustomXmlPart("<data/>"))),
                new Section(new Paragraph(new TextRun("Body"))));
        for (String payload : payloads) {
            ReadResult read = read(replaceEntries(write(withChart, DocumentFormat.DOCX), name -> name.startsWith("word/charts/chart"), payload), DocumentFormat.DOCX);
            assertTrue(noChart(read) && warns(read, "chart part"), "DOCX: a chart part with a DTD or deep nesting is skipped with a warning.");

            read = read(replaceEntries(write(withChart, DocumentFormat.ODT), name -> name.endsWith("/content.xml"), payload), DocumentFormat.ODT);
            assertTrue(noChart(read) && warns(read, "cannot be read"), "ODT: an embedded object with a DTD or deep nesting is skipped with a warning.");

            byte[] custom = replaceEntries(write(withCustomXml, DocumentFormat.DOCX), name -> name.startsWith("customXml/item") && !name.contains("Props"), payload);
            List<CustomXmlPart> parts = read(custom, DocumentFormat.DOCX).document().metadata().customXmlParts();
            assertTrue(parts == null || parts.isEmpty(), "DOCX: a custom XML part with a DTD or deep nesting is skipped.");
        }
        assertThrows(IllegalArgumentException.class, () -> new CustomXmlPart(payloads.get(0)), "A custom XML part with a DTD is rejected.");
    }

    @Test
    void mediaReferencesShareOneBudget() throws IOException {
        // One media part referenced 24 times: each reference becomes its own copy. A valid 16 MiB PNG (a few KB in the
        // package) made 384 MiB; the document budget stops reading before that and leaves the rest out with a warning.
        int references = 24;
        byte[] small = png(2, new byte[4]);
        byte[] large = png(2, new byte[4], "zzZz", new byte[16 * 1024 * 1024]);
        List<Block> images = new ArrayList<>();
        for (int i = 0; i < references; i++) {
            images.add(new ImageBlock(small, ImageMediaType.PNG));
        }
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(images));
        for (Object[] format : new Object[][] {{DocumentFormat.DOCX, "word/media/"}, {DocumentFormat.ODT, "Pictures/"}}) {
            byte[] packageBytes = replaceEntries(write(document, (DocumentFormat) format[0]), name -> name.startsWith((String) format[1]), large);
            ReadResult read = read(packageBytes, (DocumentFormat) format[0]);
            long count = read.document().sections().get(0).blocks().stream().filter(ImageBlock.class::isInstance).count();
            assertTrue(count > 0 && count < references, format[0] + ": the media budget stops reading copies of one part (" + count + " of " + references + ").");
            assertFalse(read.warnings().isEmpty(), format[0] + ": the media left out are reported.");
        }

        // The same for the data of embedded OLE objects (up to 256 MiB each).
        byte[] ole = new byte[16 * 1024 * 1024];
        System.arraycopy(new byte[] {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1}, 0, ole, 0, 8);
        List<Block> objects = new ArrayList<>();
        for (int i = 0; i < references; i++) {
            objects.add(new EmbeddedObject(java.util.Arrays.copyOf(ole, 16), EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(10), Length.fromPoints(10)));
        }
        PortableDocument withObjects = new PortableDocument(new DocumentMetadata(), new Section(objects));
        List<Object[]> formats = List.of(
                new Object[] {DocumentFormat.DOCX, (Predicate<String>) name -> name.startsWith("word/embeddings/oleObject")},
                new Object[] {DocumentFormat.ODT, (Predicate<String>) name -> name.startsWith("Object ") && !name.contains("/")});
        for (Object[] format : formats) {
            @SuppressWarnings("unchecked")
            Predicate<String> isData = (Predicate<String>) format[1];
            ReadResult read = read(replaceEntries(write(withObjects, (DocumentFormat) format[0]), isData, ole), (DocumentFormat) format[0]);
            long count = read.document().sections().get(0).blocks().stream().filter(EmbeddedObject.class::isInstance).count();
            assertTrue(count > 0 && count < references, format[0] + ": the media budget also covers embedded object data (" + count + " of " + references + ").");
        }
    }

    @Test
    void signatureReadersRejectDamagedPackages() throws IOException {
        // The signature readers failed with ZIP or dictionary exceptions instead of DocumentValidationException.
        byte[] garbage = "not a zip at all".getBytes(StandardCharsets.US_ASCII);
        // java.util.zip refuses duplicate names: write sig1 and sig2, then rename the second in both headers.
        byte[] two = Packages.zip(List.of(new Packages.Entry("_xmlsignatures/sig1.xml", "<x/>".getBytes(StandardCharsets.UTF_8)),
                new Packages.Entry("_xmlsignatures/sig2.xml", "<x/>".getBytes(StandardCharsets.UTF_8))));
        byte[] duplicate = new String(two, StandardCharsets.ISO_8859_1).replace("sig2.xml", "sig1.xml").getBytes(StandardCharsets.ISO_8859_1);
        assertThrows(DocumentValidationException.class, () -> DocxSignatureReader.read(garbage));
        assertThrows(DocumentValidationException.class, () -> DocxSignatureReader.read(duplicate));
        assertThrows(DocumentValidationException.class, () -> OdtSignatureReader.read(garbage));
    }

    @Test
    void hugeCellSpansAreBounded() throws IOException {
        // A span of two billion columns was taken over: reading worked, but the PDF and ODT writers ran indefinitely.
        PortableDocument docx = readDocxBody("<w:tbl><w:tr><w:tc><w:tcPr><w:gridSpan w:val='2000000000'/></w:tcPr><w:p><w:r><w:t>x</w:t></w:r></w:p></w:tc></w:tr></w:tbl>").document();
        PortableDocument odt = read(odt("<table:table xmlns:table='urn:oasis:names:tc:opendocument:xmlns:table:1.0'><table:table-row>"
                + "<table:table-cell table:number-columns-spanned='2000000000' table:number-rows-spanned='2000000000'><text:p>x</text:p></table:table-cell>"
                + "</table:table-row></table:table>"), DocumentFormat.ODT).document();
        for (PortableDocument document : List.of(docx, odt)) {
            TableBlock table = document.sections().get(0).blocks().stream().filter(TableBlock.class::isInstance).map(TableBlock.class::cast).findFirst().orElseThrow();
            assertEquals(TableCell.MAX_SPAN, table.rows().get(0).cells().get(0).columnSpan());
            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
                for (DocumentFormat format : List.of(DocumentFormat.PDF, DocumentFormat.ODT, DocumentFormat.DOCX)) {
                    write(document, format);
                }
            }, "The bounded span is written quickly.");
        }
        assertThrows(IllegalArgumentException.class, () -> new TableCell("x").withColumnSpan(TableCell.MAX_SPAN + 1));
    }

    @Test
    void svgReferencesAreBudgeted() throws IOException {
        // Each level uses the level below ten times: eight levels are 100 million rectangles from 2 KB of SVG. The depth
        // limit does not stop it (sixteen levels of nesting), the element budget does.
        StringBuilder svg = new StringBuilder("<svg xmlns='http://www.w3.org/2000/svg' xmlns:xlink='http://www.w3.org/1999/xlink' width='10' height='10'><defs><rect id='g0' width='1' height='1'/>");
        for (int level = 1; level <= 8; level++) {
            svg.append("<g id='g").append(level).append("'>");
            svg.append(("<use xlink:href='#g" + (level - 1) + "'/>").repeat(10));
            svg.append("</g>");
        }
        svg.append("</defs><use xlink:href='#g8'/></svg>");
        PortableDocument document = new PortableDocument(new DocumentMetadata(),
                new Section(new ImageBlock(svg.toString().getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG)));
        var result = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> DocumentWriter.write(document, new ByteArrayOutputStream(), DocumentFormat.PDF));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("elements")), "SVG: the cut is reported.");
    }

    @Test
    void oversizedFormulaIsLeftOut() throws IOException {
        // A formula above the model limit (2000 nodes) made the whole document unreadable instead of only the formula.
        String math = "http://schemas.openxmlformats.org/officeDocument/2006/math";
        String runs = "<m:r><m:t>x</m:t></m:r>".repeat(MathNode.MAX_NODES + 10);
        ReadResult docx = readDocxBody("<w:p><m:oMath xmlns:m='" + math + "'>" + runs + "</m:oMath></w:p><w:p><w:r><w:t>After the formula</w:t></w:r></w:p>");
        assertTrue(hasParagraph(docx, "After the formula"), "DOCX: the rest of the document is read.");
        assertTrue(warns(docx, "formula has more than"), "DOCX: the left-out formula is reported.");

        // ODT: a small formula written by Reglet, its MathML object replaced by an oversized one.
        PortableDocument small = readDocxBody("<w:p><m:oMath xmlns:m='" + math + "'><m:r><m:t>x</m:t></m:r></m:oMath></w:p><w:p><w:r><w:t>After the formula</w:t></w:r></w:p>").document();
        int depth = MathNode.MAX_DEPTH + 10;
        String mathml = "<math xmlns='http://www.w3.org/1998/Math/MathML'>" + "<mfrac><mi>a</mi>".repeat(depth) + "<mi>x</mi>" + "</mfrac>".repeat(depth) + "</math>";
        ReadResult odt = read(replaceEntries(write(small, DocumentFormat.ODT), name -> name.startsWith("Object ") && name.endsWith("/content.xml"), mathml), DocumentFormat.ODT);
        assertTrue(hasParagraph(odt, "After the formula"), "ODT: the rest of the document is read.");
        assertTrue(warns(odt, "formula has more than"), "ODT: the left-out formula is reported.");
    }

    @Test
    void chartPointsAreBudgeted() throws IOException {
        // A declared point count (DOCX) or repeated cells (ODT) cost no bytes: 4 KB used to occupy gigabytes.
        PortableDocument withChart = new PortableDocument(new DocumentMetadata(), new Section(chart()));
        StringBuilder series = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            series.append("<c:ser><c:idx val=\"").append(i).append("\"/><c:val><c:numRef><c:numCache><c:ptCount val=\"100000\"/><c:pt idx=\"0\"><c:v>1</c:v></c:pt></c:numCache></c:numRef></c:val></c:ser>");
        }
        String docxChart = "<c:chartSpace xmlns:c=\"http://schemas.openxmlformats.org/drawingml/2006/chart\"><c:chart><c:plotArea><c:barChart>"
                + series + "</c:barChart></c:plotArea></c:chart></c:chartSpace>";
        ReadResult read = read(replaceEntries(write(withChart, DocumentFormat.DOCX), name -> name.startsWith("word/charts/chart"), docxChart), DocumentFormat.DOCX);
        assertTrue(noChart(read) && warns(read, "data point limit"), "DOCX: a chart above the point budget is left out with a warning.");

        String cells = "<table:table-cell table:number-columns-repeated=\"256\" office:value=\"1\"/>".repeat(5000);
        String odtChart = "<office:document-content xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" xmlns:chart=\"urn:oasis:names:tc:opendocument:xmlns:chart:1.0\" xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\">"
                + "<office:body><office:chart><chart:chart chart:class=\"chart:bar\"><chart:plot-area><chart:series chart:values-cell-range-address=\"A1:A1\"/></chart:plot-area>"
                + "<table:table><table:table-row>" + cells + "</table:table-row></table:table></chart:chart></office:chart></office:body></office:document-content>";
        read = read(replaceEntries(write(withChart, DocumentFormat.ODT), name -> name.endsWith("/content.xml"), odtChart), DocumentFormat.ODT);
        assertTrue(noChart(read) && warns(read, "data point limit"), "ODT: a chart above the point budget is left out with a warning.");
    }

    @Test
    void pdfPagesAreBounded() throws Exception {
        // No limit bounded the pages, and cancellation was checked only between top-level blocks: one paragraph
        // with a large header could run for minutes and end with OutOfMemoryError.
        HeaderFooter header = new HeaderFooter(new Paragraph(new TextRun("header ".repeat(10_000))));
        Paragraph body = new Paragraph(new TextRun("ab ".repeat(20_000)))
                .withStyle(new ParagraphStyle().withFontSize(Length.fromPoints(175)).withLeftIndent(Length.fromPoints(347)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(body).withHeader(header));
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> new PdfDocumentWriter().write(document, new ByteArrayOutputStream(),
                PdfWriteOptions.DEFAULT.withLimits(ResourceLimits.DEFAULT.withMaxPages(50))));
        assertTrue(exception.getMessage().contains("50 pages"), exception.getMessage());

        // C# cancels with a token after 200 ms; Java interrupts the writing thread.
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> writing = executor.submit(() -> {
                try {
                    return new PdfDocumentWriter().write(document, new ByteArrayOutputStream());
                } catch (IOException ioException) {
                    throw new UncheckedIOException(ioException);
                }
            });
            Thread.sleep(200);
            long start = System.nanoTime();
            writing.cancel(true);
            executor.shutdown();
            assertTrue(executor.awaitTermination(3, TimeUnit.SECONDS), "PDF: cancellation stops a single long block.");
            assertTrue(System.nanoTime() - start < 3_000_000_000L);
            assertThrows(CancellationException.class, writing::get);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void repeatedBandIsLaidOutOnce() throws IOException {
        // A header was laid out again on every page and in every layout pass: 10,000 words on 400 pages took 7 s.
        // Measured against one page with the same header (C# uses a fixed 4 s, which slow CI machines miss): laid out
        // once, 400 pages cost about 70 times one page (drawing the header on each page); laid out per page, over 400.
        long onePage = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            long start = System.nanoTime();
            write(bandDocument(1), DocumentFormat.PDF);
            onePage = Math.min(onePage, System.nanoTime() - start);
        }
        long start = System.nanoTime();
        byte[] pdf = write(bandDocument(400), DocumentFormat.PDF);
        long elapsed = System.nanoTime() - start;
        assertTrue(elapsed < 200 * onePage, "PDF: a repeated header is laid out once (" + elapsed / 1_000_000 + " ms for 400 pages, "
                + onePage / 1_000_000 + " ms for one).");
        List<String> pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
        assertTrue(pages.size() >= 400 && pages.stream().allMatch(page -> page.contains("HEAD")), "PDF: every one of the " + pages.size() + " pages has the header.");
    }

    @Test
    void writersRaiseNoRawExceptions() throws IOException {
        // A blank style font name, an unpaired surrogate in an index entry and a PNG whose zlib data ends early each
        // surfaced as a raw exception from the writer (the HTML reader part: reglet-html HtmlTest.readsABlockInsideALink).
        PortableDocument blankFonts = new PortableDocument(new DocumentMetadata(),
                new Section(new Paragraph(new TextRun("x").withCharacterStyleName("Blank")).withStyle(new ParagraphStyle().withFontFamily(" "))))
                .withCharacterStyles(List.of(new CharacterStyle("Blank").withFontFamily("  ")));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF, DocumentFormat.HTML)) {
            write(blankFonts, format);
        }
        write(new PortableDocument(new DocumentMetadata(), new Section(List.of(new Paragraph(List.<Inline>of(new TextRun("x"), new IndexEntry("a\uD800b"))),
                new AlphabeticalIndex()))), DocumentFormat.PDF);

        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(png, "IHDR", ihdr(10, 10, 2));
        chunk(png, "IDAT", Base64.getDecoder().decode(
                "eD9jYOcTlVHWMrSwd/MNiU7KLCiva+2ZPGvhivXb9h45fenmg+fvvv5h5hKUkFfTNbF28gwIj0vNKa5q7OifNnfJ6k07Dxw/d/XO41cff/xn4xWRVtI0MLdz9QmOSszIL6tt6Z40c8HydVv3HD518cZRZ2+//GbiFBCXU9UxtnL08A+LTckuqmxo75s6Z/GqjTv2Hzt75fajlx++/2PlEZZS1NA3s3XxDopMSM8rrWnumjhj/rK1W3YfOnnh+r2nbz7/YuTgF5NV0TaydHD3C41JziqsqG/rnTJ70coN2/cdPXP51sMX77/9ZeEWklRQ2zO1cfYKjIhPyy2pbuqcMH3e0jWbdx08cf7a3SevP/1kIMH/AF2akl8="));
        chunk(png, "IEND", new byte[0]);

        // One damaged PNG stopped the whole PDF: now it is left out and reported.
        PortableDocument damaged = new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new ImageBlock(png.toByteArray(), ImageMediaType.PNG), new Paragraph(new TextRun("after")))));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(damaged, pdf);
        assertEquals(1, result.warnings().stream().filter(warning -> warning.message().contains("damaged PNG")).count());
        assertTrue(new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf.toByteArray())).getFirst().contains("after"));
        assertThrows(UnsupportedFeatureException.class, () -> new PdfDocumentWriter().write(damaged, new ByteArrayOutputStream(),
                new PdfWriteOptions().withUnsupportedContent(UnsupportedContentBehavior.FAIL)));
    }

    @Test
    void hugeLengthsStayInOoxmlRanges() throws IOException {
        // A model length may be any finite value: 10^12 pt became 2 * 10^13 twips, beyond the Int32 Word reads.
        Length big = Length.fromPoints(1e12);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.of(
                new Paragraph(new TextRun("x").withFontSize(big).withCharacterSpacing(big).withPosition(Length.fromPoints(-1e12)))
                        .withStyle(new ParagraphStyle().withLeftIndent(big).withFirstLineIndent(Length.fromPoints(-1e12))),
                new TableBlock(List.of(new TableRow(new TableCell("c").withPadding(big)).withHeight(big))).withColumnWidths(List.of(big)).withCellPadding(big),
                new ImageBlock(png(2, new byte[4]), ImageMediaType.PNG).withWidth(big).withHeight(big))));
        String xml = Packages.readText(write(document, DocumentFormat.DOCX), "word/document.xml");
        Matcher matcher = Pattern.compile("(w:[A-Za-z]+|cx|cy)=\"(-?[0-9]+)\"").matcher(xml);
        while (matcher.find()) {
            long value = Long.parseLong(matcher.group(2));
            long limit = matcher.group(1).startsWith("w:") ? Integer.MAX_VALUE : 27_273_042_316_900L;
            assertTrue(Math.abs(value) <= limit, "DOCX: " + matcher.group() + " is outside the OOXML range.");
        }
    }

    @Test
    void invalidCharactersInNamesAreReplaced() throws Exception {
        // Names, field codes and the language went to the XML writer uncleaned: one such character failed the whole
        // document although InvalidXmlCharacterBehavior.REPLACE is the default.
        String bad = "a\uDC00b\u0001c";
        PortableDocument document = new PortableDocument(new DocumentMetadata().withLanguage(bad), new Section(new Paragraph(List.<Inline>of(
                new Bookmark("b" + bad), new TextRun("x"), new BookmarkEnd("b" + bad), new Field("PAGE " + bad, "1"), new DocPropertyField("p" + bad),
                new DocVariableField("v" + bad), new PageRefField("b" + bad), new IndexEntry("i\uDC00x"), new TextRun("y").withCharacterStyleName("c" + bad)))
                .withStyle(new ParagraphStyle().withStyleName("s" + bad))));
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            for (Packages.Entry entry : Packages.entries(write(document, format))) {
                if (entry.name().endsWith(".xml") || entry.name().endsWith(".rels")) {
                    factory.newDocumentBuilder().parse(new ByteArrayInputStream(entry.data()));
                }
            }
            assertThrows(DocumentValidationException.class, () -> DocumentWriter.write(document, new ByteArrayOutputStream(), format, format == DocumentFormat.DOCX
                    ? DocxWriteOptions.DEFAULT.withInvalidXmlCharacters(InvalidXmlCharacterBehavior.FAIL)
                    : OdtWriteOptions.DEFAULT.withInvalidXmlCharacters(InvalidXmlCharacterBehavior.FAIL)), format + ": FAIL still fails.");
        }
    }

    // ---- Helpers --------------------------------------------------------------------------------------------------

    private static Chart chart() {
        return new Chart(ChartKind.COLUMN, List.of(new ChartSeries("s", List.of(1.0, 2.0))), List.of("a", "b"));
    }

    private static boolean noChart(ReadResult read) {
        return read.document().sections().get(0).blocks().stream().noneMatch(Chart.class::isInstance);
    }

    private static boolean warns(ReadResult read, String part) {
        return read.warnings().stream().anyMatch(warning -> warning.message().contains(part));
    }

    private static boolean hasParagraph(ReadResult read, String text) {
        return read.document().sections().get(0).blocks().stream().anyMatch(block -> block instanceof Paragraph && plainText(block).equals(text));
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static ReadResult readPdf(byte[] pdf) throws IOException {
        return read(pdf, DocumentFormat.PDF);
    }

    @Test
    void cachedBandKeepsItsLinksAndFields() throws IOException {
        // A link or a form field made a header page-dependent (.NET 1a7cf27); cached, it keeps both on every page.
        HeaderFooter header = new HeaderFooter(List.<Block>of(
                new com.maganati.reglet.FormField(com.maganati.reglet.FormFieldKind.TEXT, "name"),
                new Paragraph(List.<Inline>of(new com.maganati.reglet.Hyperlink("https://example.org/", "Link"), new TextRun(" HEAD")))));
        byte[] pdf = write(pagesWith(header, 50), DocumentFormat.PDF);
        String text = new String(pdf, java.nio.charset.StandardCharsets.ISO_8859_1);
        int pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf)).size();
        long links = java.util.regex.Pattern.compile("/Subtype\\s*/Link\\b").matcher(text).results().count();
        long widgets = java.util.regex.Pattern.compile("/Subtype\\s*/Widget\\b").matcher(text).results().count();
        assertTrue(pages >= 50 && links == pages && widgets == pages, "PDF: " + pages + " pages, " + links + " links, " + widgets + " widgets.");
    }

    @Test
    void tallBandTableStopsAtTheClip() throws IOException {
        // A table in a header taller than its third of the page was drawn whole on every page and clipped (.NET 1a7cf27).
        HeaderFooter header = new HeaderFooter(new com.maganati.reglet.TableBlock(List.of(
                new com.maganati.reglet.TableRow(new com.maganati.reglet.TableCell("HEAD " + "ab ".repeat(20_000) + "TAIL")),
                new com.maganati.reglet.TableRow(new com.maganati.reglet.TableCell("LASTROW")))));
        List<String> pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(write(pagesWith(header, 50), DocumentFormat.PDF)));
        assertTrue(pages.size() >= 50 && pages.stream().allMatch(page -> page.contains("HEAD") && !page.contains("TAIL") && !page.contains("LASTROW")),
                "PDF: a header table shows its top on every page and draws nothing below the clip.");
    }

    @Test
    void longPageNumberFooterStopsAtTheClip() throws IOException {
        // A footer with a page number is laid out on every page; a long text in it was wrapped whole each time (.NET 77e4a1b).
        HeaderFooter footer = new HeaderFooter(new Paragraph(List.<Inline>of(
                new PageNumberField(), new TextRun(" FOOT " + "ab ".repeat(20_000) + "TAIL"), new PageCountField())));
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            blocks.add(new Paragraph(new TextRun("page " + index)));
            blocks.add(new PageBreak());
        }
        byte[] pdf = write(new PortableDocument(new DocumentMetadata(), new Section(blocks).withFooter(footer)), DocumentFormat.PDF);
        List<String> pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(pdf));
        assertTrue(pages.size() >= 50 && pages.stream().allMatch(page -> page.contains("FOOT") && !page.contains("TAIL")),
                "PDF: a long footer shows its top on every page and draws nothing below the clip.");
    }

    private static PortableDocument pagesWith(HeaderFooter header, int pages) {
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < pages; index++) {
            blocks.add(new Paragraph(new TextRun("page " + index)));
            blocks.add(new PageBreak());
        }
        return new PortableDocument(new DocumentMetadata(), new Section(blocks).withHeader(header));
    }

    private static PortableDocument bandDocument(int pages) {
        HeaderFooter header = new HeaderFooter(new Paragraph(new TextRun("HEAD " + "ab ".repeat(10_000))));
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < pages; index++) {
            blocks.add(new Paragraph(new TextRun("page " + index)));
            blocks.add(new PageBreak());
        }
        return new PortableDocument(new DocumentMetadata(), new Section(blocks).withHeader(header));
    }

    private static byte[] write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(document, buffer, format);
        return buffer.toByteArray();
    }

    private static byte[] singlePagePdf(String content) {
        return pdf("<< /Type /Catalog /Pages 2 0 R >>", "<< /Type /Pages /Kids [3 0 R] /Count 1 >>", "<< /Type /Page /Parent 2 0 R /Contents 4 0 R >>", stream(content));
    }

    private static String stream(String content) {
        return "<< /Length " + content.length() + " >>\nstream\n" + content + "\nendstream";
    }

    /** A PDF with a classic xref table from the given objects (number = index + 1). */
    private static byte[] pdf(String... objects) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        int[] offsets = new int[objects.length];
        for (int index = 0; index < objects.length; index++) {
            offsets[index] = builder.length();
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

    private static String plainText(ReadResult result) {
        return result.document().sections().stream().flatMap(section -> section.blocks().stream()).map(MalformedInputTest::plainText).collect(Collectors.joining(" "));
    }

    private static String plainText(Block block) {
        List<Inline> inlines = block instanceof Paragraph paragraph ? paragraph.inlines() : block instanceof Heading heading ? heading.inlines() : List.of();
        return inlines.stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining());
    }

    /** A DOCX of only word/document.xml with this body, plus extra parts (path, xml, path, xml …). */
    private static ReadResult readDocxBody(String bodyXml, String... extraParts) throws IOException {
        List<Packages.Entry> entries = new ArrayList<>();
        entries.add(new Packages.Entry("word/document.xml", ("<w:document xmlns:w='http://schemas.openxmlformats.org/wordprocessingml/2006/main'><w:body>"
                + bodyXml + "</w:body></w:document>").getBytes(StandardCharsets.UTF_8)));
        for (int index = 0; index < extraParts.length; index += 2) {
            entries.add(new Packages.Entry(extraParts[index], extraParts[index + 1].getBytes(StandardCharsets.UTF_8)));
        }
        return read(Packages.zip(entries), DocumentFormat.DOCX);
    }

    private static byte[] odt(String bodyXml) {
        return Packages.zip(List.of(new Packages.Entry("content.xml", ("<office:document-content xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0'"
                + " xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0' xmlns:draw='urn:oasis:names:tc:opendocument:xmlns:drawing:1.0'>"
                + "<office:body><office:text>" + bodyXml + "</office:text></office:body></office:document-content>").getBytes(StandardCharsets.UTF_8))));
    }

    private static byte[] replaceEntries(byte[] packageBytes, Predicate<String> match, String content) {
        return replaceEntries(packageBytes, match, content.getBytes(StandardCharsets.UTF_8));
    }

    /** A copy of the package with the content of every entry whose name matches replaced. */
    private static byte[] replaceEntries(byte[] packageBytes, Predicate<String> match, byte[] content) {
        List<Packages.Entry> entries = new ArrayList<>();
        int replaced = 0;
        for (Packages.Entry entry : Packages.entries(packageBytes)) {
            if (match.test(entry.name())) {
                replaced++;
                entries.add(new Packages.Entry(entry.name(), content));
            } else {
                entries.add(entry);
            }
        }
        assertTrue(replaced > 0, "Test setup: the package has the entry to replace.");
        return Packages.zip(entries);
    }

    private static byte[] ihdr(int width, int height, int colorType) {
        return ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) colorType).array();
    }

    /** A 1×1 8-bit PNG; the extra chunks (type, data, type, data …) stand between IHDR and IDAT; CRCs are zero (unchecked). */
    private static byte[] png(int colorType, byte[] scanlines, Object... extra) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(output, "IHDR", ihdr(1, 1, colorType));
        for (int index = 0; index < extra.length; index += 2) {
            chunk(output, (String) extra[index], (byte[]) extra[index + 1]);
        }
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed, new Deflater(Deflater.BEST_SPEED))) {
            zlib.write(scanlines);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        chunk(output, "IDAT", compressed.toByteArray());
        chunk(output, "IEND", new byte[0]);
        return output.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream output, String type, byte[] data) {
        output.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        output.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        output.writeBytes(data);
        output.writeBytes(new byte[4]);
    }
}
