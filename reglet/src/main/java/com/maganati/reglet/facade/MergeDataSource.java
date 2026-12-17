package com.maganati.reglet.facade;

import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XmlException;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Data sources of a mail merge: CSV, XML, JSON and Excel (xlsx). The rows are returned as maps of name and value whose
 * names are compared without case; the first row of a CSV or a spreadsheet holds the names. Malformed data fails with an
 * {@link IOException} (.NET {@code InvalidDataException}).
 */
public final class MergeDataSource {
    private static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** Last column of an xlsx sheet (XFD); a larger reference would allocate unbounded empty cells. */
    private static final int MAX_EXCEL_COLUMNS = 16384;

    private MergeDataSource() {}

    // shortcut: a TreeMap orders the names alphabetically, .NET keeps their order; switch to an ordered case-insensitive map if callers list fields.
    static Map<String, String> newRow() {
        return new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    }

    /**
     * Reads the rows of a CSV file (comma separated, RFC 4180: a quoted field may contain the separator and line breaks).
     * The first line holds the names of the fields.
     */
    public static List<Map<String, String>> fromCsv(Reader reader) throws IOException {
        return fromCsv(reader, ',');
    }

    /** Reads the rows of a CSV file with the given separator. */
    public static List<Map<String, String>> fromCsv(Reader reader, char separator) throws IOException {
        Objects.requireNonNull(reader, "reader");
        List<Map<String, String>> rows = new ArrayList<>();
        String[] header = null;
        for (String[] fields : readCsvRows(reader, separator)) {
            if (header == null) {
                header = fields;
                continue;
            }
            if (fields.length == 1 && fields[0].isEmpty()) {
                continue; // an empty line
            }
            if (fields.length > header.length) {
                throw new IOException("The CSV row has " + fields.length + " fields, the header has " + header.length + ".");
            }
            Map<String, String> row = newRow();
            for (int index = 0; index < header.length; index++) {
                if (!header[index].isEmpty()) {
                    row.put(header[index], index < fields.length ? fields[index] : null);
                }
            }
            rows.add(Collections.unmodifiableMap(row));
        }
        return rows;
    }

    /** Reads the rows of a CSV file. */
    public static List<Map<String, String>> fromCsvFile(Path path) throws IOException {
        return fromCsvFile(path, ',');
    }

    /** Reads the rows of a CSV file with the given separator. */
    public static List<Map<String, String>> fromCsvFile(Path path, char separator) throws IOException {
        try (Reader reader = textFile(path)) {
            return fromCsv(reader, separator);
        }
    }

    /**
     * Reads the rows of an XML file. Every element with the given name is a row; its attributes and its child elements are
     * the fields. Without a name, the child elements of the root element are the rows.
     */
    public static List<Map<String, String>> fromXml(Reader reader) throws IOException {
        return fromXml(reader, null);
    }

    /** Reads the rows of an XML file; every element named {@code rowElement} is a row. */
    public static List<Map<String, String>> fromXml(Reader reader, String rowElement) throws IOException {
        Objects.requireNonNull(reader, "reader");
        XDocument document;
        try {
            document = ReaderGuard.parseXml(readAll(reader));
        } catch (XmlException exception) {
            throw new IOException("The XML data source is not well formed.", exception);
        }
        XElement root = document.root();
        if (root == null) {
            throw new IOException("The XML data source is empty.");
        }
        // By local name, as the fields are read: a default namespace of the file does not hide the rows.
        List<XElement> elements = rowElement == null ? root.elements() : root.descendants().stream()
                .filter(element -> element.name().localName().equals(rowElement) || element.name().toString().equals(rowElement)).toList();
        List<Map<String, String>> result = new ArrayList<>();
        for (XElement element : elements) {
            Map<String, String> row = newRow();
            element.attributes().forEach(attribute -> row.put(attribute.name().localName(), attribute.value()));
            element.elements().forEach(child -> row.put(child.name().localName(), child.value()));
            result.add(Collections.unmodifiableMap(row));
        }
        return result;
    }

    /** Reads the rows of an XML file. */
    public static List<Map<String, String>> fromXmlFile(Path path) throws IOException {
        return fromXmlFile(path, null);
    }

