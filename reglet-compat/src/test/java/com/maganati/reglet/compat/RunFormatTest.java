package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of RunFormatChecks: run formatting resolved over paragraph and character styles, explicit offs, edited styles. */
class RunFormatTest {
    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    private static final String FO = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0";
    private static final String STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";

    private static ParagraphStyle warn() {
        return ParagraphStyle.DEFAULT.withStyleName("Warn").withBold(true).withItalic(true).withTextColor(Color.fromHex("FF0000")).withFontSize(Length.fromPoints(13));
    }

    private static String section(String xml, String marker, String end) {
        int start = xml.indexOf(marker);
        assertTrue(start >= 0, marker);
        String rest = xml.substring(start);
        return rest.substring(0, Math.max(0, rest.indexOf(end)));
    }

    private static String pdf(PortableDocument document) {
        return new String(Packages.write(document, DocumentFormat.PDF), StandardCharsets.ISO_8859_1);
    }

    private static byte[] docxPackage(String styles, String body) {
        String header = "<?xml version=\"1.0\" encoding=\"utf-8\"?>";
        String relsNs = "http://schemas.openxmlformats.org/package/2006/relationships";
        return Packages.zip("[Content_Types].xml", header + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\" /><Default Extension=\"xml\" ContentType=\"application/xml\" />"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\" />"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\" /></Types>",
                "_rels/.rels", header + "<Relationships xmlns=\"" + relsNs + "\"><Relationship Id=\"rId1\" "
                + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\" /></Relationships>",
                "word/_rels/document.xml.rels", header + "<Relationships xmlns=\"" + relsNs + "\"><Relationship Id=\"rId1\" "
                + "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\" /></Relationships>",
                "word/document.xml", header + "<w:document xmlns:w=\"" + W + "\"><w:body>" + body + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\" />"
                + "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" /></w:sectPr></w:body></w:document>",
                "word/styles.xml", header + "<w:styles xmlns:w=\"" + W + "\">" + styles.replace("'", "\"") + "</w:styles>");
    }

    @Test
    void resolvesInOrder() {
        CharacterStyle character = new CharacterStyle("Off").withBold(false).withUnderlineStyle(TextUnderlineStyle.DOTTED);
        TextRun resolved = RunFormatResolver.resolve(new TextRun("x"), warn(), character);
        assertTrue(Boolean.FALSE.equals(resolved.bold()) && Boolean.TRUE.equals(resolved.italic()) && resolved.underlineStyle() == TextUnderlineStyle.DOTTED);
        assertTrue(Color.fromHex("FF0000").equals(resolved.color()) && resolved.fontSize().points() == 13);
        TextRun own = RunFormatResolver.resolve(new TextRun("x").withBold(true).withUnderlineStyle(TextUnderlineStyle.NONE), warn(), character);
        assertTrue(Boolean.TRUE.equals(own.bold()) && own.underlineStyle() == TextUnderlineStyle.NONE, "the run wins");
        TextRun shorthand = RunFormatResolver.resolve(new TextRun("x").withUnderline(true), warn().withUnderlineStyle(TextUnderlineStyle.NONE), null);
        assertEquals(TextUnderlineStyle.SINGLE, shorthand.underlineStyle());
        TextRun inherited = RunFormatResolver.resolve(new TextRun("x"), warn(), null);
        assertTrue(Boolean.TRUE.equals(inherited.bold()) && inherited.underlineStyle() == TextUnderlineStyle.NONE);
        TextRun plain = RunFormatResolver.resolve(new TextRun("x"), null, null);
        assertTrue(Boolean.FALSE.equals(plain.bold()) && Boolean.FALSE.equals(plain.italic()) && Boolean.FALSE.equals(plain.hidden()), "without a base the toggles are off");
        TextRun tri = new TextRun("x").withBold(false).withItalic(null).withStrikethrough(TextStrikethrough.NONE);
        assertTrue(Boolean.FALSE.equals(tri.bold()) && tri.italic() == null && !tri.isUnderlined());
        assertFalse(new TextRun("x").withUnderlineStyle(TextUnderlineStyle.NONE).isUnderlined());
        assertTrue(new TextRun("x").withUnderline(true).isUnderlined());
    }

