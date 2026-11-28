package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxProtection;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.pdf.PdfAnnotation;
import com.maganati.reglet.pdf.PdfAnnotationKind;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Ports of PdfAnnotationChecks (OF-F01), ProtectionChecks (AD03) and SharedListStyleChecks (OF-B02). */
class AnnotationsProtectionListsTest {
    // --- PdfAnnotationChecks -------------------------------------------------------------------------------------

    private static byte[] write(PortableDocument document, List<PdfAnnotation> annotations) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT.withAnnotations(annotations));
        return buffer.toByteArray();
    }

    private static List<PdfAnnotation> read(byte[] pdf) throws IOException {
        return new PdfDocumentReader().readAnnotations(new ByteArrayInputStream(pdf));
    }

    private static PortableDocument content() {
        return PortableDocument.create().paragraph("Content").build();
    }

    private static PdfAnnotation annotation(PdfAnnotationKind kind, double x, double y) {
        return new PdfAnnotation().withKind(kind).withPage(1).withX(x).withY(y);
    }

    @Test
    void writesAllFourKinds() throws IOException {
        String latin = new String(write(content(), List.of(annotation(PdfAnnotationKind.TEXT, 10, 700).withContent("Note").withAuthor("Maik").withIcon("Note"),
                annotation(PdfAnnotationKind.HIGHLIGHT, 20, 680).withWidth(100).withHeight(12).withContent("important").withColor(Color.fromRgb(0xFF, 0xFF, 0x00)),
                annotation(PdfAnnotationKind.STAMP, 200, 600).withWidth(80).withHeight(30).withIcon("Approved"),
                annotation(PdfAnnotationKind.FREE_TEXT, 300, 500).withWidth(120).withHeight(20).withContent("Free text"))), StandardCharsets.ISO_8859_1);
        for (String expected : List.of("/Subtype /Text", "/Subtype /Highlight", "/Subtype /Stamp", "/Subtype /FreeText", "/Annots [", "/Name /Approved", "/F 4", "/C [")) {
            assertTrue(latin.contains(expected), expected);
        }
    }

    @Test
    void readsTheAnnotationsBack() throws IOException {
        List<PdfAnnotation> annotations = read(write(content(), List.of(
                annotation(PdfAnnotationKind.TEXT, 10, 700).withContent("Review note").withAuthor("Maik").withSubject("Review").withIcon("Comment").withColor(Color.fromRgb(0xFF, 0, 0)),
                annotation(PdfAnnotationKind.HIGHLIGHT, 20, 680).withWidth(100).withHeight(12).withContent("important"),
                annotation(PdfAnnotationKind.STAMP, 200, 600).withWidth(80).withHeight(30).withIcon("Draft"),
                annotation(PdfAnnotationKind.FREE_TEXT, 300, 500).withWidth(120).withHeight(20).withContent("Free text"))));
        assertEquals(4, annotations.size());
        PdfAnnotation note = annotations.get(0);
        assertTrue(note.kind() == PdfAnnotationKind.TEXT && note.content().equals("Review note") && note.author().equals("Maik") && note.subject().equals("Review")
                && note.icon().equals("Comment"));
        assertEquals(Color.fromRgb(0xFF, 0, 0).toString(), String.valueOf(note.color()));
        assertTrue(Math.abs(note.x() - 10) < 0.01 && Math.abs(note.y() - 700) < 0.01);
        assertEquals(18, note.width(), 0.01, "the default size is 18 points");
        assertTrue(annotations.get(1).kind() == PdfAnnotationKind.HIGHLIGHT && Math.abs(annotations.get(1).width() - 100) < 0.01);
        assertTrue(annotations.get(2).kind() == PdfAnnotationKind.STAMP && annotations.get(2).icon().equals("Draft"));
        assertTrue(annotations.get(3).kind() == PdfAnnotationKind.FREE_TEXT && annotations.get(3).content().equals("Free text"));
    }

    @Test
    void placesAnnotationsPerPageAndReportsAMissingPage() throws IOException {
        PortableDocument twoPages = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new Paragraph(new TextRun("one")), new PageBreak(),
                new Paragraph(new TextRun("two")))));
        List<PdfAnnotation> annotations = read(write(twoPages, List.of(new PdfAnnotation().withPage(1).withContent("on page one"), new PdfAnnotation().withPage(2).withContent("on page two"))));
        assertTrue(annotations.size() == 2 && annotations.get(0).page() == 1 && annotations.get(0).content().equals("on page one") && annotations.get(1).page() == 2
                && annotations.get(1).content().equals("on page two"));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(content(), buffer, PdfWriteOptions.DEFAULT.withAnnotations(List.of(new PdfAnnotation().withPage(5).withContent("too far"))));
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("annotation on page 5 is skipped")), result.warnings().toString());
        assertTrue(read(buffer.toByteArray()).isEmpty(), "no annotation object is written");
    }

    @Test
    void rejectsInvalidAreas() {
        assertThrows(IllegalArgumentException.class, () -> new PdfAnnotation().withWidth(0));
        assertThrows(IllegalArgumentException.class, () -> new PdfAnnotation().withHeight(-1));
        assertThrows(IllegalArgumentException.class, () -> new PdfAnnotation().withWidth(Double.NaN));
    }

    // --- ProtectionChecks ----------------------------------------------------------------------------------------

    private static String settings(PortableDocument document, DocxWriteOptions options) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(document, buffer, options);
        return Packages.readText(buffer.toByteArray(), "word/settings.xml");
    }

    private static PortableDocument body() {
        return PortableDocument.create().paragraph("Body").build();
    }

    @Test
    void writesProtection() throws IOException {
        for (Object[] pair : new Object[][] {{DocxProtection.READ_ONLY, "readOnly"}, {DocxProtection.COMMENTS, "comments"}, {DocxProtection.TRACKED_CHANGES, "trackedChanges"},
                {DocxProtection.FORMS, "forms"}}) {
            String settings = settings(body(), DocxWriteOptions.DEFAULT.withProtection((DocxProtection) pair[0]));
            assertTrue(settings.contains("<w:documentProtection") && settings.contains("w:edit=\"" + pair[1] + "\"") && settings.contains("w:enforcement=\"1\""), pair[1].toString());
        }
        assertFalse(settings(body(), DocxWriteOptions.DEFAULT.withProtection(DocxProtection.NONE)).contains("documentProtection"));
    }

    private static String attribute(String settings, String name) {
        Matcher matcher = Pattern.compile("w:" + name + "=\"([^\"]*)\"").matcher(settings);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** The hash of a password as Word computes it (ISO/IEC 29500-1, 17.15.1.29), implemented independently. */
    private static String expectedHash(String password, byte[] salt, int spinCount) throws NoSuchAlgorithmException {
        MessageDigest sha = MessageDigest.getInstance("SHA-512");
        sha.update(salt);
        byte[] hash = sha.digest(password.getBytes(StandardCharsets.UTF_16LE));
        for (int round = 0; round < spinCount; round++) {
            sha.update(hash);
            hash = sha.digest(ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(round).array());
        }
        return Base64.getEncoder().encodeToString(hash);
    }

    @Test
    void writesPasswordProtection() throws IOException, NoSuchAlgorithmException {
        String settings = settings(body(), DocxWriteOptions.DEFAULT.withProtection(DocxProtection.READ_ONLY).withProtectionPassword("Secret123"));
        assertTrue(settings.contains("w:algorithmName=\"SHA-512\"") && settings.contains("w:spinCount=\"100000\"") && !settings.contains("Secret123"));
        String salt = attribute(settings, "saltValue");
        String hash = attribute(settings, "hashValue");
        assertNotNull(salt);
        assertEquals(expectedHash("Secret123", Base64.getDecoder().decode(salt), 100_000), hash);
    }

    private static String settingsAfterEdit(DocxProtection protection) throws IOException {
        ByteArrayOutputStream source = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(body(), source, DocxWriteOptions.DEFAULT.withProtection(DocxProtection.READ_ONLY).withProtectionPassword("secret"));
        PortableDocument read = Packages.read(source.toByteArray(), DocumentFormat.DOCX);
        List<Block> blocks = new ArrayList<>(read.sections().get(0).blocks());
        blocks.add(new Paragraph(new TextRun("added")));
        return settings(read.withSections(List.of(read.sections().get(0).withBlocks(blocks))), DocxWriteOptions.DEFAULT.withProtection(protection));
    }

    @Test
    void keepsOrRemovesProtectionOnEdit() throws IOException {
        assertTrue(settingsAfterEdit(DocxProtection.NONE).contains("documentProtection"), "an edit keeps the source protection");
        assertFalse(settingsAfterEdit(DocxProtection.REMOVE).contains("documentProtection"), "Remove deletes the source protection");
    }

    // --- SharedListStyleChecks -----------------------------------------------------------------------------------

    private static PortableDocument lists(boolean shared) {
        NumberingDefinition first = new NumberingDefinition("First", List.of(new NumberingLevel().withKind(ListKind.NUMBER)));
        NumberingDefinition second = shared ? first : new NumberingDefinition("Second", List.of(new NumberingLevel().withKind(ListKind.NUMBER)));
        ListBlock a = new ListBlock(first.name(), List.of(new ListItem(new Paragraph(new TextRun("one"))), new ListItem(new Paragraph(new TextRun("two")))));
        ListBlock b = new ListBlock(second.name(), List.of(new ListItem(new Paragraph(new TextRun("three")))));
        return new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(a, b))).withNumbering(shared ? List.of(first) : List.of(first, second));
    }

    private static List<String> groups(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        List<String> found = new ArrayList<>();
        while (matcher.find()) {
            found.add(matcher.groupCount() > 0 ? matcher.group(1) : matcher.group());
        }
        return found;
    }

    @Test
    void sharesOneDefinition() {
        byte[] docx = Packages.write(lists(true), DocumentFormat.DOCX);
        String numbering = Packages.readText(docx, "word/numbering.xml");
        assertTrue(groups(numbering, "<w:abstractNum ").size() == 1 && groups(numbering, "<w:num ").size() == 1, numbering);
        assertEquals(1, groups(Packages.readText(docx, "word/document.xml"), "<w:numId w:val=\"(\\d+)\"").stream().distinct().count(), "both lists reference the same numId");
        String content = Packages.readText(Packages.write(lists(true), DocumentFormat.ODT), "content.xml");
        List<String> names = groups(content, "text:list-style style:name=\"([^\"]+)\"");
        assertEquals(1, names.size(), names.toString());
        assertEquals(2, groups(content, "text:list text:style-name=\"" + names.get(0) + "\"").size());
        assertEquals(2, groups(Packages.readText(Packages.write(lists(false), DocumentFormat.DOCX), "word/numbering.xml"), "<w:abstractNum ").size(), "separate definitions");
    }

    @Test
    void continuesTheSharedNumbering() {
        NumberingDefinition definition = new NumberingDefinition("Shared", List.of(new NumberingLevel().withKind(ListKind.NUMBER).withStart(1)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new ListBlock("Shared", List.of(new ListItem(new Paragraph(new TextRun("one"))))),
                new ListBlock("Shared", List.of(new ListItem(new Paragraph(new TextRun("two")))))))).withNumbering(List.of(definition));
        String content = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("text:continue-list=\"List1\"") && content.contains("xml:id=\"List1\"") && content.contains("xml:id=\"List2\""), content);
        assertTrue(PdfStreams.decompress(Packages.write(lists(true), DocumentFormat.PDF)).contains("(3.) Tj"), "the third item continues the shared numbering");
        List<ListBlock> read = Packages.read(Packages.write(lists(true), DocumentFormat.ODT), DocumentFormat.ODT).sections().get(0).blocks().stream()
                .filter(ListBlock.class::isInstance).map(ListBlock.class::cast).toList();
        assertTrue(read.size() == 2 && read.get(0).numberingName().equals(read.get(1).numberingName()), "both lists keep the shared definition");
    }
}
