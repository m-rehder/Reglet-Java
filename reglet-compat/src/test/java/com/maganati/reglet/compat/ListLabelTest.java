package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.*;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.internal.ListNumbers;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of ListLabelChecks: the text of list numbers and bullets, legal numbering and zero-padded numbers, read and written by DOCX, RTF and ODT. */
class ListLabelTest {
    private static final List<String> EXPECTED = List.of("ARTICLE I.", "Definitions", "Section 1.01", "Terms", "Section 1.02", "Rules", "(a)", "Alpha", "(b)", "Beta", "ARTICLE II.", "Loans",
            "Section 2.01", "Amount", "\u27A2", "Arrow");

    private static ListItem item(String text, ListBlock... nested) {
        List<Block> blocks = new ArrayList<>(List.of(new Paragraph(new TextRun(text))));
        blocks.addAll(List.of(nested));
        return new ListItem(blocks);
    }

    private static ListBlock legal(ListItem... items) {
        return new ListBlock("Legal", List.of(items));
    }

    private static NumberingLevel bullet(String label) {
        return new NumberingLevel().withKind(ListKind.BULLET).withLabel(label);
    }

    private static PortableDocument sample() {
        return Imports.document(legal(item("Definitions", legal(item("Terms"), item("Rules", legal(item("Alpha"), item("Beta"))))), item("Loans", legal(item("Amount")))),
                new ListBlock("Arrows", List.of(item("Arrow")))).withNumbering(List.of(
                        new NumberingDefinition("Legal", List.of(new NumberingLevel().withFormat(ListNumberFormat.UPPER_ROMAN).withLabel("ARTICLE %1."),
                                new NumberingLevel().withFormat(ListNumberFormat.DECIMAL_ZERO).withLabel("Section %1.%2").withLegalNumbering(true),
                                new NumberingLevel().withFormat(ListNumberFormat.LOWER_LETTER).withLabel("(%3)"))),
                        new NumberingDefinition("Arrows", List.of(bullet("\u27A2")))));
    }

    /** The text shown with ( … ) Tj, escapes resolved ("\(a\)" is "(a)"), runs of spaces as one. */
    static String pdfText(byte[] pdf) {
        Matcher matcher = Pattern.compile("\\(((?:\\\\.|[^\\\\)])*+)\\) Tj").matcher(PdfStreams.decompress(pdf));
        return matcher.results().map(match -> match.group(1).replaceAll("\\\\(.)", "$1")).collect(Collectors.joining(" ")).replaceAll(" +", " ");
    }

    private static PortableDocument reread(PortableDocument document, DocumentFormat format) {
        return Packages.read(Packages.write(document, format), format);
    }

    @Test
    void drawsLabels() {
        Imports.inOrder(Imports.plain(sample()), EXPECTED);
        Imports.inOrder(Imports.writeRtf(sample()), List.of("ARTICLE I.", "Section 1.01", "(b)", "Section 2.01"));
        List<String> drawn = EXPECTED.stream().filter(part -> !part.equals("\u27A2")).toList();
        Imports.inOrder(pdfText(Packages.write(sample(), DocumentFormat.PDF)), drawn);
        // The same lists in a table cell: the labels count the levels above ("Section 2.01" under ARTICLE II).
        PortableDocument cell = sample().withSections(List.of(new Section(new TableBlock(List.of(new TableRow(new TableCell(sample().sections().get(0).blocks())))))));
        Imports.inOrder(pdfText(Packages.write(cell, DocumentFormat.PDF)), drawn);
    }

