package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.xml.XElement;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Port of OdtImportChecks and ImportFixChecks: what was lost or changed when a document of another program was read and written as DOCX. */
class ImportFixTest {
    private static final String CONTENTS = "<text:table-of-content text:name='Contents'><text:table-of-content-source text:outline-level='2'/><text:index-body>"
            + "<text:index-title><text:p text:style-name='Contents_20_Heading'>Contents</text:p></text:index-title>"
            + "<text:p text:style-name='P1'><text:a xlink:href='#_Toc1'>Intro<text:tab/>3</text:a></text:p>"
            + "<text:p text:style-name='Contents_20_2'><text:a xlink:href='#gone'>Detail<text:tab/>4</text:a></text:p></text:index-body></text:table-of-content>"
            + "<text:h text:outline-level='1'><text:bookmark-start text:name='_Toc1'/>Intro<text:bookmark-end text:name='_Toc1'/></text:h><text:p text:style-name='Text_20_body'>Body</text:p>";
    private static final String CONTENTS_STYLES = "<style:style style:name='Contents_20_Heading' style:display-name='Contents Heading' style:family='paragraph'/>"
            + "<style:style style:name='Contents_20_1' style:display-name='Contents 1' style:family='paragraph'/><style:style style:name='Contents_20_2' style:display-name='Contents 2' style:family='paragraph'/>"
            + "<style:style style:name='Text_20_body' style:display-name='Text body' style:family='paragraph'><style:paragraph-properties fo:margin-bottom='0.1in'/></style:style>"
            + "<style:style style:name='Heading_20_1' style:display-name='Heading 1' style:family='paragraph'><style:text-properties fo:font-size='16pt'/></style:style>"
            + "<style:style style:name='Footnote' style:family='paragraph'/>";
    private static final String STYLED = "{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Calibri;}{\\f1 Cambria;}}"
            + "{\\stylesheet{\\s0\\f0\\fs22 Normal;}{\\s1\\sb240\\sa60\\keepn\\outlinelevel0\\b\\f1\\fs28 heading 1;}{\\s2\\qj\\li360\\f0\\fs22 Body Text 2;}}"
            + "\\pard\\plain\\s1\\sb240\\sa60\\keepn\\outlinelevel0\\b\\f1\\fs28 Title {\\b0 plain}\\par\\pard\\plain\\s2\\qj\\li360\\f0\\fs22 Body\\par\\pard\\plain\\s2\\qc\\li360\\f0\\fs22 Centred\\par"
            + "\\pard\\plain\\f0\\fs22 Plain\\par}";

    private static PortableDocument contents() {
        return Imports.odt(CONTENTS, CONTENTS_STYLES, "<style:style style:name='P1' style:family='paragraph' style:parent-style-name='Contents_20_1'/>");
    }

    private static PortableDocument odt(String body) {
        return Imports.odt(body, "", "");
    }

    private static List<String> codes(XElement element) {
        return Xml.named(element, "instrText").stream().map(code -> code.value().trim()).toList();
    }

    private static List<String> styleIds(PortableDocument document) {
        return Xml.named(Xml.parse(Imports.part(document, "word/styles.xml")), "style").stream().map(style -> Xml.attribute(style, "styleId")).toList();
    }

    private static List<String> used(PortableDocument document) {
        return Imports.paragraphs(document).stream().map(paragraph -> Imports.val(paragraph, "pStyle")).toList();
    }

    private static List<XElement> numbered(PortableDocument document) {
        return Imports.paragraphs(document).stream().filter(paragraph -> !Xml.named(paragraph, "numPr").isEmpty()).toList();
    }

    private static Paragraph styled(String text, String style) {
        return new Paragraph(new TextRun(text)).withStyle(ParagraphStyle.DEFAULT.withStyleName(style));
    }

