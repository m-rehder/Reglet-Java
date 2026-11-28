package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.FieldEvaluator;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of TemplateFidelityChecks: details of filling DOCX and ODT templates. */
class TemplateFidelityTest {
    private static final String TEXT_NS = "xmlns:text=\"urn:oasis:names:tc:opendocument:xmlns:text:1.0\"";
    private static final String TABLE_NS = "xmlns:table=\"urn:oasis:names:tc:opendocument:xmlns:table:1.0\"";
    private static final List<Map<String, String>> NO_ROWS = List.of();

    private static String p(String text) {
        return "<w:p><w:r><w:t>" + text + "</w:t></w:r></w:p>";
    }

    private static String op(String text) {
        return "<text:p " + TEXT_NS + ">" + text + "</text:p>";
    }

    private static String cell(String content) {
        return "<w:tbl><w:tblGrid><w:gridCol w:w=\"2000\"/></w:tblGrid><w:tr><w:tc>" + content + "</w:tc></w:tr></w:tbl>";
    }

    private static String ocell(String content) {
        return "<table:table " + TABLE_NS + "><table:table-column/><table:table-row><table:table-cell>" + content + "</table:table-cell></table:table-row></table:table>";
    }

    private static String field(String instruction) {
        return "<w:r><w:fldChar w:fldCharType=\"begin\"/></w:r><w:r><w:instrText>" + instruction + "</w:instrText></w:r><w:r><w:fldChar w:fldCharType=\"separate\"/></w:r>"
                + "<w:r><w:t>r</w:t></w:r><w:r><w:fldChar w:fldCharType=\"end\"/></w:r>";
    }

    private static String part(DocumentFormat format) {
        return format == DocumentFormat.DOCX ? "word/document.xml" : "content.xml";
    }

    private static TableBlock smallTable(String text) {
        return new TableBlock(List.of(new TableRow(new TableCell(text))));
    }

    private static byte[] template(DocumentFormat format, String inner, String language) {
        byte[] bytes = Packages.write(new PortableDocument(new DocumentMetadata().withLanguage(language), new Section(new Paragraph(new TextRun("start")))), format);
        String xml = Packages.readText(bytes, part(format));
        int at = format == DocumentFormat.DOCX ? xml.lastIndexOf("<w:sectPr") : xml.indexOf("</office:text>");
        return Packages.replacePart(bytes, part(format), xml.substring(0, at) + inner + xml.substring(at));
    }

    private static byte[] template(DocumentFormat format, String inner) {
        return template(format, inner, null);
    }

    private static byte[] odtWithStyles(String inner, UnaryOperator<String> styles) {
        byte[] bytes = template(DocumentFormat.ODT, inner);
        return Packages.replacePart(bytes, "styles.xml", styles.apply(Packages.readText(bytes, "styles.xml")));
    }

    private record Output(byte[] bytes, WriteResult result) {}

    private static Output output(DocumentFormat format, DocumentTemplate template, String language) throws IOException {
        WriteOptions<?> options = format == DocumentFormat.DOCX ? new DocxWriteOptions().withTemplate(template) : new OdtWriteOptions().withTemplate(template);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(new PortableDocument(new DocumentMetadata().withLanguage(language), new Section(List.of())), buffer, format, options);
        return new Output(buffer.toByteArray(), result);
    }

    private static String write(DocumentFormat format, DocumentTemplate template) throws IOException {
        return Packages.readText(output(format, template, null).bytes(), part(format));
    }

    private static String visible(String xml) {
        return xml.replaceAll("<w:instrText[^>]*>[^<]*</w:instrText>", "").replaceAll("<[^>]+>", " ");
    }

    private static DocumentTemplate docx(String inner) {
        return DocumentTemplate.fromBytes(template(DocumentFormat.DOCX, inner));
    }

    private static DocumentTemplate odt(String inner) {
        return DocumentTemplate.fromBytes(template(DocumentFormat.ODT, inner));
    }

