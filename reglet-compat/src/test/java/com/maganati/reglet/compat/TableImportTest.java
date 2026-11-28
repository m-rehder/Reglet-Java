package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.TableStyleArea;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Port of TableImportChecks: table, row and cell properties read back from DOCX and ODT, with ODF style inheritance. */
class TableImportTest {
    private static final String TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    private static final String STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";
    private static final String OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    private static final String FO = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0";

    private static XName t(String name) {
        return XName.of(TABLE, name);
    }

    private static XName s(String name) {
        return XName.of(STYLE, name);
    }

    private static PortableDocument doc(Block block) {
        return new PortableDocument(new DocumentMetadata(), new Section(block));
    }

    private static TableBlock tableOf(PortableDocument document) {
        return (TableBlock) document.sections().get(0).blocks().get(0);
    }

    private static TableBlock roundTrip(TableBlock table, DocumentFormat format) {
        return tableOf(Packages.read(Packages.write(doc(table), format), format));
    }

    private static TableBlock read(byte[] bytes) {
        return tableOf(Packages.read(bytes, DocumentFormat.ODT));
    }

    private static ReadResult readResult(byte[] bytes) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), DocumentFormat.ODT);
    }

    private static XElement styleNamed(XDocument xml, String name) {
        return xml.root().descendants(s("style")).stream().filter(node -> name.equals(node.attributeValue(s("name")))).findFirst().orElseThrow();
    }

    private static void addStyle(XDocument styles, XElement style) {
        styles.root().element(XName.of(OFFICE, "styles")).add(style);
    }

    private static TableRow row(TableCell... cells) {
        return new TableRow(cells);
    }

    @Test
    void readsDocxTables() {
        TableBlock properties = roundTrip(new TableBlock(List.of(row(new TableCell("A"), new TableCell("B"))))
                .withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), Color.fromHex("#0000FF"))).withCellPadding(Length.fromPoints(4)).withWidthPercent(80.0)
                .withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(120))), DocumentFormat.DOCX);
        ParagraphBorder border = properties.border();
        assertTrue(border.style() == BorderStyle.SINGLE && border.width().points() == 1 && border.color().equals(Color.fromHex("#0000FF")));
        assertTrue(properties.cellPadding().points() == 4 && properties.widthPercent() == 80);
        assertTrue(properties.columnWidths().size() == 2 && properties.columnWidths().get(0).points() == 100 && properties.columnWidths().get(1).points() == 120);
        TableBlock styled = roundTrip(new TableBlock(List.of(row(new TableCell("A"), new TableCell("B")).withHeader(true), row(new TableCell("1"), new TableCell("2"))))
                .withStyle(new TableStyle("Grid").withHeaderBackground(Color.fromHex("#D9E1F2")).withBandBackground(Color.fromHex("#F2F2F2"))
                        .withHeaderRow(new TableStyleArea().withBold(true)).withBandRow(new TableStyleArea().withTextColor(Color.fromHex("#808080")))), DocumentFormat.DOCX);
        TableStyle style = styled.style();
        assertTrue(style.name().equals("Grid") && Color.fromHex("#D9E1F2").equals(style.headerBackground()) && Color.fromHex("#F2F2F2").equals(style.bandBackground()));
        assertTrue(style.headerRow().bold() && Color.fromHex("#808080").equals(style.bandRow().textColor()));
        TableCell cell = roundTrip(new TableBlock(List.of(row(new TableCell("A").withBackground(Color.fromHex("#FF0000")).withVerticalAlignment(TableCellVerticalAlignment.CENTER)
                .withBorders(ParagraphBorders.all(new ParagraphBorder(BorderStyle.DOUBLE)))))), DocumentFormat.DOCX).rows().get(0).cells().get(0);
        assertTrue(Color.fromHex("#FF0000").equals(cell.background()) && cell.verticalAlignment() == TableCellVerticalAlignment.CENTER && cell.borders().top().style() == BorderStyle.DOUBLE);
        TableBlock spans = roundTrip(new TableBlock(List.of(row(new TableCell("A"), new TableCell("B")), row(new TableCell("1").withRowSpan(2), new TableCell("2")),
                row(new TableCell("3")))), DocumentFormat.DOCX);
        assertTrue(spans.rows().size() == 3 && spans.rows().get(1).cells().get(0).rowSpan() == 2 && spans.rows().get(1).cells().size() == 2 && spans.rows().get(2).cells().size() == 1);
    }

    @Test
    void readsOdtTableProperties() {
        TableBlock table = new TableBlock(List.of(row(new TableCell("A").withBackground(Color.fromHex("#FF0000")).withVerticalAlignment(TableCellVerticalAlignment.CENTER)
                .withBorders(new ParagraphBorders().withTop(new ParagraphBorder(BorderStyle.DASHED, Length.fromPoints(1), Color.fromHex("#123456")))), new TableCell("B"))))
                .withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(120))).withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.5), Color.fromHex("#000000")))
                .withCellPadding(Length.fromPoints(5));
        TableBlock read = roundTrip(table, DocumentFormat.ODT);
        TableCell cell = read.rows().get(0).cells().get(0);
        assertTrue(Color.fromHex("#FF0000").equals(cell.background()) && cell.verticalAlignment() == TableCellVerticalAlignment.CENTER);
        ParagraphBorder top = cell.borders().top();
        assertTrue(top.style() == BorderStyle.DASHED && "#123456".equals(top.color().toString()) && Math.abs(top.width().points() - 1) < 0.02);
        assertTrue(Math.abs(read.columnWidths().get(0).points() - 100) < 0.2 && Math.abs(read.columnWidths().get(1).points() - 120) < 0.2);
        assertTrue(read.border().style() == BorderStyle.SINGLE && Math.abs(read.border().width().points() - 0.5) < 0.02 && Math.abs(read.cellPadding().points() - 5) < 0.1);
        TableBlock converted = roundTrip(read, DocumentFormat.DOCX);
        assertTrue(Math.abs(converted.cellPadding().points() - 5) < 0.1 && converted.border().style() == BorderStyle.SINGLE);
    }

    @Test
    void readsRepeatedOdtTableParts() {
        byte[] bytes = Packages.write(doc(new TableBlock(List.of(row(new TableCell("A")))).withColumnWidths(List.of(Length.fromPoints(100)))), DocumentFormat.ODT);
        XDocument xml = XDocument.parse(Packages.readText(bytes, "content.xml"));
        XElement row = xml.root().descendants(t("table-row")).get(0);
        XElement cell = row.element(t("table-cell"));
        row.setAttributeValue(t("number-rows-repeated"), "2");
        cell.setAttributeValue(t("number-columns-repeated"), "3");
        xml.root().descendants(t("table-column")).get(0).setAttributeValue(t("number-columns-repeated"), "3");
        Supplier<byte[]> edited = () -> Packages.replacePart(bytes, "content.xml", xml.toString());
        TableBlock read = read(edited.get());
        assertTrue(read.rows().size() == 2 && read.rows().stream().allMatch(item -> item.cells().size() == 3));
        assertTrue(read.columnWidths().size() == 3 && read.rows().get(1).cells().stream().allMatch(item -> ((TextRun) ((Paragraph) item.blocks().get(0)).inlines().get(0)).text().equals("A")));
        TableBlock reread = roundTrip(read, DocumentFormat.ODT);
        assertTrue(reread.rows().size() == 2 && reread.rows().stream().allMatch(item -> item.cells().size() == 3));
        row.setAttributeValue(t("number-rows-repeated"), "1001");
        cell.setAttributeValue(t("number-columns-repeated"), "1000");
        assertThrows(DocumentValidationException.class, () -> Packages.read(edited.get(), DocumentFormat.ODT), "nested repetition beyond the cell limit");
    }

    @Test
    void readsOdtRowHeights() {
        byte[] bytes = Packages.write(doc(new TableBlock(List.of(new TableRow(new TableCell("fixed")).withHeight(Length.fromPoints(20)).withHeightRule(TableRowHeightRule.EXACTLY),
                new TableRow(new TableCell("minimum")).withHeight(Length.fromPoints(30)).withHeightRule(TableRowHeightRule.AT_LEAST)))), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(bytes, "content.xml"));
        List<XElement> rows = content.root().descendants(t("table-row"));
        XElement minStyle = styleNamed(content, rows.get(1).attributeValue(t("style-name")));
        XElement properties = minStyle.element(s("table-row-properties"));
        assertEquals("31pt", properties.attributeValue(s("min-row-height")), "30 pt plus the 0.5 pt grid above and below");
        TableBlock read = read(bytes);
        assertTrue(read.rows().get(0).height().points() == 20 && read.rows().get(0).heightRule() == TableRowHeightRule.EXACTLY
                && read.rows().get(1).height().points() == 30 && read.rows().get(1).heightRule() == TableRowHeightRule.AT_LEAST);
        properties.setAttributeValue(s("min-row-height"), null);
        properties.setAttributeValue(s("row-height"), "30pt");
        byte[] legacy = Packages.replacePart(bytes, "content.xml", content.toString());
        assertEquals(TableRowHeightRule.AT_LEAST, read(legacy).rows().get(1).heightRule(), "a legacy optimal row-height stays a minimum");
        minStyle.setAttributeValue(s("parent-style-name"), "ParentRow");
        properties.remove();
        XDocument styles = XDocument.parse(Packages.readText(legacy, "styles.xml"));
        addStyle(styles, new XElement(s("style"), new XAttribute(s("name"), "ParentRow"), new XAttribute(s("family"), "table-row"),
                new XElement(s("table-row-properties"), new XAttribute(s("min-row-height"), "25pt"))));
        byte[] inherited = Packages.replacePart(Packages.replacePart(legacy, "content.xml", content.toString()), "styles.xml", styles.toString());
        read = read(inherited);
        assertTrue(read.rows().get(1).height().points() == 24 && read.rows().get(1).heightRule() == TableRowHeightRule.AT_LEAST, "a minimum height inherited from a named style");
        TableBlock docx = roundTrip(read, DocumentFormat.DOCX);
        assertTrue(docx.rows().get(0).heightRule() == TableRowHeightRule.EXACTLY && docx.rows().get(1).heightRule() == TableRowHeightRule.AT_LEAST && docx.rows().get(1).height().points() == 24);
        minStyle.add(new XElement(s("table-row-properties"), new XAttribute(s("row-height"), "40pt"), new XAttribute(s("use-optimal-row-height"), "false")));
        read = read(Packages.replacePart(inherited, "content.xml", content.toString()));
        assertTrue(read.rows().get(1).height().points() == 40 && read.rows().get(1).heightRule() == TableRowHeightRule.EXACTLY, "a child fixed height overrides the parent");
    }

    @Test
    void readsOdtTableWidth() throws IOException {
        TableBlock original = new TableBlock(List.of(row(new TableCell("A"), new TableCell("B")))).withWidthPercent(80.0);
        byte[] bytes = Packages.write(doc(original), DocumentFormat.ODT);
        TableBlock read = read(bytes);
        assertEquals(80.0, read.widthPercent());
        for (DocumentFormat format : List.of(DocumentFormat.ODT, DocumentFormat.DOCX)) {
            assertEquals(80.0, roundTrip(read, format).widthPercent(), format.toString());
        }
        PortableDocument withHeader = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("body"))).withHeader(new HeaderFooter(List.<Block>of(original))));
        HeaderFooter band = Packages.read(Packages.write(withHeader, DocumentFormat.ODT), DocumentFormat.ODT).sections().get(0).header();
        assertEquals(80.0, ((TableBlock) band.blocks().get(0)).widthPercent(), "a header table width is read from styles.xml");
        XDocument content = XDocument.parse(Packages.readText(bytes, "content.xml"));
        XElement child = styleNamed(content, content.root().descendants(t("table")).get(0).attributeValue(t("style-name")));
        child.setAttributeValue(s("parent-style-name"), "TableParent");
        child.element(s("table-properties")).setAttributeValue(s("rel-width"), null);
        XDocument styles = XDocument.parse(Packages.readText(bytes, "styles.xml"));
        addStyle(styles, new XElement(s("style"), new XAttribute(s("name"), "TableParent"), new XAttribute(s("family"), "table"),
                new XElement(s("table-properties"), new XAttribute(s("rel-width"), "62.5%"))));
        byte[] inherited = Packages.replacePart(Packages.replacePart(bytes, "content.xml", content.toString()), "styles.xml", styles.toString());
        assertEquals(62.5, read(inherited).widthPercent(), "a relative width inherited from a named style");
        child.element(s("table-properties")).setAttributeValue(s("rel-width"), "700%");
        ReadResult unsupported = readResult(Packages.replacePart(inherited, "content.xml", content.toString()));
        assertNull(tableOf(unsupported.document()).widthPercent());
        assertTrue(unsupported.warnings().stream().anyMatch(warning -> warning.message().contains("table width")), "reported, not clamped");
    }

    @Test
    void readsInheritedOdtColumnWidths() throws IOException {
        byte[] bytes = Packages.write(doc(new TableBlock(List.of(row(new TableCell("A"), new TableCell("B")))).withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(120)))),
                DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(bytes, "content.xml"));
        List<XElement> columns = content.root().descendants(t("table-column"));
        XElement child = styleNamed(content, columns.get(0).attributeValue(t("style-name")));
        child.setAttributeValue(s("parent-style-name"), "ColumnParent");
        child.element(s("table-column-properties")).setAttributeValue(s("column-width"), null);
        XDocument styles = XDocument.parse(Packages.readText(bytes, "styles.xml"));
        addStyle(styles, new XElement(s("style"), new XAttribute(s("name"), "ColumnParent"), new XAttribute(s("family"), "table-column"),
                new XElement(s("table-column-properties"), new XAttribute(s("column-width"), "75pt"))));
        byte[] inherited = Packages.replacePart(Packages.replacePart(bytes, "content.xml", content.toString()), "styles.xml", styles.toString());
        List<Length> widths = read(inherited).columnWidths();
        assertTrue(widths.size() == 2 && Math.abs(widths.get(0).points() - 75) < 0.1 && Math.abs(widths.get(1).points() - 120) < 0.2);
        assertTrue(Math.abs(roundTrip(read(inherited), DocumentFormat.DOCX).columnWidths().get(0).points() - 75) < 0.1);
        columns.get(0).setAttributeValue(t("style-name"), "MissingColumn");
        ReadResult incomplete = readResult(Packages.replacePart(inherited, "content.xml", content.toString()));
        assertNull(tableOf(incomplete.document()).columnWidths());
        assertTrue(incomplete.warnings().stream().anyMatch(warning -> warning.message().contains("column widths")), "a missing first width is reported");
    }

    @Test
    void readsRelativeOdtColumnWidths() throws IOException {
        byte[] bytes = Packages.write(doc(new TableBlock(List.of(row(new TableCell("A"), new TableCell("B")))).withColumnWidths(List.of(Length.fromPoints(100), Length.fromPoints(120)))
                .withWidthPercent(80.0)), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(bytes, "content.xml"));
        XElement tableProperties = styleNamed(content, content.root().descendants(t("table")).get(0).attributeValue(t("style-name"))).element(s("table-properties"));
        tableProperties.setAttributeValue(s("rel-width"), null);
        tableProperties.setAttributeValue(s("width"), "300pt");
        List<XElement> columnProperties = content.root().descendants(t("table-column")).stream()
                .map(column -> styleNamed(content, column.attributeValue(t("style-name"))).element(s("table-column-properties"))).toList();
        for (int index = 0; index < columnProperties.size(); index++) {
            columnProperties.get(index).setAttributeValue(s("column-width"), null);
            columnProperties.get(index).setAttributeValue(s("rel-column-width"), (index + 1) + "*");
        }
        Supplier<byte[]> edited = () -> Packages.replacePart(bytes, "content.xml", content.toString());
        TableBlock read = read(edited.get());
        assertTrue(read.columnWidths().get(0).points() == 100 && read.columnWidths().get(1).points() == 200, "relative widths of the fixed table width");
        TableBlock docx = roundTrip(read, DocumentFormat.DOCX);
        assertTrue(docx.columnWidths().get(0).points() == 100 && docx.columnWidths().get(1).points() == 200);
        columnProperties.get(0).setAttributeValue(s("column-width"), "60pt");
        read = read(edited.get());
        assertTrue(read.columnWidths().get(0).points() == 60 && read.columnWidths().get(1).points() == 240, "relative columns share what fixed columns leave");
        columnProperties.get(0).setAttributeValue(s("column-width"), "300pt");
        ReadResult exhausted = readResult(edited.get());
        assertTrue(tableOf(exhausted.document()).columnWidths() == null && exhausted.warnings().stream().anyMatch(warning -> warning.message().contains("column widths")));
        columnProperties.get(0).setAttributeValue(s("column-width"), "60pt");
        tableProperties.setAttributeValue(s("width"), null);
        double pageWidth = PageSize.A4.width().points() - PageMargins.NORMAL.left().points() - PageMargins.NORMAL.right().points();
        List<Length> relative = read(edited.get()).columnWidths();
        assertTrue(Math.abs(relative.get(0).points() - 60) < 0.2 && Math.abs(relative.get(1).points() - (pageWidth - 60)) < 0.5, "relative columns use the text area");
        tableProperties.setAttributeValue(s("rel-width"), "50%");
        List<Length> percent = read(edited.get()).columnWidths();
        assertTrue(Math.abs(percent.get(0).points() - 60) < 0.2 && Math.abs(percent.get(1).points() - (pageWidth * 0.5 - 60)) < 0.5);
        columnProperties.get(0).setAttributeValue(s("column-width"), null);
        columnProperties.get(0).setAttributeValue(s("rel-column-width"), "1*");
        tableProperties.setAttributeValue(s("rel-width"), null);
        List<Length> weights = read(edited.get()).columnWidths();
        assertTrue(Math.abs(weights.get(0).points() - pageWidth / 3) < 0.5 && Math.abs(weights.get(1).points() - pageWidth * 2 / 3) < 0.5, "the text area is shared by weight");
    }

    @Test
    void readsInheritedOdtCellStyles() throws IOException {
        byte[] bytes = Packages.write(doc(new TableBlock(List.of(row(new TableCell("A"))))), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(bytes, "content.xml"));
        XElement child = styleNamed(content, content.root().descendants(t("table-cell")).get(0).attributeValue(t("style-name")));
        child.setAttributeValue(s("parent-style-name"), "CellParent");
        XElement cellProperties = child.element(s("table-cell-properties"));
        cellProperties.removeAttributes();
        cellProperties.add(new XAttribute(XName.of(FO, "padding"), "2pt"), new XAttribute(XName.of(FO, "border"), "0.5pt dashed #123456"),
                new XAttribute(XName.of(FO, "border-right"), "none"), new XAttribute(s("vertical-align"), "bottom"));
        XDocument styles = XDocument.parse(Packages.readText(bytes, "styles.xml"));
        addStyle(styles, new XElement(s("style"), new XAttribute(s("name"), "CellParent"), new XAttribute(s("family"), "table-cell"),
                new XElement(s("table-cell-properties"), new XAttribute(XName.of(FO, "background-color"), "#AABBCC"), new XAttribute(XName.of(FO, "padding-left"), "5pt"),
                        new XAttribute(XName.of(FO, "border-left"), "1pt solid #000000"))));
        byte[] edited = Packages.replacePart(Packages.replacePart(bytes, "styles.xml", styles.toString()), "content.xml", content.toString());
        TableCell cell = read(edited).rows().get(0).cells().get(0);
        assertTrue("#AABBCC".equals(String.valueOf(cell.background())) && cell.padding().points() == 2 && cell.verticalAlignment() == TableCellVerticalAlignment.BOTTOM);
        assertTrue(cell.borders().left().style() == BorderStyle.DASHED && cell.borders().right().style() == BorderStyle.NONE, "the child shorthand wins, an explicit none stays");
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            TableCell written = roundTrip(new TableBlock(List.of(row(cell))), format).rows().get(0).cells().get(0);
            assertTrue(written.borders().right().style() == BorderStyle.NONE && written.borders().left().style() == BorderStyle.DASHED, format.toString());
        }
        child.setAttributeValue(s("parent-style-name"), "MissingParent");
        assertTrue(readResult(Packages.replacePart(edited, "content.xml", content.toString())).warnings().stream().anyMatch(warning -> warning.message().contains("cell style")));
    }

    @Test
    void preservesExplicitlyHiddenCellBorders() {
        ParagraphBorder border = new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), Color.fromHex("#123456"));
        TableCell cell = new TableCell("A").withBorders(new ParagraphBorders().withRight(new ParagraphBorder(BorderStyle.NONE)));
        TableBlock table = new TableBlock(List.of(new TableRow(cell).withHeader(true))).withBorder(border)
                .withStyle(new TableStyle("Styled").withHeaderRow(new TableStyleArea().withBorder(border)));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            byte[] bytes = Packages.write(doc(table), format);
            assertEquals(BorderStyle.NONE, tableOf(Packages.read(bytes, format)).rows().get(0).cells().get(0).borders().right().style(), format.toString());
            if (format == DocumentFormat.DOCX) {
                String w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
                XElement right = Xml.parse(Packages.readText(bytes, "word/document.xml")).descendants(XName.of(w, "tcBorders")).get(0).element(XName.of(w, "right"));
                assertEquals("nil", right.attributeValue(XName.of(w, "val")), "the absent edge is written as nil");
            } else {
                XDocument xml = XDocument.parse(Packages.readText(bytes, "content.xml"));
                XElement properties = styleNamed(xml, xml.root().descendants(t("table-cell")).get(0).attributeValue(t("style-name"))).element(s("table-cell-properties"));
                assertTrue("none".equals(properties.attributeValue(XName.of(FO, "border-right"))) && properties.attributeValue(XName.of(FO, "border-top")) != null);
            }
        }
        String full = PdfStreams.decompress(Packages.write(doc(new TableBlock(List.of(row(new TableCell("A")))).withBorder(border)), DocumentFormat.PDF));
        String partial = PdfStreams.decompress(Packages.write(doc(new TableBlock(List.of(row(cell))).withBorder(border)), DocumentFormat.PDF));
        assertEquals(full.split(" l\n", -1).length, partial.split(" l\n", -1).length + 1, "exactly one explicit cell edge is suppressed");
    }
}
