package com.maganati.reglet.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** Port of MergeDataSourceChecks (and ReviewFindingChecks.JsonRejectsInvalidLiteral). */
class MergeDataSourceTest {
    private static final String WORKBOOK = "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Sheet1\" r:id=\"rId1\"/></sheets></workbook>";
    private static final String RELS = "<Relationships><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>";

    @Test
    void readsCsv() throws IOException {
        List<Map<String, String>> rows = MergeDataSource.fromCsv(new StringReader("Name,City\nAda,London\nGrace,New York\n"));
        assertEquals(2, rows.size());
        assertEquals("Ada", rows.get(0).get("Name"));
        assertEquals("New York", rows.get(1).get("City"));
        assertEquals("Ada", rows.get(0).get("NAME"), "names are compared without case");
        assertFalse(rows.get(0).containsKey("Missing"));
    }

    @Test
    void readsCsvWithQuotedFields() throws IOException {
        List<Map<String, String>> rows = MergeDataSource.fromCsv(new StringReader("Name,Note\n\"Ada, Countess\",\"line 1\nline 2\"\n"));
        assertEquals(1, rows.size());
        assertEquals("Ada, Countess", rows.get(0).get("Name"));
        assertEquals("line 1\nline 2", rows.get(0).get("Note"));
    }

    @Test
    void readsCsvWithEscapedQuotes() throws IOException {
        List<Map<String, String>> rows = MergeDataSource.fromCsv(new StringReader("A,B\n\"a\"\",b\",\"x\"\"\"\n"));
        assertEquals("a\",b", rows.get(0).get("A"));
        assertEquals("x\"", rows.get(0).get("B"));
    }

    @Test
    void readsXml() throws IOException {
        List<Map<String, String>> rows = MergeDataSource.fromXml(new StringReader(
                "<customers><customer id=\"1\"><name>Ada</name><city>London</city></customer>"
                        + "<customer id=\"2\"><name>Grace</name><city>New York</city></customer></customers>"));
        assertEquals(2, rows.size());
        assertEquals("Ada", rows.get(0).get("name"));
        assertEquals("2", rows.get(1).get("id"));
    }

    @Test
    void readsJson() throws IOException {
        List<Map<String, String>> rows = MergeDataSource.fromJson(new StringReader("[{\"Name\":\"Ada\",\"Age\":36,\"Active\":true,\"Note\":null}]"));
        assertEquals(1, rows.size());
        assertEquals("Ada", rows.get(0).get("Name"));
        assertEquals("36", rows.get(0).get("Age"));
        assertEquals("true", rows.get(0).get("Active"));
        assertTrue(rows.get(0).containsKey("Note"));
        assertNull(rows.get(0).get("Note"));
    }