    @Test
    void keepsSpaceAndFormatsNumbers() throws IOException {
        assertTrue(write(DocumentFormat.DOCX, docx(p("Hello {{Name}}!")).bindText("Name", "Ada")).contains("xml:space=\"preserve\">Hello <"));
        String[][] cases = {{"12,50", "0.00", null, "12.50"}, {"1234.5", "#.##0,00", "de-DE", "1.234,50"}, {"1234.5", "#,##0.00", "en-US", "1,234.50"},
            {"1,234", "0.00", "en-US", "1234.00"}, {"1,234", "0.00", "de-DE", "1.23"}, {"1.234,5", "#,##0.00", null, "1,234.50"}, {"12", "0%", null, "12%"},
            {"1234", "'EUR' #,##0", null, "EUR 1,234"}, {"1,234", "0.00", null, null}, {"1,23,4", "0.00", null, null}};
        for (String[] item : cases) {
            String fieldXml = "<w:p>" + field(" MERGEFIELD A \\# &quot;" + item[1] + "&quot; ") + "</w:p>";
            String xml = Packages.readText(output(DocumentFormat.DOCX, DocumentTemplate.fromBytes(template(DocumentFormat.DOCX, fieldXml, item[2])).bindText("A", item[0]), item[2]).bytes(),
                    "word/document.xml");
            String text = visible(xml);
            assertTrue(item[3] == null ? xml.contains("MERGEFIELD") : text.contains(" " + item[3] + " ") || text.contains(">" + item[3]),
                    item[0] + " with '" + item[1] + "' (" + item[2] + ") gave '" + text.strip() + "'");
        }
        String fieldXml = "<w:p>" + field(" MERGEFIELD A \\# &quot;0.00&quot; ") + "</w:p>";
        assertTrue(visible(write(DocumentFormat.DOCX, DocumentTemplate.fromBytes(template(DocumentFormat.DOCX, fieldXml, "de-DE")).bindText("A", "1,234"))).contains("1.23"),
                "the language of the template decides");
        FieldContext context = FieldContext.create(null, null, Map.of("A", "hans MEIER"), null);
        assertEquals("Hans MEIER", FieldEvaluator.evaluate("MERGEFIELD A \\* Caps", context));
        assertEquals("Hans MEIER", FieldEvaluator.evaluate("MERGEFIELD A \\* FirstCap", context));
    }

    @Test
    void removesConditionsTablesAndKeepsCells() throws IOException {
        String docxCondition = write(DocumentFormat.DOCX, docx(cell(p("{{If:no}}") + p("SECRET") + p("{{EndIf}}"))).condition("no", false));
        assertTrue(!docxCondition.contains("SECRET") && Pattern.compile("<w:p\\s*/>\\s*</w:tc>|</w:p>\\s*</w:tc>").matcher(docxCondition).find());
        assertFalse(write(DocumentFormat.ODT, odt(ocell(op("{{If:no}}") + op("SECRET") + op("{{EndIf}}"))).condition("no", false)).contains("SECRET"));
        assertFalse(write(DocumentFormat.DOCX, docx(cell(p("{{T}}x"))).repeatRows("T", NO_ROWS)).contains("<w:tbl"), "a table without rows is removed");
        assertFalse(write(DocumentFormat.ODT, odt(ocell(op("{{T}}x"))).repeatRows("T", NO_ROWS)).contains("<table:table "));
        String emptied = write(DocumentFormat.DOCX, docx(cell(p("{{Repeat:R}}") + p("x") + p("{{EndRepeat}}"))).repeatRegion("R", NO_ROWS));
        assertFalse(Pattern.compile("<w:tc\\s*/>|<w:tc>\\s*</w:tc>").matcher(emptied).find(), "an emptied cell keeps a paragraph");
    }