    @Test
    void readsTableOfContentsEntries() {
        TableOfContents contents = Imports.all(contents(), TableOfContents.class).get(0);
        assertEquals("2 Contents 2", contents.maxLevel() + " " + contents.title() + " " + contents.entries().size());
        Paragraph first = contents.entries().get(0);
        PageRefField page = (PageRefField) Imports.flat(first.inlines()).stream().filter(PageRefField.class::isInstance).findFirst().orElseThrow();
        assertEquals("_Toc1 3", page.bookmarkName() + " " + page.result());
        assertEquals("Contents_20_1", first.style().styleName());
        assertTrue(Imports.flat(contents.entries().get(1).inlines()).stream().noneMatch(PageRefField.class::isInstance), "a link to no bookmark keeps its page number as text");

        List<XElement> paragraphs = Imports.paragraphs(contents());
        assertEquals("Contents TOCHeading", Imports.text(paragraphs.get(0)) + " " + Imports.val(paragraphs.get(0), "pStyle"));
        assertTrue(codes(paragraphs.get(1)).get(0).contains("TOC \\o \"1-2\"") && codes(paragraphs.get(1)).contains("PAGEREF _Toc1 \\h"), codes(paragraphs.get(1)).toString());
        assertEquals("Intro3 TOC1", Imports.text(paragraphs.get(1)) + " " + Imports.val(paragraphs.get(1), "pStyle"));
        assertEquals("TOC2", Imports.val(paragraphs.get(2), "pStyle"));
        assertEquals("end", Xml.attribute(Xml.named(paragraphs.get(2), "fldChar").getLast(), "fldCharType"), "the field ends in the last entry");
        assertTrue(paragraphs.stream().noneMatch(paragraph -> Imports.text(paragraph).isEmpty()), "no empty paragraph around the entries");

        PortableDocument written = Imports.document(new TableOfContents().withTitle("Contents"), new Heading(HeadingLevel.LEVEL1, new TextRun("Intro")));
        TableOfContents back = Imports.all(Packages.read(Packages.write(written, DocumentFormat.ODT), DocumentFormat.ODT), TableOfContents.class).get(0);
        assertEquals("Contents", back.title());
        assertEquals(List.of("Intro"), back.entries().stream().map(entry -> Imports.text(entry.inlines())).toList(), "the title is no entry");
    }

    @Test
    void mapsLibreOfficeStyleNames() {
        List<String> ids = styleIds(contents());
        assertEquals(ids.size(), new HashSet<>(ids).size(), "every style id once: " + ids);
        assertTrue(ids.containsAll(List.of("BodyText", "Heading1", "FootnoteText")), ids.toString());
        assertEquals("BodyText", used(contents()).getLast());
        assertTrue(Imports.part(contents(), "word/styles.xml").contains("<w:name w:val=\"Body Text\" />"), "with Word's name");

        // From ODT, LibreOffice's Quotations is Word's Quote; a Word document's own Quotations and Word's Quote are two styles.
        assertEquals(List.of("Quote"), used(Imports.odt("<text:p text:style-name='Quotations'>Quoted</text:p>",
                "<style:style style:name='Quotations' style:family='paragraph'><style:paragraph-properties fo:margin-left='0.4in'/></style:style>", "")));
        List<String> names = List.of("Quotations", "Quote", "Footnote");
        PortableDocument word = Imports.document(styled("Own", "Quotations"), styled("Word's", "Quote"), styled("Note", "Footnote"))
                .withStyles(names.stream().map(name -> ParagraphStyle.DEFAULT.withStyleName(name).withItalic(true)).toList());
        assertEquals(names, used(word));
        assertTrue(styleIds(word).containsAll(names));
        // An encoded style name that decodes to a lone surrogate (no character) stays encoded, not a replacement character.
        assertTrue(Imports.part(Imports.odt("<text:p text:style-name='Odd_D800_'>X</text:p>", "<style:style style:name='Odd_D800_' style:display-name='Odd_D800_' style:family='paragraph'/>", ""),
                "word/styles.xml").contains("\"Odd_D800_\""));
    }

    @Test
    void skipsListLevelsPastNine() {
        // LibreOffice writes ten levels; the tenth must not replace the first.
        List<NumberingLevel> levels = Imports.odt("<text:list text:style-name='L1'><text:list-item><text:p>Item</text:p></text:list-item></text:list>",
                "<text:list-style style:name='L1'><text:list-level-style-bullet text:level='1' text:bullet-char='\u2022'/><text:list-level-style-number text:level='2' style:num-format='a' style:num-suffix=')'/>"
                        + "<text:list-level-style-number text:level='10' style:num-format='1' style:num-suffix='.'/></text:list-style>", "").numbering().get(0).levels();
        assertEquals(ListKind.BULLET, levels.get(0).kind());
        assertEquals(ListNumberFormat.LOWER_LETTER, levels.get(1).format());
    }

