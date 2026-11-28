package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.ImageInfo;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Watermark;
import com.maganati.reglet.docx.DocxEncryptionOptions;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.HtmlOutput;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasFont;
import com.maganati.reglet.pdf.PdfCanvasPage;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfEncryptionOptions;
import com.maganati.reglet.pdf.PdfHtmlOptions;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.pdf.PdfPermissions;
import com.maganati.reglet.pdf.PdfSignatureOptions;
import com.maganati.reglet.pdf.PdfWriteOptions;
import com.maganati.reglet.pdf.TextAnchor;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** PDF: page templates and watermarks, protection, signatures, form fields, merging, text extraction, drawn pages and HTML previews. */
public final class Pdf {
    private Pdf() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("pdf", "watermark", "A \"DRAFT\" watermark and a letterhead on every PDF page, without touching the document.", Showcase::reportDocument)
                .withFormats("pdf")
                .withOptions(extension -> new PdfWriteOptions().withPageTemplate(new PageTemplate()
                    .withWatermark(new Watermark("DRAFT"))
                    .withHeader(new HeaderFooter(new Paragraph(new TextRun("Reglet examples · internal").withColor(Assets.PETROL).withFontSize(Length.fromPoints(9))))))),
            Example.run("pdf", "encryption", "A PDF and a DOCX that open only with a password; the PDF also forbids copying.", Pdf::protect),
            Example.of("pdf", "digital-signature", "Signs a PDF with a certificate; the viewer shows who signed it and whether it changed.",
                    () -> PortableDocument.create().metadata("Signed", null).heading("Purchase order 4711").paragraph("Signed electronically.").build())
                .withFormats("pdf")
                .withOptions(extension -> {
                    DemoCertificate demo = DemoCertificate.create();
                    return new PdfWriteOptions().withSignature(new PdfSignatureOptions(demo.certificate(), demo.privateKey())
                        .withReason("Approved").withLocation("Bremen").withName("Reglet example"));
                }),
            Example.of("pdf", "form-fields", "A fillable form: text fields, check boxes and a drop-down list.", Pdf::form).withFormats("pdf", "docx"),
            Example.run("pdf", "merge-and-split", "Merges two PDFs into one and takes pages out of a PDF.", Pdf::mergeAndSplit),
            Example.run("pdf", "extract-text", "Reads the text of a PDF page by page.", Pdf::extractText),
            Example.run("pdf", "data-sheet", "A technical data sheet drawn at fixed coordinates (PdfCanvas), with measured line breaks; as PDF and HTML.", Pdf::dataSheet),
            Example.run("pdf", "html-preview", "The invoice as an HTML preview with the PDF's pages, alone and as a fragment in a host page.", Pdf::htmlPreview));
    }

    private record Part(String number, String description, String length, String quantity) {}

    private static List<Path> dataSheet(Path output) throws IOException {
        // A narrow system font if there is one; otherwise the PDF standard font (Helvetica).
        Path regularFile = Assets.findFont("Arial Narrow.ttf", "arialn.ttf", "DejaVuSansCondensed.ttf");
        Path boldFile = Assets.findFont("Arial Narrow Bold.ttf", "arialnb.ttf", "DejaVuSansCondensed-Bold.ttf");
        FontCollection fonts = FontCollection.EMPTY;
        if (regularFile != null && boldFile != null) {
            fonts = fonts.add("Sheet", FontFace.loadFile(regularFile), false, false)
                .add("Sheet", FontFace.loadFile(boldFile), true, false);
        }

        PdfCanvas canvas = new PdfCanvas(new PdfWriteOptions().withFontCollection(fonts));
        canvas.setMetadata(new DocumentMetadata().withTitle("Production data sheet").withCreator("Reglet example gallery"));
        PdfCanvasFont regular = new PdfCanvasFont("Sheet");
        PdfCanvasFont bold = new PdfCanvasFont("Sheet", true, false);
        PdfCanvasPage page = canvas.addPage(PageSize.A3, PageOrientation.LANDSCAPE);
        double margin = 40;
        double right = page.width() - margin;

        // Title bar: the title on the left, the order number right-aligned against the margin.
        page.drawRectangle(margin, margin, right - margin, 36, Assets.PETROL, null, 1);
        page.drawText("Production data sheet", bold, 18, margin + 12, margin + 18, TextAnchor.CENTER_LEFT, Color.WHITE);
        page.drawText("Order 2026-1187 · Sheet 1 of 1", regular, 11, right - 12, margin + 18, TextAnchor.CENTER_RIGHT, Color.WHITE);

        // A parts table at fixed columns; the descriptions are broken into lines by their measured width.
        List<Part> parts = List.of(
            new Part("CT-100", "Ceiling tube, galvanised steel, with pre-drilled holes for the suspension brackets", "2,450 mm", "12"),
            new Part("SB-20", "Suspension bracket, adjustable", "180 mm", "24"),
            new Part("EC-7", "End cap with rubber seal, to be fitted on site after the final alignment of the tube run", "–", "4"),
            new Part("CN-3", "Connector sleeve", "120 mm", "8"));
        double[] columns = {margin, margin + 90, margin + 400, margin + 500, margin + 560};
        double last = columns[columns.length - 1];
        double size = 10;
        double lineHeight = 13;
        double top = margin + 60.0;
        page.drawRectangle(columns[0], top, last - columns[0], 22, Assets.TINT, null, 1);
        String[] headers = {"Part no.", "Description", "Length", "Qty"};
        for (int index = 0; index < headers.length; index++) {
            page.drawText(headers[index], bold, size, index < 2 ? columns[index] + 6 : columns[index + 1] - 6, top + 11,
                index < 2 ? TextAnchor.CENTER_LEFT : TextAnchor.CENTER_RIGHT, null);
        }

        top += 22;
        for (Part part : parts) {
            List<String> lines = wrap(part.description(), regular, size, columns[2] - columns[1] - 12, canvas);
            double height = Math.max(22, lines.size() * lineHeight + 9);
            page.drawText(part.number(), bold, size, columns[0] + 6, top + 6, TextAnchor.TOP_LEFT, null);
            for (int line = 0; line < lines.size(); line++) {
                page.drawText(lines.get(line), regular, size, columns[1] + 6, top + 6 + line * lineHeight, TextAnchor.TOP_LEFT, null);
            }
            page.drawText(part.length(), regular, size, columns[3] - 6, top + 6, TextAnchor.TOP_RIGHT, null);
            page.drawText(part.quantity(), regular, size, columns[4] - 6, top + 6, TextAnchor.TOP_RIGHT, null);
            top += height;
            page.drawLine(columns[0], top, last, top, 0.5, Color.fromHex("9E9E9E"));
        }

        // The drawing beside the table, scaled from its pixel size.
        byte[] drawing = Assets.gradientPng(320, 200);
        ImageInfo info = ImageInfo.read(drawing);
        page.drawImage(drawing, last + 40, margin + 60, info.pixelWidth() * 1.5, info.pixelHeight() * 1.5);
        page.drawRectangle(last + 40, margin + 60, info.pixelWidth() * 1.5, info.pixelHeight() * 1.5, null, Color.BLACK, 0.5);

        Path pdf = output.resolve("pdf-data-sheet.pdf");
        try (OutputStream stream = Files.newOutputStream(pdf)) {
            canvas.write(stream);
        }
        Path html = output.resolve("pdf-data-sheet.html");
        try (OutputStream stream = Files.newOutputStream(html)) {
            canvas.writeHtml(stream, null);
        }
        if (fonts.families().isEmpty()) {
            System.out.println("    note: no narrow system font found; the sheet uses Helvetica.");
        }
        return List.of(pdf, html);
    }

    /** Breaks a text into lines that fit a width, word by word, with the canvas's own measurement. */
    private static List<String> wrap(String text, PdfCanvasFont font, double size, double width, PdfCanvas canvas) {
        List<String> lines = new ArrayList<>();
        String current = "";
        for (String word : text.split(" ")) {
            String candidate = current.isEmpty() ? word : current + " " + word;
            if (!current.isEmpty() && canvas.measureText(candidate, font, size) > width) {
                lines.add(current);
                current = word;
            } else {
                current = candidate;
            }
        }
        lines.add(current);
        return lines;
    }

    private static List<Path> htmlPreview(Path output) throws IOException {
        PortableDocument document = Showcase.invoiceDocument();
        PdfDocumentWriter writer = new PdfDocumentWriter();

        // The saved file and its preview: the HTML has the PDF's pages, line breaks and page numbers.
        Path pdf = output.resolve("pdf-html-preview.pdf");
        try (OutputStream stream = Files.newOutputStream(pdf)) {
            writer.write(document, stream);
        }
        Path preview = output.resolve("pdf-html-preview.html");
        try (OutputStream stream = Files.newOutputStream(preview)) {
            writer.writeHtml(document, stream, null, null);
        }

        // A fragment for an application's own page: the host styles the pages (shadow, gap) and zooms.
        ByteArrayOutputStream fragment = new ByteArrayOutputStream();
        writer.writeHtml(document, fragment, null, new PdfHtmlOptions().withOutput(HtmlOutput.FRAGMENT).withClassPrefix("doc-"));
        Path host = output.resolve("pdf-html-preview-host.html");
        Files.writeString(host, """
            <!DOCTYPE html>
            <html lang="en">
            <head>
            <meta charset="utf-8">
            <title>Host page with a document preview</title>
            <style>
            body { margin: 0; font-family: system-ui, sans-serif; background: #f4f4f4; }
            header { padding: 12px 24px; background: #2ba39a; color: #fff; }
            .preview { padding: 24px; zoom: 0.75; }
            .preview .doc-page { margin: 0 auto 24px; box-shadow: 0 2px 8px rgba(0, 0, 0, .25); }
            </style>
            </head>
            <body>
            <header>Invoice 2026-042 · preview</header>
            <div class="preview">
            %s
            </div>
            </body>
            </html>
            """.formatted(fragment.toString(StandardCharsets.UTF_8)));
        return List.of(pdf, preview, host);
    }

    private static List<Path> protect(Path output) throws IOException {
        PortableDocument document = PortableDocument.create().metadata("Salaries", null).heading("Salaries 2026").paragraph("Confidential.").build();

        Path pdf = output.resolve("pdf-encryption.pdf");
        DocumentWriter.write(document, pdf, new PdfWriteOptions()
            .withEncryption(new PdfEncryptionOptions().withUserPassword(Assets.PASSWORD).withPermissions(PdfPermissions.PRINT)));

        Path docx = output.resolve("pdf-encryption.docx");
        DocumentWriter.write(document, docx, new DocxWriteOptions().withEncryption(new DocxEncryptionOptions(Assets.PASSWORD)));
        System.out.println("    password of both files: " + Assets.PASSWORD);
        return List.of(pdf, docx);
    }

    private static PortableDocument form() {
        List<Block> blocks = List.of(
            new Heading(HeadingLevel.LEVEL1, new TextRun("Course registration")),
            new Paragraph(new TextRun("Name")),
            new FormField(FormFieldKind.TEXT, "name", cm(8), cm(0.8), null).withToolTip("Your full name"),
            new Paragraph(new TextRun("E-mail")),
            new FormField(FormFieldKind.TEXT, "email", cm(8), cm(0.8), null),
            new Paragraph(new TextRun("Course")),
            new FormField(FormFieldKind.DROP_DOWN, "course", cm(6), cm(0.8), List.of("Typography", "Layout", "Printing")).withValue("Typography"),
            new Paragraph(new TextRun("Send me the newsletter")),
            new FormField(FormFieldKind.CHECK_BOX, "newsletter", cm(0.6), cm(0.6), null),
            new Paragraph(new TextRun("Comments")),
            new FormField(FormFieldKind.TEXT, "comments", cm(14), cm(3), null).withMultiline(true));
        return new PortableDocument(new DocumentMetadata().withTitle("Form fields"), new Section(blocks));
    }

    private static Length cm(double value) {
        return Length.fromCentimeters(value);
    }

    private static List<Path> mergeAndSplit(Path output) throws IOException {
        Path first = output.resolve("pdf-merge-and-split.part1.pdf");
        Path second = output.resolve("pdf-merge-and-split.part2.pdf");
        DocumentWriter.write(Showcase.invoiceDocument(), first);
        DocumentWriter.write(Showcase.reportDocument(), second);

        Path merged = output.resolve("pdf-merge-and-split.merged.pdf");
        try (InputStream a = Files.newInputStream(first); InputStream b = Files.newInputStream(second);
            OutputStream target = Files.newOutputStream(merged)) {
            PdfPageOperations.merge(List.of(a, b), target);
        }

        // Pages 2 and 3 of the merged file: the first pages of the report.
        Path extracted = output.resolve("pdf-merge-and-split.pages-2-3.pdf");
        try (InputStream source = Files.newInputStream(merged); OutputStream target = Files.newOutputStream(extracted)) {
            PdfPageOperations.extract(source, 2, 3, target);
        }
        return List.of(first, second, merged, extracted);
    }

    private static List<Path> extractText(Path output) throws IOException {
        Path pdf = output.resolve("pdf-extract-text.pdf");
        DocumentWriter.write(Showcase.invoiceDocument(), pdf);

        // The plain reader gives one section per page with the text as paragraphs.
        ReadResult read = DocumentReader.read(pdf);
        List<String> lines = new ArrayList<>();
        List<Section> pages = read.document().sections();
        for (int page = 0; page < pages.size(); page++) {
            lines.add("--- page " + (page + 1) + " ---");
            for (Block block : pages.get(page).blocks()) {
                if (block instanceof Paragraph paragraph) {
                    lines.add(Basics.text(paragraph.inlines()));
                }
            }
        }
        Path text = output.resolve("pdf-extract-text.txt");
        Files.write(text, lines);
        return List.of(pdf, text);
    }
}
