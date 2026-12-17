package com.maganati.reglet.mcp;

import com.maganati.reglet.Block;
import com.maganati.reglet.CellRange;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.ValidationIssue;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetCell;
import com.maganati.reglet.WriteOptions;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.css.HtmlPdfWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.imaging.DocumentPageImages;
import com.maganati.reglet.imaging.DocumentRasterizer;
import com.maganati.reglet.imaging.PdfPageImage;
import com.maganati.reglet.imaging.PdfRasterOptions;
import com.maganati.reglet.imaging.PdfRasterizer;
import com.maganati.reglet.imaging.XpsDocumentWriter;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.markdown.MarkdownDocumentReader;
import com.maganati.reglet.odt.OdtWriteOptions;
import com.maganati.reglet.pdf.PdfPageOperations;
import com.maganati.reglet.validation.DocumentValidator;
import com.maganati.reglet.validation.ValidationReport;
import com.maganati.reglet.ods.OdsWorkbookReader;
import com.maganati.reglet.ods.OdsWorkbookWriter;
import com.maganati.reglet.xlsx.XlsxWorkbookReader;
import com.maganati.reglet.xlsx.XlsxWorkbookWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** The tools of the Reglet MCP server (ADR-0045). Every path is checked by {@link PathPolicy}. */
public final class DocumentTools {
    static final int DEFAULT_MAX_CHARACTERS = 20_000;
    private static final int MAX_CHARACTERS_LIMIT = 1_000_000;
    private static final int MAX_COLUMNS = 200;
    private static final int MAX_MERGE_INPUTS = 200;
    private static final long MAX_INPUT_BYTES = 512L * 1024 * 1024;
    private static final Pattern FLOAT = Pattern.compile("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?");

    private final PathPolicy paths;

    public DocumentTools(PathPolicy paths) {
        this.paths = Objects.requireNonNull(paths, "paths");
    }

    /** One sheet of {@code create_workbook}: the name and the rows, each a list of cell values as text. */
    public record SheetInput(String name, List<List<String>> rows) {}

    /** {@code create_document}. */
    public String createDocument(String outputPath, String markdown, String title, boolean overwrite) {
        Path path = paths.writable(outputPath, overwrite);
        byte[] source = (markdown != null ? markdown : "").getBytes(StandardCharsets.UTF_8);
        PortableDocument read = guard(() -> new MarkdownDocumentReader().read(new ByteArrayInputStream(source))).document();
        PortableDocument document = NetChar.isNullOrWhiteSpace(title) ? read : read.withMetadata(read.metadata().withTitle(title));
        DocumentFormat format = guard(() -> DocumentWriter.formatFromPath(path.toString()));
        WriteResult result = writeFile(path, stream -> DocumentWriter.write(document, stream, format));
        return written(path, result);
    }

    /** {@code convert_document}. */
    public String convertDocument(String inputPath, String outputPath, boolean overwrite) {
        Path input = paths.existing(inputPath);
        Path output = paths.writable(outputPath, overwrite);
        if (isHtml(input) && output.toString().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            WriteResult laidOut = writeFile(output, stream -> htmlToPdf(input, stream));
            return "Wrote " + output + " (HTML laid out with CSS)." + notes(laidOut.warnings().stream().map(warning -> "layout: " + warning.message()).toList());
        }
        ReadResult read = guard(() -> DocumentReader.read(input));
        // XPS lies outside the facade's formats: it is written through the PDF layout (reglet-imaging).
        boolean xps = output.toString().toLowerCase(Locale.ROOT).endsWith(".xps");
        DocumentFormat format = xps ? null : guard(() -> DocumentWriter.formatFromPath(output.toString()));
        WriteResult result = writeFile(output, stream -> xps ? new XpsDocumentWriter().write(read.document(), stream) : DocumentWriter.write(read.document(), stream, format));
        List<String> notes = new ArrayList<>();
        read.warnings().forEach(warning -> notes.add("read: " + warning.message()));
        result.warnings().forEach(warning -> notes.add("write: " + warning.message()));
        return "Wrote " + output + "." + notes(notes);
    }

