package com.maganati.reglet.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.TemplatePlaceholderType;
import com.maganati.reglet.TemplateRegionRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.ValidationIssue;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.css.HtmlPdfOptions;
import com.maganati.reglet.css.HtmlPdfWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.facade.MergeDataSource;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.ods.OdsWorkbookWriter;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.imaging.PdfPageImage;
import com.maganati.reglet.imaging.PdfRasterOptions;
import com.maganati.reglet.imaging.PdfRasterizer;
import com.maganati.reglet.imaging.XpsDocumentWriter;
import com.maganati.reglet.pdf.HtmlOutput;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.PdfCanvasPage;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfHtmlOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.TextAnchor;
import com.maganati.reglet.validation.DocumentValidator;
import com.maganati.reglet.validation.ValidationReport;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The code samples of README.md, llms.txt and docs/guide.md, as they stand there (between the "snippet" comments), so
 * that the documentation keeps compiling and running.
 */
class DocsSnippetsTest {
    @TempDir
    Path folder;

    /** Every snippet below appears word for word in README.md or docs/guide.md. */
    @Test
    void snippetsAreInTheDocumentation() throws IOException {
        String source = Files.readString(Path.of("src/test/java/com/maganati/reglet/examples/DocsSnippetsTest.java"));
        String docs = Files.readString(Path.of("../README.md")) + Files.readString(Path.of("../docs/guide.md"));
        java.util.regex.Matcher snippet = java.util.regex.Pattern.compile("// snippet: ([\\w-]+)\n(.*?)\n\\s*// end snippet", java.util.regex.Pattern.DOTALL)
            .matcher(source);
        int count = 0;
        while (snippet.find()) {
            String code = snippet.group(2).lines().map(line -> line.length() >= 8 ? line.substring(8) : line.strip())
                .collect(java.util.stream.Collectors.joining("\n"));
            assertTrue(docs.contains("```java\n" + code + "\n```"), "snippet " + snippet.group(1) + " differs from the documentation");
            count++;
        }
        assertEquals(17, count);
    }

    @Test
    void readmeQuickStart() throws IOException {
        Path dir = folder;
        // snippet: readme-quick-start
        PortableDocument document = PortableDocument.create()
            .metadata("Monthly report", "Example Ltd")
            .heading("March 2026")
            .paragraph(p -> p.text("Status: ").bold("on track"))
            .bulletList("Layout finished", "Proofs sent", "Printing next week")
            .table(t -> t.header("Metric", "Value").row("Pages", "40").row("Pictures", "12"))
            .build();

        DocumentWriter.write(document, dir.resolve("report.docx"));
        DocumentWriter.write(document, dir.resolve("report.odt"));
        DocumentWriter.write(document, dir.resolve("report.pdf"));

        // Read any supported file and save it in another format.
        ReadResult read = DocumentReader.read(dir.resolve("report.docx"));
        DocumentWriter.write(read.document(), dir.resolve("report.html"));
        // end snippet
        assertTrue(Files.readString(dir.resolve("report.html")).contains("on track"));
    }

    @Test
    void readmeWorkbookAndValidation() throws IOException {
        Path dir = folder;
        DocumentWriter.write(PortableDocument.create().paragraph("x").build(), dir.resolve("report.docx"));
        // snippet: readme-workbook
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Quotation");
        sheet.cell("A1").setValue("Monitor arm");
        sheet.cell("B1").setValue(4);
        sheet.cell("C1").setValue(89.90);
        sheet.cell("D1").setFormula("B1*C1");
        sheet.cell("D1").setStyle(new CellStyle().withNumberFormat("#,##0.00").withFont(new CellFont().withBold(true)));
        try (OutputStream file = Files.newOutputStream(dir.resolve("quotation.xlsx"))) {
            new XlsxWorkbookWriter().write(workbook, file);
        }

        // reglet-ods: the same workbook for LibreOffice Calc
        try (OutputStream file = Files.newOutputStream(dir.resolve("quotation.ods"))) {
            new OdsWorkbookWriter().write(workbook, file);
        }

        try (InputStream input = Files.newInputStream(dir.resolve("report.docx"))) {
            ValidationReport report = new DocumentValidator().validate(input);
            for (ValidationIssue issue : report.issues()) {
                System.out.println(issue); // Error word/document.xml:12: The element ... is not allowed here
            }
        }
        // end snippet
        assertEquals(359.6, sheet.cell("D1").evaluate(), 1e-9);
    }

