package com.maganati.reglet.examples;

import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableCellVerticalAlignment;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tables: from a quick grid to merged cells, shading and a table that runs over several pages. */
public final class Tables {
    private Tables() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("tables", "simple-table", "A header row and three data rows in three lines of code.", () -> PortableDocument.create()
                .metadata("Simple table", null)
                .heading("Opening hours")
                .table(t -> t.header("Day", "Opens", "Closes").row("Monday to Friday", "08:00", "18:00").row("Saturday", "09:00", "14:00").row("Sunday", "closed", ""))
                .build()),
            Example.of("tables", "table-formatting", "Column widths, a shaded header, merged cells, alignment and borders.", Tables::formatting),
            Example.of("tables", "long-table", "A price list over several pages; the header row repeats on every page.", Tables::longTable));
    }

    private static TableCell head(String text) {
        return new TableCell(new Paragraph(new TextRun(text).withBold(true).withColor(Color.WHITE))).withBackground(Assets.PETROL);
    }

    private static TableCell number(String text) {
        return new TableCell(text).withAlignment(TextAlignment.RIGHT);
    }

    private static TableCell total(String text) {
        return new TableCell(new Paragraph(new TextRun(text).withBold(true))).withBackground(Assets.TINT);
    }

    private static TableCell merged(String text) {
        return new TableCell(text).withRowSpan(2).withVerticalAlignment(TableCellVerticalAlignment.CENTER);
    }

    private static PortableDocument formatting() {
        List<TableRow> rows = List.of(
            new TableRow(head("Region"), head("Quarter"), head("Units"), head("Revenue")).withHeader(true),
            new TableRow(merged("North"), new TableCell("Q1"), number("1,250"), number("€ 31,250")),
            new TableRow(new TableCell("Q2"), number("1,410"), number("€ 35,250")),
            new TableRow(merged("South"), new TableCell("Q1"), number("980"), number("€ 24,500")),
            new TableRow(new TableCell("Q2"), number("1,105"), number("€ 27,625")),
            new TableRow(total("Total").withColumnSpan(2), total("4,745").withAlignment(TextAlignment.RIGHT), total("€ 118,625").withAlignment(TextAlignment.RIGHT)));

        TableBlock table = new TableBlock(rows)
            .withColumnWidths(List.of(Length.fromCentimeters(4), Length.fromCentimeters(3), Length.fromCentimeters(3.5), Length.fromCentimeters(4.5)))
            .withBorder(new ParagraphBorder(BorderStyle.SINGLE, Length.fromPoints(0.75), Assets.PETROL));
        return new PortableDocument(new DocumentMetadata().withTitle("Table formatting"), new Section(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Sales by region")),
            table)));
    }

    private static PortableDocument longTable() {
        List<TableRow> rows = new ArrayList<>();
        rows.add(new TableRow(new TableCell("Article"), new TableCell("Description"), new TableCell("Price")).withHeader(true));
        for (int index = 1; index <= 120; index++) {
            rows.add(new TableRow(new TableCell(String.format(Locale.ROOT, "A-%04d", index)), new TableCell(Words.paragraph(index, 4)),
                new TableCell(String.format(Locale.ROOT, "€ %.2f", index * 3.75)).withAlignment(TextAlignment.RIGHT)));
        }
        return new PortableDocument(new DocumentMetadata().withTitle("Price list"), new Section(List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Price list")),
            new TableBlock(rows).withColumnWidths(List.of(Length.fromCentimeters(3), Length.fromCentimeters(9.5), Length.fromCentimeters(3.5))))));
    }
}
