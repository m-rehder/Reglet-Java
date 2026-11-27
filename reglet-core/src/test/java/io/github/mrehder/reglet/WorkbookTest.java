package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class WorkbookTest {
    @Test
    void evaluatesFormulasAcrossSheets() {
        Workbook workbook = new Workbook();
        Worksheet prices = workbook.addWorksheet("My prices");
        prices.cell("A1").setValue(10);
        prices.cell("A2").setValue(2.5);
        prices.cell("A3").setValue("text is skipped");
        Worksheet sheet = workbook.addWorksheet("Sheet2");
        sheet.cell("B1").setFormula("=SUM('My prices'!A1:A3)*2^-1+10%");
        sheet.cell("B2").setFormula("PRODUCT(B1, 2) - -3");
        assertEquals(6.35, sheet.cell("B1").evaluate(), 1e-12);
        assertEquals(15.7, sheet.cell("B2").evaluate(), 1e-12);
        sheet.cell("C1").setFormula("C2");
        sheet.cell("C2").setFormula("C1");
        assertThrows(FormulaException.class, () -> sheet.cell("C1").evaluate());
        sheet.cell("D1").setFormula("1/0");
        assertThrows(FormulaException.class, () -> sheet.cell("D1").evaluate());
    }

    @Test
    void validatesNamesAndValues() {
        Workbook workbook = new Workbook();
        workbook.addWorksheet("Data");
        assertThrows(IllegalArgumentException.class, () -> workbook.addWorksheet("data"));
        assertThrows(IllegalArgumentException.class, () -> workbook.addWorksheet("a/b"));
        WorksheetCell cell = workbook.worksheet("DATA").cell(2, 3);
        assertEquals("C2", cell.reference());
        cell.setValue(LocalDate.of(2026, 3, 9));
        cell.setStyle(cell.style().withNumberFormat("dddd, d. mmmm yyyy"));
        assertEquals("Montag, 9. März 2026", cell.formattedText(Locale.GERMANY));
        assertThrows(IllegalArgumentException.class, () -> cell.setValue(Double.NaN));
        workbook.worksheet("Data").merge("A1:B2");
        assertThrows(IllegalArgumentException.class, () -> workbook.worksheet("Data").merge("B2:C3"));
    }
}