    @Test
    void keepsDateFormats() {
        String date = "<text:p><text:date style:data-style-name='%s' text:date-value='2026-10-18T08:00:00'>%s</text:date></text:p>";
        PortableDocument document = Imports.odt(date.formatted("N1", "10/18/26") + date.formatted("N2", "October 18, 2026") + date.formatted("N3", "Q4"), "",
                "<number:date-style style:name='N1'><number:month/><number:text>/</number:text><number:day/><number:text>/</number:text><number:year/></number:date-style>"
                        + "<number:date-style style:name='N2'><number:month number:textual='true' number:style='long'/><number:text> </number:text><number:day/><number:text>, </number:text><number:year number:style='long'/></number:date-style>"
                        + "<number:date-style style:name='N3'><number:quarter/></number:date-style>");
        assertEquals(Arrays.asList("M/d/yy", "MMMM d, yyyy", null), Imports.all(document, Paragraph.class).stream().map(paragraph -> ((DateField) paragraph.inlines().get(0)).format()).toList());
        List<XElement> paragraphs = Imports.paragraphs(document);
        assertEquals(List.of("DATE \\@ \"M/d/yy\"", "DATE \\@ \"MMMM d, yyyy\"", "DATE"), paragraphs.stream().flatMap(paragraph -> codes(paragraph).stream()).toList());
        assertEquals("10/18/26 October 18, 2026", Imports.text(paragraphs.get(0)) + " " + Imports.text(paragraphs.get(1)), "the cached results");

        OffsetDateTime value = OffsetDateTime.of(2026, 3, 5, 14, 7, 0, 0, ZoneOffset.UTC);
        Map.ofEntries(Map.entry("dddd, MMMM d, yyyy", "Thursday, March 5, 2026"), Map.entry("h:mm am/pm", "2:07 pm"), Map.entry("HH:mm AM/PM", "14:07 PM"), Map.entry("d 'de' MMMM", "5 de March"),
                Map.entry("yyyy-MM-dd", "2026-03-05"), Map.entry("d", "5"), Map.entry("D", "5"), Map.entry("M", "3"), Map.entry("h", "2"), Map.entry("H", "14"), Map.entry("m", "7"), Map.entry("s", "0"),
                Map.entry("y", "26")).forEach((picture, expected) -> assertEquals(expected,
                        Imports.text(Imports.paragraphs(Imports.document(new Paragraph(new DateField(value).withFormat(picture)))).get(0)), picture));
    }

    @Test
    void keepsReferences() {
        String reference = "<text:p><text:bookmark-ref text:reference-format='%s' text:ref-name='b'>%s</text:bookmark-ref></text:p>";
        List<Inline> read = Imports.all(odt("<text:p><text:bookmark text:name='b'/>Target</text:p>" + reference.formatted("number", "2") + reference.formatted("number-all-superior", "1.2")
                + reference.formatted("page", "7") + reference.formatted("chapter", "Chapter one")), Paragraph.class).stream().skip(1).map(paragraph -> paragraph.inlines().get(0)).toList();
        assertEquals("REF b \\r \\h 2", ((Field) read.get(0)).instruction() + " " + ((Field) read.get(0)).result());
        assertEquals("REF b \\w \\h 1.2", ((Field) read.get(1)).instruction() + " " + ((Field) read.get(1)).result());
        assertEquals("b 7", ((PageRefField) read.get(2)).bookmarkName() + " " + ((PageRefField) read.get(2)).result());
        assertEquals("Chapter one", ((TextRun) read.get(3)).text(), "a format Word has no switch for keeps its text");

        PortableDocument model = Imports.document(new Paragraph(List.of(new Bookmark("b"), new TextRun("Target"))), new Paragraph(new Field("REF b \\r \\h", "2")), new Paragraph(new Field("REF b \\w \\h", "1.2")),
                new Paragraph(new PageRefField("b").withResult("7")));
        List<XElement> references = Xml.named(Xml.parse(Packages.readText(Packages.write(model, DocumentFormat.ODT), "content.xml")), "bookmark-ref");
        assertEquals(List.of("number", "number-all-superior", "page"), references.stream().map(each -> Xml.attribute(each, "reference-format")).toList());
        PortableDocument docx = Packages.read(Packages.write(model, DocumentFormat.DOCX), DocumentFormat.DOCX);
        assertEquals("7", ((PageRefField) Imports.all(docx, Paragraph.class).get(3).inlines().get(0)).result(), "the cached page number comes back from DOCX");
    }