    /** {@code read_document}. */
    public String readDocument(String path, int maxCharacters) {
        Path input = paths.existing(path);
        ReadResult read = guard(() -> DocumentReader.read(input));
        return DocumentText.of(read.document(), Math.clamp(maxCharacters, 100, MAX_CHARACTERS_LIMIT));
    }

    /** {@code fill_template}. */
    public String fillTemplate(String templatePath, String outputPath, Map<String, String> values, boolean overwrite) {
        Path template = paths.existing(templatePath);
        Path output = paths.writable(outputPath, overwrite);
        DocumentFormat format = guard(() -> DocumentWriter.formatFromPath(template.toString()));
        if ((format != DocumentFormat.DOCX && format != DocumentFormat.ODT) || guard(() -> DocumentWriter.formatFromPath(output.toString())) != format) {
            throw new McpException("A template is a .docx or .odt file, and the output has the same format.");
        }
        if (guard(() -> Files.size(template)) > MAX_INPUT_BYTES) {
            throw new McpException("The template is larger than " + (MAX_INPUT_BYTES / (1024 * 1024)) + " MB.");
        }
        DocumentTemplate bound = guard(() -> DocumentTemplate.fromBytes(Files.readAllBytes(template)).bind(new LinkedHashMap<>(values != null ? values : Map.of())));
        WriteOptions<?> options = format == DocumentFormat.DOCX ? DocxWriteOptions.DEFAULT.withTemplate(bound) : OdtWriteOptions.DEFAULT.withTemplate(bound);
        PortableDocument empty = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of()));
        WriteResult result = writeFile(output, stream -> DocumentWriter.write(empty, stream, format, options));
        return written(output, result);
    }

    /** {@code validate_file}. */
    public String validateFile(String path) {
        Path input = paths.existing(path);
        ValidationReport report = guard(() -> {
            try (InputStream stream = ReaderGuard.open(input)) {
                return new DocumentValidator().validate(stream);
            }
        });
        int errors = report.errors().size();
        StringBuilder text = new StringBuilder(report.format() + ": " + (report.isValid() ? "valid" : "not valid") + ", " + errors + " error(s), "
                + (report.issues().size() - errors) + " warning(s).");
        for (ValidationIssue issue : report.issues()) {
            text.append('\n').append(issue);
        }
        if (report.truncated()) {
            text.append("\n(more findings were not collected)");
        }
        return text.toString();
    }

    /** {@code read_workbook}. */
    public String readWorkbook(String path, int maxRows, int maxCharacters) {
        Path input = paths.existing(path);
        Workbook workbook = guard(() -> {
            try (InputStream stream = ReaderGuard.open(input)) {
                return isOds(input) ? new OdsWorkbookReader().read(stream) : new XlsxWorkbookReader().read(stream);
            }
        });
        int limit = Math.clamp(maxRows, 1, 100_000);
        int characters = Math.clamp(maxCharacters, 100, MAX_CHARACTERS_LIMIT);
        StringBuilder text = new StringBuilder();
        for (Worksheet sheet : workbook.worksheets()) {
            // Long cells, many sheets: nothing is built beyond what is returned.
            if (text.length() > characters) {
                break;
            }
            text.append("## ").append(sheet.name()).append('\n');
            TreeMap<Integer, Map<Integer, WorksheetCell>> rows = new TreeMap<>();
            for (WorksheetCell cell : sheet.cells()) {
                rows.computeIfAbsent(cell.row(), ignored -> new TreeMap<>()).put(cell.column(), cell);
            }
            boolean cut = false;
            int shown = 0;
            for (Map.Entry<Integer, Map<Integer, WorksheetCell>> row : rows.entrySet()) {
                if (shown++ == limit || text.length() > characters) {
                    break;
                }
                Map<Integer, WorksheetCell> cells = row.getValue();
                int last = ((TreeMap<Integer, WorksheetCell>) cells).lastKey();
                if (last > MAX_COLUMNS) {
                    cut = true;
                    last = MAX_COLUMNS;
                }
                List<String> values = new ArrayList<>();
                for (int column = 1; column <= last; column++) {
                    WorksheetCell cell = cells.get(column);
                    values.add(cell != null ? shown(cell) : "");
                }
                text.append(row.getKey()).append('\t').append(String.join("\t", values)).append('\n');
            }
            if (rows.size() > limit) {
                text.append("[… ").append(rows.size() - limit).append(" more rows]\n");
            }
            if (cut) {
                text.append("[columns after ").append(MAX_COLUMNS).append(" are not shown]\n");
            }
            text.append('\n');
        }
        return text.length() > characters ? text.substring(0, characters) + "\n\n[… cut at " + characters + " characters]" : DocumentText.trimEnd(text.toString());
    }

    private static String shown(WorksheetCell cell) {
        String text = cell.formula() != null && cell.value() == null ? "=" + cell.formula() : cell.formattedText(Locale.ROOT);
        return text.replace('\t', ' ').replace('\n', ' ');
    }

    /** {@code create_workbook}. */
    public String createWorkbook(String outputPath, List<SheetInput> sheets, boolean header, boolean overwrite) {
        Path path = paths.writable(outputPath, overwrite);
        boolean ods = isOds(path);
        if (!ods && !path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            throw new McpException("A workbook is written as .xlsx or .ods.");
        }
        if (sheets == null || sheets.isEmpty()) {
            throw new McpException("A workbook needs at least one sheet.");
        }
        Workbook workbook = new Workbook();
        for (SheetInput input : sheets) {
            Worksheet sheet = guard(() -> workbook.addWorksheet(input.name() != null ? input.name() : ""));
            List<List<String>> rows = input.rows() != null ? input.rows() : List.of();
            for (int row = 0; row < rows.size(); row++) {
                List<String> cells = rows.get(row) != null ? rows.get(row) : List.of();
                for (int column = 0; column < cells.size(); column++) {
                    WorksheetCell cell = sheet.cell(row + 1, column + 1);
                    String value = cells.get(column) != null ? cells.get(column) : "";
                    Double number = number(value);
                    if (value.startsWith("=") && value.length() > 1) {
                        cell.setFormula(value);
                    } else if (number != null) {
                        cell.setValue(number);
                    } else if (!value.isEmpty()) {
                        guard(() -> {
                            cell.setValue(value);
                            return null;
                        });
                    }
                }
            }
            int columns = rows.stream().mapToInt(cells -> cells != null ? cells.size() : 0).max().orElse(0);
            for (int column = 1; column <= columns; column++) {
                int index = column - 1;
                int widest = rows.stream().mapToInt(cells -> cells != null && cells.size() > index && cells.get(index) != null ? cells.get(index).length() : 0).max().orElse(0);
                sheet.columnWidths().put(column, (double) Math.clamp(widest + 2, 8, 60));
            }
            if (header && !rows.isEmpty() && columns > 0) {
                sheet.setStyle(new CellRange(1, 1, 1, columns).toString(), style -> style.withFont(style.font().withBold(true)).withFill(Color.fromHex("D9D9D9")));
                sheet.setPageSetup(sheet.pageSetup().withRepeatRows(new SheetPageSetup.Rows(1, 1)).withFitToPagesWide(1).withFitToPagesTall(0));
            }
        }
        WriteResult result = writeFile(path, stream -> ods
                ? new OdsWorkbookWriter().write(workbook, stream)
                : new XlsxWorkbookWriter().write(workbook, stream));
        return written(path, result);
    }

    private static boolean isOds(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".ods");
    }

    /** The output path, refused unless it names a file of the kind the tool writes (not a script or a dot file). */
    private static Path withExtension(Path output, String extension) {
        String name = output.getFileName().toString();
        if (name.length() <= extension.length() || !name.toLowerCase(Locale.ROOT).endsWith(extension)) {
            throw new McpException("The output file must end in " + extension + ".");
        }
        return output;
    }

    /** {@code merge_pdfs}. */
    public String mergePdfs(List<String> inputPaths, String outputPath, boolean overwrite) {
        if (inputPaths == null || inputPaths.isEmpty() || inputPaths.size() > MAX_MERGE_INPUTS) {
            throw new McpException("Merge 1 to " + MAX_MERGE_INPUTS + " PDFs.");
        }
        List<Path> inputs = inputPaths.stream().map(paths::existing).toList();
        Path output = withExtension(paths.writable(outputPath, overwrite), ".pdf");
        List<InputStream> streams = new ArrayList<>();
        try {
            for (Path input : inputs) {
                streams.add(guard(() -> ReaderGuard.open(input)));
            }
            writeFile(output, destination -> {
                PdfPageOperations.merge(streams, destination);
                return WriteResult.EMPTY;
            });
        } finally {
            for (InputStream stream : streams) {
                try {
                    stream.close();
                } catch (IOException ignored) {
                    // reading is done
                }
            }
        }
        return "Wrote " + output + ".";
    }

    /** {@code extract_pdf_pages}. */
    public String extractPdfPages(String inputPath, String pages, String outputPath, boolean overwrite) {
        Path input = paths.existing(inputPath);
        Path output = withExtension(paths.writable(outputPath, overwrite), ".pdf");
        List<Integer> list = pageList(pages);
        writeFile(output, destination -> {
            try (InputStream source = ReaderGuard.open(input)) {
                PdfPageOperations.extract(source, list, destination);
            }
            return WriteResult.EMPTY;
        });
        return "Wrote " + output + " (" + list.size() + " page(s)).";
    }

    /** {@code render_page}. */
    public String renderPage(String inputPath, String outputPath, int page, double resolution, boolean overwrite) {
        Path input = paths.existing(inputPath);
        Path output = withExtension(paths.writable(outputPath, overwrite), ".png");
        if (!(resolution >= 1 && resolution <= 600)) {
            throw new McpException("The resolution must be between 1 and 600 pixels an inch.");
        }
        if (page < 1) {
            throw new McpException("The page is counted from 1.");
        }
        PdfRasterOptions options = new PdfRasterOptions().withResolution(resolution);
        List<String> notes = new ArrayList<>();
        PdfPageImage image;
        if (guard(() -> DocumentReader.formatFromPath(input.toString())) == DocumentFormat.PDF) {
            image = guard(() -> {
                try (InputStream source = ReaderGuard.open(input)) {
                    return PdfRasterizer.renderPage(source, page, options);
                }
            });
        } else if (isHtml(input)) {
            // The page as convert_document writes it: the CSS layout.
            ByteArrayOutputStream pdf = new ByteArrayOutputStream();
            guard(() -> htmlToPdf(input, pdf)).warnings().forEach(warning -> notes.add("layout: " + warning.message()));
            image = guard(() -> PdfRasterizer.renderPage(new ByteArrayInputStream(pdf.toByteArray()), page, options));
        } else {
            ReadResult read = guard(() -> DocumentReader.read(input));
            DocumentPageImages drawn = guard(() -> DocumentRasterizer.renderPage(read.document(), page, options, null));
            image = drawn.pages().get(0);
            read.warnings().forEach(warning -> notes.add("read: " + warning.message()));
            drawn.warnings().forEach(warning -> notes.add("layout: " + warning.message()));
        }
        writeFile(output, destination -> {
            destination.write(image.png());
            return WriteResult.EMPTY;
        });
        image.warnings().forEach(warning -> notes.add(warning.message()));
        return "Wrote " + output + " (" + image.width() + " × " + image.height() + " pixels)." + notes(notes);
    }

    private static boolean isHtml(Path path) {
        String name = path.toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".html") || name.endsWith(".htm");
    }

    /** HTML as PDF with the CSS layout, its encoding from a byte order mark or {@code <meta charset>}. */
    private static WriteResult htmlToPdf(Path input, OutputStream output) throws IOException {
        if (Files.size(input) > MAX_INPUT_BYTES) {
            throw new McpException("The input is larger than " + (MAX_INPUT_BYTES / (1024 * 1024)) + " MB.");
        }
        return new HtmlPdfWriter().write(Files.readAllBytes(input), output);
    }

    /** Parses "1-3,5" into 1-based page numbers (at most 10,000). */
    static List<Integer> pageList(String pages) {
        List<Integer> list = new ArrayList<>();
        for (String raw : (pages != null ? pages : "").split(",", -1)) {
            String part = DocumentText.trim(raw);
            if (part.isEmpty()) {
                continue;
            }
            String[] range = part.split("-", -1);
            int from = range.length == 1 || range.length == 2 ? digits(DocumentText.trim(range[0])) : -1;
            int to = from >= 0 ? digits(DocumentText.trim(range[range.length - 1])) : -1;
            if (from >= 1 && to >= from && list.size() + (long) (to - from + 1) <= 10_000) {
                for (int page = from; page <= to; page++) {
                    list.add(page);
                }
            } else {
                throw new McpException("'" + part + "' is not a page or page range (1-based, such as 2 or 1-3; at most 10,000 pages).");
            }
        }
        if (list.isEmpty()) {
            throw new McpException("No pages were given.");
        }
        return list;
    }

    /** int.TryParse with NumberStyles.None; -1 when it fails. */
    private static int digits(String text) {
        if (text.isEmpty() || text.length() > 10 || !text.chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            return -1;
        }
        long value = Long.parseLong(text);
        return value > Integer.MAX_VALUE ? -1 : (int) value;
    }

    /** A plain number in the invariant culture; leading zeros and a leading + keep a value text (codes, phone numbers). */
    static Double number(String value) {
        String trimmed = DocumentText.trim(value);
        int dashes = 0;
        while (dashes < trimmed.length() && trimmed.charAt(dashes) == '-') {
            dashes++;
        }
        String digits = trimmed.substring(dashes);
        if (trimmed.isEmpty() || trimmed.startsWith("+") || (digits.length() > 1 && digits.charAt(0) == '0' && digits.charAt(1) != '.')) {
            return null;
        }
        if (!FLOAT.matcher(trimmed).matches()) {
            return null; // NaN and Infinity parse in .NET but are not finite either
        }
        double number = Double.parseDouble(trimmed);
        return Double.isFinite(number) ? number : null;
    }

    private interface Write {
        WriteResult to(OutputStream stream) throws IOException;
    }

    /**
     * Writes a file through a temporary file in the same folder and moves it into place only when the write succeeded, so
     * a failed write never leaves a half file or destroys the file it was to replace.
     */
    private static WriteResult writeFile(Path path, Write write) {
        Path temporary = path.resolveSibling("." + path.getFileName() + "." + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + ".tmp");
        try {
            WriteResult result;
            try (OutputStream stream = guard(() -> WriterOutput.create(temporary))) {
                result = guard(() -> write.to(stream));
            } catch (IOException exception) {
                throw new McpException(exception.getMessage(), exception);
            }
            guard(() -> Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING));
            return result;
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException ignored) {
                // the write's own error says more
            }
        }
    }

    private static String written(Path path, WriteResult result) {
        return "Wrote " + path + "." + notes(result.warnings().stream().map(warning -> warning.message()).toList());
    }

    private static String notes(List<String> notes) {
        if (notes.isEmpty()) {
            return "";
        }
        return "\nNotes:\n" + notes.stream().limit(50).map(note -> "- " + note).collect(Collectors.joining("\n"))
                + (notes.size() > 50 ? "\n- … " + (notes.size() - 50) + " more" : "");
    }

    private interface Action<T> {
        T run() throws IOException;
    }

    /** Turns Reglet's errors about the input into tool errors the agent can read; other faults stay faults. */
    private static <T> T guard(Action<T> action) {
        try {
            return action.run();
        } catch (IOException | UncheckedIOException | IllegalArgumentException | UnsupportedFeatureException | ImageException | SecurityException exception) {
            throw new McpException(exception.getMessage(), exception);
        }
    }
}