    @Test
    void guideFonts() throws IOException {
        Path regularFile = Assets.findFont("Arial.ttf", "arial.ttf", "DejaVuSans.ttf");
        Path boldFile = Assets.findFont("Arial Bold.ttf", "arialbd.ttf", "DejaVuSans-Bold.ttf");
        assumeTrue(regularFile != null && boldFile != null, "no system font");
        PortableDocument document = PortableDocument.create().paragraph("Grüße").build();
        Path pdf = folder.resolve("report.pdf");
        // snippet: guide-fonts
        FontCollection fonts = FontCollection.EMPTY
            .add(FontFace.loadFile(regularFile))
            .add(FontFace.loadFile(boldFile))
            .addDefault(FontFace.loadFile(regularFile)); // text without its own family

        DocumentWriter.write(document, pdf, new PdfWriteOptions().withFontCollection(fonts));
        // end snippet
        assertTrue(Files.size(pdf) > 0);
    }

    @Test
    void guideFloatingImage() {
        byte[] png = Assets.solidPng(4, 4, 0, 0, 0);
        // snippet: guide-floating
        ImageBlock image = new ImageBlock(png, ImageMediaType.PNG)
            .withWrap(ImageWrap.IN_FRONT)
            .withHorizontalRelativeTo(HorizontalAnchor.PAGE).withHorizontalAlignment(HorizontalFloatAlignment.RIGHT)
            .withVerticalRelativeTo(VerticalAnchor.PAGE).withOffsetY(Length.fromMillimeters(15));
        // end snippet
        assertEquals(ImageWrap.IN_FRONT, image.wrap());
    }

    @Test
    void guidePositionedArea() {
        // snippet: guide-positioned-area
        PositionedArea area = new PositionedArea(Length.fromMillimeters(170), Length.fromMillimeters(45), List.of(
            new DrawingShape(ShapeKind.TEXT_BOX, Length.fromMillimeters(85), Length.fromMillimeters(40),
                    List.of(new Paragraph(new TextRun("Sample Ltd")), new Paragraph(new TextRun("1 Example Street"))), null)
                .withOffsetX(Length.fromMillimeters(0)).withOffsetY(Length.fromMillimeters(5)),
            new DrawingShape(ShapeKind.RECTANGLE, Length.fromMillimeters(60), Length.fromMillimeters(20))
                .withOffsetX(Length.fromMillimeters(110)).withOffsetY(Length.ZERO).withOutline(new Color(0, 0, 0))));
        // end snippet
        assertEquals(2, area.items().size());
    }

    @Test
    void guideCanvas() throws IOException {
        FontCollection fonts = FontCollection.EMPTY;
        byte[] png = Assets.solidPng(4, 4, 0, 0, 0);
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        // snippet: guide-canvas
        PdfCanvas canvas = new PdfCanvas(new PdfWriteOptions().withFontCollection(fonts));
        canvas.setMetadata(new DocumentMetadata().withTitle("Production data sheet").withCreator("Example app 1.0"));
        PdfCanvasFont font = new PdfCanvasFont("Narrow Sans");
        PdfCanvasPage page = canvas.addPage(PageSize.A3, PageOrientation.LANDSCAPE);
        page.translate(20, 20);
        page.drawRectangle(0, 0, 120, 20, Color.fromRgb(220, 220, 220), null, 1);
        page.drawLine(0, 20, 120, 20, 0.5, null);
        page.drawText("Part no.", font, 8, 2, 10, TextAnchor.CENTER_LEFT, null);
        page.drawText("Sheet 1", font, 8, page.width() - 40, 10, TextAnchor.CENTER_RIGHT, null);
        page.drawImage(png, 600, 40, 300, 200);
        canvas.write(stream);
        // end snippet
        assertTrue(stream.size() > 0);
    }