    /** Reads the rows of an XML file; every element named {@code rowElement} is a row. */
    public static List<Map<String, String>> fromXmlFile(Path path, String rowElement) throws IOException {
        try (Reader reader = textFile(path)) {
            return fromXml(reader, rowElement);
        }
    }

    /**
     * Reads the rows of a JSON file: an array of objects. The name of a property is the name of the field; a null value is
     * null, a number and a boolean are written as text.
     */
    public static List<Map<String, String>> fromJson(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        return MergeJsonReader.readRows(readAll(reader));
    }

    /** Reads the rows of a JSON file. */
    public static List<Map<String, String>> fromJsonFile(Path path) throws IOException {
        try (Reader reader = textFile(path)) {
            return fromJson(reader);
        }
    }

    /**
     * Reads the rows of an Excel workbook (xlsx). The first sheet is read; its first line holds the names of the fields.
     * Only the values are read, no formulas, no dates. The stream is not closed.
     *
     * @throws com.maganati.reglet.DocumentValidationException a package entry exceeds the size limit when decompressed
     */
    public static List<Map<String, String>> fromExcel(InputStream stream) throws IOException {
        Objects.requireNonNull(stream, "stream");
        ZipReader archive = new ZipReader(ReaderGuard.readAllBounded(stream, "Excel"));
        List<String> sharedStrings = readSharedStrings(archive);
        XDocument workbook = readExcelPart(archive, "xl/workbook.xml");
        XElement sheets = first(workbook.descendants(), "sheets");
        XElement firstSheet = sheets != null ? first(sheets.elements(), "sheet") : null;
        if (firstSheet == null) {
            throw new IOException("The Excel file has no sheet.");
        }
        XDocument document = readExcelWorksheet(archive, firstSheet);
        List<Map<String, String>> rows = new ArrayList<>();
        List<String> header = null;
        for (XElement row : named(document.descendants(), "row")) {
            List<String> cells = new ArrayList<>();
            for (XElement cell : named(row.elements(), "c")) {
                int column = columnIndex(cell.attributeValue(XName.of("r")));
                if (header != null && column >= header.size()) {
                    continue; // no field: padding up to it would cost up to 16,384 cells per row
                }
                while (cells.size() < column) {
                    cells.add("");
                }
                cells.add(cellValue(cell, sharedStrings));
            }
            if (header == null) {
                header = cells;
                continue;
            }
            if (cells.size() == 1 && cells.get(0).isEmpty()) {
                continue; // an empty line
            }
            Map<String, String> result = newRow();
            for (int index = 0; index < header.size(); index++) {
                if (!header.get(index).isEmpty()) {
                    result.put(header.get(index), index < cells.size() ? cells.get(index) : null);
                }
            }
            rows.add(Collections.unmodifiableMap(result));
        }
        return rows;
    }

