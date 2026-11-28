package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Inline;
import com.maganati.reglet.PageFrame;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.PageTemplate;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.Watermark;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Ports of GoldenChecks and TemplateGoldenChecks: the normalized XML of DOCX and ODT and the PDF summary, compared with the
 * golden files of the C# suite (tests/Reglet.CompatibilityTests/fixtures/golden).
 */
class GoldenTest {
    private static String golden(String name) {
        String text = new String(Internals.resource("golden/" + name + ".golden.txt"), StandardCharsets.UTF_8);
        return text.replace("\r\n", "\n");
    }

    private static String normalize(String xml) {
        return xml.replaceAll(">\\s+<", "><").strip();
    }

    private static int pages(String latin) {
        return latin.split("/Type /Page ", -1).length - 1;
    }

    private static String pdfSummary(byte[] pdf) {
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        Matcher matcher = Pattern.compile("/BaseFont /([A-Za-z0-9\\-]+)").matcher(latin);
        TreeSet<String> fonts = new TreeSet<>();
        while (matcher.find()) {
            fonts.add(matcher.group(1));
        }
        return "pages=" + pages(latin) + "; fonts=" + String.join(",", fonts) + "; text=" + PdfStreams.extractText(pdf);
    }

    /** C# StringBuilder.AppendLine on macOS/Linux: "\n". */
    private static String summarize(PortableDocument document) {
        return "# DOCX word/document.xml\n" + normalize(Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml")) + "\n"
                + "# ODT content.xml\n" + normalize(Packages.readText(Packages.write(document, DocumentFormat.ODT), "content.xml")) + "\n"
                + "# PDF\n" + pdfSummary(Packages.write(document, DocumentFormat.PDF)) + "\n";
    }

    @TestFactory
    List<DynamicTest> renderFixturesMatchTheGoldenFiles() {
        return RenderFixtures.all().entrySet().stream().map((Map.Entry<String, PortableDocument> entry) -> DynamicTest.dynamicTest(entry.getKey(),
                () -> assertEquals(golden(entry.getKey()), summarize(entry.getValue())))).toList();
    }

    private static PortableDocument templateSource() {
        return PortableDocument.create().heading("{{Title}}", 1).paragraph(p -> p.text("Date: ").bold("{{Date}}")).paragraph("{{Content}}").build();
    }

    private static PortableDocument templateBody() {
        return PortableDocument.create().paragraph("First paragraph").bulletList("Windows", "macOS").build();
    }

    private static DocumentTemplate bound(byte[] template) {
        return DocumentTemplate.fromBytes(template).body("Content").bind("Title", new Paragraph(new TextRun("Monthly report"))).bindText("Date", "1. October 2026");
    }

    @TestFactory
    List<DynamicTest> templatesMatchTheGoldenFiles() {
        return List.of(DynamicTest.dynamicTest("template-docx", () -> {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            new DocxDocumentWriter().write(templateBody(), buffer, DocxWriteOptions.DEFAULT.withTemplate(bound(Packages.write(templateSource(), DocumentFormat.DOCX))));
            assertEquals(golden("template-docx"), normalize(Packages.readText(buffer.toByteArray(), "word/document.xml")));
        }), DynamicTest.dynamicTest("template-odt", () -> {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            new OdtDocumentWriter().write(templateBody(), buffer, OdtWriteOptions.DEFAULT.withTemplate(bound(Packages.write(templateSource(), DocumentFormat.ODT))));
            assertEquals(golden("template-odt"), normalize(Packages.readText(buffer.toByteArray(), "content.xml")));
        }), DynamicTest.dynamicTest("template-pdf", () -> assertEquals(golden("template-pdf"), templatePdf())));
    }

    private static String templatePdf() throws IOException {
        PageTemplate template = new PageTemplate().withHeader(new HeaderFooter(new Paragraph(new TextRun("Header"))))
                .withFooter(new HeaderFooter(new Paragraph(List.<Inline>of(new TextRun("Page "), new PageNumberField())))).withWatermark(new Watermark("ENTWURF"))
                .withPageFrame(new PageFrame());
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().paragraph("Content of the page").build(), buffer, PdfWriteOptions.DEFAULT.withPageTemplate(template));
        byte[] bytes = buffer.toByteArray();
        String latin = new String(bytes, StandardCharsets.ISO_8859_1);
        return "pages=" + pages(latin) + "; extgstate=" + (latin.contains("/ExtGState") ? "yes" : "no") + "; frame="
                + (PdfStreams.decompress(bytes).contains(" re\nS\n") ? "yes" : "no") + "; text=" + PdfStreams.extractText(bytes);
    }
}