    @Test
    void keepsLabels() {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.RTF, DocumentFormat.ODT)) {
            PortableDocument read = reread(sample(), format);
            List<NumberingLevel> levels = read.numbering().stream().filter(definition -> "ARTICLE %1.".equals(definition.levels().get(0).label())).findFirst().orElseThrow().levels();
            assertEquals(ListNumberFormat.UPPER_ROMAN, levels.get(0).format(), format.name());
            assertEquals("Section %1.%2", levels.get(1).label(), format.name());
            assertEquals(ListNumberFormat.DECIMAL_ZERO, levels.get(1).format(), format.name());
            // ODF has no legal numbering; LibreOffice's loext:is-legal keeps it (.NET 1ddba4f).
            assertTrue(levels.get(1).legalNumbering(), format.name());
            assertEquals("(%3)", levels.get(2).label(), format.name());
            assertEquals(ListNumberFormat.LOWER_LETTER, levels.get(2).format(), format.name());
            assertTrue(read.numbering().stream().anyMatch(definition -> "\u27A2".equals(definition.levels().get(0).label())), format + ": the bullet");
            Imports.inOrder(Imports.plain(read), EXPECTED);
        }
        String numbering = Imports.part(sample(), "word/numbering.xml");
        for (String part : List.of("w:val=\"ARTICLE %1.\"", "w:val=\"Section %1.%2\"", "<w:isLgl />", "w:val=\"decimalZero\"")) {
            assertTrue(numbering.contains(part), part);
        }
        String content = Packages.readText(Packages.write(sample(), DocumentFormat.ODT), "content.xml");
        for (String part : List.of("style:num-prefix=\"Section \"", "text:display-levels=\"2\"", "style:num-prefix=\"(\"", "style:num-suffix=\")\"", "text:bullet-char=\"\u27A2\"", "style:num-format=\"01, 02, 03, ...\"")) {
            assertTrue(content.contains(part), part);
        }
        // A pattern that prefix, display levels and suffix keep gets no loext:num-list-format ("Section %1.%2"); legal numbering
        // goes into loext:is-legal.
        Matcher sectionLevel = Pattern.compile("<text:list-level-style-number text:level=\"2\"[^>]*>").matcher(content);
        assertTrue(sectionLevel.find());
        assertTrue(sectionLevel.group().contains("loext:is-legal=\"true\"") && !sectionLevel.group().contains("num-list-format"), sectionLevel.group());
        // Other separators between the numbers, and a level that shows only its parent's number, need LibreOffice's
        // loext:num-list-format ("%1%/%2%"); they came back as "1.1" and "%2)".
        PortableDocument slashes = Imports.document(new ListBlock("Slash", List.of(item("One", new ListBlock("Slash", List.of(item("Two")))))))
                .withNumbering(List.of(new NumberingDefinition("Slash", List.of(new NumberingLevel().withLabel("%1/"), new NumberingLevel().withLabel("%1/%2"), new NumberingLevel().withLabel("%2)")))));
        byte[] slashPackage = Packages.write(slashes, DocumentFormat.ODT);
        assertTrue(Packages.readText(slashPackage, "content.xml").contains("loext:num-list-format=\"%1%/%2%\""), "the list format of %1/%2");
        PortableDocument slashRead = Packages.read(slashPackage, DocumentFormat.ODT);
        List<NumberingLevel> slashBack = slashRead.numbering().stream().filter(definition -> "Slash".equals(definition.name())).findFirst().orElseThrow().levels();
        assertTrue(slashBack.get(0).label() == null || "%1/".equals(slashBack.get(0).label()), String.valueOf(slashBack.get(0).label()));
        assertEquals(List.of("%1/%2", "%2)"), List.of(slashBack.get(1).label(), slashBack.get(2).label()));
        Imports.inOrder(Imports.plain(slashRead), List.of("1/", "One", "1/1", "Two"));
        // A bullet outside the Basic Multilingual Plane is two UTF-16 units; both are written, not half of it.
        PortableDocument wide = Imports.document(new ListBlock("Wide", List.of(item("Diamond")))).withNumbering(List.of(new NumberingDefinition("Wide", List.of(bullet("\uD83D\uDD39")))));
        assertTrue(Packages.readText(Packages.write(wide, DocumentFormat.ODT), "content.xml").contains("text:bullet-char=\"\uD83D\uDD39\""));
    }

    @Test
    void readsWordRtfLabels() {
        PortableDocument document = Imports.rtf("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Times New Roman;}{\\f1\\fcharset2 Symbol;}{\\f2\\fcharset2 Wingdings;}}{\\*\\listtable{\\list\\listtemplateid1"
                + "{\\listlevel\\levelnfc1\\levelnfcn1\\leveljc0\\levelfollow0\\levelstartat1{\\leveltext\\leveltemplateid10\\'0aARTICLE \\'00.;}{\\levelnumbers\\'09;}\\fi-360\\li720}"
                + "{\\listlevel\\levelnfc22\\levelnfcn22\\leveljc0\\levelfollow0\\levelstartat1\\levellegal1{\\leveltext\\'0bSection \\'00.\\'01;}{\\levelnumbers\\'09\\'0b;}\\fi-360\\li1440}"
                + "{\\listlevel\\levelnfc4\\levelnfcn4\\leveljc0\\levelfollow0\\levelstartat1{\\leveltext\\'03(\\'02);}{\\levelnumbers\\'02;}\\fi-360\\li2160}\\listid1}"
                + "{\\list\\listtemplateid2{\\listlevel\\levelnfc23\\levelnfcn23\\leveljc0\\levelfollow0\\levelstartat1{\\leveltext\\'01\\u-3929 ?;}{\\levelnumbers;}\\f2\\fi-360\\li720}"
                + "{\\listlevel\\levelnfc23\\levelnfcn23\\leveljc0\\levelfollow0\\levelstartat1{\\leveltext\\'01\\u-3913 ?;}{\\levelnumbers;}\\f1\\fi-360\\li1440}\\listid2}}"
                + "{\\*\\listoverridetable{\\listoverride\\listid1\\listoverridecount0\\ls1}{\\listoverride\\listid2\\listoverridecount0\\ls2}}"
                + "\\pard\\ls1\\ilvl0 One\\par\\pard\\ls1\\ilvl1 Two\\par\\pard\\ls1\\ilvl2 Three\\par\\pard\\ls2\\ilvl0 Square\\par\\pard\\ls2\\ilvl1 Round\\par}");
        List<NumberingLevel> legal = document.numbering().get(0).levels();
        assertEquals(List.of("ARTICLE %1.", "Section %1.%2", "(%3)"), legal.stream().limit(3).map(NumberingLevel::label).toList());
        assertTrue(legal.get(1).legalNumbering() && legal.get(1).format() == ListNumberFormat.DECIMAL_ZERO);
        assertEquals("\u25AA", document.numbering().get(1).levels().get(0).label(), "the Wingdings square");
        assertEquals("\u2022", document.numbering().get(1).levels().get(1).label(), "the Symbol bullet (not level 2's default)");
        Imports.inOrder(Imports.plain(document), List.of("ARTICLE I.", "One", "Section 1.01", "Two", "(a)", "Three", "\u25AA", "Square", "\u2022", "Round"));
    }

    private static List<NumberingLevel> docxLevels(String... levels) {
        StringBuilder numbering = new StringBuilder("<w:abstractNum w:abstractNumId='0'>");
        for (int index = 0; index < levels.length; index++) {
            numbering.append("<w:lvl w:ilvl='").append(index).append("'><w:start w:val='1'/>").append(levels[index]).append("</w:lvl>");
        }
        return Imports.docx("<w:p><w:pPr><w:numPr><w:ilvl w:val='0'/><w:numId w:val='1'/></w:numPr></w:pPr><w:r><w:t>Item</w:t></w:r></w:p>",
                "numbering", numbering + "</w:abstractNum><w:num w:numId='1'><w:abstractNumId w:val='0'/></w:num>").numbering().get(0).levels();
    }

    private static String docxBullet(String text, String font) {
        return "<w:numFmt w:val='bullet'/><w:lvlText w:val='" + text + "'/><w:rPr><w:rFonts w:ascii='" + font + "' w:hAnsi='" + font + "'/></w:rPr>";
    }

    @Test
    void readsWordDocxBulletsAndCapsLongTexts() {
        // As Word writes a bullet: U+F0B7 in Symbol, the square U+F0A7 in Wingdings.
        List<NumberingLevel> levels = docxLevels(docxBullet("\uF0B7", "Symbol"), docxBullet("\uF0A7", "Wingdings"), docxBullet("o", "Courier New"));
        assertNull(levels.get(0).label(), "the Symbol bullet is the default bullet of level 1");
        assertEquals("\u25AA", levels.get(1).label());
        assertEquals("o", levels.get(2).label(), "a letter in an ordinary font stays");
        // Word and RTF allow 255 characters of level text; a longer one is cut there when read.
        for (NumberingLevel level : docxLevels("<w:numFmt w:val='decimal'/><w:lvlText w:val='" + "x".repeat(10000) + "%1.'/>", "<w:numFmt w:val='bullet'/><w:lvlText w:val='" + "y".repeat(10000) + "'/>").subList(0, 2)) {
            assertEquals(ListNumbers.MAX_LABEL_LENGTH, level.label().length());
        }
    }

    @Test
    void readsDefaultsAsNull() {
        PortableDocument document = Imports.document(new ListBlock("Plain", List.of(item("One", new ListBlock("Plain", List.of(item("Two")))))))
                .withNumbering(List.of(new NumberingDefinition("Plain", List.of(new NumberingLevel(), new NumberingLevel().withFormat(ListNumberFormat.LOWER_LETTER)))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.RTF, DocumentFormat.ODT)) {
            PortableDocument read = reread(document, format);
            assertTrue(read.numbering().stream().flatMap(definition -> definition.levels().stream()).allMatch(level -> level.label() == null && !level.legalNumbering()), format.name());
            Imports.inOrder(Imports.plain(read), List.of("1.", "One", "a.", "Two"));
        }
    }
}
