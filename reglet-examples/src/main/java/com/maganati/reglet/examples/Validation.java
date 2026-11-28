package com.maganati.reglet.examples;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ValidationIssue;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.validation.DocumentValidator;
import com.maganati.reglet.validation.ValidationReport;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** The document validator (module reglet-validation). */
public final class Validation {
    private Validation() {}

    /** The examples of this category. */
    public static List<Example> all() {
        return List.of(Example.run("validation", "validate-files",
            "Checks a DOCX, ODT, PDF and XLSX for what Word, LibreOffice and PDF readers reject, and finds a planted fault.", Validation::validate));
    }

    private static List<Path> validate(Path output) throws IOException {
        PortableDocument document = PortableDocument.create()
            .heading("Delivery note")
            .paragraph("Two items, one parcel.")
            .table(table -> table.header("Item", "Quantity").row("Monitor arm", "4").row("Docking station", "4"))
            .build();

        Map<String, byte[]> files = new LinkedHashMap<>();
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            DocumentWriter.write(document, buffer, format);
            files.put("delivery-note." + format.name().toLowerCase(Locale.ROOT), buffer.toByteArray());
        }

        Workbook workbook = new Workbook();
        workbook.addWorksheet("Items").cell("A1").setValue("Monitor arm");
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new XlsxWorkbookWriter().write(workbook, buffer);
        files.put("items.xlsx", buffer.toByteArray());

        // A planted fault: an element Word does not know, in the body of the DOCX.
        files.put("broken.docx", plant(files.get("delivery-note.docx"), "word/document.xml", "<w:body>", "<w:body><w:unknown/>"));

        DocumentValidator validator = new DocumentValidator();
        StringBuilder report = new StringBuilder();
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            ValidationReport result = validator.validate(new ByteArrayInputStream(file.getValue()));
            report.append(file.getKey()).append(": ").append(result.format()).append(", ").append(result.isValid() ? "valid" : "not valid").append('\n');
            for (ValidationIssue issue : result.issues()) {
                report.append("  ").append(issue).append('\n');
            }
        }
        Path path = output.resolve("validation-validate-files.txt");
        Files.writeString(path, report);
        return List.of(path);
    }

    /** Copies a ZIP package and replaces a text in one of its parts. */
    private static byte[] plant(byte[] zipPackage, String part, String find, String replace) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipInputStream source = new ZipInputStream(new ByteArrayInputStream(zipPackage)); ZipOutputStream target = new ZipOutputStream(buffer)) {
            for (ZipEntry entry = source.getNextEntry(); entry != null; entry = source.getNextEntry()) {
                byte[] data = source.readAllBytes();
                if (entry.getName().equals(part)) {
                    data = new String(data, StandardCharsets.UTF_8).replace(find, replace).getBytes(StandardCharsets.UTF_8);
                }
                target.putNextEntry(new ZipEntry(entry.getName()));
                target.write(data);
                target.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}
