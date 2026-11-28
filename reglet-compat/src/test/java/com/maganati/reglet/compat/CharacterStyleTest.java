package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.pdf.PdfDocumentReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of CharacterStyleChecks: named character styles in DOCX, ODT and PDF. */
class CharacterStyleTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String ODF_NS = " xmlns:office='urn:oasis:names:tc:opendocument:xmlns:office:1.0' xmlns:text='urn:oasis:names:tc:opendocument:xmlns:text:1.0'"
            + " xmlns:style='urn:oasis:names:tc:opendocument:xmlns:style:1.0' xmlns:fo='urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0'";

    private static PortableDocument document(TextRun... runs) {
        CharacterStyle style = new CharacterStyle("Emphasis").withBold(true).withItalic(true).withColor(Color.fromHex("CC0000")).withFontSize(Length.fromPoints(14));
        return new PortableDocument(new DocumentMetadata().withTitle("Character styles"), List.of(new Section(new Paragraph(List.<Inline>of(runs)))))
                .withCharacterStyles(List.of(style));
    }

    private static PortableDocument emphasis() {
        return document(new TextRun("Emphasis2").withCharacterStyleName("Emphasis"));
    }

    private static TextRun runOf(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).flatMap(block -> ((Paragraph) block).inlines().stream())
                .filter(TextRun.class::isInstance).map(TextRun.class::cast).findFirst().orElseThrow();
    }

    private static void assertEmphasis(CharacterStyle style) {
        assertEquals("Emphasis", style.name());
        assertTrue(style.bold() && style.italic() && "#CC0000".equals(String.valueOf(style.color())) && style.fontSize().points() == 14, String.valueOf(style.color()));
    }

    private static PortableDocument odt(String body, String styles) {
        return Packages.read(Packages.zip("content.xml", "<office:document-content" + ODF_NS + ">" + body + "</office:document-content>",
                "styles.xml", "<office:document-styles" + ODF_NS + ">" + styles + "</office:document-styles>"), DocumentFormat.ODT);
    }

    private static String pdf(PortableDocument document) {
        return new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
    }

    @Test
    void writesStyles() throws IOException {
        byte[] docx = Packages.write(emphasis(), DocumentFormat.DOCX);
        String styles = Packages.readText(docx, "word/styles.xml");
        assertTrue(styles.contains("w:type=\"character\"") && styles.contains("w:styleId=\"Emphasis\"") && styles.contains("<w:b"));
        assertTrue(Packages.readText(docx, "word/document.xml").contains("<w:rStyle w:val=\"Emphasis\""));
        byte[] odt = Packages.write(emphasis(), DocumentFormat.ODT);
        String odtStyles = Packages.readText(odt, "styles.xml");
        assertTrue(odtStyles.contains("style:name=\"Emphasis\"") && odtStyles.contains("style:family=\"text\"") && odtStyles.contains("fo:font-weight=\"bold\""));
        assertTrue(Packages.readText(odt, "content.xml").contains("style:parent-style-name=\"Emphasis\""));
        byte[] bytes = Packages.write(emphasis(), DocumentFormat.PDF);
        assertTrue(new String(bytes, StandardCharsets.ISO_8859_1).contains("/BaseFont /Helvetica-BoldOblique"), "the style is applied in the PDF");
        List<String> pages = new PdfDocumentReader().readPageTexts(new ByteArrayInputStream(bytes));
        assertTrue(pages.size() == 1 && pages.get(0).contains("Emphasis2"));
    }

    @Test
    void readsStyles() {
        PortableDocument docx = Packages.read(Packages.write(emphasis(), DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertEquals(1, docx.characterStyles().size());
        CharacterStyle style = docx.characterStyles().get(0);
        assertTrue(style.name().equals("Emphasis") && style.bold() && style.italic() && "#CC0000".equals(String.valueOf(style.color())));
        assertEquals("Emphasis", runOf(docx).characterStyleName());
        PortableDocument odt = Packages.read(Packages.write(emphasis(), DocumentFormat.ODT), DocumentFormat.ODT);
        assertEquals(1, odt.characterStyles().size());
        assertEmphasis(odt.characterStyles().get(0));
        assertEquals("Emphasis", runOf(odt).characterStyleName());
        assertTrue(pdf(odt).contains("Helvetica-BoldOblique"), "the reference alone is enough");
    }

    private static CharacterStyle extended() {
        return new CharacterStyle("Extended").withUnderlineStyle(TextUnderlineStyle.WAVE).withUnderlineColor(Color.fromHex("123456")).withStrikethrough(TextStrikethrough.DOUBLE)
                .withBackground(Color.fromHex("ABCDEF")).withCharacterSpacing(Length.fromPoints(-1)).withHorizontalScaling(85.0).withKerning(Length.fromPoints(10))
                .withPosition(Length.fromPoints(2)).withBorder(new ParagraphBorder(BorderStyle.DASHED, Length.fromPoints(1), Color.fromHex("112233")));
    }

    @Test
    void readsExtendedDocxStyles() {
        PortableDocument source = document(new TextRun("Format").withCharacterStyleName("Extended")).withCharacterStyles(List.of(extended()));
        PortableDocument read = Packages.read(Packages.write(source, DocumentFormat.DOCX), DocumentFormat.DOCX);
        CharacterStyle style = read.characterStyles().get(0);
        assertEquals(1, read.characterStyles().size());
        assertTrue(style.underlineStyle() == TextUnderlineStyle.WAVE && "#123456".equals(String.valueOf(style.underlineColor())) && style.strikethrough() == TextStrikethrough.DOUBLE);
        assertTrue("#ABCDEF".equals(String.valueOf(style.background())) && style.border().style() == BorderStyle.DASHED);
        assertTrue(style.characterSpacing().points() == -1 && style.horizontalScaling() == 85 && style.kerning().points() == 10 && style.position().points() == 2);
        assertEquals("Extended", runOf(read).characterStyleName());
        PortableDocument regenerated = new PortableDocument(read.metadata(), read.sections()).withCharacterStyles(read.characterStyles());
        CharacterStyle again = Packages.read(Packages.write(regenerated, DocumentFormat.DOCX), DocumentFormat.DOCX).characterStyles().get(0);
        assertTrue(again.underlineStyle() == TextUnderlineStyle.WAVE && again.characterSpacing().points() == -1 && "#112233".equals(String.valueOf(again.border().color())));
        byte[] bytes = Packages.write(source, DocumentFormat.DOCX);
        XDocument styles = XDocument.parse(Packages.readText(bytes, "word/styles.xml"));
        styles.root().add(new XElement(XName.of(W, "style"), new XAttribute(XName.of(W, "type"), "character"), new XAttribute(XName.of(W, "styleId"), "Child"),
                new XElement(XName.of(W, "basedOn"), new XAttribute(XName.of(W, "val"), "Extended")), new XElement(XName.of(W, "rPr"), new XElement(XName.of(W, "b")))));
        CharacterStyle child = Packages.read(Packages.replacePart(bytes, "word/styles.xml", styles.toString()), DocumentFormat.DOCX).characterStyles().stream()
                .filter(item -> item.name().equals("Child")).findFirst().orElseThrow();
        assertTrue(child.bold() && child.underlineStyle() == TextUnderlineStyle.WAVE && child.position().points() == 2, "parent properties and child overrides combine");
    }

    @Test
    void convertsExtendedFormattingToOdt() {
        CharacterStyle named = extended().withFontSize(Length.fromPoints(10)).withBorder(new ParagraphBorder(BorderStyle.DOTTED, Length.fromPoints(1), Color.fromHex("223344")));
        PortableDocument original = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.<Inline>of(new TextRun("Named").withCharacterStyleName("Extended"),
                new TextRun(" Direct").withUnderlineStyle(TextUnderlineStyle.DOUBLE).withUnderlineColor(Color.fromHex("AABBCC")).withStrikethrough(TextStrikethrough.DOUBLE)
                        .withCharacterSpacing(Length.fromPoints(1)).withHorizontalScaling(120.0).withFontSize(Length.fromPoints(10)).withPosition(Length.fromPoints(-1))
                        .withBorder(new ParagraphBorder(BorderStyle.DASHED, Length.fromPoints(1), Color.fromHex("112233"))),
                new TextRun(" Super").withBaseline(TextBaseline.SUPERSCRIPT), new TextRun(" Dashed").withUnderlineStyle(TextUnderlineStyle.DASHED)))))
                .withCharacterStyles(List.of(named));
        PortableDocument docx = Packages.read(Packages.write(original, DocumentFormat.DOCX), DocumentFormat.DOCX);
        byte[] bytes = Packages.write(new PortableDocument(docx.metadata(), docx.sections()).withCharacterStyles(docx.characterStyles()), DocumentFormat.ODT);
        PortableDocument odt = Packages.read(bytes, DocumentFormat.ODT);
        assertEquals(1, odt.characterStyles().size());
        CharacterStyle style = odt.characterStyles().get(0);
        assertTrue(style.underlineStyle() == TextUnderlineStyle.WAVE && "#123456".equals(String.valueOf(style.underlineColor())) && style.strikethrough() == TextStrikethrough.DOUBLE
                && "#ABCDEF".equals(String.valueOf(style.background())));
        assertTrue(style.characterSpacing().points() == -1 && style.horizontalScaling() == 85 && style.border().style() == BorderStyle.DOTTED && style.position().points() == 2);
        assertTrue(Packages.readText(bytes, "styles.xml").contains("style:letter-kerning=\"true\""));
        List<TextRun> runs = ((Paragraph) odt.sections().get(0).blocks().get(0)).inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        TextRun direct = runs.stream().filter(run -> run.text().contains("Direct")).findFirst().orElseThrow();
        assertTrue(direct.underlineStyle() == TextUnderlineStyle.DOUBLE && "#AABBCC".equals(String.valueOf(direct.underlineColor())) && direct.strikethrough() == TextStrikethrough.DOUBLE
                && direct.characterSpacing().points() == 1 && direct.horizontalScaling() == 120 && direct.border().style() == BorderStyle.DASHED && direct.position().points() == -1);
        assertEquals(TextBaseline.SUPERSCRIPT, runs.stream().filter(run -> run.text().contains("Super")).findFirst().orElseThrow().baseline());
        assertEquals(TextUnderlineStyle.DASHED, runs.stream().filter(run -> run.text().contains("Dashed")).findFirst().orElseThrow().underlineStyle());
        String content = Packages.readText(bytes, "content.xml");
        assertTrue(content.contains("style:text-underline-type=\"double\"") && content.contains("style:text-underline-style=\"dash\""));
    }

    @Test
    void readsOdtNamedTextStyles() {
        PortableDocument document = odt("<office:automatic-styles><style:style style:name='T1' style:family='text' style:parent-style-name='Emphasis'/>"
                + "<style:style style:name='T2' style:family='text' style:text-style-name='Emphasis'/></office:automatic-styles><office:body><office:text><text:p>"
                + "<text:span text:style-name='T1'>indirect</text:span><text:span text:style-name='T2'>alt</text:span><text:span text:style-name='Emphasis'>direct</text:span>"
                + "<text:span text:style-name='Special'>special</text:span></text:p></office:text></office:body>",
                "<office:styles><style:style style:name='Emphasis' style:family='text'><style:text-properties fo:font-weight='bold' fo:font-style='italic' fo:color='#CC0000'"
                + " fo:font-size='14pt'/></style:style><style:style style:name='Special' style:family='text'><style:text-properties style:text-line-through-style='solid'"
                + " style:text-position='super' fo:text-transform='uppercase' fo:font-variant='small-caps' text:display='none'/></style:style></office:styles>");
        assertEquals(2, document.characterStyles().size());
        assertEmphasis(document.characterStyles().get(0));
        CharacterStyle special = document.characterStyles().get(1);
        assertTrue(special.name().equals("Special") && special.strikethrough() == TextStrikethrough.SINGLE && special.baseline() == TextBaseline.SUPERSCRIPT
                && special.allCaps() && special.smallCaps() && special.hidden());
        List<TextRun> runs = ((Paragraph) document.sections().get(0).blocks().get(0)).inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertEquals(List.of("Emphasis", "Emphasis", "Emphasis", "Special"), runs.stream().map(TextRun::characterStyleName).toList());
        assertTrue(!Boolean.TRUE.equals(runs.get(2).bold()) && !Boolean.TRUE.equals(runs.get(2).italic()), "only the reference, not a copy of the formatting");
    }

    @Test
    void styleEditReachesTheOutput() {
        PortableDocument source = odt("<office:body><office:text><text:p><text:span text:style-name='Emphasis'>Emphasis2</text:span></text:p></office:text></office:body>",
                "<office:styles><style:style style:name='Emphasis' style:family='text'><style:text-properties fo:font-weight='bold'/></style:style></office:styles>");
        PortableDocument edited = source.withCharacterStyles(List.of(new CharacterStyle("Emphasis")));
        assertFalse(pdf(edited).contains("Helvetica-Bold"), "the PDF follows the edited style");
        String styles = Packages.readText(Packages.write(edited, DocumentFormat.ODT), "styles.xml");
        int start = styles.indexOf("style:name=\"Emphasis\"");
        assertTrue(start >= 0);
        assertFalse(styles.substring(start, styles.indexOf("</style:style>", start)).contains("font-weight"), "the old definition is not kept");
    }

    @Test
    void readsDuplicatesAndInheritance() {
        PortableDocument duplicates = odt("<office:body><office:text><text:p>Text</text:p></office:text></office:body>", "<office:styles>"
                + "<style:style style:name='A' style:family='text'><style:text-properties fo:font-weight='bold'/></style:style>"
                + "<style:style style:name='A' style:family='text'><style:text-properties fo:font-style='italic'/></style:style></office:styles>");
        assertTrue(duplicates.characterStyles().size() == 2 && duplicates.characterStyles().get(0).bold() && duplicates.characterStyles().get(1).italic());
        PortableDocument inherited = odt("<office:body><office:text><text:p>Text</text:p></office:text></office:body>", "<office:styles>"
                + "<style:style style:name='Basis' style:family='text'><style:text-properties fo:font-weight='bold' fo:color='#00AA00'/></style:style>"
                + "<style:style style:name='Derived' style:family='text' style:parent-style-name='Basis'><style:text-properties fo:font-style='italic' fo:color='#CC0000'/>"
                + "</style:style></office:styles>");
        CharacterStyle derived = inherited.characterStyles().stream().filter(style -> style.name().equals("Derived")).findFirst().orElseThrow();
        assertTrue(derived.bold() && derived.italic() && "#CC0000".equals(String.valueOf(derived.color())), "the own color wins");
        String styles = "<w:styles xmlns:w='" + W + "'><w:style w:type='character' w:styleId='Basis'><w:rPr><w:b/><w:color w:val='00AA00'/></w:rPr></w:style>"
                + "<w:style w:type='character' w:styleId='Derived'><w:basedOn w:val='Basis'/><w:rPr><w:i/><w:caps/></w:rPr></w:style></w:styles>";
        byte[] docx = Packages.zip("word/document.xml", "<w:document xmlns:w='" + W + "'><w:body><w:p><w:pPr><w:pStyle w:val='Child'/></w:pPr><w:r><w:t>Text</w:t></w:r></w:p>"
                + "</w:body></w:document>", "word/styles.xml", styles);
        CharacterStyle docxDerived = Packages.read(docx, DocumentFormat.DOCX).characterStyles().stream().filter(style -> style.name().equals("Derived")).findFirst().orElseThrow();
        assertTrue(docxDerived.bold() && docxDerived.italic() && docxDerived.allCaps() && "#00AA00".equals(String.valueOf(docxDerived.color())));
    }

    @Test
    void writesBackgroundAndHighlightOnce() {
        Color highlight = Color.fromHex("00FF00");
        PortableDocument document = document(new TextRun("Marked").withCharacterStyleName("Marker"))
                .withCharacterStyles(List.of(new CharacterStyle("Marker").withBackground(Color.fromHex("FFFF00")).withHighlight(highlight)));
        String styles = Packages.readText(Packages.write(document, DocumentFormat.ODT), "styles.xml");
        assertEquals(1, styles.split("fo:background-color", -1).length - 1);
        assertTrue(styles.contains(highlight.toString()));
    }
}
