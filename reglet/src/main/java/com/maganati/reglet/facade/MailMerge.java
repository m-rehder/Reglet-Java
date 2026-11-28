package com.maganati.reglet.facade;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Mail merge: binds a template with data rows and writes one document per row. */
public final class MailMerge {
    private MailMerge() {}

    /**
     * Binds each row and writes one document per row into {@code directory}. Only DOCX and ODT templates are supported
     * (PDF uses page templates). The files are named {@code merge-001.docx} and so on; a file with that name in the
     * directory is replaced.
     *
     * @return the paths of the written documents, in row order
     * @throws UnsupportedFeatureException the format is not DOCX or ODT
     */
    public static List<Path> merge(DocumentTemplate template, Iterable<? extends Map<String, String>> rows, Path directory, DocumentFormat format)
            throws IOException {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(directory, "directory");
        if (directory.toString().isBlank()) {
            throw new IllegalArgumentException("The value cannot be an empty string or composed entirely of whitespace.");
        }
        String extension = switch (Objects.requireNonNull(format, "format")) {
            case DOCX -> "docx";
            case ODT -> "odt";
            default -> throw new UnsupportedFeatureException("Mail merge is only supported for DOCX and ODT templates.");
        };
        Files.createDirectories(directory);
        List<Path> paths = new ArrayList<>();
        int index = 0;
        for (Map<String, String> row : rows) {
            Cancellation.check();
            index++;
            // A column whose name cannot be a placeholder has nothing to fill.
            Map<String, String> columns = new LinkedHashMap<>();
            row.forEach((name, value) -> {
                if (DocumentTemplate.isValidName(name)) {
                    columns.put(name, value);
                }
            });
            DocumentTemplate bound = template.bind(columns);
            WriteOptions<?> options = format == DocumentFormat.DOCX ? DocxWriteOptions.DEFAULT.withTemplate(bound) : OdtWriteOptions.DEFAULT.withTemplate(bound);
            PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of()));
            Path path = directory.resolve(String.format("merge-%03d.%s", index, extension));
            DocumentWriter.write(document, path, options);
            paths.add(path);
        }
        return paths;
    }
}