    @Test
    void writesLineBreaksAndTabs() throws IOException {
        List<Map<String, String>> rows = List.of(Map.of("F", "one\ntwo\tthree"));
        String plain = Packages.readText(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("one\r\ntwo\tthree")))), DocumentFormat.DOCX),
                "word/document.xml");
        assertTrue(Pattern.compile("<w:br\\s*/>").matcher(plain).results().count() == 1 && plain.contains("<w:tab"));
        String region = write(DocumentFormat.DOCX, docx(p("{{Repeat:R}}") + p("{{F}}") + p("{{EndRepeat}}")).repeatRegion("R", rows));
        assertTrue(region.contains("<w:br") && !region.contains("one\n"));
        String odtRegion = write(DocumentFormat.ODT, odt(op("{{Repeat:R}}") + op("{{F}}") + op("{{EndRepeat}}")).repeatRegion("R", rows));
        assertTrue(odtRegion.contains("text:line-break") && odtRegion.contains("text:tab"));
    }

    @Test
    void handlesNativeRegionsAndSectionBreaks() throws IOException {
        List<Map<String, String>> rows = List.of(Map.of("F", "v1"), Map.of("F", "v2"));
        String paragraph = "<w:p>" + field(" MERGEFIELD TableStart:R ") + "<w:r><w:t>{{F}}</w:t></w:r>" + field(" MERGEFIELD TableEnd:R ") + "</w:p>";
        String text = visible(write(DocumentFormat.DOCX, docx(cell(paragraph)).repeatRegion("R", rows)));
        assertTrue(text.contains("v1") && text.contains("v2") && !text.contains("Repeat"), text.strip());
        String unbalanced = "<w:p><w:fldSimple w:instr=\" MERGEFIELD TableStart:R \"><w:r><w:t>r</w:t></w:r></w:fldSimple></w:p>";
        Output kept = output(DocumentFormat.DOCX, docx(cell(unbalanced)).repeatRegion("R", List.of(Map.of("F", "v1"))), null);
        String xml = Packages.readText(kept.bytes(), "word/document.xml");
        assertTrue(xml.contains("TableStart") && !xml.contains("{{Repeat"), "an unbalanced marker stays a field");
        assertTrue(kept.result().warnings().stream().anyMatch(warning -> warning.message().contains("no matching")));
        String inner = p("{{If:no}}") + "<w:p><w:pPr><w:sectPr><w:pgSz w:w=\"5000\" w:h=\"5000\"/></w:sectPr></w:pPr></w:p>" + p("{{EndIf}}");
        Output section = output(DocumentFormat.DOCX, docx(inner).condition("no", false), null);
        assertEquals(2, Pattern.compile("<w:sectPr").matcher(Packages.readText(section.bytes(), "word/document.xml")).results().count(), "the section break stays");
        assertTrue(section.result().warnings().stream().anyMatch(warning -> warning.message().contains("section break")));
    }

    @Test
    void readsTemplatePageWidth() throws IOException {
        for (String value : List.of("5", "x", "1e400cm", "NaNcm")) {
            write(DocumentFormat.ODT, DocumentTemplate.fromBytes(odtWithStyles(op("{{T}}"), xml -> xml.replaceAll("fo:page-width=\"[^\"]*\"", "fo:page-width=\"" + value + "\"")))
                    .bind("T", smallTable("x")));
        }
        byte[] narrow = odtWithStyles(op("{{T}}"), xml -> {
            Matcher layout = Pattern.compile("<style:page-layout style:name=\"pm1\".*?</style:page-layout>", Pattern.DOTALL).matcher(xml);
            assertTrue(layout.find());
            String found = layout.group();
            return xml.replace(found, found.replace("pm1", "narrow").replaceAll("fo:page-width=\"[^\"]*\"", "fo:page-width=\"5cm\"") + found);
        });
        Matcher width = Pattern.compile("column-width=\"([\\d.]+)cm\"").matcher(write(DocumentFormat.ODT, DocumentTemplate.fromBytes(narrow).bind("T", smallTable("x"))));
        assertTrue(width.find() && Double.parseDouble(width.group(1)) > 10, "the table has the width of the page style");
    }

    @Test
    void keepsOdtIdsAndStructure() throws IOException {
        String note = "<text:note " + TEXT_NS + " text:id=\"ftn1\" text:note-class=\"footnote\"><text:note-citation>1</text:note-citation><text:note-body><text:p>n</text:p></text:note-body></text:note>";
        String xml = write(DocumentFormat.ODT, odt(op("a") + "<text:p " + TEXT_NS + ">x" + note + "</text:p>" + op("{{B}}"))
                .bind("B", new Paragraph(List.of(new TextRun("y"), new Footnote(List.of(new Paragraph(new TextRun("new"))))))));
        List<String> ids = Pattern.compile("text:note [^>]*text:id=\"([^\"]*)\"").matcher(xml).results().map(match -> match.group(1)).toList();
        assertEquals(2, ids.size());
        assertNotEquals(ids.get(0), ids.get(1), "every note has its own id");
        String list = write(DocumentFormat.ODT, odt("<text:list " + TEXT_NS + "><text:list-item><text:p>before</text:p></text:list-item><text:list-item><text:p>{{T}}</text:p></text:list-item>"
                + "<text:list-item><text:p>after</text:p></text:list-item></text:list>").bind("T", smallTable("INSIDE")));
        assertFalse(Pattern.compile("<text:list-item[^>]*>\\s*<table:table").matcher(list).find(), "a list item holds no table");
        assertTrue(list.indexOf("before") < list.indexOf("INSIDE") && list.indexOf("INSIDE") < list.indexOf("after"));
        PortableDocument model = new PortableDocument(new DocumentMetadata(), new Section(new ListBlock("Num", List.of(new ListItem(List.<Block>of(new Paragraph(new TextRun("a")),
                smallTable("MODEL"))), new ListItem(new Paragraph(new TextRun("b")))))))
                .withNumbering(List.of(new NumberingDefinition("Num", List.of(new NumberingLevel().withKind(ListKind.NUMBER)))));
        String written = Packages.readText(Packages.write(model, DocumentFormat.ODT), "content.xml");
        assertTrue(written.contains("MODEL") && !Pattern.compile("</text:p><table:table").matcher(written).find(), "the writer does not nest a table in a list item either");
        String bookmarks = write(DocumentFormat.ODT, odt("<text:p " + TEXT_NS + "><text:bookmark text:name=\"b\"/>x</text:p>" + op("{{B}}"))
                .bind("B", new Paragraph(List.of(new Bookmark("b"), new TextRun("y")))));
        assertEquals(1, Pattern.compile("text:bookmark[^>]*text:name=\"b\"").matcher(bookmarks).results().count(), "a name exists once");
    }

    @Test
    void removesTemplateSignature() throws IOException {
        byte[] odtTemplate = Packages.addPart(Packages.addPart(template(DocumentFormat.ODT, op("{{T}}")), "META-INF/documentsignatures.xml", "<x/>"), "Thumbnails/thumbnail.png", "x");
        Output odt = output(DocumentFormat.ODT, DocumentTemplate.fromBytes(odtTemplate).bindText("T", "v"), null);
        assertTrue(!Packages.hasPart(odt.bytes(), "META-INF/documentsignatures.xml") && !Packages.hasPart(odt.bytes(), "Thumbnails/thumbnail.png"));
        assertTrue(odt.result().warnings().stream().anyMatch(warning -> warning.message().contains("signature")));
        byte[] docxTemplate = Packages.addPart(template(DocumentFormat.DOCX, p("{{T}}")), "_xmlsignatures/sig1.xml", "<x/>");
        assertFalse(Packages.hasPart(output(DocumentFormat.DOCX, DocumentTemplate.fromBytes(docxTemplate).bindText("T", "v"), null).bytes(), "_xmlsignatures/sig1.xml"));
        PortableDocument read = Packages.read(docxTemplate, DocumentFormat.DOCX);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(read.withSections(List.of(read.sections().get(0).withBlocks(List.<Block>of(new Paragraph(new TextRun("changed")))))), buffer,
                DocumentFormat.DOCX);
        assertTrue(!Packages.hasPart(buffer.toByteArray(), "_xmlsignatures/sig1.xml") && result.warnings().stream().anyMatch(warning -> warning.message().contains("signature")));
    }
}