    @Test
    void readsNestedSectionsAndOtherIndexes() {
        PortableDocument document = odt("<text:section text:name='Outer'><text:p>Outer</text:p><text:section text:name='Inner'><text:p>Inner</text:p></text:section></text:section>"
                + "<text:alphabetical-index text:name='Index'><text:alphabetical-index-source/><text:index-body><text:index-title><text:p>Index</text:p></text:index-title><text:p>apple, 3</text:p></text:index-body></text:alphabetical-index>");
        assertEquals(List.of("Outer", "Inner", "Index", "apple, 3"), Imports.all(document, Paragraph.class).stream().map(paragraph -> Imports.text(paragraph.inlines())).toList());
    }

    @Test
    void keepsRtfParagraphStyles() {
        PortableDocument document = Imports.rtf(STYLED);
        Heading heading = Imports.all(document, Heading.class).get(0);
        assertEquals("Heading1", heading.style().styleName());
        assertNull(heading.style().spaceBefore(), "the heading carries no formatting of its style");
        assertNull(heading.style().keepWithNext());
        TextRun run = (TextRun) heading.inlines().get(0);
        assertTrue(run.bold() == null && run.fontSize() == null && run.fontFamily() == null, "a run as its style states nothing");
        assertFalse(((TextRun) heading.inlines().get(1)).bold(), "not bold in a bold heading is said");
        List<ParagraphStyle> paragraphs = Imports.all(document, Paragraph.class).stream().map(Paragraph::style).toList();
        assertEquals("BodyText2", paragraphs.get(0).styleName());
        assertTrue(paragraphs.get(0).alignment() == null && paragraphs.get(0).leftIndent() == null);
        assertEquals("BodyText2 CENTER", paragraphs.get(1).styleName() + " " + paragraphs.get(1).alignment());
        assertNull(paragraphs.get(2).styleName(), "Normal names no style");
        assertEquals(List.of("Heading1", "BodyText2"), document.styles().stream().map(ParagraphStyle::styleName).toList());
        ParagraphStyle style = document.styles().get(0);
        assertEquals("true 14.0 Cambria 12.0 true", style.bold() + " " + style.fontSize().points() + " " + style.fontFamily() + " " + style.spaceBefore().points() + " " + style.keepWithNext());
        assertEquals("JUSTIFY 18.0", document.styles().get(1).alignment() + " " + document.styles().get(1).leftIndent().points());

        List<XElement> written = Imports.paragraphs(document);
        assertEquals("Heading1", Imports.val(written.get(0), "pStyle"));
        assertEquals(List.of(), Xml.named(Xml.named(written.get(0), "r").get(0), "b"), "bold through its style, not directly");
        assertEquals("BodyText2", Imports.val(written.get(1), "pStyle"));
    }

    /** A paragraph or run that turns off what its style turns on says so, rather than inheriting the style's. */
    @Test
    void turnsOffWhatTheStyleTurnsOn() {
        Paragraph paragraph = Imports.all(Imports.rtf("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Calibri;}}{\\stylesheet{\\s0\\f0\\fs22 Normal;}{\\s2\\nowidctlpar\\tx720\\brdrb\\brdrs\\brdrw10\\super\\expndtw20\\charscalex80\\up4 Body Text 2;}}"
                + "\\pard\\plain\\s2\\widctlpar\\f0\\fs22 {\\nosupersub\\expndtw0\\charscalex100\\up0 plain}\\par}"), Paragraph.class).get(0);
        assertTrue(paragraph.style().widowControl());
        assertEquals(List.of(), paragraph.style().tabStops());
        assertEquals(ParagraphBorders.NONE, paragraph.style().borders());
        TextRun run = (TextRun) paragraph.inlines().get(0);
        assertEquals("NORMAL 0.0 100.0 0.0", run.baseline() + " " + run.characterSpacing().points() + " " + run.horizontalScaling() + " " + run.position().points());
    }