    @Test
    void readsExcel() throws IOException {
        byte[] xlsx = zip("xl/workbook.xml", WORKBOOK, "xl/_rels/workbook.xml.rels", RELS,
                "xl/sharedStrings.xml", "<sst><si><t>Name</t></si><si><t>City</t></si><si><t>Ada</t></si><si><t>London</t></si></sst>",
                "xl/worksheets/sheet1.xml", "<worksheet><sheetData>"
                        + "<row r=\"1\"><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c></row>"
                        + "<row r=\"2\"><c r=\"A2\" t=\"s\"><v>2</v></c><c r=\"B2\" t=\"s\"><v>3</v></c></row>"
                        + "</sheetData></worksheet>");
        List<Map<String, String>> rows = MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx));
        assertEquals(1, rows.size());
        assertEquals("Ada", rows.get(0).get("Name"));
        assertEquals("London", rows.get(0).get("City"));
    }

    @Test
    void rejectsInvalidInput() throws IOException {
        assertThrows(NullPointerException.class, () -> MergeDataSource.fromCsv(null));
        assertThrows(NullPointerException.class, () -> MergeDataSource.fromXml(null));
        assertThrows(NullPointerException.class, () -> MergeDataSource.fromJson(null));
        for (String invalid : new String[] {"[{}] x", "[{\"a\":-Infinity}]", "[{\"a\":007}]", "[{\"a\":1.}]", "[{\"a\":\"\\u 41 \"}]", "[{\"a\":1} ]", "[{\"a\": tru}]"}) {
            assertThrows(IOException.class, () -> MergeDataSource.fromJson(new StringReader(invalid)), invalid);
        }
        assertEquals("-1.5e3", MergeDataSource.fromJson(new StringReader(" [{\"a\":-1.5e3}]\n")).get(0).get("a"));
        assertThrows(NullPointerException.class, () -> MergeDataSource.fromExcel(null));
        assertThrows(IOException.class, () -> MergeDataSource.fromJson(new StringReader("[1,2]")));
        assertThrows(IOException.class, () -> MergeDataSource.fromCsv(new StringReader("A,B\n1,2,3\n")));
        assertThrows(IOException.class, () -> MergeDataSource.fromXml(new StringReader("<!DOCTYPE r [<!ENTITY e \"x\">]><r><row>&e;</row></r>")));
        // A huge column reference would otherwise allocate hundreds of millions of empty cells.
        byte[] huge = zip("xl/workbook.xml", WORKBOOK, "xl/_rels/workbook.xml.rels", RELS,
                "xl/worksheets/sheet1.xml", "<worksheet><sheetData><row><c r=\"ZZZZZZ1\" t=\"inlineStr\"><is><t>x</t></is></c></row></sheetData></worksheet>");
        assertThrows(IOException.class, () -> MergeDataSource.fromExcel(new ByteArrayInputStream(huge)));
    }

    @Test
    void readsFirstExcelSheetInWorkbookOrder() throws IOException {
        byte[] xlsx = zip(
                "xl/workbook.xml", "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"First\" r:id=\"rId2\"/><sheet name=\"Second\" r:id=\"rId1\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet2.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml", "<worksheet><row><c t=\"inlineStr\"><is><t>Wrong</t></is></c></row></worksheet>",
                "xl/worksheets/sheet2.xml", "<worksheet><row><c t=\"inlineStr\"><is><t>Name</t></is></c></row><row><c t=\"inlineStr\"><is><t>Ada</t></is></c></row></worksheet>");
        List<Map<String, String>> rows = MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx));
        assertEquals(1, rows.size());
        assertEquals("Ada", rows.get(0).get("Name"));
    }

    @Test
    void readsExcelNamedRange() throws IOException {
        byte[] xlsx = zip(
                "xl/workbook.xml", "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"
                        + "<sheet name=\"Other\" r:id=\"rId1\"/><sheet name=\"Sales '26\" r:id=\"rId2\"/></sheets><definedNames>"
                        + "<definedName name=\"Customers\">'Sales ''26'!$B$3:$D$5</definedName>"
                        + "<definedName name=\"Bad\">[external.xlsx]Sheet1!$A$1:$A$2</definedName></definedNames></workbook>",
                "xl/_rels/workbook.xml.rels", "<Relationships>"
                        + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sales.xml\"/>"
                        + "</Relationships>",
                "xl/worksheets/sales.xml", "<worksheet><sheetData>"
                        + "<row r=\"2\"><c r=\"B2\" t=\"inlineStr\"><is><t>outside</t></is></c></row>"
                        + "<row r=\"3\"><c r=\"B3\" t=\"inlineStr\"><is><t>Name</t></is></c><c r=\"D3\" t=\"inlineStr\"><is><t>City</t></is></c></row>"
                        + "<row r=\"4\"><c r=\"B4\" t=\"inlineStr\"><is><t>Ada</t></is></c><c r=\"D4\" t=\"inlineStr\"><is><t>London</t></is></c></row>"
                        + "<row r=\"5\"><c r=\"B5\" t=\"inlineStr\"><is><t>Grace</t></is></c></row>"
                        + "<row r=\"6\"><c r=\"B6\" t=\"inlineStr\"><is><t>outside</t></is></c></row>"
                        + "</sheetData></worksheet>");
        List<Map<String, String>> rows = MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx), "customers");
        assertEquals(2, rows.size());
        assertEquals("Ada", rows.get(0).get("Name"));
        assertEquals("London", rows.get(0).get("City"));
        assertEquals("Grace", rows.get(1).get("Name"));
        assertNull(rows.get(1).get("City"));

        PortableDocument source = PortableDocument.create().paragraph("{{Repeat:Customers}}").paragraph("{{Name}} - {{City}}").paragraph("{{EndRepeat}}").build();
        ByteArrayOutputStream templateBytes = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(source, templateBytes);
        DocumentTemplate template = DocumentTemplate.fromBytes(templateBytes.toByteArray()).repeatRegion("Customers", rows);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new DocxDocumentWriter().write(PortableDocument.create().build(), output, DocxWriteOptions.DEFAULT.withTemplate(template));
        PortableDocument rendered = DocumentReader.read(new ByteArrayInputStream(output.toByteArray()), DocumentFormat.DOCX).document();
        String text = rendered.sections().stream().flatMap(section -> section.blocks().stream())
                .filter(Paragraph.class::isInstance).map(Paragraph.class::cast).flatMap(paragraph -> paragraph.inlines().stream())
                .filter(TextRun.class::isInstance).map(run -> ((TextRun) run).text()).collect(Collectors.joining(" "));
        assertTrue(text.contains("Ada") && text.contains("London") && text.contains("Grace"), text);
        assertThrows(IOException.class, () -> MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx), "missing"));
        assertThrows(IOException.class, () -> MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx), "Bad"));
    }

    @Test
    void wideExcelRowsStayCheap() throws IOException {
        // Each row was padded up to its highest column: one cell in XFD made every row 16,384 cells wide.
        StringBuilder sheet = new StringBuilder("<worksheet><sheetData><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>Name</t></is></c></row>");
        for (int row = 2; row <= 30_000; row++) {
            sheet.append("<row r=\"").append(row).append("\"><c r=\"A").append(row).append("\" t=\"inlineStr\"><is><t>x</t></is></c><c r=\"XFD").append(row).append("\"/></row>");
        }
        byte[] xlsx = zip(
                "xl/workbook.xml", "<workbook xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"Sheet1\" r:id=\"rId1\"/></sheets>"
                        + "<definedNames><definedName name=\"All\">Sheet1!$A$1:$XFD$30000</definedName></definedNames></workbook>",
                "xl/_rels/workbook.xml.rels", RELS, "xl/worksheets/sheet1.xml", sheet.append("</sheetData></worksheet>").toString());
        long start = System.nanoTime();
        List<Map<String, String>> rows = MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx));
        List<Map<String, String>> named = MergeDataSource.fromExcel(new ByteArrayInputStream(xlsx), "All");
        assertEquals(29_999, rows.size());
        assertEquals(29_999, named.size());
        assertEquals("x", rows.get(0).get("Name"));
        assertEquals("x", named.get(named.size() - 1).get("Name"));
        assertTrue(System.nanoTime() - start < 2_000_000_000L, "wide rows cost the fields, not the sheet width");
    }

    static byte[] zip(String... namesAndContents) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            for (int index = 0; index < namesAndContents.length; index += 2) {
                zip.putNextEntry(new ZipEntry(namesAndContents[index]));
                zip.write(namesAndContents[index + 1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }

    @Test
    void findsRowsInADefaultNamespace() throws java.io.IOException {
        var rows = MergeDataSource.fromXml(new java.io.StringReader("<data xmlns=\"urn:x\"><group><row><Name>Ann</Name></row></group></data>"), "row");
        assertEquals(1, rows.size());
        assertEquals("Ann", rows.get(0).get("Name"));
    }
}
