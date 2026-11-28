package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.ListScan;
import com.maganati.reglet.internal.xml.XDocument;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of DocxWriterChecks: parts, properties, styles, paragraphs, runs, lists, tables, images, breaks, header and footer. */
class DocxWriterTest {
    private static byte[] write(PortableDocument document) {
        return Packages.write(document, DocumentFormat.DOCX);
    }

    private static String body(PortableDocument document) {
        return Packages.readText(write(document), "word/document.xml");
    }

    private static int count(String text, String part) {
        return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    void writesRequiredParts() {
        byte[] zip = write(PortableDocument.create().paragraph("Hello").build());
        assertTrue(zip.length > 0);
        List<String> names = Packages.names(zip);
        for (String part : List.of("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/_rels/document.xml.rels")) {
            assertTrue(names.contains(part), "Required part missing: " + part);
        }
        for (Packages.Entry entry : Packages.entries(zip)) {
            XDocument.parse(new String(entry.data(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void passesSubsetValidator() {
        PortableDocument document = PortableDocument.create().metadata("Title", "Author").heading("Heading", 1)
                .paragraph(p -> p.text("Text ").bold("bold")).bulletList("a", "b").table(t -> t.header("A", "B").row("1", "2"))
                .pageBreak().paragraph("End").build();
        List<String> errors = PackageValidators.docx(write(document));
        assertTrue(errors.isEmpty(), String.join("; ", errors));
    }

    @Test
    void writesCoreProperties() {
        byte[] zip = write(PortableDocument.create().metadata("Title", "Author", "Subject", List.of("a", "b"), "de-DE",
                OffsetDateTime.of(2026, 9, 24, 0, 0, 0, 0, ZoneOffset.UTC)).paragraph("x").build());
        String core = Packages.readText(zip, "docProps/core.xml");
        assertTrue(core.contains("Title") && core.contains("Author") && core.contains("de-DE") && core.contains("2026-09-24T00:00:00Z"), core);
        assertTrue(Packages.readText(zip, "docProps/app.xml").contains("Reglet"));
        String rootRels = Packages.readText(zip, "_rels/.rels");
        assertTrue(rootRels.contains("core-properties") && rootRels.contains("extended-properties"));
    }

    @Test
    void writesSectionProperties() {
        String body = body(PortableDocument.create().page(PageSize.LETTER, PageMargins.NORMAL, PageOrientation.LANDSCAPE).build());
        assertTrue(body.contains("w:w=\"15840\"") && body.contains("w:h=\"12240\""), "landscape letter in twips");
        assertTrue(body.contains("w:orient=\"landscape\""));
        assertTrue(body.contains("w:top=\"1440\"") && body.contains("w:left=\"1440\""), "1 inch margins");
    }

    @Test
    void writesAllSectionProperties() {
        Section first = new Section(new Paragraph(new TextRun("First section"))).withPageSize(PageSize.LETTER).withOrientation(PageOrientation.LANDSCAPE)
                .withHeader(new HeaderFooter(new Paragraph(new TextRun("Header One"))));
        Section second = new Section(new Paragraph(new TextRun("Second section"))).withPageSize(PageSize.A4);
        String body = body(new PortableDocument(new DocumentMetadata(), List.of(first, second)));
        assertEquals(2, count(body, "<w:sectPr"), "Each section has its own page properties.");
        assertTrue(body.contains("<w:pPr><w:spacing w:before=\"0\" w:after=\"0\" w:line=\"1\" w:lineRule=\"exact\" /><w:sectPr"),
                "First section ends with a section break in a paragraph without height.");
        assertTrue(body.contains("w:orient=\"landscape\"") && body.contains("w:w=\"11906\"") && body.contains("headerReference"));
    }

    @Test
    void writesStandardStyles() {
        byte[] zip = write(PortableDocument.create().heading("Heading", 1).build());
        String styles = Packages.readText(zip, "word/styles.xml");
        assertTrue(styles.contains("w:styleId=\"Normal\""));
        for (int level = 1; level <= 6; level++) {
            assertTrue(styles.contains("w:styleId=\"Heading" + level + "\""), "Heading" + level);
        }
        assertTrue(styles.contains("w:outlineLvl"));
        assertTrue(Packages.readText(zip, "word/_rels/document.xml.rels").contains("styles.xml"));
    }

    @Test
    void writesParagraphs() {
        String body = body(PortableDocument.create().heading("Title", 2).paragraph(p -> p.text("Centred").alignment(TextAlignment.CENTER)
                .spaceBefore(Length.fromPoints(6)).spaceAfter(Length.fromPoints(12)).leftIndent(Length.fromPoints(18))).build());
        assertTrue(body.contains("w:pStyle w:val=\"Heading2\"") && body.contains("Title"));
        assertTrue(body.contains("w:jc w:val=\"center\""));
        assertTrue(body.contains("w:before=\"120\"") && body.contains("w:after=\"240\"") && body.contains("w:left=\"360\""));
        assertTrue(body.contains("Centred"));
    }

    @Test
    void writesTextRuns() {
        String body = body(PortableDocument.create().paragraph(p -> p.text("normal ")
                .span("bold", true, false, false, null, null, null)
                .span("italic", false, true, false, null, null, null)
                .span("underlined", false, false, true, null, null, null)
                .span("gross", false, false, false, null, Length.fromPoints(20), null)
                .span("rot", false, false, false, Color.fromHex("#FF0000"), null, null)
                .span("serif", false, false, false, null, null, "Times New Roman")).build());
        assertTrue(body.contains("<w:b") && body.contains("<w:i"));
        assertTrue(body.contains("w:u w:val=\"single\""));
        assertTrue(body.contains("w:sz w:val=\"40\""), "20 pt = 40 half-points");
        assertTrue(body.contains("w:color w:val=\"FF0000\""));
        assertTrue(body.contains("w:rFonts w:ascii=\"Times New Roman\""));
    }

    @Test
    void preservesWhitespace() {
        String body = body(PortableDocument.create().paragraph(p -> p.text(" leading").text("following ").text("double  space").text("normal")).build());
        assertEquals(3, count(body, "xml:space=\"preserve\""));
    }

    @Test
    void writesNumbering() {
        byte[] zip = write(PortableDocument.create().paragraph("x").build());
        String numbering = Packages.readText(zip, "word/numbering.xml");
        // A document without lists has no numbering definitions; the part stays valid.
        assertTrue(numbering.contains("<w:numbering"));
        assertFalse(numbering.contains("w:abstractNum") || numbering.contains("<w:num "));
        assertTrue(Packages.readText(zip, "word/_rels/document.xml.rels").contains("numbering.xml"));
    }

    @Test
    void writesLists() {
        ListBlock nested = Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("two-a")))), ListNumberFormat.DECIMAL, 1, null, false, 2);
        ListBlock list = Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("one"))),
                new ListItem(List.<Block>of(new Paragraph(new TextRun("two")), nested))));
        String body = body(Lists.document(list));
        assertTrue(body.contains("w:ilvl w:val=\"0\"") && body.contains("w:ilvl w:val=\"1\""));
        assertTrue(body.contains("w:numId w:val=\"2\"") && body.contains("w:numId w:val=\"1\""));
        assertTrue(body.contains("one") && body.contains("two-a"));
    }

    /** Two lists of the same format stay two lists when read back: every list has its own numbering id. */
    @Test
    void keepsSeparateLists() {
        PortableDocument document = Lists.document(List.<Block>of(Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("a"))))),
                Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("b")))))));
        List<Block> blocks = Packages.read(write(document), DocumentFormat.DOCX).sections().get(0).blocks();
        assertTrue(blocks.size() == 2 && blocks.get(0) instanceof ListBlock && blocks.get(1) instanceof ListBlock);
    }

    /** Two lists with the same numbering definition continue each other, also across a paragraph, and keep one definition. */
    @Test
    void continuesSharedNumbering() {
        PortableDocument document = PortableDocument.create().numbering(new NumberingDefinition("steps", List.of(new NumberingLevel().withKind(ListKind.NUMBER))))
                .list("steps", "one", "two").paragraph("Text in between").list("steps", "three", "four").build();
        PortableDocument read = Packages.read(write(document), DocumentFormat.DOCX);
        List<ListBlock> lists = List.copyOf(ListScan.collect(read.sections().get(0).blocks()));
        assertEquals(2, lists.size());
        assertEquals(lists.get(0).numberingName(), lists.get(1).numberingName());
        assertEquals(1, read.numbering().size());
        assertEquals(NumberingDefinition.MAX_LEVELS, read.numbering().get(0).levels().size());
    }

    @Test
    void writesTables() {
        String body = body(PortableDocument.create().table(t -> t.header("Metric", "Value").row("Documents", "42")).build());
        for (String part : List.of("<w:tbl>", "<w:tblGrid>", "<w:gridCol", "<w:tblHeader", "<w:tblBorders>", "<w:tblCellMar>", "Metric", "42")) {
            assertTrue(body.contains(part), part);
        }
    }

    @Test
    void writesImages() {
        byte[] png = createPng(96, 48);
        byte[] zip = write(PortableDocument.create().image(png, ImageMediaType.PNG, "Png image", null, null, com.maganati.reglet.ImageScaleMode.ORIGINAL)
                .image(createJpeg(96, 48), ImageMediaType.JPEG).build());
        List<String> names = Packages.names(zip);
        assertTrue(names.contains("word/media/image1.png") && names.contains("word/media/image2.jpeg"));
        assertArrayEquals(png, Packages.readPart(zip, "word/media/image1.png"));
        String rels = Packages.readText(zip, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("media/image1.png") && rels.contains("media/image2.jpeg"));
        String body = Packages.readText(zip, "word/document.xml");
        assertTrue(body.contains("<w:drawing>"));
        assertTrue(body.contains("r:embed=\"rId4\""), "First image relationship is rId4 (rId3 = settings.xml).");
        assertTrue(body.contains("Png image"));
    }

    @Test
    void writesImageExtents() {
        String body = body(PortableDocument.create().image(createPng(96, 48), ImageMediaType.PNG).build());
        assertTrue(body.contains("cx=\"914400\"") && body.contains("cy=\"457200\""), "1 in x 0.5 in in EMU");
    }

    @Test
    void writesPageBreaks() {
        String body = body(PortableDocument.create().paragraph("before").pageBreak().paragraph("after").build());
        assertTrue(body.contains("w:br w:type=\"page\""));
        int before = body.indexOf("before");
        int pageBreak = body.indexOf("w:type=\"page\"");
        int after = body.indexOf("after");
        assertTrue(before >= 0 && pageBreak > before && after > pageBreak, "The break lies between the paragraphs.");
    }

    @Test
    void writesHeaderFooter() {
        Section section = new Section(new Paragraph(new TextRun("Text"))).withHeader(new HeaderFooter(new Paragraph(new TextRun("Header"))))
                .withFooter(new HeaderFooter(new Paragraph(new PageNumberField())));
        byte[] zip = write(new PortableDocument(new DocumentMetadata(), List.of(section)));
        String header = Packages.readText(zip, "word/header1.xml");
        assertTrue(header.contains("<w:hdr") && header.contains("Header"));
        String footer = Packages.readText(zip, "word/footer1.xml");
        assertTrue(footer.contains("<w:ftr") && footer.contains("PAGE"));
        String body = Packages.readText(zip, "word/document.xml");
        assertTrue(body.contains("headerReference") && body.contains("footerReference"));
        String rels = Packages.readText(zip, "word/_rels/document.xml.rels");
        assertTrue(rels.contains("header1.xml") && rels.contains("footer1.xml"));
    }

    /** A PNG with only IHDR and IEND (zero CRCs), enough for the image header reader. */
    private static byte[] createPng(int width, int height) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] ihdr = ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) 2).array();
        appendChunk(bytes, "IHDR", ihdr);
        appendChunk(bytes, "IEND", new byte[0]);
        return bytes.toByteArray();
    }

    private static byte[] createJpeg(int width, int height) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10});
        bytes.writeBytes("JFIF\0".getBytes(StandardCharsets.US_ASCII));
        bytes.writeBytes(new byte[] {0x01, 0x01, 0x01, 0x00, 0x48, 0x00, 0x48, 0x00, 0x00});
        bytes.writeBytes(new byte[] {(byte) 0xFF, (byte) 0xC0, 0x00, 0x11, 0x08, (byte) (height >> 8), (byte) height, (byte) (width >> 8), (byte) width, 0x03});
        bytes.writeBytes(new byte[] {0x01, 0x11, 0x00, 0x02, 0x11, 0x00, 0x03, 0x11, 0x00, (byte) 0xFF, (byte) 0xD9});
        return bytes.toByteArray();
    }

    private static void appendChunk(ByteArrayOutputStream target, String type, byte[] data) {
        target.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        target.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        target.writeBytes(data);
        target.writeBytes(new byte[4]);
    }
}
