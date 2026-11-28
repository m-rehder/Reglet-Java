package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HyphenationPatterns;
import com.maganati.reglet.Length;
import com.maganati.reglet.MacroProject;
import com.maganati.reglet.PageBorders;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxDocumentReader;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxReadOptions;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Ports of PageBorderChecks, MacroChecks and HyphenationChecks. */
class BordersMacrosHyphenationTest {
    // --- PageBorderChecks ----------------------------------------------------------------------------------------

    private static PortableDocument bordered() {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Text"))).withPageBorders(new PageBorders()
                .withTop(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(2), Color.fromHex("#FF0000"))).withBottom(new ParagraphBorder(BorderStyle.DOUBLE))
                .withOffset(Length.fromPoints(12))));
    }

    @Test
    void pageBordersInDocx() {
        byte[] bytes = Packages.write(bordered(), DocumentFormat.DOCX);
        String content = Packages.readText(bytes, "word/document.xml");
        assertTrue(content.contains("w:pgBorders") && content.contains("w:color=\"FF0000\"") && content.contains("w:val=\"nil\""));
        PageBorders borders = Packages.read(bytes, DocumentFormat.DOCX).sections().get(0).pageBorders();
        assertNotNull(borders);
        assertTrue(borders.top().style() == BorderStyle.SINGLE && borders.top().width().points() == 2 && borders.bottom().style() == BorderStyle.DOUBLE);
        assertNull(borders.left(), "a side without a border stays empty");
        assertEquals(12, borders.offset().points());
    }

    @Test
    void pageBordersInPdfAndOdt() throws IOException {
        String content = PdfStreams.decompress(Packages.write(bordered(), DocumentFormat.PDF));
        assertTrue(content.contains(" l\n") && content.contains("\nS\n"), "the border is drawn and stroked");
        ByteArrayOutputStream odt = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(bordered(), odt, DocumentFormat.ODT);
        String styles = Packages.readText(odt.toByteArray(), "styles.xml");
        assertTrue(styles.contains("fo:border-top") && styles.contains("2pt solid #FF0000"));
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("page border")));
        PageBorders borders = Packages.read(odt.toByteArray(), DocumentFormat.ODT).sections().get(0).pageBorders();
        assertTrue(borders.top().style() == BorderStyle.SINGLE && borders.top().width().points() == 2);
        assertEquals(Color.fromHex("#FF0000").toString(), borders.top().color().toString());
        assertEquals(BorderStyle.DOUBLE, borders.bottom().style());
    }

    // --- MacroChecks ---------------------------------------------------------------------------------------------

    private static final byte[] PROJECT = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1, 2, 3, 4, 5, 6, 7, 8};

    private static PortableDocument macroDoc(MacroProject project) {
        return new PortableDocument(new DocumentMetadata().withMacroProject(project), new Section(new Paragraph(new TextRun("Hello"))));
    }

    private static byte[] write(PortableDocument document) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(document, buffer);
        return buffer.toByteArray();
    }

    private static String part(byte[] bytes, String name) {
        return Packages.hasPart(bytes, name) ? Packages.readText(bytes, name) : "";
    }

    private static ReadResult read(byte[] bytes, boolean keep) throws IOException {
        return new DocxDocumentReader().read(new ByteArrayInputStream(bytes), DocxReadOptions.DEFAULT.withKeepMacros(keep));
    }

    @Test
    void macroProjectIsCopiedAndNotEmpty() {
        assertThrows(IllegalArgumentException.class, () -> new MacroProject(new byte[0]));
        byte[] source = {1, 2};
        MacroProject project = new MacroProject(source);
        source[0] = 9;
        assertEquals(1, project.data()[0], "the bytes are copied");
    }

    @Test
    void writesMacroEnabledPackage() throws IOException {
        byte[] bytes = write(macroDoc(new MacroProject(PROJECT)));
        assertTrue(Packages.hasPart(bytes, "word/vbaProject.bin"));
        assertTrue(part(bytes, "[Content_Types].xml").contains("macroEnabled.main+xml") && part(bytes, "[Content_Types].xml").contains("application/vnd.ms-office.vbaProject"));
        assertTrue(part(bytes, "word/_rels/document.xml.rels").contains("relationships/vbaProject"));
        byte[] plain = write(macroDoc(null));
        assertTrue(!Packages.hasPart(plain, "word/vbaProject.bin") && !part(plain, "[Content_Types].xml").contains("macroEnabled"));
    }

    @Test
    void dropsMacrosByDefault() throws IOException {
        ReadResult result = read(write(macroDoc(new MacroProject(PROJECT))), false);
        assertNull(result.document().metadata().macroProject());
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("KeepMacros")), "the drop is reported");
        byte[] unchanged = write(result.document());
        assertFalse(Packages.hasPart(unchanged, "word/vbaProject.bin"), "the unchanged path drops the part");
        assertTrue(!part(unchanged, "[Content_Types].xml").contains("macroEnabled") && !part(unchanged, "[Content_Types].xml").contains("vbaProject"));
        assertFalse(part(unchanged, "word/_rels/document.xml.rels").contains("vbaProject"));
        assertTrue(read(unchanged, false).warnings().stream().noneMatch(warning -> warning.message().contains("KeepMacros")));
        byte[] rebuilt = write(new PortableDocument(result.document().metadata(), new Section(new Paragraph(new TextRun("New")))));
        assertTrue(!Packages.hasPart(rebuilt, "word/vbaProject.bin") && !part(rebuilt, "[Content_Types].xml").contains("macroEnabled"));
    }

    @Test
    void keepsMacrosOnRequest() throws IOException {
        byte[] source = write(macroDoc(new MacroProject(PROJECT)));
        ReadResult result = read(source, true);
        assertArrayEquals(PROJECT, result.document().metadata().macroProject().data());
        assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains("KeepMacros")));
        assertArrayEquals(source, write(result.document()), "an untouched document keeps its package");
        byte[] rebuilt = write(new PortableDocument(result.document().metadata(), new Section(new Paragraph(new TextRun("New")))));
        assertTrue(Packages.hasPart(rebuilt, "word/vbaProject.bin") && part(rebuilt, "[Content_Types].xml").contains("macroEnabled.main+xml"));
        assertArrayEquals(PROJECT, read(rebuilt, true).document().metadata().macroProject().data());
        assertEquals(2, part(rebuilt, "word/_rels/document.xml.rels").split("relationships/vbaProject", -1).length, "one relationship only");
    }

    @Test
    void rebuildsWithOrWithoutProject() throws IOException {
        PortableDocument plain = read(write(macroDoc(null)), false).document();
        byte[] added = write(new PortableDocument(plain.metadata().withMacroProject(new MacroProject(PROJECT)), plain.sections()));
        assertTrue(Packages.hasPart(added, "word/vbaProject.bin"), "an added project is written");
        byte[] other = {7, 7, 7};
        PortableDocument kept = read(write(macroDoc(new MacroProject(PROJECT))), true).document();
        byte[] replaced = write(new PortableDocument(kept.metadata().withMacroProject(new MacroProject(other)), kept.sections()));
        assertArrayEquals(other, read(replaced, true).document().metadata().macroProject().data(), "the model bytes win");
    }

    // --- HyphenationChecks ---------------------------------------------------------------------------------------

    private static HyphenationPatterns patterns() {
        return HyphenationPatterns.parse("hy3ph\n");
    }

    @Test
    void calculatesAndAppliesBreaks() {
        assertEquals(List.of(2), patterns().breakPositions("hyphen"));
        assertTrue(patterns().breakPositions("cat").isEmpty());
        assertEquals(List.of(2), HyphenationPatterns.parse(".ab1c").breakPositions("abcabcab"), "a border pattern only matches at the word border");
        assertEquals("hy­phen", patterns().apply("hyphen"));
        assertEquals("a hy­phen here", patterns().applyToText("a hyphen here"));
        assertEquals("hy", patterns().apply("hy"), "a short word is not broken");
        assertEquals("", patterns().apply(""));
    }

    private static PortableDocument narrow(String text) {
        return new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun(text))).withPageSize(new PageSize(Length.fromPoints(60), Length.fromPoints(200)))
                .withMargins(new PageMargins(Length.fromPoints(10))));
    }

    @Test
    void breaksInPdf() throws IOException {
        String soft = PdfStreams.decompress(Packages.write(narrow("Extra­ordinarily"), DocumentFormat.PDF));
        assertTrue(soft.contains("(-) Tj") && !soft.contains("­"), "the PDF draws the hyphen at the soft hyphen, not the soft hyphen");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(narrow("hyphenation"), buffer, PdfWriteOptions.DEFAULT.withHyphenation(patterns()));
        assertTrue(PdfStreams.decompress(buffer.toByteArray()).contains("(-) Tj"), "the PDF breaks the word with the patterns");
    }

    @Test
    void hyphenationInDocx() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Text")))), buffer,
                DocxWriteOptions.DEFAULT.withAutoHyphenation(true));
        String settings = Packages.readText(buffer.toByteArray(), "word/settings.xml");
        assertTrue(settings.contains("autoHyphenation") && settings.contains("hyphenationZone"));
        assertTrue(Packages.readText(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Extra­ordinarily")))),
                DocumentFormat.DOCX), "word/document.xml").contains("­"), "the soft hyphen stays in the text");
    }
}
