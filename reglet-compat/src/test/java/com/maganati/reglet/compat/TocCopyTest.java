package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.facade.DocumentFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of TocCopyChecks: a table of contents over several paragraphs, copied from DOCX to RTF and back, and the rule for the space between paragraphs. */
class TocCopyTest {
    private static final String OPEN = "<w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText xml:space='preserve'> TOC \\o \"1-2\" \\h \\z \\u </w:instrText></w:r><w:r><w:fldChar w:fldCharType='separate'/></w:r>";
    private static final String END = "<w:r><w:fldChar w:fldCharType='end'/></w:r>";
    private static final String END_PARAGRAPH = "<w:p>" + END + "</w:p>";
    private static final String HEADINGS = "<w:p><w:pPr><w:pStyle w:val='Heading1'/></w:pPr><w:bookmarkStart w:id='1' w:name='_Toc1'/><w:r><w:t>Intro</w:t></w:r><w:bookmarkEnd w:id='1'/></w:p>"
            + "<w:p><w:pPr><w:pStyle w:val='Heading2'/></w:pPr><w:bookmarkStart w:id='2' w:name='_Toc2'/><w:r><w:t>Detail</w:t></w:r><w:bookmarkEnd w:id='2'/></w:p>";
    private static final String FIRST = "<w:p><w:pPr><w:pStyle w:val='TOC1'/></w:pPr>" + OPEN + entry("_Toc1", "Intro", "3") + "</w:p>";
    private static final String BODY = FIRST + "<w:p><w:pPr><w:pStyle w:val='TOC2'/></w:pPr>" + entry("_Toc2", "Detail", "4") + "</w:p>" + END_PARAGRAPH + HEADINGS + "<w:p><w:r><w:t>Body text</w:t></w:r></w:p>";
    private static final String AUTO_SPACING = "doNotUseHTMLParagraphAutoSpacing";

    private static String entry(String bookmark, String text, String page) {
        return "<w:hyperlink w:anchor='" + bookmark + "' w:history='1'><w:r><w:rPr><w:rStyle w:val='Hyperlink'/></w:rPr><w:t>" + text + "</w:t></w:r><w:r><w:tab/></w:r>"
                + "<w:r><w:fldChar w:fldCharType='begin'/></w:r><w:r><w:instrText xml:space='preserve'> PAGEREF " + bookmark + " \\h </w:instrText></w:r>"
                + "<w:r><w:fldChar w:fldCharType='separate'/></w:r><w:r><w:t>" + page + "</w:t></w:r>" + END + "</w:hyperlink>";
    }

    private static PortableDocument read(String body, String... more) {
        List<String> parts = new ArrayList<>(List.of("styles", "<w:style w:type='character' w:styleId='Hyperlink'><w:name w:val='Hyperlink'/><w:rPr><w:color w:val='0000FF'/><w:u w:val='single'/></w:rPr></w:style>"));
        parts.addAll(List.of(more));
        return Imports.docx(body, parts.toArray(String[]::new));
    }

    private static boolean hasBodyText(PortableDocument document) {
        return Imports.all(document, Paragraph.class).stream().anyMatch(paragraph -> Imports.text(paragraph.inlines()).equals("Body text"));
    }

    private static List<PageRefField> pages(List<Paragraph> paragraphs) {
        return paragraphs.stream().flatMap(paragraph -> Imports.flat(paragraph.inlines()).stream()).filter(PageRefField.class::isInstance).map(PageRefField.class::cast).toList();
    }

    @Test
    void keepsTheEntriesOfDocxAndRtf() {
        PortableDocument source = read(BODY);
        for (PortableDocument document : List.of(source, Imports.rtf(Imports.writeRtf(source)))) {
            List<TableOfContents> contents = Imports.all(document, TableOfContents.class);
            assertEquals(1, contents.size());
            assertEquals(2, contents.get(0).maxLevel());
            List<Paragraph> entries = contents.get(0).entries();
            assertEquals(2, entries.size(), "both entries, the first included");
            assertTrue(Imports.text(entries.get(0).inlines()).startsWith("Intro") && Imports.text(entries.get(1).inlines()).startsWith("Detail"));
            assertEquals(List.of("_Toc1 3", "_Toc2 4"), pages(entries).stream().map(page -> page.bookmarkName() + " " + page.result()).toList());
            assertEquals(List.of(), pages(Imports.all(document, Paragraph.class)), "no entry is left outside it");
            assertTrue(hasBodyText(document));
        }
    }

