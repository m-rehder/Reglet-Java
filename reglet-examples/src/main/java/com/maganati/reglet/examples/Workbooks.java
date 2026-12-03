package com.maganati.reglet.examples;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.CellVerticalAlignment;
import com.maganati.reglet.Color;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.RichText;
import com.maganati.reglet.RichTextRun;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.SheetPaperSize;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetCell;
import com.maganati.reglet.WorksheetImage;
import com.maganati.reglet.ods.OdsWorkbookWriter;
import com.maganati.reglet.xlsx.XlsxWorkbookReader;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Workbooks (modules reglet-xlsx and reglet-ods): a calculation with formulas and print setup, reading one back, and the
 * same workbook as an OpenDocument spreadsheet.
 */
public final class Workbooks {
    private Workbooks() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.run("workbooks", "calculation", "A quotation as an Excel workbook: formulas, number formats, borders, a logo and fit to one page wide.",
                Workbooks::calculation),
            Example.run("workbooks", "read-a-workbook", "Reads a workbook back and lists every cell as Excel shows it.", Workbooks::read),
            Example.run("workbooks", "open-document-spreadsheet", "The same quotation as an OpenDocument spreadsheet for LibreOffice Calc, and an Excel workbook converted to one.",
                Workbooks::openDocument));
    }

    private record Line(String item, String description, int quantity, BigDecimal price) {}

    private static Workbook quotation() {
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Quotation");

        sheet.cell("A1").setValue("Quotation Q-2026-117");
        sheet.cell("A1").setStyle(new CellStyle().withFont(new CellFont().withSize(16.0).withBold(true).withColor(Assets.PETROL)));
        sheet.merge("A1:E1");
        sheet.images().add(new WorksheetImage(Assets.solidPng(96, 32, 0x2B, 0xA3, 0x9A), 1, 6)
            .withWidthPixels(96).withHeightPixels(32).withAlternativeText("Logo"));
        sheet.cell("A2").setValue(LocalDate.now());

        String[] headers = {"Item", "Description", "Quantity", "Unit price", "Total"};
        for (int column = 0; column < headers.length; column++) {
            sheet.cell(4, column + 1).setValue(headers[column]);
        }
        sheet.setStyle("A4:E4", style -> style
            .withFont(new CellFont().withBold(true).withColor(Color.WHITE))
            .withFill(Assets.PETROL)
            .withHorizontalAlignment(CellHorizontalAlignment.CENTER));

        List<Line> lines = List.of(
            new Line("A-100", "Monitor arm, double", 4, new BigDecimal("89.90")),
            new Line("A-210", "Docking station with three displays and power delivery", 4, new BigDecimal("219.00")),
            new Line("C-007", "Installation (hours)", 6, new BigDecimal("75.00")));
        for (int index = 0; index < lines.size(); index++) {
            int row = 5 + index;
            sheet.cell(row, 1).setValue(lines.get(index).item());
            sheet.cell(row, 2).setValue(lines.get(index).description());
            sheet.cell(row, 3).setValue(lines.get(index).quantity());
            sheet.cell(row, 4).setValue(lines.get(index).price());
            sheet.cell(row, 5).setFormula("PRODUCT(C" + row + ",D" + row + ")");
        }

        int last = 4 + lines.size();
        sheet.setStyle("B5:B" + last, style -> style.withWrapText(true).withVerticalAlignment(CellVerticalAlignment.TOP));
        sheet.setStyle("C5:C" + last, style -> style.withNumberFormat("0"));
        sheet.setStyle("D5:E" + (last + 3), style -> style.withNumberFormat("#,##0.00"));

        sheet.cell(last + 1, 4).setValue("Net");
        sheet.cell(last + 1, 5).setFormula("SUM(E5:E" + last + ")");
        sheet.cell(last + 2, 4).setValue("VAT 19 %");
        sheet.cell(last + 2, 5).setFormula("E" + (last + 1) + "*0.19");
        sheet.cell(last + 3, 4).setValue(new RichText(new RichTextRun("Total", new CellFont().withBold(true)), new RichTextRun(" (EUR)")));
        sheet.cell(last + 3, 5).setFormula("E" + (last + 1) + "+E" + (last + 2));
        sheet.setStyle("D" + (last + 3) + ":E" + (last + 3), style -> style
            .withFont(style.font().withBold(true))
            .withBorder(style.border().withTop(new CellBorderLine(CellBorderStyle.MEDIUM))));

        sheet.setOutsideBorder("A4:E" + last, new CellBorderLine(CellBorderStyle.THIN, Color.fromHex("808080")));
        sheet.columnWidths().put(1, 10.0);
        sheet.columnWidths().put(2, 40.0);
        sheet.columnWidths().put(3, 10.0);
        sheet.columnWidths().put(4, 12.0);
        sheet.columnWidths().put(5, 14.0);

        sheet.setPageSetup(new SheetPageSetup()
            .withOrientation(PageOrientation.PORTRAIT)
            .withPaperSize(SheetPaperSize.A4)
            .withFitToPagesWide(1)
            .withFitToPagesTall(0)
            .withPrintArea("A1:F" + (last + 3))
            .withRepeatRows(new SheetPageSetup.Rows(4, 4)));
        return workbook;
    }

    private static List<Path> calculation(Path output) throws IOException {
        Path path = output.resolve("workbooks-calculation.xlsx");
        try (OutputStream file = Files.newOutputStream(path)) {
            // Excel and LibreOffice calculate the formulas when they open the file.
            new XlsxWorkbookWriter().write(quotation(), file);
        }
        return List.of(path);
    }

    private static List<Path> openDocument(Path output) throws IOException {
        // One workbook model for both formats; the ODS writer translates the formulas to OpenFormula.
        Path path = output.resolve("workbooks-open-document-spreadsheet.ods");
        try (OutputStream file = Files.newOutputStream(path)) {
            new OdsWorkbookWriter().write(quotation(), file);
        }

        // An existing Excel file becomes an OpenDocument spreadsheet by reading it and writing it again.
        ByteArrayOutputStream excel = new ByteArrayOutputStream();
        new XlsxWorkbookWriter().write(quotation(), excel);
        Path converted = output.resolve("workbooks-open-document-spreadsheet-converted.ods");
        try (OutputStream target = Files.newOutputStream(converted)) {
            new OdsWorkbookWriter().write(new XlsxWorkbookReader().read(new ByteArrayInputStream(excel.toByteArray())), target);
        }
        return List.of(path, converted);
    }

    private static List<Path> read(Path output) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new XlsxWorkbookWriter().write(quotation(), buffer);

        Workbook workbook = new XlsxWorkbookReader().read(new ByteArrayInputStream(buffer.toByteArray()));
        StringBuilder text = new StringBuilder();
        for (Worksheet sheet : workbook.worksheets()) {
            text.append("Sheet '").append(sheet.name()).append("', ").append(sheet.images().size()).append(" image(s), print area ")
                .append(sheet.pageSetup().printArea()).append('\n');
            for (WorksheetCell cell : sheet.cells()) {
                if (cell.value() == null && cell.formula() == null) {
                    continue;
                }
                // A formula written by Reglet has no cached value until Excel saves the file.
                String shown = cell.formula() != null ? "=" + cell.formula() : cell.formattedText(Locale.US);
                text.append(String.format(Locale.ROOT, "  %-4s %s%n", cell.reference(), shown));
            }
        }
        Path path = output.resolve("workbooks-read-a-workbook.txt");
        Files.writeString(path, text);
        return List.of(path);
    }
}
