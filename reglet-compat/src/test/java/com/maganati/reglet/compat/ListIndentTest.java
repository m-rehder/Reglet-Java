package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XElement;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of ListIndentChecks and ContentsTemplateChecks: the indents of list levels and list paragraphs, and what a contents template states. */
class ListIndentTest {
    private static final String STYLES = "<w:docDefaults><w:pPrDefault><w:pPr><w:spacing w:after='160' w:line='278' w:lineRule='auto'/></w:pPr></w:pPrDefault></w:docDefaults>"
            + "<w:style w:type='paragraph' w:default='1' w:styleId='Standard'><w:name w:val='Normal'/><w:pPr><w:spacing w:after='0' w:line='240' w:lineRule='auto'/><w:jc w:val='both'/></w:pPr>"
            + "<w:rPr><w:rFonts w:ascii='Times New Roman' w:hAnsi='Times New Roman'/></w:rPr></w:style>"
            + "<w:style w:type='paragraph' w:styleId='ListParagraph'><w:name w:val='List Paragraph'/><w:basedOn w:val='Standard'/><w:pPr><w:ind w:left='720'/><w:contextualSpacing/></w:pPr></w:style>"
            + "<w:style w:type='paragraph' w:styleId='LawParagraph'><w:name w:val='Law Paragraph'/><w:basedOn w:val='Standard'/><w:pPr><w:ind w:left='780' w:hanging='420'/></w:pPr></w:style>";

    // 1: a level with its own indent (1080, hanging 360); 2: Word 6's numbering without a legacy indent; 3: with one; 4: a definition
    // that names the list style 'Harvard', defined by 5 (upper Roman, 1440/720); 6: Word's default indents, as a manual contents has.
    private static final String NUMBERING = level(1, "decimal", "", "<w:pPr><w:ind w:left='1080' w:hanging='360'/></w:pPr>")
            + level(2, "decimal", "", "<w:legacy w:legacy='1' w:legacySpace='0' w:legacyIndent='0'/>") + level(3, "decimal", "", "<w:legacy w:legacy='1' w:legacySpace='0' w:legacyIndent='360'/>")
            + "<w:abstractNum w:abstractNumId='4'><w:numStyleLink w:val='Harvard'/></w:abstractNum>"
            + level(5, "upperRoman", "<w:styleLink w:val='Harvard'/>", "<w:pPr><w:ind w:left='1440' w:hanging='720'/></w:pPr>")
            + level(6, "decimal", "", "<w:pPr><w:ind w:left='720' w:hanging='360'/></w:pPr>")
            + List.of(1, 2, 3, 4, 6).stream().map(id -> "<w:num w:numId='" + id + "'><w:abstractNumId w:val='" + id + "'/></w:num>").collect(Collectors.joining());

    private static String level(int id, String format, String link, String properties) {
        return "<w:abstractNum w:abstractNumId='" + id + "'>" + link + "<w:lvl w:ilvl='0'><w:start w:val='1'/><w:numFmt w:val='" + format + "'/><w:lvlText w:val='%1.'/>" + properties + "</w:lvl></w:abstractNum>";
    }

    private static PortableDocument read(String body) {
        return Imports.docx(body, "styles", STYLES, "numbering", NUMBERING);
    }

    private static String item(int number, String text, String more) {
        return item(number, text, "ListParagraph", more);
    }

    private static String item(int number, String text, String style, String more) {
        return "<w:p><w:pPr><w:pStyle w:val='" + style + "'/><w:numPr><w:ilvl w:val='0'/><w:numId w:val='" + number + "'/></w:numPr>" + more + "</w:pPr><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static PortableDocument levelAndOwn() {
        return read(item(1, "Level", "") + item(1, "Own", "<w:ind w:left='0'/>"));
    }

    private static List<ParagraphStyle> items(PortableDocument document) {
        return Imports.all(document, ListBlock.class).stream().flatMap(list -> list.items().stream()).map(item -> ((Paragraph) item.blocks().get(0)).style()).toList();
    }

