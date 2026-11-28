package com.maganati.reglet.examples;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentSearch;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextQuery;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.facade.MailMerge;
import com.maganati.reglet.facade.MergeDataSource;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Automation: find and replace, templates with placeholders and mail merge. */
public final class Automation {
    private Automation() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(
            Example.of("automation", "find-and-replace", "Replaces placeholders like %NAME% in a finished document.", Automation::findAndReplace),
            Example.run("automation", "template", "Fills a Word template: text fields and a table that grows with its data.", Automation::template),
            Example.run("automation", "mail-merge", "One letter per row of a CSV list, each written as its own file.", Automation::mailMerge));
    }

    private static PortableDocument findAndReplace() {
        PortableDocument letter = PortableDocument.create()
            .metadata("Find and replace", null)
            .paragraph("Dear %NAME%,")
            .paragraph("your parcel %PARCEL% left our warehouse in %CITY% today.")
            .build();

        // The model is immutable: every replacement returns a new document.
        String[][] replacements = {{"%NAME%", "Ms Jansen"}, {"%PARCEL%", "RG-48213"}, {"%CITY%", "Bremen"}};
        for (String[] replacement : replacements) {
            letter = DocumentSearch.replace(letter, new TextQuery(replacement[0]), replacement[1]);
        }
        return letter;
    }

    private static List<Path> template(Path output) throws IOException {
        // A template is an ordinary document with {{placeholders}}; here it is written by Reglet itself.
        Path templatePath = output.resolve("automation-template.template.docx");
        DocumentWriter.write(
            PortableDocument.create()
                .heading("Delivery note {{Number}}")
                .paragraph("Customer: {{Customer}}")
                .table(t -> t.header("Article", "Quantity").row("{{Items}}{{Article}}", "{{Quantity}}"))
                .paragraph("Delivered on {{Date}}.")
                .build(),
            templatePath);

        List<Map<String, String>> items = List.of(
            Map.of("Article", "Desk lamp", "Quantity", "2"),
            Map.of("Article", "Office chair", "Quantity", "1"),
            Map.of("Article", "Cable set", "Quantity", "5"));
        DocumentTemplate template = DocumentTemplate.fromBytes(Files.readAllBytes(templatePath))
            .bindText("Number", "LS-2026-117")
            .bindText("Customer", "Harbour Books Ltd")
            .bindText("Date", "20 March 2026")
            .repeatRows("Items", items);

        Path filled = output.resolve("automation-template.docx");
        PortableDocument empty = new PortableDocument(new DocumentMetadata().withTitle("Delivery note"), new Section(List.of()));
        DocumentWriter.write(empty, filled, new DocxWriteOptions().withTemplate(template));
        return List.of(templatePath, filled);
    }

    private static List<Path> mailMerge(Path output) throws IOException {
        Path templatePath = output.resolve("automation-mail-merge.template.docx");
        DocumentWriter.write(
            PortableDocument.create()
                .paragraph("{{Name}}")
                .paragraph("{{Street}}")
                .paragraph("{{City}}")
                .paragraph("Dear {{Name}},")
                .paragraph("thank you for your order {{Order}}. It will arrive on {{Date}}.")
                .paragraph("Kind regards")
                .build(),
            templatePath);

        // Data from CSV (also available: JSON, XML and Excel workbooks).
        String csv = """
            Name,Street,City,Order,Date
            Ms Jansen,Am Markt 3,28195 Bremen,A-1001,24 March
            Mr Okafor,12 Quay Street,Dublin 2,A-1002,25 March
            Ms Rossi,Via Roma 8,20121 Milano,A-1003,26 March
            """;
        List<Map<String, String>> rows = MergeDataSource.fromCsv(new StringReader(csv));

        Path directory = output.resolve("automation-mail-merge");
        Files.createDirectories(directory);
        List<Path> letters = MailMerge.merge(DocumentTemplate.fromBytes(Files.readAllBytes(templatePath)), rows, directory, DocumentFormat.DOCX);
        List<Path> files = new ArrayList<>(List.of(templatePath));
        files.addAll(letters);
        return files;
    }
}