    @Test
    void readsUnfinishedFields() {
        // A TOC field that never ends is not a table of contents: its paragraphs are read as they are.
        PortableDocument unfinished = read(BODY.replace(END_PARAGRAPH, ""));
        assertEquals(List.of(), Imports.all(unfinished, TableOfContents.class));
        assertTrue(hasBodyText(unfinished));
        assertTrue(hasBodyText(read(BODY.replace(END_PARAGRAPH, "<w:p><w:fldChar w:fldCharType='end'/></w:p>"))), "a field end outside a run");
        // Finding where tables of contents end must not scan forward from every unfinished field.
        String many = ("<w:p>" + OPEN + "<w:r><w:t>x</w:t></w:r></w:p>").repeat(32_000);
        assertTimeout(Duration.ofSeconds(10), () -> assertEquals(32_000, Imports.all(read(many), Paragraph.class).size()));
    }

    @Test
    void writesRtfEntriesInsideTheField() {
        String rtf = Imports.writeRtf(read(BODY));
        Imports.inOrder(rtf, List.of("{\\field{\\*\\fldinst TOC \\\\o", "HYPERLINK \\\\l \"_Toc1\"{\\*\\datafield }", "Intro", "Detail", "Intro"));
        assertTrue(rtf.indexOf("Intro") > rtf.indexOf("{\\field{\\*\\fldinst TOC"));
        Matcher definition = Pattern.compile("\\{\\\\\\*\\\\cs(\\d+)\\\\additive[^{}]*\\\\ul[^{}]* Hyperlink;\\}").matcher(rtf);
        assertTrue(definition.find(), "the stylesheet defines the Hyperlink character style");
        int entry = rtf.indexOf("Intro");
        assertTrue(rtf.substring(rtf.lastIndexOf("{\\plain", entry), entry).contains("\\cs" + definition.group(1) + "\\"), "the entry's run names the style");

        // As Word writes it when no paragraph follows: the field ends in the last entry, here an indented one.
        String last = Imports.writeRtf(read(FIRST + "<w:p><w:pPr><w:pStyle w:val='TOC2'/><w:ind w:left='440'/></w:pPr>" + entry("_Toc2", "Detail", "4") + END + "</w:p>" + HEADINGS));
        int detail = last.indexOf("Detail");
        String tail = last.substring(detail, last.indexOf("\\par\n", detail));
        Imports.inOrder(tail, List.of("}}\\pard\\plain", "\\li440"));
    }

    @Test
    void keepsTheParagraphSpacingRule() {
        PortableDocument larger = read(BODY);
        assertTrue(!larger.defaults().addParagraphSpacing() && Imports.writeRtf(larger).contains("\\htmautsp"), "a DOCX without the setting: the larger space");
        PortableDocument adds = read(BODY, "settings", "<w:compat><w:" + AUTO_SPACING + "/><w:compatSetting w:name='compatibilityMode' w:uri='http://schemas.microsoft.com/office/word' w:val='15'/></w:compat>");
        assertTrue(adds.defaults().addParagraphSpacing() && !Imports.writeRtf(adds).contains("\\htmautsp"), "with it the spaces add up");
        Function<PortableDocument, String> settings = document -> Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/settings.xml");
        assertTrue(settings.apply(adds).contains(AUTO_SPACING), "a rewrite keeps the setting");
        assertFalse(settings.apply(adds.withDefaults(adds.defaults().withAddParagraphSpacing(false))).contains(AUTO_SPACING), "a rewrite with the rule changed drops it");
        PortableDocument built = Imports.document(new Paragraph(new TextRun("Text")));
        assertFalse(settings.apply(built).contains(AUTO_SPACING));
        assertTrue(settings.apply(built.withDefaults(built.defaults().withAddParagraphSpacing(true))).contains("<w:compat><w:" + AUTO_SPACING + " />"));
        assertFalse(Imports.rtf("{\\rtf1\\ansi\\htmautsp\\pard Text\\par}").defaults().addParagraphSpacing());
        assertTrue(Imports.rtf("{\\rtf1\\ansi\\pard Text\\par}").defaults().addParagraphSpacing());
    }
}