    private static NumberingLevel level(PortableDocument document, int number) {
        return document.numbering().stream().filter(definition -> definition.name().equals("Numbering" + number)).findFirst().orElseThrow().levels().get(0);
    }

    /** The RTF of the paragraph that holds the text, from its \pard to the text. */
    private static String paragraph(String rtf, String text) {
        int at = rtf.indexOf(text);
        return rtf.substring(rtf.lastIndexOf("\n\\pard\\plain", at) + 1, at);
    }

    private static void has(String text, String part) {
        assertTrue(text.contains(part), part + " in " + text);
    }

    private static Length pt(double points) {
        return Length.fromPoints(points);
    }

    @Test
    void unstyledParagraphsHaveTheDefaultStyle() {
        PortableDocument document = read("<w:p><w:r><w:t>Plain</w:t></w:r></w:p>");
        ParagraphStyle style = Imports.all(document, Paragraph.class).get(0).style();
        assertEquals("Times New Roman", style.fontFamily());
        assertEquals(pt(0), style.spaceAfter());
        assertEquals(TextAlignment.JUSTIFY, style.alignment());
        has(paragraph(Imports.writeRtf(document), "Plain"), "\\sa0");
    }

    @Test
    void readsTheLevelsIndents() {
        PortableDocument document = read(item(1, "One", "") + item(2, "Two", "") + item(4, "Roman", ""));
        assertEquals(List.of(pt(54), pt(-18)), List.of(level(document, 1).leftIndent(), level(document, 1).firstLineIndent()));
        assertNull(level(document, 2).leftIndent());
        assertNull(level(document, 2).firstLineIndent());
        assertEquals(ListSuffix.NOTHING, level(document, 2).suffix(), "Word 6's numbering without a legacy indent: nothing after the number");
        NumberingLevel harvard = level(document, 4);
        assertEquals(List.of(ListNumberFormat.UPPER_ROMAN, pt(72), pt(-36)), List.of(harvard.format(), harvard.leftIndent(), harvard.firstLineIndent()), "the list style's level");
    }

    @Test
    void listParagraphsKeepWordsIndentAndFormatting() {
        List<ParagraphStyle> items = items(read(item(1, "Level", "") + item(1, "Own", "<w:ind w:left='0'/>") + item(1, "First", "<w:ind w:firstLine='0'/>")
                + item(1, "Spaced", "<w:spacing w:after='120'/><w:contextualSpacing w:val='0'/>") + item(1, "Close", "<w:spacing w:after='200'/>")));
        assertNull(items.get(0).leftIndent(), "the level's indent wins over the style's");
        assertNull(items.get(0).firstLineIndent());
        assertEquals(pt(-54), items.get(1).leftIndent(), "the paragraph's own wins, stated against the level's");
        assertNull(items.get(1).firstLineIndent());
        assertNull(items.get(2).leftIndent());
        assertEquals(pt(0), items.get(2).firstLineIndent());
        assertEquals(List.of(pt(6), TextAlignment.JUSTIFY, LineSpacing.multiple(1)), List.of(items.get(3).spaceAfter(), items.get(3).alignment(), items.get(3).lineSpacing()));
        assertNull(items.get(4).spaceAfter(), "w:contextualSpacing: the list's own spacing");
        assertNull(items.get(4).spaceBefore());
    }

    @Test
    void rtfKeepsTheIndents() {
        String rtf = Imports.writeRtf(levelAndOwn());
        assertTrue(Pattern.compile("\\{\\\\listlevel[^{}]*\\{\\\\leveltext[^}]*\\}\\{\\\\levelnumbers[^}]*\\}\\\\fi-360\\\\li1080\\}").matcher(rtf).find(), rtf);
        has(paragraph(rtf, "Level"), "\\li1080\\fi-360");
        has(paragraph(rtf, "Own"), "\\li0");
        has(paragraph(rtf, "Own"), "\\fi-360");
        PortableDocument back = Imports.rtf(rtf);
        assertEquals(List.of(pt(54), pt(-18)), List.of(back.numbering().get(0).levels().get(0).leftIndent(), back.numbering().get(0).levels().get(0).firstLineIndent()));
        assertNull(items(back).get(0).leftIndent());
        assertNull(items(back).get(0).firstLineIndent());
        assertEquals(pt(-54), items(back).get(1).leftIndent());
    }