    @Test
    void writesParagraphStyleFormatting() {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("Warning")).withStyle(warn()))).withStyles(List.of(warn()));
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        String style = section(Packages.readText(docx, "word/styles.xml"), "w:styleId=\"Warn\"", "</w:style>");
        assertTrue(style.contains("<w:b />") && style.contains("<w:i />") && style.contains("<w:color w:val=\"FF0000\"") && style.contains("<w:sz w:val=\"26\""));
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("<w:pStyle w:val=\"Warn\" />") && !body.contains("<w:rPr><w:b />"), "the run does not repeat the style");
        String odt = section(Packages.readText(Packages.write(document, DocumentFormat.ODT), "styles.xml"), "style:name=\"Warn\"", "</style:style>");
        assertTrue(odt.contains("fo:font-weight=\"bold\"") && odt.contains("fo:font-style=\"italic\"") && odt.contains("fo:color=\"#FF0000\""));
        byte[] pdf = Packages.write(document, DocumentFormat.PDF);
        assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).contains("/BaseFont /Helvetica-BoldOblique") && PdfStreams.decompress(pdf).contains("1 0 0 rg"));
    }

    @Test
    void writesExplicitOffs() {
        ParagraphStyle style = warn().withAllCaps(true).withUnderlineStyle(TextUnderlineStyle.SINGLE);
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(List.<Inline>of(new TextRun("plain "),
                new TextRun("upright").withBold(false).withItalic(false).withAllCaps(false).withUnderlineStyle(TextUnderlineStyle.NONE))).withStyle(style))).withStyles(List.of(style));
        String body = Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(body.contains("<w:b w:val=\"0\" />") && body.contains("<w:i w:val=\"0\" />") && body.contains("<w:caps w:val=\"0\" />") && body.contains("<w:u w:val=\"none\" />"));
        String content = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("fo:font-weight=\"normal\"") && content.contains("fo:font-style=\"normal\"") && content.contains("fo:text-transform=\"none\"")
                && content.contains("style:text-underline-style=\"none\""));
        String text = pdf(document);
        assertTrue(text.contains("/BaseFont /Helvetica-BoldOblique") && text.contains("/BaseFont /Helvetica "));
        PortableDocument toggle = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("bold ").withCharacterStyleName("Upright")).withStyle(warn())))
                .withStyles(List.of(warn())).withCharacterStyles(List.of(new CharacterStyle("Upright").withBold(false)));
        assertTrue(section(Packages.readText(Packages.write(toggle, DocumentFormat.DOCX), "word/styles.xml"), "w:styleId=\"Upright\"", "</w:style>").contains("<w:b w:val=\"0\" />"));
        assertTrue(section(Packages.readText(Packages.write(toggle, DocumentFormat.ODT), "styles.xml"), "style:name=\"Upright\"", "</style:style>").contains("fo:font-weight=\"normal\""));
        String togglePdf = pdf(toggle);
        assertTrue(togglePdf.contains("/BaseFont /Helvetica-Oblique") && !togglePdf.contains("/BaseFont /Helvetica-BoldOblique"));
    }

    @Test
    void readsStylesWithoutBaking() {
        String styles = "<w:style w:type='paragraph' w:styleId='Basis'><w:rPr><w:b/><w:color w:val='CC0000'/></w:rPr></w:style>"
                + "<w:style w:type='paragraph' w:styleId='Quote'><w:basedOn w:val='Basis'/><w:rPr><w:i/></w:rPr></w:style>"
                + "<w:style w:type='character' w:styleId='Small'><w:rPr><w:sz w:val='16'/></w:rPr></w:style>";
        String body = "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>Quote</w:t></w:r><w:r><w:rPr><w:rStyle w:val='Small'/></w:rPr><w:t>small</w:t></w:r>"
                + "<w:r><w:rPr><w:i w:val='0'/></w:rPr><w:t>upright</w:t></w:r></w:p>";
        PortableDocument document = Packages.read(docxPackage(styles, body), DocumentFormat.DOCX);
        Paragraph paragraph = (Paragraph) document.sections().get(0).blocks().get(0);
        List<TextRun> runs = paragraph.inlines().stream().filter(TextRun.class::isInstance).map(TextRun.class::cast).toList();
        assertTrue(paragraph.style().bold() && paragraph.style().italic() && "#CC0000".equals(String.valueOf(paragraph.style().textColor())));
        assertTrue(runs.get(0).bold() == null && runs.get(0).color() == null, "the run does not take the style's formatting");
        assertTrue("Small".equals(runs.get(1).characterStyleName()) && runs.get(1).fontSize() == null);
        assertEquals(8, document.characterStyles().get(0).fontSize().points());
        assertEquals(Boolean.FALSE, runs.get(2).italic());
        byte[] docx = Packages.write(document, DocumentFormat.DOCX);
        assertFalse(Packages.readText(docx, "word/document.xml").contains("<w:b />"));
        String written = Packages.readText(docx, "word/styles.xml");
        String quote = section(written, "w:styleId=\"Quote\"", "</w:style>");
        assertTrue(quote.contains("<w:i") && quote.contains("w:basedOn w:val=\"Basis\""));
        assertTrue(written.substring(written.indexOf("w:styleId=\"Basis\"")).contains("<w:b"));
    }

    @Test
    void editsCharacterStyleReachesRuns() {
        PortableDocument read = Packages.read(docxPackage("<w:style w:type='character' w:styleId='Emphasis2'><w:rPr><w:b/></w:rPr></w:style>",
                "<w:p><w:r><w:rPr><w:rStyle w:val='Emphasis2'/></w:rPr><w:t>Text</w:t></w:r></w:p>"), DocumentFormat.DOCX);
        PortableDocument edited = read.withCharacterStyles(List.of(new CharacterStyle("Emphasis2").withItalic(true)));
        byte[] docx = Packages.write(edited, DocumentFormat.DOCX);
        String style = section(Packages.readText(docx, "word/styles.xml"), "w:styleId=\"Emphasis2\"", "</w:style>");
        assertTrue(style.contains("<w:i />") && !style.contains("<w:b />"));
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("w:rStyle w:val=\"Emphasis2\"") && !body.contains("<w:b />"));
        byte[] odt = Packages.write(edited, DocumentFormat.ODT);
        assertTrue(section(Packages.readText(odt, "styles.xml"), "style:name=\"Emphasis2\"", "</style:style>").contains("fo:font-style=\"italic\""));
        String content = Packages.readText(odt, "content.xml");
        assertTrue(content.contains("parent-style-name=\"Emphasis2\"") && !content.contains("fo:font-weight=\"bold\""));
        String text = pdf(edited);
        assertTrue(text.contains("/BaseFont /Helvetica-Oblique") && !text.contains("/BaseFont /Helvetica-BoldOblique"));
    }

    @Test
    void keepsExplicitOffsOnRoundTrip() {
        PortableDocument read = Packages.read(docxPackage("<w:style w:type='paragraph' w:styleId='Quote'><w:rPr><w:b/></w:rPr></w:style>",
                "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>bold</w:t></w:r><w:r><w:rPr><w:b w:val='0'/></w:rPr><w:t>upright</w:t></w:r></w:p>"), DocumentFormat.DOCX);
        Paragraph paragraph = (Paragraph) read.sections().get(0).blocks().get(0);
        assertTrue(paragraph.style().bold());
        assertEquals(Boolean.FALSE, ((TextRun) paragraph.inlines().get(paragraph.inlines().size() - 1)).bold());
        PortableDocument edited = read.withSections(List.of(read.sections().get(0).withBlocks(List.<Block>of(new Paragraph(paragraph.inlines())
                .withStyle(paragraph.style().withStyleName("Quote"))))));
        String written = Packages.readText(Packages.write(edited, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(written.contains("<w:pStyle w:val=\"Quote\" />") && written.contains("<w:b w:val=\"0\" />") && !written.contains("<w:b />"), written);
    }

    private static String attribute(XElement element, String ns, String name) {
        return element == null ? null : element.attributeValue(XName.of(ns, name));
    }

    @Test
    void editsParagraphStyleReachesParagraphs() {
        String styles = "<w:style w:type='paragraph' w:styleId='Quote'><w:pPr><w:jc w:val='center'/><w:spacing w:before='240'/></w:pPr><w:rPr><w:b/></w:rPr></w:style>";
        String body = "<w:p><w:pPr><w:pStyle w:val='Quote'/></w:pPr><w:r><w:t>inherited</w:t></w:r></w:p>"
                + "<w:p><w:pPr><w:pStyle w:val='Quote'/><w:jc w:val='left'/></w:pPr><w:r><w:t>direct</w:t></w:r></w:p>";
        PortableDocument read = Packages.read(docxPackage(styles, body), DocumentFormat.DOCX);
        List<Paragraph> paragraphs = read.sections().get(0).blocks().stream().filter(Paragraph.class::isInstance).map(Paragraph.class::cast).toList();
        assertEquals(2, paragraphs.size());
        assertTrue("Quote".equals(paragraphs.get(0).style().styleName()) && paragraphs.get(0).style().alignment() == TextAlignment.CENTER
                && paragraphs.get(1).style().alignment() == TextAlignment.LEFT);
        PortableDocument edited = read.withStyles(List.of(new ParagraphStyle().withStyleName("Quote").withAlignment(TextAlignment.RIGHT).withSpaceBefore(Length.fromPoints(12))
                .withItalic(true)));
        byte[] docx = Packages.write(edited, DocumentFormat.DOCX);
        XElement document = Xml.parse(Packages.readText(docx, "word/document.xml"));
        List<XElement> written = document.descendants(XName.of(W, "p")).stream().filter(p -> !p.descendants(XName.of(W, "t")).isEmpty()).toList();
        assertEquals(2, written.size());
        for (XElement p : written) {
            XElement pPr = p.element(XName.of(W, "pPr"));
            assertEquals("Quote", attribute(pPr == null ? null : pPr.element(XName.of(W, "pStyle")), W, "val"));
        }
        assertTrue(written.get(0).descendants(XName.of(W, "jc")).isEmpty() && written.get(0).descendants(XName.of(W, "spacing")).isEmpty(), "inherited values are not repeated");
        assertEquals("left", attribute(written.get(1).descendants(XName.of(W, "jc")).get(0), W, "val"));
        assertTrue(document.descendants(XName.of(W, "b")).isEmpty(), "the edited style is not written as direct bold");
        XElement quote = Xml.parse(Packages.readText(docx, "word/styles.xml")).descendants(XName.of(W, "style")).stream()
                .filter(style -> "Quote".equals(attribute(style, W, "styleId"))).findFirst().orElseThrow();
        assertEquals("right", attribute(quote.descendants(XName.of(W, "jc")).get(0), W, "val"));
        assertEquals("240", attribute(quote.descendants(XName.of(W, "spacing")).get(0), W, "before"));
        assertTrue(quote.descendants(XName.of(W, "b")).isEmpty());
        byte[] odt = Packages.write(edited, DocumentFormat.ODT);
        XElement content = Xml.parse(Packages.readText(odt, "content.xml"));
        List<XElement> odtParagraphs = content.descendants(XName.of(TEXT, "p")).stream().filter(p -> !p.value().isEmpty()).toList();
        assertEquals("Quote", attribute(odtParagraphs.get(0), TEXT, "style-name"));
        String automaticName = attribute(odtParagraphs.get(1), TEXT, "style-name");
        assertNotNull(automaticName);
        assertNotEquals("Quote", automaticName, "direct formatting gets an automatic style");
        XElement automatic = content.descendants(XName.of(STYLE, "style")).stream().filter(item -> automaticName.equals(attribute(item, STYLE, "name"))).findFirst().orElseThrow();
        assertEquals("start", attribute(automatic.element(XName.of(STYLE, "paragraph-properties")), FO, "text-align"));
        XElement odtQuote = Xml.parse(Packages.readText(odt, "styles.xml")).descendants(XName.of(STYLE, "style")).stream()
                .filter(item -> "Quote".equals(attribute(item, STYLE, "name"))).findFirst().orElseThrow();
        XElement properties = odtQuote.element(XName.of(STYLE, "paragraph-properties"));
        assertEquals("end", attribute(properties, FO, "text-align"));
        assertEquals("12pt", attribute(properties, FO, "margin-top"));
        XElement textProperties = odtQuote.element(XName.of(STYLE, "text-properties"));
        assertTrue(textProperties == null || textProperties.attributes().stream().map(XAttribute::value).noneMatch(value -> value.contains("bold")));
        String text = pdf(edited);
        assertTrue(text.contains("/BaseFont /Helvetica-Oblique") && !text.contains("/BaseFont /Helvetica-BoldOblique"));
    }
}
