package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageFrame;
import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TemplateContent;
import com.maganati.reglet.TemplateContentKind;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Watermark;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.odt.OdtDocumentReader;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtEncryptionOptions;
import com.maganati.reglet.odt.OdtReadOptions;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

/** Ports of OdtEncryptionChecks (OF-E05), TemplateChecks (S01) and ListFormattingChecks (Y06). */
class OdtEncryptionTemplatesListsTest {
    // --- OdtEncryptionChecks -------------------------------------------------------------------------------------

    private static final String PASSWORD = "correct horse battery staple";

    private static PortableDocument secret() {
        return PortableDocument.create().heading("Encrypted", 1).paragraph("Secret text").bulletList("one", "two").build();
    }

    private static byte[] encrypted() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(secret(), buffer, OdtWriteOptions.DEFAULT.withEncryption(new OdtEncryptionOptions(PASSWORD)));
        return buffer.toByteArray();
    }

    static String allText(List<Block> blocks) {
        StringBuilder text = new StringBuilder();
        for (Block block : blocks) {
            List<Inline> inlines = block instanceof Paragraph paragraph ? paragraph.inlines() : block instanceof Heading heading ? heading.inlines() : List.of();
            inlines.stream().filter(TextRun.class::isInstance).forEach(run -> text.append(((TextRun) run).text()));
            if (block instanceof ListBlock list) {
                list.items().forEach(item -> text.append(allText(item.blocks())));
            } else if (block instanceof TableBlock table) {
                table.rows().forEach(row -> row.cells().forEach(cell -> text.append(allText(cell.blocks()))));
            }
        }
        return text.toString();
    }

    private static String allText(PortableDocument document) {
        StringBuilder text = new StringBuilder();
        document.sections().forEach(section -> text.append(allText(section.blocks())));
        return text.toString();
    }

    @Test
    void roundTripsEncryptedPackage() throws IOException {
        byte[] bytes = encrypted();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry first = zip.getNextEntry();
            assertEquals("mimetype", first.getName());
            assertEquals(ZipEntry.STORED, first.getMethod(), "the mimetype entry is stored");
        }
        String manifest = Packages.readText(bytes, "META-INF/manifest.xml");
        assertTrue(manifest.contains("manifest:encryption-data") && manifest.contains("http://www.w3.org/2001/04/xmlenc#aes256-cbc") && manifest.contains("PBKDF2")
                && manifest.contains("manifest:checksum-type"));
        String stored = new String(Packages.readPart(bytes, "content.xml"), StandardCharsets.ISO_8859_1);
        assertTrue(!stored.contains("office:document-content") && !stored.contains("<?xml"), "the encrypted content is not readable XML");
        assertTrue(allText(new OdtDocumentReader().read(new ByteArrayInputStream(bytes), OdtReadOptions.DEFAULT.withPassword(PASSWORD)).document()).contains("Secret text"));
        assertTrue(allText(DocumentReader.read(new ByteArrayInputStream(bytes), DocumentFormat.ODT, PASSWORD).document()).contains("Secret text"), "the facade opens it");
    }

    @Test
    void requiresTheRightPassword() throws IOException {
        byte[] bytes = encrypted();
        assertThrows(DocumentValidationException.class, () -> new OdtDocumentReader().read(new ByteArrayInputStream(bytes)));
        assertThrows(DocumentValidationException.class, () -> new OdtDocumentReader().read(new ByteArrayInputStream(bytes), OdtReadOptions.DEFAULT.withPassword("wrong")));
    }

    @Test
    void writesPlainAfterEncryptedRead() throws IOException {
        PortableDocument read = new OdtDocumentReader().read(new ByteArrayInputStream(encrypted()), OdtReadOptions.DEFAULT.withPassword(PASSWORD)).document();
        byte[] plain = Packages.write(read, DocumentFormat.ODT);
        assertFalse(Packages.readText(plain, "META-INF/manifest.xml").contains("encryption-data"));
        assertTrue(allText(Packages.read(plain, DocumentFormat.ODT)).contains("Secret text"));
    }

    // --- TemplateChecks ------------------------------------------------------------------------------------------

    @Test
    void copiesTemplateBytes() {
        byte[] source = {1, 2, 3};
        DocumentTemplate template = DocumentTemplate.fromBytes(source);
        source[0] = 9;
        assertEquals(1, template.data()[0], "the template copies input bytes");
        template.data()[0] = 8;
        assertEquals(1, template.data()[0], "the template does not expose its storage");
        assertThrows(IllegalArgumentException.class, () -> DocumentTemplate.fromBytes(new byte[0]));
    }

    @Test
    void snapshotsBindings() {
        DocumentTemplate original = DocumentTemplate.fromBytes(new byte[] {1}).bindText("Title", "Erst");
        DocumentTemplate extended = original.bindText("Author", "Second");
        assertTrue(original.placeholders().size() == 1 && extended.placeholders().size() == 2);
        assertEquals("Erst", ((TextRun) extended.placeholders().get("Title").inlines().get(0)).text());
        Map<String, TemplateContent> placeholders = original.placeholders();
        assertThrows(UnsupportedOperationException.class, () -> placeholders.put("x", TemplateContent.fromInline(new TextRun("x"))), "the placeholders are read-only");
        assertEquals("New", ((TextRun) original.bindText("Title", "New").placeholders().get("Title").inlines().get(0)).text());
        assertEquals("Erst", ((TextRun) original.placeholders().get("Title").inlines().get(0)).text(), "rebinding does not modify the original");
    }

    @Test
    void bindsInlineAndBlockContent() {
        TemplateContent inline = TemplateContent.fromInline(new TextRun("Hello"));
        assertTrue(inline.kind() == TemplateContentKind.INLINE && inline.blocks().isEmpty() && inline.inlines().size() == 1);
        TemplateContent block = TemplateContent.fromBlocks(List.of(new Paragraph(new TextRun("Text"))));
        assertTrue(block.kind() == TemplateContentKind.BLOCK && block.inlines().isEmpty() && block.blocks().size() == 1);
        List<Inline> source = new ArrayList<>(List.of(new TextRun("a")));
        TemplateContent snapshot = TemplateContent.fromInlines(source);
        source.add(new TextRun("b"));
        assertEquals(1, snapshot.inlines().size(), "inline content takes a snapshot");
        assertThrows(RuntimeException.class, () -> TemplateContent.fromInlines(Arrays.asList((Inline) null)));
        assertThrows(RuntimeException.class, () -> TemplateContent.fromBlocks(Arrays.asList((Block) null)));
        assertThrows(NullPointerException.class, () -> TemplateContent.fromInline(null));
        assertThrows(NullPointerException.class, () -> TemplateContent.fromBlock(null));
        assertThrows(NullPointerException.class, () -> TemplateContent.fromInlines(null));
        assertThrows(NullPointerException.class, () -> TemplateContent.fromBlocks(null));
    }

    @Test
    void rejectsInvalidPlaceholderNames() {
        DocumentTemplate template = DocumentTemplate.fromBytes(new byte[] {1});
        assertThrows(NullPointerException.class, () -> template.bindText(null, "x"));
        assertThrows(IllegalArgumentException.class, () -> template.bindText("   ", "x"));
        assertThrows(IllegalArgumentException.class, () -> template.bindText("{x}", "x"));
        assertThrows(IllegalArgumentException.class, () -> template.bindText("x}", "x"));
        assertThrows(NullPointerException.class, () -> template.bind("Title", (TemplateContent) null));
        assertThrows(NullPointerException.class, () -> DocumentTemplate.marker(null));
        assertThrows(IllegalArgumentException.class, () -> DocumentTemplate.marker("a{b"));
        assertEquals("{{Title}}", DocumentTemplate.marker("Title"));
        assertTrue(DocumentTemplate.OPENING_DELIMITER.equals("{{") && DocumentTemplate.CLOSING_DELIMITER.equals("}}"));
    }

    @Test
    void setsBodyPlaceholder() {
        DocumentTemplate template = DocumentTemplate.fromBytes(new byte[] {1});
        assertNull(template.bodyPlaceholder());
        assertEquals("Content", template.body("Content").bodyPlaceholder());
        assertNull(template.bodyPlaceholder(), "body does not modify the original");
        assertThrows(NullPointerException.class, () -> template.body(null));
        assertThrows(IllegalArgumentException.class, () -> template.body(""));
        assertThrows(IllegalArgumentException.class, () -> template.body("{{x}}"));
    }

    @Test
    void validatesWatermarkAndPageFrame() {
        Watermark watermark = new Watermark("ENTWURF");
        assertTrue(watermark.opacity() == 0.1 && watermark.rotation() == 45 && watermark.fontSize().equals(Length.fromPoints(48)));
        assertTrue(new Watermark("x").withOpacity(0).opacity() == 0 && new Watermark("x").withOpacity(1).opacity() == 1 && new Watermark("x").withRotation(-360).rotation() == -360);
        assertThrows(IllegalArgumentException.class, () -> new Watermark("  "));
        assertThrows(IllegalArgumentException.class, () -> new Watermark("x").withOpacity(-0.1));
        assertThrows(IllegalArgumentException.class, () -> new Watermark("x").withOpacity(1.1));
        assertThrows(IllegalArgumentException.class, () -> new Watermark("x").withOpacity(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Watermark("x").withRotation(361));
        assertThrows(IllegalArgumentException.class, () -> new Watermark("x").withFontSize(Length.ZERO));
        PageFrame frame = new PageFrame();
        assertTrue(frame.width().equals(Length.fromPoints(1)) && frame.inset().equals(Length.fromPoints(18)) && frame.color().equals(Color.BLACK));
        assertEquals(Length.ZERO, new PageFrame().withInset(Length.ZERO).inset());
        assertThrows(IllegalArgumentException.class, () -> new PageFrame().withWidth(Length.ZERO));
        assertThrows(IllegalArgumentException.class, () -> new PageFrame().withInset(Length.fromPoints(-1)));
        PageTemplate template = new PageTemplate().withHeader(new HeaderFooter(new Paragraph(new TextRun("Header")))).withFooter(new HeaderFooter(new Paragraph(new TextRun("Footer"))))
                .withWatermark(new Watermark("ENTWURF")).withPageFrame(new PageFrame());
        assertTrue(template.header() != null && template.footer() != null && template.watermark().text().equals("ENTWURF") && template.pageFrame() != null);
        PageTemplate empty = new PageTemplate();
        assertTrue(empty.header() == null && empty.footer() == null && empty.watermark() == null && empty.pageFrame() == null);
    }

    // --- ListFormattingChecks ------------------------------------------------------------------------------------

    private static PortableDocument numbered(ListNumberFormat format, int start, int items) {
        List<ListItem> list = new ArrayList<>();
        for (int index = 0; index < items; index++) {
            list.add(new ListItem(new Paragraph(new TextRun(items == 2 ? (index == 0 ? "one" : "two") : "Item"))));
        }
        return Lists.document(Lists.list(ListKind.NUMBER, list, format, start, null, false, 1));
    }

    private static List<String> xs(String content, String text) {
        Matcher matcher = Pattern.compile("([0-9.]+) [0-9.]+ Td\n\\(" + text + "\\) Tj").matcher(content);
        List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.group(1));
        }
        return found;
    }

    @Test
    void writesNumberFormatsAndStarts() {
        String numbering = Packages.readText(Packages.write(numbered(ListNumberFormat.LOWER_ROMAN, 3, 2), DocumentFormat.DOCX), "word/numbering.xml");
        assertTrue(numbering.contains("w:val=\"lowerRoman\"") && numbering.contains("<w:start w:val=\"3\""));
        PortableDocument letters = numbered(ListNumberFormat.UPPER_LETTER, 4, 2);
        String name = ((ListBlock) letters.sections().get(0).blocks().get(0)).numberingName();
        String content = Packages.readText(Packages.write(letters, DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("text:list-style style:name=\"" + name + "\"") && content.contains("text:style-name=\"" + name + "\""), "the list style is the numbering definition");
        assertTrue(content.contains("text:start-value=\"4\"") && content.contains("style:num-format=\"A\""));
        String pdf = PdfStreams.decompress(Packages.write(numbered(ListNumberFormat.LOWER_ROMAN, 3, 2), DocumentFormat.PDF));
        assertTrue(pdf.contains("(iii.) Tj") && pdf.contains("(iv.) Tj"));
    }

    @Test
    void usesTheSameListGeometryInAllFormats() {
        PortableDocument document = PortableDocument.create().bulletList("Item").build();
        String content = PdfStreams.decompress(Packages.write(document, DocumentFormat.PDF));
        assertEquals(List.of("90"), xs(content, "\\\\225"), "the marker hangs 18 pt before the text");
        assertEquals(List.of("108"), xs(content, "Item"), "the text is indented 36 pt");
        assertTrue(Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml")
                .contains("text:label-followed-by=\"listtab\" text:list-tab-stop-position=\"36pt\" fo:text-indent=\"-18pt\" fo:margin-left=\"36pt\""));
        List<String> positions = xs(PdfStreams.decompress(Packages.write(numbered(ListNumberFormat.UPPER_ROMAN, 1, 8), DocumentFormat.PDF)), "Item");
        assertTrue(positions.size() == 8 && positions.get(0).equals("108"), positions.toString());
        assertEquals("144", positions.get(7), "the text after VIII. moves to the next default tab stop");
    }

    @Test
    void ignoresFormatForBullets() {
        PortableDocument document = Lists.document(Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("one")))), ListNumberFormat.UPPER_ROMAN, 5, null, false, 1));
        ListBlock list = (ListBlock) document.sections().get(0).blocks().get(0);
        byte[] odt = Packages.write(document, DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("text:list-level-style-bullet") && !content.contains("start-value") && !content.contains("style:num-format"));
        PortableDocument read = Packages.read(odt, DocumentFormat.ODT);
        ListBlock readList = (ListBlock) read.sections().get(0).blocks().get(0);
        assertEquals(ListKind.BULLET, Lists.level(read, readList).kind());
        assertEquals(list.numberingName(), readList.numberingName());
    }

    @Test
    void rejectsInvalidListValues() {
        assertThrows(IllegalArgumentException.class, () -> new NumberingLevel().withStart(0));
        assertThrows(NullPointerException.class, () -> new NumberingLevel().withFormat(null)); // C#: an undefined enum value
        assertThrows(IllegalArgumentException.class, () -> new NumberingDefinition("1 List", List.of(new NumberingLevel())));
        assertThrows(IllegalArgumentException.class, () -> new NumberingDefinition("", List.of(new NumberingLevel())));
        assertThrows(IllegalArgumentException.class, () -> new NumberingDefinition("n", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new NumberingDefinition("n", Collections.nCopies(NumberingDefinition.MAX_LEVELS + 1, new NumberingLevel())));
        assertEquals(NumberingDefinition.MAX_LEVELS, new NumberingDefinition("n", List.of(new NumberingLevel().withStart(5))).levels().size());
        assertThrows(DocumentValidationException.class, () -> new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x"))))
                .withNumbering(List.of(new NumberingDefinition("n", List.of(new NumberingLevel())), new NumberingDefinition("n", List.of(new NumberingLevel())))));
        assertInstanceOf(Paragraph.class, new Paragraph(new TextRun("x")));
    }
}
