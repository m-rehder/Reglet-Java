package com.maganati.reglet.examples;

import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.validation.DocumentValidator;
import com.maganati.reglet.validation.ValidationReport;
import com.maganati.reglet.ods.OdsWorkbookReader;
import com.maganati.reglet.xlsx.XlsxWorkbookReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The Reglet example gallery: from "Hello World" to complete business documents.
 *
 * <pre>
 * Gallery --list                 list all examples
 * Gallery                        run all
 * Gallery tables --out ./out     one category (or one example by name)
 * </pre>
 *
 * Every file written is read back, so a broken example cannot pass silently.
 */
public final class Gallery {
    private Gallery() {}

    /** All examples, in the order of the gallery. */
    public static List<Example> all() {
        return Stream.of(Basics.all(), Text.all(), Layout.all(), Tables.all(), Graphics.all(), Collaboration.all(),
            Automation.all(), Pdf.all(), Workbooks.all(), Validation.all(), Showcase.all()).flatMap(List::stream).toList();
    }

    /** Runs the gallery from the command line. */
    public static void main(String[] args) throws IOException {
        System.exit(run(args, all()));
    }

    /** Runs the chosen examples and returns the exit code. */
    public static int run(String[] args, List<Example> all) throws IOException {
        Path output = Path.of(System.getProperty("java.io.tmpdir"), "reglet-examples");
        String filter = null;
        for (int index = 0; index < args.length; index++) {
            if (args[index].equals("--out") && index + 1 < args.length) {
                output = Path.of(args[++index]);
            } else if (args[index].equals("--list")) {
                Map<String, List<Example>> groups = new LinkedHashMap<>();
                all.forEach(example -> groups.computeIfAbsent(example.category(), key -> new ArrayList<>()).add(example));
                groups.forEach((category, examples) -> {
                    System.out.println(category);
                    examples.forEach(example -> System.out.printf("  %-28s %s%n", example.name(), example.description()));
                });
                return 0;
            } else {
                filter = args[index];
            }
        }

        String chosenFilter = filter;
        List<Example> chosen = all.stream()
            .filter(example -> chosenFilter == null || example.category().equals(chosenFilter) || example.name().equals(chosenFilter))
            .toList();
        if (chosen.isEmpty()) {
            System.err.println("No example or category '" + filter + "'. Use --list to see them.");
            return 1;
        }

        Files.createDirectories(output);
        DocumentValidator validator = new DocumentValidator();
        for (Example example : chosen) {
            System.out.println(example.category() + "/" + example.name() + ": " + example.description());
            List<Path> files;
            if (example.action() != null) {
                files = example.action().run(output);
            } else {
                PortableDocument document = example.document().get();
                files = new ArrayList<>();
                for (String extension : example.formats()) {
                    Path path = output.resolve(example.fileName() + "." + extension);
                    WriteResult result = DocumentWriter.write(document, path, example.optionsFor() != null ? example.optionsFor().apply(extension) : null);
                    for (WriteWarning warning : result.warnings()) {
                        System.out.println("    note: " + warning.message());
                    }
                    files.add(path);
                }
            }
            for (Path path : files) {
                System.out.println("  " + path.getFileName());
                check(path, validator);
            }
        }
        System.out.println("Done: " + chosen.size() + " example(s) in " + output);
        return 0;
    }

    private static void check(Path path, DocumentValidator validator) throws IOException {
        String name = path.getFileName().toString();
        String extension = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (List.of("docx", "odt", "pdf", "xlsx").contains(extension)) {
            // Every file the gallery writes must pass the validator (a protected file only its first checks).
            try (InputStream input = Files.newInputStream(path)) {
                ValidationReport report = validator.validate(input);
                if (!report.isValid()) {
                    throw new IllegalStateException(name + " is not valid: " + report.errors());
                }
            }
        }
        if (extension.equals("xlsx")) {
            try (InputStream input = Files.newInputStream(path)) {
                new XlsxWorkbookReader().read(input);
            }
        }
        if (extension.equals("ods")) {
            try (InputStream input = Files.newInputStream(path)) {
                new OdsWorkbookReader().read(input);
            }
        }
        DocumentFormat format = switch (extension) {
            case "docx" -> DocumentFormat.DOCX;
            case "odt" -> DocumentFormat.ODT;
            case "pdf" -> DocumentFormat.PDF;
            case "html" -> DocumentFormat.HTML;
            default -> null;
        };
        if (format != null) {
            // The protected examples share one password; an unprotected file ignores it.
            try (InputStream input = Files.newInputStream(path)) {
                DocumentReader.read(input, format, Assets.PASSWORD);
            }
        }
    }
}
