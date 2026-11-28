package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of CharacterFormattingChecks: run properties in DOCX, ODT and PDF. */
class CharacterFormattingTest {
    private static final String CONTENT_NS = " xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'"
            + " xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0' xmlns:fo='urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0'";

    private static PortableDocument decorated() {
        TextRun decorated = new TextRun("Test").withAllCaps(true).withSmallCaps(true).withStrikethrough(TextStrikethrough.DOUBLE).withBaseline(TextBaseline.SUPERSCRIPT)
                .withHighlight(Color.fromHex("FFFF00")).withUnderlineStyle(TextUnderlineStyle.DASHED).withUnderlineColor(Color.fromHex("FF0000"))
                .withCharacterSpacing(Length.fromPoints(1.5)).withHorizontalScaling(125.0).withKerning(Length.fromPoints(10));
        TextRun position = new TextRun("Pos").withFontSize(Length.fromPoints(10)).withPosition(Length.fromPoints(3));
        return doc(new Paragraph(List.<Inline>of(decorated, position)));
    }

    private static PortableDocument doc(Paragraph paragraph) {
        return new PortableDocument(new DocumentMetadata(), new Section(paragraph));
    }

    private static String docx(PortableDocument document) {
        return Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml");
    }

    private static String odt(PortableDocument document) {
        return Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
    }

    private static TextRun firstRun(PortableDocument document) {
        return (TextRun) ((Paragraph) document.sections().get(0).blocks().get(0)).inlines().stream().filter(TextRun.class::isInstance).findFirst().orElseThrow();
    }

    private static PortableDocument readOdt(String body, String styles) {
        byte[] zip = Packages.zip("content.xml", "<office:document-content" + CONTENT_NS + ">" + body + "</office:document-content>",
                "styles.xml", "<office:document-styles" + CONTENT_NS + ">" + styles + "</office:document-styles>");
        return Packages.read(zip, DocumentFormat.ODT);
    }

    @Test
    void writesRunProperties() {
        String body = docx(decorated());
        for (String expected : List.of("<w:caps", "<w:smallCaps", "<w:dstrike", "w:vertAlign w:val=\"superscript\"", "w:position w:val=\"6\"", "<w:highlight w:val=\"yellow\"",
                "w:u w:val=\"dash\" w:color=\"FF0000\"", "w:spacing w:val=\"30\"", "w:w w:val=\"125\"", "w:kern w:val=\"20\"")) {
            assertTrue(body.contains(expected), "DOCX: " + expected);
        }
        assertFalse(body.contains("w:shd"), "DOCX: highlight as Word's marker");
        String content = odt(decorated());
        for (String expected : List.of("fo:text-transform=\"uppercase\"", "fo:font-variant=\"small-caps\"", "style:text-line-through-style=\"solid\"",
                "style:text-line-through-type=\"double\"", "style:text-position=\"super 58%\"", "style:text-position=\"30%\"", "fo:background-color=\"#FFFF00\"",
                "style:text-underline-style=\"dash\"", "style:text-underline-color=\"#FF0000\"", "fo:letter-spacing=\"1.5pt\"", "style:text-scale=\"125%\"",
                "style:letter-kerning=\"true\"")) {
            assertTrue(content.contains(expected), "ODT: " + expected);
        }
        String pdf = PdfStreams.decompress(Packages.write(decorated(), DocumentFormat.PDF));
        assertTrue(pdf.contains("125 Tz") && pdf.contains("1.5 Tc") && pdf.contains(" re\n") && pdf.contains("\nf\n") && pdf.contains(" d\n"));
    }

    @Test
    void writesInheritedAndExplicitOffsets() {
        PortableDocument fromParagraph = doc(new Paragraph(new TextRun("x").withPosition(Length.fromPoints(3))).withStyle(new ParagraphStyle().withFontSize(Length.fromPoints(10))));
        assertTrue(odt(fromParagraph).contains("style:text-position=\"30%\""), "an inherited paragraph font size");
        PortableDocument fromDefaults = doc(new Paragraph(new TextRun("x").withPosition(Length.fromPoints(3)))).withDefaults(new DocumentDefaults().withFontSize(Length.fromPoints(10)));
        assertTrue(odt(fromDefaults).contains("style:text-position=\"30%\""), "an inherited document font size");
        PortableDocument explicit = doc(new Paragraph(new TextRun("x").withCharacterSpacing(Length.ZERO).withHorizontalScaling(100.0).withPosition(Length.ZERO))
                .withStyle(new ParagraphStyle().withFontSize(Length.fromPoints(10)).withCharacterSpacing(Length.fromPoints(2)).withHorizontalScaling(125.0)
                        .withPosition(Length.fromPoints(2))));
        String content = odt(explicit);
        assertTrue(content.contains("fo:letter-spacing=\"0pt\"") && content.contains("style:text-scale=\"100%\"") && content.contains("style:text-position=\"0%\""));
    }