    /** Reads the rows of an Excel workbook file (xlsx). */
    public static List<Map<String, String>> fromExcelFile(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream stream = ReaderGuard.open(path)) {
            return fromExcel(stream);
        }
    }

    /**
     * Reads a single rectangular named range from an Excel workbook. Its first row contains field names.
     *
     * @throws IOException the name is missing, ambiguous, or does not denote a local rectangular cell range
     */
    public static List<Map<String, String>> fromExcel(InputStream stream, String namedRange) throws IOException {
        Objects.requireNonNull(stream, "stream");
        Objects.requireNonNull(namedRange, "namedRange");
        if (namedRange.isBlank()) {
            throw new IllegalArgumentException("The value cannot be an empty string or composed entirely of whitespace.");
        }
        ZipReader archive = new ZipReader(ReaderGuard.readAllBounded(stream, "Excel"));
        XDocument workbook = readExcelPart(archive, "xl/workbook.xml");
        List<XElement> definitions = named(workbook.descendants(), "definedName").stream()
                .filter(node -> namedRange.equalsIgnoreCase(node.attributeValue(XName.of("name")))).toList();
        if (definitions.size() != 1) {
            throw new IOException("Excel named range '" + namedRange + "' is missing or ambiguous.");
        }
        String reference = definitions.get(0).value();
        int separator = reference.lastIndexOf('!');
        if (separator <= 0) {
            throw new IOException("The Excel name must refer to one rectangular range on a sheet.");
        }
        String sheetName = reference.substring(0, separator);
        if (sheetName.startsWith("'") && sheetName.endsWith("'") && sheetName.length() >= 2) {
            sheetName = sheetName.substring(1, sheetName.length() - 1).replace("''", "'");
        }
        if (sheetName.contains("[") || sheetName.contains("]")) {
            throw new IOException("External Excel ranges are not supported.");
        }
        String[] bounds = reference.substring(separator + 1).split(":", -1);
        if (bounds.length > 2) {
            throw new IOException("The Excel name must refer to one rectangular range.");
        }
        int[] start = parseExcelCell(bounds[0]);
        int[] end = parseExcelCell(bounds[bounds.length - 1]);
        int firstColumn = start[0];
        int firstRow = start[1];
        int lastColumn = end[0];
        int lastRow = end[1];
        if (lastColumn < firstColumn || lastRow < firstRow) {
            throw new IOException("The Excel range is reversed.");
        }
        String sheet = sheetName;
        List<XElement> sheets = named(workbook.descendants(), "sheet").stream()
                .filter(node -> sheet.equalsIgnoreCase(node.attributeValue(XName.of("name")))).toList();
        if (sheets.size() != 1) {
            throw new IOException("The Excel worksheet is missing.");
        }
        XDocument worksheet = readExcelWorksheet(archive, sheets.get(0));
        List<String> sharedStrings = readSharedStrings(archive);
        List<Map<String, String>> rows = new ArrayList<>();
        String[] header = null;
        for (XElement row : named(worksheet.descendants(), "row")) {
            int rowNumber = digits(row.attributeValue(XName.of("r")));
            if (rowNumber < firstRow || rowNumber > lastRow) {
                continue;
            }
            String[] cells = new String[lastColumn - firstColumn + 1];
            for (XElement cell : named(row.elements(), "c")) {
                String cellReference = cell.attributeValue(XName.of("r"));
                int[] position = parseExcelCell(cellReference != null ? cellReference : "");
                if (position[1] == rowNumber && position[0] >= firstColumn && position[0] <= lastColumn) {
                    cells[position[0] - firstColumn] = cellValue(cell, sharedStrings);
                }
            }
            if (rowNumber == firstRow) {
                if (header != null) {
                    throw new IOException("The Excel range has a duplicate header row.");
                }
                int last = -1;
                for (int index = 0; index < cells.length; index++) {
                    if (cells[index] != null && !cells[index].isEmpty()) {
                        last = index;
                    }
                }
                // Columns after the last field name are never read: rows then cost the fields, not the range width.
                header = new String[Math.max(1, last + 1)];
                for (int index = 0; index < header.length; index++) {
                    header[index] = cells[index] != null ? cells[index] : "";
                }
                lastColumn = firstColumn + header.length - 1;
                continue;
            }
            if (header == null) {
                throw new IOException("The Excel range's header row is missing or out of order.");
            }
            boolean empty = true;
            for (String value : cells) {
                empty &= value == null || value.isEmpty();
            }
            if (empty) {
                continue;
            }
            Map<String, String> result = newRow();
            for (int index = 0; index < header.length; index++) {
                if (!header[index].isEmpty()) {
                    result.put(header[index], cells[index]);
                }
            }
            rows.add(Collections.unmodifiableMap(result));
        }
        if (header == null) {
            throw new IOException("The Excel range's header row is missing.");
        }
        return rows;
    }

    /** Reads a named rectangular range from an Excel workbook file. */
    public static List<Map<String, String>> fromExcelFile(Path path, String namedRange) throws IOException {
        Objects.requireNonNull(path, "path");
        try (InputStream stream = ReaderGuard.open(path)) {
            return fromExcel(stream, namedRange);
        }
    }

    private static XDocument readExcelWorksheet(ZipReader archive, XElement sheet) throws IOException {
        String relationshipId = sheet.attributeValue(XName.of(RELATIONSHIPS, "id"));
        if (relationshipId == null) {
            throw new IOException("The Excel worksheet is missing.");
        }
        XDocument rels = readExcelPart(archive, "xl/_rels/workbook.xml.rels");
        List<XElement> matches = named(rels.descendants(), "Relationship").stream()
                .filter(node -> relationshipId.equals(node.attributeValue(XName.of("Id")))).toList();
        String type = matches.size() == 1 ? matches.get(0).attributeValue(XName.of("Type")) : null;
        if (matches.size() != 1 || "External".equals(matches.get(0).attributeValue(XName.of("TargetMode"))) || type == null || !type.endsWith("/worksheet")) {
            throw new IOException("The Excel worksheet relationship is invalid.");
        }
        String target = matches.get(0).attributeValue(XName.of("Target"));
        URI uri;
        try {
            // .NET's Uri accepts spaces and backslashes in a target; java.net.URI needs them escaped.
            uri = target == null ? null : URI.create("http://xlsx.local/xl/workbook.xml").resolve(target.replace('\\', '/').replace(" ", "%20"));
        } catch (IllegalArgumentException invalid) {
            uri = null;
        }
        if (uri == null || !"xlsx.local".equals(uri.getHost()) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IOException("The Excel worksheet target is invalid.");
        }
        String path = uri.getRawPath();
        while (path.startsWith("/../")) {
            path = path.substring(3); // .NET drops dot segments above the root
        }
        String name;
        try {
            name = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException malformed) {
            name = path; // Uri.UnescapeDataString keeps a malformed escape as it stands
        }
        return readExcelPart(archive, name.replaceFirst("^/+", ""));
    }

    private static XDocument readExcelPart(ZipReader archive, String name) throws IOException {
        ZipReader.Entry entry = archive.entry(name);
        if (entry == null) {
            throw new IOException("Excel part '" + name + "' is missing.");
        }
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return loadXml(stream);
        }
    }

    /** The column (A = 0) and row of a cell reference such as {@code $B$3}. */
    private static int[] parseExcelCell(String reference) throws IOException {
        int split = 0;
        if (split < reference.length() && reference.charAt(split) == '$') {
            split++;
        }
        int columnStart = split;
        while (split < reference.length() && isAsciiLetter(reference.charAt(split))) {
            split++;
        }
        int columnLength = split - columnStart;
        if (split < reference.length() && reference.charAt(split) == '$') {
            split++;
        }
        int row = digits(reference.substring(split));
        if (columnLength < 1 || columnLength > 3 || row < 1 || row > 1048576) {
            throw new IOException("The Excel range has an invalid cell reference.");
        }
        return new int[] {columnIndex(reference.substring(columnStart, columnStart + columnLength)), row};
    }

    /** int.TryParse with NumberStyles.None: digits only; -1 when it fails. */
    private static int digits(String text) {
        if (text == null || text.isEmpty() || text.length() > 10) {
            return -1;
        }
        long value = 0;
        for (int index = 0; index < text.length(); index++) {
            char ch = text.charAt(index);
            if (ch < '0' || ch > '9') {
                return -1;
            }
            value = (value * 10) + (ch - '0');
        }
        return value > Integer.MAX_VALUE ? -1 : (int) value;
    }

    /** The shared strings of the workbook (the values of the text cells). */
    private static List<String> readSharedStrings(ZipReader archive) throws IOException {
        ZipReader.Entry entry = archive.entry("xl/sharedStrings.xml");
        if (entry == null) {
            return List.of();
        }
        XDocument document;
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            document = loadXml(stream);
        }
        return named(document.descendants(), "si").stream().map(MergeDataSource::texts).toList();
    }

    private static String texts(XElement element) {
        StringBuilder text = new StringBuilder();
        named(element.descendants(), "t").forEach(child -> text.append(child.value()));
        return text.toString();
    }

    /** The text of a cell. */
    private static String cellValue(XElement cell, List<String> sharedStrings) {
        String type = cell.attributeValue(XName.of("t"));
        if ("inlineStr".equals(type)) {
            return texts(cell);
        }
        XElement v = first(cell.elements(), "v");
        if (v == null) {
            return "";
        }
        String value = v.value();
        if ("s".equals(type)) {
            Integer index = integer(value);
            if (index != null && index >= 0 && index < sharedStrings.size()) {
                return sharedStrings.get(index);
            }
        }
        if ("b".equals(type)) {
            return "1".equals(value) ? "true" : "false";
        }
        return value;
    }

    /** int.TryParse with NumberStyles.Integer: white space around, an optional sign. */
    private static Integer integer(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isNumberWhite(value.charAt(start))) {
            start++;
        }
        while (end > start && isNumberWhite(value.charAt(end - 1))) {
            end--;
        }
        try {
            return Integer.parseInt(value.substring(start, end));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    private static boolean isNumberWhite(char ch) {
        return ch == ' ' || (ch >= '\t' && ch <= '\r');
    }

    private static XDocument loadXml(InputStream stream) throws IOException {
        try {
            return ReaderGuard.loadXml(stream);
        } catch (XmlException exception) {
            throw new IOException("The Excel file contains invalid XML.", exception);
        }
    }

    /** The column index of a cell reference (A = 0). */
    private static int columnIndex(String reference) throws IOException {
        if (reference == null) {
            return 0;
        }
        int index = 0;
        for (int position = 0; position < reference.length(); position++) {
            char character = reference.charAt(position);
            if (!isAsciiLetter(character)) {
                break;
            }
            index = (index * 26) + (Character.toUpperCase(character) - 'A' + 1);
            if (index > MAX_EXCEL_COLUMNS) {
                throw new IOException("The Excel cell reference is outside the sheet.");
            }
        }
        return Math.max(0, index - 1);
    }

    private static boolean isAsciiLetter(char ch) {
        return (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z');
    }

    private static List<XElement> named(List<XElement> elements, String localName) {
        return elements.stream().filter(element -> element.name().localName().equals(localName)).toList();
    }

    private static XElement first(List<XElement> elements, String localName) {
        return elements.stream().filter(element -> element.name().localName().equals(localName)).findFirst().orElse(null);
    }

    /** Reads the fields of the CSV lines. */
    private static List<String[]> readCsvRows(Reader reader, char separator) throws IOException {
        List<String[]> rows = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        int pending = reader.read();
        while (pending >= 0) {
            char value = (char) pending;
            if (quoted) {
                if (value == '"') {
                    int next = reader.read();
                    if (next == '"') {
                        field.append('"');
                        pending = reader.read();
                        continue;
                    }
                    quoted = false;
                    pending = next;
                    continue;
                }
                field.append(value);
                pending = reader.read();
                continue;
            }
            if (value == '"') {
                quoted = true;
                pending = reader.read();
                continue;
            }
            if (value == separator) {
                fields.add(field.toString());
                field.setLength(0);
                pending = reader.read();
                continue;
            }
            if (value == '\r' || value == '\n') {
                fields.add(field.toString());
                field.setLength(0);
                rows.add(fields.toArray(String[]::new));
                fields.clear();
                if (value == '\r') {
                    int next = reader.read();
                    pending = next == '\n' ? reader.read() : next;
                } else {
                    pending = reader.read();
                }
                continue;
            }
            field.append(value);
            pending = reader.read();
        }
        if (!field.isEmpty() || !fields.isEmpty()) {
            fields.add(field.toString());
            rows.add(fields.toArray(String[]::new));
        }
        return rows;
    }

    private static String readAll(Reader reader) throws IOException {
        StringBuilder text = new StringBuilder();
        char[] buffer = new char[8192];
        for (int count; (count = reader.read(buffer)) >= 0;) {
            text.append(buffer, 0, count);
        }
        return text.toString();
    }

    /** A text file as UTF-8, or as UTF-16 when it starts with that byte order mark (StreamReader's detection). */
    private static Reader textFile(Path path) throws IOException {
        Objects.requireNonNull(path, "path");
        byte[] bytes = Files.readAllBytes(path);
        Charset charset = StandardCharsets.UTF_8;
        int skip = 0;
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            skip = 3;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            charset = StandardCharsets.UTF_16BE;
            skip = 2;
        } else if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            charset = StandardCharsets.UTF_16LE;
            skip = 2;
        }
        return new StringReader(new String(bytes, skip, bytes.length - skip, charset));
    }
}
