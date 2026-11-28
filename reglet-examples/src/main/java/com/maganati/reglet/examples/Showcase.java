package com.maganati.reglet.examples;

import com.maganati.reglet.Barcode;
import com.maganati.reglet.BarcodeSymbology;
import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Equation;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.MathDelimiter;
import com.maganati.reglet.MathFraction;
import com.maganati.reglet.MathRadical;
import com.maganati.reglet.MathRow;
import com.maganati.reglet.MathText;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.QrErrorCorrection;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Complete documents that combine many features: an invoice, a report and a business letter. */
public final class Showcase {
    private Showcase() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("showcase", "invoice", "An invoice with letterhead, address, line items, totals, payment QR code and footer.", Showcase::invoiceDocument),
            Example.of("showcase", "report", "A report with title page, contents, chapters, chart, table, formula, footnotes and page numbers.", Showcase::reportDocument),
            Example.of("showcase", "business-letter", "A letter with sender line, address window, date, subject and closing.", Showcase::businessLetter));
    }

    private record Item(String text, int quantity, BigDecimal price) {
        BigDecimal amount() {
            return price.multiply(BigDecimal.valueOf(quantity));
        }
    }

    private static String money(BigDecimal value) {
        return new DecimalFormat("€ #,##0.00", DecimalFormatSymbols.getInstance(Locale.UK)).format(value);
    }

    private static TableCell head(String text, TextAlignment alignment) {
        return new TableCell(new Paragraph(new TextRun(text).withBold(true).withColor(Color.WHITE))).withBackground(Assets.PETROL).withAlignment(alignment);
    }

    private static TableCell right(String text, boolean bold) {
        return new TableCell(new Paragraph(new TextRun(text).withBold(bold))).withAlignment(TextAlignment.RIGHT);
    }

    private static ParagraphStyle style() {
        return ParagraphStyle.DEFAULT;
    }

    /** The invoice; also used by the PDF examples. */
    public static PortableDocument invoiceDocument() {
        List<Item> items = List.of(
            new Item("Layout of the annual report (40 pages)", 1, new BigDecimal("2400")),
            new Item("Proofreading, per page", 40, new BigDecimal("12.5")),
            new Item("Print-ready PDF/A files", 1, new BigDecimal("180")),
            new Item("Express delivery", 1, new BigDecimal("45")));
        BigDecimal net = items.stream().map(Item::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = net.multiply(new BigDecimal("0.19")).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal total = net.add(vat);

        List<TableRow> rows = new ArrayList<>();
        rows.add(new TableRow(head("Item", TextAlignment.LEFT), head("Qty", TextAlignment.RIGHT), head("Unit price", TextAlignment.RIGHT), head("Amount", TextAlignment.RIGHT))
            .withHeader(true));
        for (Item item : items) {
            rows.add(new TableRow(new TableCell(item.text()), right(Integer.toString(item.quantity()), false), right(money(item.price()), false),
                right(money(item.amount()), false)));
        }
        rows.add(new TableRow(new TableCell("Net").withColumnSpan(3).withAlignment(TextAlignment.RIGHT), right(money(net), false)));
        rows.add(new TableRow(new TableCell("VAT 19 %").withColumnSpan(3).withAlignment(TextAlignment.RIGHT), right(money(vat), false)));
        rows.add(new TableRow(
            new TableCell(new Paragraph(new TextRun("Total").withBold(true))).withColumnSpan(3).withAlignment(TextAlignment.RIGHT).withBackground(Assets.TINT),
            new TableCell(new Paragraph(new TextRun(money(total)).withBold(true))).withAlignment(TextAlignment.RIGHT).withBackground(Assets.TINT)));

        Length small = Length.fromPoints(8);
        // The payment QR code (EPC/GiroCode): bank, recipient, IBAN and amount, scanned by a banking app.
        String payment = "BCD\n002\n1\nSCT\nBREMDE33\nHarbour Design\nDE02290500000001234567\nEUR"
            + total.setScale(2, RoundingMode.HALF_EVEN).toPlainString() + "\n\n\nInvoice 2026-0315";
        List<Block> blocks = List.of(
            new ImageBlock(Assets.gradientPng(240, 60), ImageMediaType.PNG).withWidth(Length.fromCentimeters(4)).withAltText("Logo of Harbour Design"),
            new Paragraph(new TextRun("Harbour Design · Am Hafen 7 · 28217 Bremen").withFontSize(small).withColor(Assets.PETROL)),
            new Paragraph(new TextRun("Northline Publishing Ltd")).withStyle(style().withSpaceBefore(Length.fromPoints(18)).withSpaceAfter(Length.ZERO)),
            new Paragraph(new TextRun("Attn. Ms Clara Holm")).withStyle(style().withSpaceAfter(Length.ZERO)),
            new Paragraph(new TextRun("14 Mill Lane")).withStyle(style().withSpaceAfter(Length.ZERO)),
            new Paragraph(new TextRun("Leeds LS1 4AP")),
            new Heading(HeadingLevel.LEVEL1, new TextRun("Invoice 2026-0315")),
            new Paragraph(new TextRun("Invoice date: 15 March 2026 · Customer no. 10482 · Due: 14 April 2026")),
            new TableBlock(rows).withColumnWidths(List.of(Length.fromCentimeters(9), Length.fromCentimeters(1.6), Length.fromCentimeters(3), Length.fromCentimeters(3))),
            new Paragraph(new TextRun("Please transfer the total to the account below, quoting the invoice number. Scan the code with your banking app:"))
                .withStyle(style().withSpaceBefore(Length.fromPoints(12))),
            Barcode.create(BarcodeSymbology.QR_CODE, payment, Length.fromMillimeters(0.6), null, null, null, QrErrorCorrection.MEDIUM));

        HeaderFooter footer = new HeaderFooter(new Paragraph(new TextRun("Harbour Design · VAT ID DE123456789 · IBAN DE02 2905 0000 0001 2345 67 · BIC BREMDE33")
            .withFontSize(small)).withStyle(style().withAlignment(TextAlignment.CENTER)));
        return new PortableDocument(new DocumentMetadata().withTitle("Invoice 2026-0315").withAuthor("Harbour Design"), new Section(blocks).withFooter(footer))
            .withDefaults(DocumentDefaults.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(10)));
    }

    private static TableCell share(String text) {
        return new TableCell(text).withAlignment(TextAlignment.RIGHT);
    }

    /** The report; also used by the conversion and PDF examples. */
    public static PortableDocument reportDocument() {
        MathRow oneMinusP = new MathRow(List.of(new MathText("1"), new MathText("−"), new MathText("p")));
        MathRow numerator = new MathRow(List.of(new MathText("p"), new MathDelimiter('(', ')', List.of(oneMinusP))));
        Equation margin = new Equation(new MathRow(List.of(new MathText("e"), new MathText("="), new MathText("1.96"),
            new MathRadical(new MathFraction(numerator, new MathText("n")))))).withAltText("Margin of error formula");

        List<Block> blocks = List.of(
            new Paragraph(new TextRun("Visitor survey 2026").withFontSize(Length.fromPoints(30)).withColor(Assets.PETROL).withBold(true))
                .withStyle(style().withSpaceBefore(Length.fromCentimeters(6))),
            new Paragraph(new TextRun("City library · Results of the spring survey").withFontSize(Length.fromPoints(14))),
            new PageBreak(),
            new TableOfContents().withTitle("Contents").withMaxLevel(2),
            new PageBreak(),
            new Heading(HeadingLevel.LEVEL1, new TextRun("Summary")),
            new Paragraph(List.of(
                new TextRun("Visits rose by 17 per cent"), new Footnote(new Paragraph(new TextRun("Compared with spring 2025; counted at the entrance gates."))),
                new TextRun(". Most visitors come for the reading rooms; the new opening hours on Saturday are used well."))),
            new Heading(HeadingLevel.LEVEL1, new TextRun("Results")),
            new Heading(HeadingLevel.LEVEL2, new TextRun("Visits per month")),
            new Chart(ChartKind.COLUMN, List.of(
                    new ChartSeries("2025", List.of(12.0, 15.0, 14.0, 18.0, 21.0, 24.0)).withColor(Assets.TINT),
                    new ChartSeries("2026", List.of(14.0, 17.0, 19.0, 22.0, 26.0, 29.0)).withColor(Assets.PETROL)),
                    List.of("Jan", "Feb", "Mar", "Apr", "May", "Jun"))
                .withTitle("Visits (thousands)").withAltText("Visits per month in 2025 and 2026"),
            new Heading(HeadingLevel.LEVEL2, new TextRun("Reasons for the visit")),
            new TableBlock(List.of(
                    new TableRow(new TableCell("Reason"), new TableCell("Share")).withHeader(true),
                    new TableRow(new TableCell("Reading rooms"), share("41 %")),
                    new TableRow(new TableCell("Borrowing"), share("33 %")),
                    new TableRow(new TableCell("Events"), share("15 %")),
                    new TableRow(new TableCell("Other"), share("11 %"))))
                .withColumnWidths(List.of(Length.fromCentimeters(8), Length.fromCentimeters(3))),
            new Heading(HeadingLevel.LEVEL1, new TextRun("Method")),
            new Paragraph(new TextRun("The margin of error of a share p from n answers is about")),
            margin,
            new Paragraph(new TextRun(Words.paragraph(21, 120))));

        Section section = new Section(blocks)
            // The title page carries neither header nor footer.
            .withFirstHeader(new HeaderFooter(new Paragraph(new TextRun(""))))
            .withFirstFooter(new HeaderFooter(new Paragraph(new TextRun(""))))
            .withHeader(new HeaderFooter(new Paragraph(new TextRun("Visitor survey 2026").withColor(Assets.PETROL).withFontSize(Length.fromPoints(9)))))
            .withFooter(new HeaderFooter(new Paragraph(List.of(new TextRun("Page "), new PageNumberField()))
                .withStyle(style().withAlignment(TextAlignment.RIGHT))));
        return new PortableDocument(new DocumentMetadata().withTitle("Visitor survey 2026").withAuthor("City library"), section);
    }

    private static Paragraph line(String text, boolean tight) {
        return new Paragraph(new TextRun(text)).withStyle(style().withSpaceAfter(tight ? Length.ZERO : null));
    }

    private static PortableDocument businessLetter() {
        List<Block> blocks = List.of(
            new Paragraph(new TextRun("Harbour Design · Am Hafen 7 · 28217 Bremen").withFontSize(Length.fromPoints(7)).withUnderline(true)),
            line("Ms Clara Holm", true), line("Northline Publishing Ltd", true), line("14 Mill Lane", true), line("Leeds LS1 4AP", false),
            new Paragraph(List.of(new TextRun("Bremen, "), new DateField(OffsetDateTime.of(2026, 3, 16, 0, 0, 0, 0, ZoneOffset.UTC))))
                .withStyle(style().withAlignment(TextAlignment.RIGHT).withSpaceBefore(Length.fromPoints(24))),
            new Paragraph(new TextRun("Your annual report: proofs ready").withBold(true)).withStyle(style().withSpaceBefore(Length.fromPoints(24))),
            new Paragraph(new TextRun("Dear Ms Holm,")),
            new Paragraph(new TextRun("the proofs of your annual report are ready. We have set all 40 pages in the new house style and checked every table against your figures. You will find the PDF in your project folder.")),
            new Paragraph(new TextRun("If you send us your corrections by Friday, the printer can start on Monday and deliver within a week.")),
            new Paragraph(new TextRun("Kind regards")).withStyle(style().withSpaceBefore(Length.fromPoints(12)).withSpaceAfter(Length.fromPoints(30))),
            line("Jonas Meyer", true), line("Harbour Design", true));
        Section section = new Section(blocks)
            .withMargins(new PageMargins(Length.fromCentimeters(2.5), Length.fromCentimeters(2), Length.fromCentimeters(4.5), Length.fromCentimeters(2)));
        return new PortableDocument(new DocumentMetadata().withTitle("Letter to Northline Publishing").withAuthor("Harbour Design"), section)
            .withDefaults(DocumentDefaults.DEFAULT.withFontFamily("Arial").withFontSize(Length.fromPoints(11)));
    }
}