    @Test
    void legacyNumberingFollowsTheNumber() {
        PortableDocument document = read(item(2, "Formation", "<w:ind w:left='0'/>"));
        assertEquals(List.of(pt(-36), pt(0)), List.of(items(document).get(0).leftIndent(), items(document).get(0).firstLineIndent()));
        String rtf = Imports.writeRtf(document);
        has(rtf, "\\levelfollow2");
        for (String part : List.of("\\li0", "\\fi0", " 1.}")) {
            has(paragraph(rtf, "Formation"), part);
        }
        PortableDocument law = read(item(3, "Statute", "LawParagraph", ""));
        assertEquals(ListSuffix.TAB, level(law, 3).suffix());
        assertNull(level(law, 3).firstLineIndent());
        has(paragraph(Imports.writeRtf(law), "Statute"), "\\li780\\fi-420");

        // As Word writes Word 6's numbering to RTF: \levelold with its space and indent, the paragraph's own indent.
        PortableDocument word = Imports.rtf("{\\rtf1\\ansi{\\*\\listtable{\\list\\listtemplateid1\\listsimple{\\listlevel\\levelnfc0\\levelfollow0\\levelstartat1\\levelold\\levelspace0\\levelindent0"
                + "{\\leveltext\\'02\\'00.;}{\\levelnumbers\\'01;}}\\listid7}}{\\*\\listoverridetable{\\listoverride\\listid7\\listoverridecount0\\ls1}}\\pard\\li0\\ls1 Formation\\par}");
        assertEquals(ListSuffix.NOTHING, word.numbering().get(0).levels().get(0).suffix());
        assertNull(word.numbering().get(0).levels().get(0).leftIndent());
        assertEquals(List.of(pt(-36), pt(0)), List.of(items(word).get(0).leftIndent(), items(word).get(0).firstLineIndent()));
    }

    @Test
    void theNumberHasTheMarksBold() {
        PortableDocument document = read(item(1, "Bold", "<w:rPr><w:b/><w:sz w:val='20'/></w:rPr>"));
        assertTrue(items(document).get(0).markBold());
        assertTrue(Pattern.compile("\\{\\\\listtext\\\\pard\\\\plain[^ ]*\\\\fs20\\\\b 1\\.\\\\tab\\}").matcher(paragraph(Imports.writeRtf(document), "Bold")).find());
        XElement properties = Xml.named(Imports.paragraphs(document).get(0), "pPr").get(0);
        assertEquals(1, Xml.named(properties, "b").size(), "DOCX keeps the mark's bold: " + properties);
    }

    @Test
    void docxAndOdtStateTheIndents() {
        PortableDocument document = levelAndOwn();
        has(Imports.part(document, "word/numbering.xml"), "<w:ind w:left=\"1080\" w:hanging=\"360\" />");
        has(Imports.part(document, "word/document.xml"), "<w:ind w:left=\"0\" />");
        byte[] odt = Packages.write(document.withSourcePackage(null), DocumentFormat.ODT);
        String xml = Packages.readText(odt, "content.xml") + Packages.readText(odt, "styles.xml");
        assertTrue(Pattern.compile("<style:list-level-label-alignment [^>]*fo:text-indent=\"-18pt\" fo:margin-left=\"54pt\"").matcher(xml).find(), xml);
        has(xml, "fo:margin-left=\"0pt\"");
        for (PortableDocument back : List.of(Packages.read(odt, DocumentFormat.ODT), Packages.read(Packages.write(document.withSourcePackage(null), DocumentFormat.DOCX), DocumentFormat.DOCX))) {
            assertNull(items(back).get(0).leftIndent());
            assertEquals(pt(-54), items(back).get(1).leftIndent());
        }
    }