    @Test
    void guideHtmlPreview() throws IOException {
        PortableDocument document = PortableDocument.create().paragraph("x").build();
        PdfWriteOptions pdfOptions = new PdfWriteOptions();
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        ByteArrayOutputStream sheetStream = new ByteArrayOutputStream();
        PdfCanvas canvas = new PdfCanvas();
        canvas.addPage(PageSize.A4);
        // snippet: guide-html
        PdfHtmlOptions html = new PdfHtmlOptions().withOutput(HtmlOutput.FRAGMENT).withClassPrefix("doc-");
        new PdfDocumentWriter().writeHtml(document, stream, pdfOptions, html);
        canvas.writeHtml(sheetStream, html);
        // end snippet
        assertTrue(stream.toString(java.nio.charset.StandardCharsets.UTF_8).contains("doc-document"));
    }

    @Test
    void guideTemplates() throws IOException {
        Path letterhead = folder.resolve("letterhead.docx");
        DocumentWriter.write(PortableDocument.create().paragraph("{{Date}}").paragraph("{{Content}}").paragraph("{{Amount}}").build(), letterhead);
        PortableDocument document = PortableDocument.create().paragraph("Dear reader,").build();
        Path letter = folder.resolve("letter.docx");
        // snippet: guide-template
        DocumentTemplate template = DocumentTemplate.fromBytes(Files.readAllBytes(letterhead))
            .body("Content")                                  // the document's paragraphs land here
            .bindText("Date", LocalDate.now().toString());

        DocumentWriter.write(document, letter, new DocxWriteOptions().withTemplate(template));
        // end snippet

        // snippet: guide-declare
        DocumentTemplate checkedTemplate = template
            .declare("Amount", TemplatePlaceholderType.NUMBER)
            .bindText("Amount", "1234.50");
        // end snippet

        // snippet: guide-nested
        List<TemplateRegionRow> rows = List.of(
            new TemplateRegionRow(Map.of("Customer", "Ada"),
                Map.of("Items", List.of(new TemplateRegionRow(Map.of("Item", "Book"))))));
        DocumentTemplate nestedTemplate = template.repeatNestedRegion("Customers", rows);
        // end snippet
        assertTrue(Files.size(letter) > 0);
        assertEquals(TemplatePlaceholderType.NUMBER, checkedTemplate.placeholderTypes().get("Amount"));
        assertEquals(1, nestedTemplate.nestedRegionRepeats().get("Customers").size());
    }

    @Test
    void guideExcelRows() throws IOException {
        Workbook book = new Workbook();
        Worksheet sheet = book.addWorksheet("S");
        sheet.cell("A1").setValue("Customer");
        sheet.cell("A2").setValue("Ada");
        Path customers = folder.resolve("customers.xlsx");
        try (OutputStream out = Files.newOutputStream(customers)) {
            new XlsxWorkbookWriter().write(book, out);
        }
        DocumentTemplate template = DocumentTemplate.fromBytes(Files.readAllBytes(writeTemplate()));
        // snippet: guide-excel-rows
        List<Map<String, String>> customerRows = MergeDataSource.fromExcelFile(customers);
        DocumentTemplate customerTemplate = template.repeatRegion("Customers", customerRows);
        // end snippet
        assertEquals("Ada", customerTemplate.regionRepeats().get("Customers").get(0).get("Customer"));
    }

    private Path writeTemplate() throws IOException {
        Path path = folder.resolve("template.docx");
        DocumentWriter.write(PortableDocument.create().paragraph("{{Repeat:Customers}}").paragraph("{{Customer}}").paragraph("{{EndRepeat}}").build(), path);
        return path;
    }

    @Test
    void guideRasterFallback() {
        byte[] svgBytes = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"4\" height=\"4\"/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] pngBytes = Assets.solidPng(4, 4, 0, 0, 0);
        // snippet: guide-raster
        ImageBlock logo = new ImageBlock(svgBytes, ImageMediaType.SVG)
            .withRasterFallback(new ImageBlock(pngBytes, ImageMediaType.PNG));
        // end snippet
        assertEquals(ImageMediaType.PNG, logo.rasterFallback().mediaType());
    }