    @Test
    void keepsACustomHeadingStyle() {
        // A heading made by a custom style: the outline level is the style's, the runs state nothing of their own.
        PortableDocument document = Imports.rtf("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Calibri;}}{\\stylesheet{\\s0\\f0\\fs22 Normal;}{\\s15\\outlinelevel0\\i\\f0\\fs40 Chapter Title;}}"
                + "\\pard\\plain\\s15\\outlinelevel0\\i\\f0\\fs40 Beginnings\\par\\pard\\plain\\f0\\fs22 Text\\par}");
        Heading heading = Imports.all(document, Heading.class).get(0);
        assertEquals("LEVEL1 ChapterTitle", heading.level() + " " + heading.style().styleName());
        TextRun run = (TextRun) heading.inlines().get(0);
        assertTrue(run.italic() == null && run.fontSize() == null);
        assertTrue(document.styles().get(0).italic() && document.styles().get(0).fontSize().points() == 20);
        assertEquals("ChapterTitle", Imports.val(Imports.paragraphs(document).get(0), "pStyle"));
    }

    @Test
    void writesTabsOnlyToClearThem() {
        assertEquals(List.of(), Xml.named(Imports.paragraphs(Imports.document(new Paragraph(new TextRun("x")).withStyle(ParagraphStyle.DEFAULT.withTabStops(List.of())))).get(0), "tabs"));
        PortableDocument cleared = Imports.document(new Paragraph(new TextRun("Cleared")).withStyle(ParagraphStyle.DEFAULT.withStyleName("Tabbed").withTabStops(List.of())))
                .withStyles(List.of(ParagraphStyle.DEFAULT.withStyleName("Tabbed").withTabStops(List.of(new TabStop(Length.fromPoints(72))))));
        List<XElement> tabs = Xml.named(Imports.paragraphs(cleared).get(0), "tab");
        assertEquals(1, tabs.size());
        assertEquals("clear 1440", Xml.attribute(tabs.get(0), "val") + " " + Xml.attribute(tabs.get(0), "pos"));
    }

    @Test
    void writesNoEmptyItemBeforeANestedList() {
        ListBlock inner = new ListBlock("Nested", List.of(new ListItem(new Paragraph(new TextRun("Inner")))));
        PortableDocument document = Imports.document(new ListBlock("Nested", List.of(new ListItem(new Paragraph(new TextRun("First"))), new ListItem(inner), new ListItem(new Paragraph(new TextRun("Second"))))))
                .withNumbering(List.of(new NumberingDefinition("Nested", List.of(new NumberingLevel(), new NumberingLevel().withFormat(ListNumberFormat.LOWER_LETTER)))));
        assertEquals(List.of("First", "Inner", "Second"), numbered(document).stream().map(Imports::text).toList());
        assertEquals(List.of("1.\tFirst", "a.\tInner", "2.\tSecond"), Imports.plain(Imports.rtf(Imports.writeRtf(document))).lines().map(String::strip).filter(line -> !line.isEmpty()).toList());

        // Word writes a level 3 item so: each outer level is a list item holding only the next list.
        List<XElement> deep = numbered(odt("<text:list text:style-name='L1'><text:list-item><text:p>One</text:p></text:list-item><text:list-item><text:list><text:list-item><text:list><text:list-item><text:p>Deep</text:p>"
                + "</text:list-item></text:list></text:list-item></text:list></text:list-item><text:list-item><text:p>Two</text:p></text:list-item></text:list>"));
        assertEquals(List.of("One 0", "Deep 2", "Two 0"), deep.stream().map(paragraph -> Imports.text(paragraph) + " " + Imports.val(paragraph, "ilvl")).toList());
    }

    @Test
    void keepsLevelsOfAListStartingDeeper() {
        // The list opens at level 2 (Word does so under an unnumbered heading): two level 3 items stay side by side.
        PortableDocument document = Imports.rtf("{\\rtf1\\ansi{\\*\\listtable{\\list{\\listlevel\\levelnfc0{\\leveltext\\'02\\'00.;}}{\\listlevel\\levelnfc4{\\leveltext\\'02\\'01.;}}{\\listlevel\\levelnfc2{\\leveltext\\'02\\'02.;}}"
                + "\\listid1}}{\\*\\listoverridetable{\\listoverride\\listid1\\ls1}}\\pard\\ls1\\ilvl1 Bee\\par\\pard\\ls1\\ilvl2 First\\par\\pard\\ls1\\ilvl2 Second\\par\\pard\\ls1\\ilvl1 Sea\\par}");
        assertEquals(List.of("Bee 1", "First 2", "Second 2", "Sea 1"), numbered(document).stream().map(paragraph -> Imports.text(paragraph) + " " + Imports.val(paragraph, "ilvl")).toList());
        assertTrue(Imports.plain(document).contains("ii.") && Imports.plain(document).contains("b."), Imports.plain(document));
    }
}
