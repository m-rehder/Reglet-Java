package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of ListNumberFormatChecks: color, weight, format and start of list numbers and bullets. */
class ListNumberFormatTest {
    private static final Color RED = Color.fromHex("#FF0000");
    private static final Color BLUE = Color.fromHex("#0000FF");

    private static PortableDocument numbered() {
        return Lists.document(Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("First"))), new ListItem(new Paragraph(new TextRun("Second")))),
                ListNumberFormat.DECIMAL, 1, RED, true, 1));
    }

    private static PortableDocument bullets() {
        return Lists.document(Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun("First")))), ListNumberFormat.DECIMAL, 1, BLUE, true, 1));
    }

    private static NumberingLevel level(byte[] bytes, DocumentFormat format) {
        PortableDocument read = Packages.read(bytes, format);
        return Lists.level(read, (ListBlock) read.sections().get(0).blocks().get(0));
    }

    @Test
    void writesAndReadsDocx() {
        for (Object[] item : new Object[][] {{numbered(), RED, "FF0000"}, {bullets(), BLUE, "0000FF"}}) {
            byte[] bytes = Packages.write((PortableDocument) item[0], DocumentFormat.DOCX);
            String numbering = Packages.readText(bytes, "word/numbering.xml");
            assertTrue(numbering.contains("w:val=\"" + item[2] + "\"") && numbering.contains("<w:b />"));
            NumberingLevel level = level(bytes, DocumentFormat.DOCX);
            assertTrue(item[1].equals(level.numberColor()) && level.numberBold());
        }
        assertTrue(PdfStreams.decompress(Packages.write(numbered(), DocumentFormat.PDF)).contains("1 0 0 rg"), "PDF: the number is drawn in the color of the list");
    }

    @Test
    void writesAndReadsOdt() throws IOException {
        for (Object[] item : new Object[][] {{numbered(), RED, "#FF0000", "number"}, {bullets(), BLUE, "#0000FF", "bullet"}}) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = DocumentWriter.write((PortableDocument) item[0], buffer, DocumentFormat.ODT);
            String content = Packages.readText(buffer.toByteArray(), "content.xml");
            assertTrue(content.contains("fo:color=\"" + item[2] + "\"") && content.contains("fo:font-weight=\"bold\""));
            assertTrue(result.warnings().stream().noneMatch(warning -> warning.message().contains((String) item[3])), result.warnings().toString());
        }
        NumberingLevel level = level(Packages.write(numbered(), DocumentFormat.ODT), DocumentFormat.ODT);
        assertTrue(RED.equals(level.numberColor()) && level.numberBold());
        PortableDocument roman = Lists.document(Lists.list(ListKind.NUMBER, List.of(new ListItem(new Paragraph(new TextRun("First"))), new ListItem(new Paragraph(new TextRun("Second")))),
                ListNumberFormat.LOWER_ROMAN, 5, null, false, 1));
        NumberingLevel romanLevel = level(Packages.write(roman, DocumentFormat.ODT), DocumentFormat.ODT);
        assertTrue(romanLevel.format() == ListNumberFormat.LOWER_ROMAN && romanLevel.start() == 5);
    }

    @Test
    void writesOneOdtStylePerDefinition() {
        NumberingDefinition definition = new NumberingDefinition("Shared", List.of(new NumberingLevel().withKind(ListKind.NUMBER).withNumberColor(RED).withNumberBold(true),
                new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.LOWER_LETTER).withStart(2)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(new ListBlock("Shared", List.of(new ListItem(new Paragraph(new TextRun("a"))))),
                new ListBlock("Shared", List.of(new ListItem(new Paragraph(new TextRun("b")))))))).withNumbering(List.of(definition));
        String content = Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml");
        List<String> names = Pattern.compile("text:list-style style:name=\"([^\"]+)\"").matcher(content).results().map(match -> match.group(1)).toList();
        assertEquals(List.of("Shared"), names);
        assertEquals(2, Pattern.compile("text:style-name=\"Shared\"").matcher(content).results().count());
        assertTrue(content.contains("style:num-format=\"a\"") && content.contains("text:start-value=\"2\"") && content.contains("fo:color=\"#FF0000\"")
                && content.contains("fo:font-weight=\"bold\""));
    }

    @Test
    void readsOdtLevels() {
        NumberingDefinition definition = new NumberingDefinition("Levels", List.of(new NumberingLevel().withKind(ListKind.NUMBER),
                new NumberingLevel().withKind(ListKind.BULLET).withNumberColor(BLUE)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new ListBlock("Levels", List.of(new ListItem(new Paragraph(new TextRun("a")))))))
                .withNumbering(List.of(definition));
        PortableDocument read = Packages.read(Packages.write(document, DocumentFormat.ODT), DocumentFormat.ODT);
        assertEquals(1, read.numbering().size(), read.numbering().toString());
        NumberingDefinition back = read.numbering().get(0);
        assertEquals("Levels", back.name());
        assertEquals(NumberingDefinition.MAX_LEVELS, back.levels().size());
        assertTrue(back.levels().get(0).kind() == ListKind.NUMBER && back.levels().get(1).kind() == ListKind.BULLET && BLUE.equals(back.levels().get(1).numberColor()));
    }

    @Test
    void readsNestedListWithoutStyle() {
        NumberingDefinition definition = new NumberingDefinition("Levels", List.of(new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.DECIMAL),
                new NumberingLevel().withKind(ListKind.NUMBER).withFormat(ListNumberFormat.LOWER_LETTER)));
        ListBlock nested = new ListBlock("Levels", List.of(new ListItem(new Paragraph(new TextRun("nested"))))).withNestingLevel(2);
        ListBlock outer = new ListBlock("Levels", List.of(new ListItem(List.<Block>of(new Paragraph(new TextRun("outer")), nested))));
        byte[] bytes = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(outer)).withNumbering(List.of(definition)), DocumentFormat.ODT);
        // Drop the style name of the nested list, the way LibreOffice writes it.
        String content = Packages.readText(bytes, "content.xml");
        int first = content.indexOf("<text:list text:style-name=");
        int start = content.indexOf("<text:list text:style-name=", first + 1);
        assertTrue(first >= 0 && start >= 0);
        content = content.substring(0, start) + "<text:list" + content.substring(content.indexOf('>', start));
        PortableDocument read = Packages.read(Packages.replacePart(bytes, "content.xml", content), DocumentFormat.ODT);
        assertEquals(1, read.numbering().size());
        assertEquals(ListNumberFormat.LOWER_LETTER, read.numbering().get(0).levels().get(1).format());
        ListBlock outerList = (ListBlock) read.sections().get(0).blocks().get(0);
        ListBlock nestedList = outerList.items().get(0).blocks().stream().filter(ListBlock.class::isInstance).map(ListBlock.class::cast).findFirst().orElseThrow();
        assertEquals(outerList.numberingName(), nestedList.numberingName(), "the nested list continues the definition of its parent");
    }
}
