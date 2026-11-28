package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Length;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableStyle;
import com.maganati.reglet.facade.DocumentFormat;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of TableStyleChecks: reusable table styles and conditional formats (Y05) in DOCX, ODT and PDF. */
class TableStyleTest {
    private static PortableDocument styledDocument() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A"), new TableCell("B"), new TableCell("C")).withHeader(true),
                new TableRow(new TableCell("1"), new TableCell("2"), new TableCell("3")), new TableRow(new TableCell("4"), new TableCell("5"), new TableCell("6"))))
                .withStyle(new TableStyle("Fancy").withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(1), Color.fromHex("0000FF")))
                        .withCellPadding(Length.fromPoints(3)).withHeaderBackground(Color.fromHex("CCCCCC")).withBandBackground(Color.fromHex("EEEEEE"))
                        .withFirstColumnBackground(Color.fromHex("AAAAAA")).withLastColumnBackground(Color.fromHex("BBBBBB")).withLastRowBackground(Color.fromHex("DDDDDD")));
        return new PortableDocument(new DocumentMetadata(), new Section(table));
    }

    @Test
    void writesDocxStyle() {
        byte[] bytes = Packages.write(styledDocument(), DocumentFormat.DOCX);
        String styles = Packages.readText(bytes, "word/styles.xml");
        assertTrue(styles.contains("w:styleId=\"Fancy\""));
        for (String type : List.of("firstRow", "band1Horz", "firstCol", "lastCol", "lastRow")) {
            assertTrue(styles.contains("w:tblStylePr w:type=\"" + type + "\""), type);
        }
        String body = Packages.readText(bytes, "word/document.xml");
        assertTrue(body.contains("<w:tblStyle w:val=\"Fancy\"") && body.contains("w:fill=\"CCCCCC\"") && body.contains("w:fill=\"EEEEEE\""));
    }

    @Test
    void rendersOdtStyle() {
        String content = Packages.readText(Packages.write(styledDocument(), DocumentFormat.ODT), "content.xml");
        for (String color : List.of("CCCCCC", "EEEEEE", "AAAAAA", "BBBBBB", "DDDDDD")) {
            assertTrue(content.contains("fo:background-color=\"#" + color + "\""), color);
        }
        assertTrue(content.contains("reglet:border=\"1pt solid #0000FF\""), "the style border is kept as a Reglet attribute");
    }

    @Test
    void rendersPdfStyle() {
        String content = PdfStreams.decompress(Packages.write(styledDocument(), DocumentFormat.PDF));
        assertTrue(content.contains("0.8 0.8 0.8 rg") && content.contains("0.933 0.933 0.933 rg"));
    }

    @Test
    void bandsWithoutHeader() {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell("A")), new TableRow(new TableCell("B")))).withStyle(new TableStyle("Banded").withBandBackground(Color.fromHex("EEEEEE")));
        String content = Packages.readText(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(table)), DocumentFormat.ODT), "content.xml");
        assertTrue(content.contains("fo:background-color=\"#EEEEEE\""), "the first data row is banded without a header");
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new TableStyle(" "));
        assertThrows(IllegalArgumentException.class, () -> new TableStyle("x").withCellPadding(Length.fromPoints(-1)));
    }
}