    @Test
    void guideWorkbook() throws IOException {
        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        // snippet: guide-workbook
        Workbook workbook = new Workbook();
        Worksheet sheet = workbook.addWorksheet("Costs");           // Excel's name rules are checked here
        sheet.cell("A1").setValue("Item");
        sheet.cell(2, 1).setValue(LocalDate.now());                 // a date gets Excel's short date format
        sheet.cell("B2").setFormula("SUM(B3:B9)");                  // calculated by Excel when it opens the file
        sheet.setStyle("A1:B1", style -> style.withFont(style.font().withBold(true)).withFill(Color.fromHex("D9D9D9")));
        sheet.setOutsideBorder("A1:B9", new CellBorderLine(CellBorderStyle.MEDIUM));
        sheet.merge("A10:B10");
        sheet.columnWidths().put(1, 30.0);                          // as Excel shows it (Format → Column Width)
        sheet.setPageSetup(new SheetPageSetup().withFitToPagesWide(1).withFitToPagesTall(0).withRepeatRows(new SheetPageSetup.Rows(1, 1)));
        new XlsxWorkbookWriter().write(workbook, stream);
        // end snippet
        assertTrue(stream.size() > 0);
    }

    @Test
    void guideValidation() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        DocumentWriter.write(PortableDocument.create().paragraph("x").build(), buffer, com.maganati.reglet.facade.DocumentFormat.PDF);
        InputStream stream = new java.io.ByteArrayInputStream(buffer.toByteArray());
        // snippet: guide-validation
        ValidationReport report = new DocumentValidator().validate(stream);   // the format is recognised from the content
        if (!report.isValid()) {
            for (ValidationIssue issue : report.errors()) {
                System.out.println(issue.part() + ":" + issue.line() + " " + issue.message());
            }
        }
        // end snippet
        assertTrue(report.isValid());
    }

    @Test
    void guideOtherFormats() throws IOException {
        Path dir = folder;
        PortableDocument document = PortableDocument.create().heading("Letter").paragraph("Dear reader").build();
        DocumentWriter.write(document, dir.resolve("letter.rtf"));
        // snippet: guide-other-formats
        ReadResult letter = DocumentReader.read(dir.resolve("letter.rtf")); // also .md, .txt and .doc
        DocumentWriter.write(letter.document(), dir.resolve("letter.docx"));
        DocumentWriter.write(letter.document(), dir.resolve("letter.md"));
        // end snippet
        assertTrue(Files.readString(dir.resolve("letter.md")).contains("# Letter"));
    }

    @Test
    void guideCssLayout() throws IOException {
        Path dir = folder;
        Files.writeString(dir.resolve("invoice.html"), "<style>div { display: flex }</style><div><p>Item</p><p>12.50</p></div>");
        // snippet: guide-css
        Path html = dir.resolve("invoice.html");
        try (OutputStream pdf = Files.newOutputStream(dir.resolve("invoice.pdf"))) {
            HtmlPdfOptions options = HtmlPdfOptions.DEFAULT.withPageSize(PageSize.LETTER);
            WriteResult result = new HtmlPdfWriter().write(Files.readAllBytes(html), pdf, options);
            result.warnings().forEach(warning -> System.out.println(warning.message())); // what CSS asks for and is not drawn
        }
        // end snippet
        assertTrue(Files.size(dir.resolve("invoice.pdf")) > 500);
    }

    @Test
    void guidePageImages() throws IOException {
        Path dir = folder;
        PortableDocument document = PortableDocument.create().heading("Report").build();
        DocumentWriter.write(document, dir.resolve("report.pdf"));
        // snippet: guide-page-images
        try (InputStream pdf = Files.newInputStream(dir.resolve("report.pdf"))) {
            PdfPageImage page = PdfRasterizer.renderPage(pdf, 1, new PdfRasterOptions().withResolution(150));
            Files.write(dir.resolve("report.png"), page.png());
        }

        try (OutputStream xps = Files.newOutputStream(dir.resolve("report.xps"))) {
            new XpsDocumentWriter().write(document, xps);
        }
        // end snippet
        assertEquals(ImageMediaType.PNG, com.maganati.reglet.ImageInfo.read(Files.readAllBytes(dir.resolve("report.png"))).mediaType());
        assertTrue(Files.size(dir.resolve("report.xps")) > 500);
    }
}
