package com.maganati.reglet.examples;

import com.maganati.reglet.Block;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Inline;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.pdf.PdfDocumentReader;
import com.maganati.reglet.pdf.PdfReadOptions;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** The first steps: create, write, read and convert documents. */
public final class Basics {
    private Basics() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("basics", "hello-world", "The smallest document: one paragraph, written as DOCX, ODT and PDF.",
                () -> PortableDocument.create().paragraph("Hello World!").build()),
            Example.of("basics", "one-model-four-formats", "One document model written to Word, LibreOffice, PDF and HTML.", Basics::oneModel)
                .withFormats("docx", "odt", "pdf", "html"),
            Example.of("basics", "document-properties", "Title, author, subject, keywords, language and dates of a document.", Basics::properties),
            Example.run("basics", "read-a-document", "Reads a DOCX, walks through its blocks and writes what it found.", Basics::read),
            Example.run("basics", "convert-docx-to-pdf", "Opens a Word document and saves it as PDF in one call each.", Basics::convert),
            Example.run("basics", "pdf-to-docx", "Turns a PDF back into an editable document: headings, lists, tables and formulas.", Basics::pdfToDocx));
    }

    private static PortableDocument oneModel() {
        return PortableDocument.create()
            .metadata("One model, four formats", null)
            .heading("One model, four formats")
            .paragraph(p -> p.text("The same ").bold("PortableDocument")
                .text(" is written as DOCX for Word, ODT for LibreOffice, PDF for print and HTML for the web."))
            .bulletList("Write once.", "Choose the format by file extension.", "Get a list of everything a format cannot show.")
            .table(t -> t.header("Format", "Opens in").row("DOCX", "Microsoft Word").row("ODT", "LibreOffice")
                .row("PDF", "Any PDF viewer").row("HTML", "Any web browser"))
            .build();
    }

    private static PortableDocument properties() {
        return PortableDocument.create()
            .metadata("Quarterly figures", "Reglet examples", "How document properties are set",
                List.of("properties", "metadata", "example"), "en-GB", OffsetDateTime.of(2026, 1, 15, 9, 0, 0, 0, ZoneOffset.UTC))
            .heading("Document properties")
            .paragraph("Open File > Properties in Word, LibreOffice or your PDF viewer to see the title, author, subject and keywords of this file.")
            .build();
    }

    private static List<Path> read(Path output) throws IOException {
        // Something to read: a small report written to a DOCX first.
        Path source = output.resolve("basics-read-a-document.source.docx");
        DocumentWriter.write(
            PortableDocument.create()
                .heading("Site visit")
                .paragraph("The roof is finished; the windows arrive next week.")
                .bulletList("Scaffolding until Friday", "Electrician on Monday")
                .table(t -> t.header("Trade", "Done").row("Roof", "100 %").row("Windows", "0 %"))
                .build(),
            source);

        ReadResult result = DocumentReader.read(source);
        List<String> lines = new ArrayList<>();
        lines.add("Read " + source.getFileName() + ": " + result.warnings().size() + " warning(s).");
        for (Block block : result.document().sections().stream().flatMap(section -> section.blocks().stream()).toList()) {
            lines.add(switch (block) {
                case Heading heading -> "Heading level " + (heading.level().ordinal() + 1) + ": " + text(heading.inlines());
                case Paragraph paragraph -> "Paragraph: " + text(paragraph.inlines());
                case ListBlock list -> "List with " + list.items().size() + " items";
                case TableBlock table -> "Table with " + table.rows().size() + " rows and " + table.rows().get(0).cells().size() + " columns";
                default -> block.getClass().getSimpleName();
            });
        }

        Path report = output.resolve("basics-read-a-document.txt");
        Files.write(report, lines);
        return List.of(source, report);
    }

    /** The plain text of the text runs. */
    static String text(List<Inline> inlines) {
        return inlines.stream().filter(TextRun.class::isInstance).map(inline -> ((TextRun) inline).text()).collect(Collectors.joining());
    }

    private static List<Path> convert(Path output) throws IOException {
        Path docx = output.resolve("basics-convert-docx-to-pdf.docx");
        DocumentWriter.write(Showcase.reportDocument(), docx);

        // The conversion: read any supported format, write any supported format.
        Path pdf = output.resolve("basics-convert-docx-to-pdf.pdf");
        ReadResult read = DocumentReader.read(docx);
        DocumentWriter.write(read.document(), pdf);
        return List.of(docx, pdf);
    }

    private static List<Path> pdfToDocx(Path output) throws IOException {
        Path pdf = output.resolve("basics-pdf-to-docx.pdf");
        DocumentWriter.write(Showcase.reportDocument(), pdf);

        // Structure recovery is a guess from the positions on the page, so it is switched on explicitly.
        ReadResult recovered;
        try (InputStream stream = Files.newInputStream(pdf)) {
            recovered = new PdfDocumentReader().read(stream, new PdfReadOptions().withRecoverStructure(true).withRecoverFormulas(true));
        }
        Path docx = output.resolve("basics-pdf-to-docx.docx");
        DocumentWriter.write(recovered.document(), docx);
        return List.of(pdf, docx);
    }
}