    @Test
    void readsOdtCharacterFormatting() {
        TextRun run = firstRun(readOdt("<office:automatic-styles><style:style style:name='P1' style:family='paragraph'><style:text-properties fo:font-size='10pt'/></style:style>"
                + "<style:style style:name='T1' style:family='text'><style:text-properties style:text-position='30%' style:letter-kerning='true' fo:letter-spacing='normal'/>"
                + "</style:style></office:automatic-styles><office:body><office:text><text:p text:style-name='P1'><text:span text:style-name='T1'>x</text:span></text:p>"
                + "</office:text></office:body>", ""));
        assertEquals(3, run.position().points(), 1e-9, "the shift uses the inherited font size");
        assertTrue(run.kerning().points() == 0 && run.characterSpacing().points() == 0, "kerning true is 0, letter-spacing normal is 0");
        TextRun fallback = firstRun(readOdt("<office:automatic-styles><style:style style:name='T1' style:family='text'><style:text-properties style:text-position='30%'/></style:style>"
                + "</office:automatic-styles><office:body><office:text><text:p><text:span text:style-name='T1'>x</text:span></text:p></office:text></office:body>", ""));
        assertEquals(3.3, fallback.position().points(), 1e-9, "falls back to the document font size");
        TextRun named = firstRun(readOdt("<office:automatic-styles><style:style style:name='T1' style:family='text' style:parent-style-name='Emphasis'>"
                + "<style:text-properties style:text-position='50%'/></style:style></office:automatic-styles><office:body><office:text><text:p>"
                + "<text:span text:style-name='T1'>x</text:span></text:p></office:text></office:body>",
                "<office:styles><style:style style:name='Emphasis' style:family='text'><style:text-properties fo:font-size='20pt'/></style:style></office:styles>"));
        assertEquals("Emphasis", named.characterStyleName());
        assertEquals(10, named.position().points(), 1e-9);
    }

    @Test
    void writesHighlights() throws IOException {
        ByteArrayOutputStream conflict = new ByteArrayOutputStream();
        WriteResult reported = DocumentWriter.write(doc(new Paragraph(new TextRun("x").withHighlight(Color.fromHex("FFFF00")).withBackground(Color.fromHex("FF0000")))), conflict,
                DocumentFormat.ODT);
        assertTrue(reported.warnings().stream().anyMatch(warning -> warning.message().contains("background")));
        PortableDocument document = doc(new Paragraph(List.<Inline>of(new TextRun("a").withHighlight(Color.fromHex("FF0000")).withBackground(Color.fromHex("00FF00")),
                new TextRun("b").withHighlight(Color.fromHex("123456")), new TextRun("c").withHighlight(Color.fromHex("123456")).withBold(true))));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, DocumentFormat.DOCX);
        String body = Packages.readText(buffer.toByteArray(), "word/document.xml");
        int marker = body.indexOf("<w:highlight w:val=\"red\"");
        assertTrue(marker >= 0 && body.indexOf("w:fill=\"00FF00\"") > marker, "marker and background, in schema order");
        assertTrue(body.contains("w:fill=\"123456\""));
        assertEquals(1, result.warnings().stream().filter(warning -> warning.message().contains("123456")).count(), "the fallback is reported once");
        TextRun run = firstRun(Packages.read(buffer.toByteArray(), DocumentFormat.DOCX));
        assertTrue(Color.fromHex("FF0000").equals(run.highlight()) && Color.fromHex("00FF00").equals(run.background()));
    }

    @Test
    void writesKerningHiddenAndBorder() {
        PortableDocument zero = doc(new Paragraph(new TextRun("x").withKerning(Length.ZERO)));
        byte[] bytes = Packages.write(zero, DocumentFormat.DOCX);
        assertTrue(Packages.readText(bytes, "word/document.xml").contains("w:kern w:val=\"0\""));
        assertEquals(0, firstRun(Packages.read(bytes, DocumentFormat.DOCX)).kerning().points());
        PortableDocument hidden = doc(new Paragraph(List.<Inline>of(new TextRun("Visible"), new TextRun("Secret").withHidden(true))));
        assertTrue(docx(hidden).contains("<w:vanish") && odt(hidden).contains("text:display=\"none\""));
        String pdf = PdfStreams.decompress(Packages.write(hidden, DocumentFormat.PDF));
        assertTrue(pdf.contains("(Visible)") && !pdf.contains("(Secret)"));
        PortableDocument boxed = doc(new Paragraph(new TextRun("Boxed").withBorder(new ParagraphBorder())));
        assertTrue(docx(boxed).contains("<w:bdr") && odt(boxed).contains("fo:border=\"0.5pt solid #000000\""));
        assertTrue(PdfStreams.decompress(Packages.write(boxed, DocumentFormat.PDF)).contains("re\nS"));
    }

    @Test
    void rejectsInvalidValues() {
        // C# also rejects undefined enum values ((TextBaseline)7 ...); Java has none, and null means "not set" in both.
        assertThrows(IllegalArgumentException.class, () -> new TextRun("x").withKerning(Length.fromPoints(-1)));
        assertThrows(IllegalArgumentException.class, () -> new TextRun("x").withHorizontalScaling(0.0));
        assertThrows(IllegalArgumentException.class, () -> new TextRun("x").withHorizontalScaling(Double.NaN));
    }
}