    @Test
    void thePdfDrawsTheNumbers() {
        PortableDocument document = read(item(2, "Formation", "<w:ind w:left='0'/>") + item(1, "Level", "") + item(4, "Harvard", ""));
        Imports.inOrder(ListLabelTest.pdfText(Packages.write(document, DocumentFormat.PDF)), List.of("1.", "Formation", "1.", "Level", "I.", "Harvard"));
    }

    @Test
    void contentsKeepThePageNumbering() {
        PortableDocument document = read("<w:p><w:r><w:t>Contents</w:t></w:r></w:p><w:sectPr><w:pgSz w:w='12240' w:h='15840'/><w:pgNumType w:fmt='lowerRoman' w:start='3'/></w:sectPr>");
        String rtf = Imports.writeRtf(document);
        has(rtf, "\\pgnrestart\\pgnstarts3\\pgnlcrm");
        for (PortableDocument each : List.of(document, Imports.rtf(rtf))) {
            assertEquals(ListNumberFormat.LOWER_ROMAN, each.sections().get(0).pageNumberFormat());
            assertEquals(3, each.sections().get(0).pageNumberStart());
        }
        has(Imports.part(document, "word/document.xml"), "<w:pgNumType w:fmt=\"lowerRoman\" w:start=\"3\"");
        Section footed = document.sections().get(0).withFooter(new HeaderFooter(new Paragraph(List.of(new TextRun("Page "), new PageNumberField()))));
        has(Imports.plain(Packages.read(Packages.write(document.withSections(List.of(footed)), DocumentFormat.PDF), DocumentFormat.PDF)) + ListLabelTest.pdfText(Packages.write(document.withSections(List.of(footed)), DocumentFormat.PDF)), "iii");
    }

    @Test
    void headingsAndEntriesAreAsTheirStylesSay() {
        String style = "<w:style w:type='paragraph' w:styleId='Heading2'><w:name w:val='heading 2'/><w:basedOn w:val='Standard'/><w:pPr><w:spacing w:after='0' w:line='240' w:lineRule='auto'/><w:outlineLvl w:val='1'/></w:pPr>"
                + "<w:rPr><w:sz w:val='24'/></w:rPr></w:style>";
        PortableDocument document = Imports.docx("<w:p><w:pPr><w:pStyle w:val='Heading2'/></w:pPr><w:r><w:t>ABSTRACT</w:t></w:r></w:p>", "styles", STYLES + style, "numbering", NUMBERING);
        ParagraphStyle heading = Imports.all(document, Heading.class).get(0).style();
        assertEquals(List.of(false, pt(0), false), List.of(heading.bold(), heading.spaceBefore(), heading.keepWithNext()));
        String rtf = paragraph(Imports.writeRtf(document), "ABSTRACT");
        assertFalse(Pattern.compile("\\\\b(?![a-z])|\\\\sb|\\\\keepn").matcher(rtf).find(), "not bold, no space before, not kept: " + rtf);

        PortableDocument entry = read("<w:p><w:pPr><w:pStyle w:val='ListParagraph'/><w:numPr><w:ilvl w:val='0'/><w:numId w:val='6'/></w:numPr><w:tabs><w:tab w:val='right' w:leader='dot' w:pos='9101'/></w:tabs>"
                + "<w:spacing w:after='0'/></w:pPr><w:r><w:t>INTRODUCTION</w:t></w:r><w:r><w:tab/><w:t>1</w:t></w:r></w:p>");
        assertNull(items(entry).get(0).firstLineIndent());
        assertEquals(pt(0), items(entry).get(0).spaceAfter());
        assertNull(level(entry, 6).leftIndent(), "the default level indents are unset");
        assertNull(level(entry, 6).firstLineIndent());
        has(paragraph(Imports.writeRtf(entry), "INTRODUCTION"), "\\li720\\fi-360\\sa0");
        has(Imports.writeRtf(entry), "\\noindnmbrts");
    }
}
