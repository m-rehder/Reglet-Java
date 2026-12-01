package com.maganati.reglet.ods;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellBorders;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellRange;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.CellVerticalAlignment;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.RichText;
import com.maganati.reglet.RichTextRun;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.SheetPaperSize;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetCell;
import com.maganati.reglet.WorksheetImage;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CellReference;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads an ODS workbook into a {@link Workbook} (ADR-0047 step 5), narrow on purpose as the XLSX reader: sheets, cells
 * with value, formula (translated back to Excel's syntax, with the cached value), number format and style, rich text,
 * merged ranges, column widths, row heights, images anchored at cells and the page setup with print area and repeated
 * rows. Charts, comments, conditional formats and the features ADR-0047 leaves out are not read.
 */
public final class OdsWorkbookReader {
    private static final XNamespace OFFICE = XNamespace.get(OdsWorkbookWriter.OFFICE);
    private static final XNamespace STYLE = XNamespace.get(OdsWorkbookWriter.STYLE);
    private static final XNamespace TEXT = XNamespace.get(OdsWorkbookWriter.TEXT);
    private static final XNamespace TABLE = XNamespace.get(OdsWorkbookWriter.TABLE);
    private static final XNamespace FO = XNamespace.get(OdsWorkbookWriter.FO);
    private static final XNamespace SVG = XNamespace.get(OdsWorkbookWriter.SVG);
    private static final XNamespace NUMBER = XNamespace.get(OdsWorkbookWriter.NUMBER);
    private static final XNamespace DRAW = XNamespace.get(OdsWorkbookWriter.DRAW);
    private static final XNamespace XLINK = XNamespace.get(OdsWorkbookWriter.XLINK);

    /** The most merged ranges read per sheet, as for XLSX. */
    private static final int MAX_MERGES = 10_000;

    /** A repeated empty cell or row with only a style is expanded up to this count; LibreOffice repeats its last ones to the sheet's end. */
    private static final int MAX_STYLED_REPEAT = 1_000;

    /**
     * The most cells one read creates as copies of repeated rows and cells (as {@code ResourceLimits.maxTableCells}): a
     * few bytes of {@code number-rows-repeated} and {@code number-columns-repeated} could otherwise ask for 1.7e10 cells.
     */
    private static final int MAX_REPEATED_CELLS = 1_000_000;

    /** The most merges one sheet tries (each is checked against the ones before it). */
    private static final int MAX_MERGE_ATTEMPTS = 2 * MAX_MERGES;

    /** Creates the reader. */
    public OdsWorkbookReader() {}

    /**
     * Reads a workbook from the stream; the stream stays open. Interrupting the thread cancels the read.
     *
     * @throws DocumentValidationException the stream is not a readable ODS package
     */
    public Workbook read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        return ReaderGuard.run("ODS", () -> {
            byte[] bytes = ReaderGuard.readAllBounded(input, "ODS");
            ZipReader zip = new ZipReader(bytes);
            XElement content = load(zip, "content.xml");
            if (content == null) {
                throw new DocumentValidationException("ODS: the package has no content.xml.");
            }
            Styles styles = new Styles(load(zip, "styles.xml"), content);
            XElement body = content.element(OFFICE.name("body"));
            XElement spreadsheet = body == null ? null : body.element(OFFICE.name("spreadsheet"));
            if (spreadsheet == null) {
                throw new DocumentValidationException("ODS: the document is no spreadsheet.");
            }

            Workbook workbook = new Workbook();
            ReadState read = new ReadState(zip, styles, new ReaderGuard.MediaBudget());
            for (XElement table : spreadsheet.elements(TABLE.name("table"))) {
                Cancellation.check();
                String name = table.attributeValue(TABLE.name("name"));
                Worksheet sheet = workbook.addReadWorksheet(name != null ? name : "");
                read.mergeAttempts = 0;
                readSheet(sheet, table, read);
            }

            return workbook;
        });
    }

    private static XElement load(ZipReader zip, String part) throws IOException {
        ZipReader.Entry entry = zip.entry(part);
        if (entry == null) {
            return null;
        }

        // ReaderGuard keeps whitespace-only text (C# LoadXmlPreservingWhitespace): in ODF a single space between two
        // spans of a paragraph is text.
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return ReaderGuard.loadXml(stream).root();
        }
    }

    /** What one read shares: the package, the styles and the budgets. */
    private static final class ReadState {
        final ZipReader zip;
        final Styles styles;
        final ReaderGuard.MediaBudget media;
        int mergeAttempts;
        private int repeatedCells;

        ReadState(ZipReader zip, Styles styles, ReaderGuard.MediaBudget media) {
            this.zip = zip;
            this.styles = styles;
            this.media = media;
        }

        /** Charges one cell made as a copy of a repeated row or cell. */
        void copy() {
            if (++repeatedCells > MAX_REPEATED_CELLS) {
                throw new DocumentValidationException("ODS: repeated rows and cells make more than " + MAX_REPEATED_CELLS + " cells.");
            }
        }
    }

    private static String attribute(XElement element, XNamespace ns, String name) {
        return element.attributeValue(ns.name(name));
    }

    private static void readSheet(Worksheet sheet, XElement table, ReadState read) throws IOException {
        Styles styles = read.styles;
        int column = 1;
        // LibreOffice puts the style of a column's cells on the column when they share it.
        String[] columnStyles = new String[CellReference.MAX_COLUMN + 1];
        for (XElement definition : descendants(table, TABLE.name("table-column"))) {
            int repeat = repeat(definition, "number-columns-repeated");
            String cellStyle = attribute(definition, TABLE, "default-cell-style-name");
            Double width = styles.columnWidth(attribute(definition, TABLE, "style-name"));
            for (int index = 0; index < repeat && column + index <= CellReference.MAX_COLUMN; index++) {
                columnStyles[column + index] = cellStyle;
                if (width != null && repeat < MAX_STYLED_REPEAT) {
                    sheet.columnWidths().put(column + index, width);
                }
            }

            column += repeat;
            if (column > CellReference.MAX_COLUMN) {
                break;
            }
        }

        int row = 1;
        Integer headerFirst = null;
        int headerLast = 0;
        for (XElement rowElement : descendants(table, TABLE.name("table-row"))) {
            if (row > CellReference.MAX_ROW) {
                break;
            }

            int repeat = repeat(rowElement, "number-rows-repeated");
            if (rowElement.parent() != null && rowElement.parent().name() == TABLE.name("table-header-rows")) {
                if (headerFirst == null) {
                    headerFirst = row;
                }
                headerLast = row + repeat - 1;
            }

            // A collapsed (hidden) row is height 0, as Excel and the writer keep it.
            Double height = "collapse".equals(attribute(rowElement, TABLE, "visibility"))
                ? Double.valueOf(0)
                : styles.rowHeight(attribute(rowElement, TABLE, "style-name"));
            Defaults defaults = new Defaults(columnStyles, attribute(rowElement, TABLE, "default-cell-style-name"));
            // A row whose cells carry only styles is expanded like such a cell: not when repeated to the sheet's end, as
            // LibreOffice writes a formatted column (one styled row repeated 1 048 575 times).
            boolean hasContent = rowElement.elements().stream().anyMatch(cell -> hasContent(cell, styles, false))
                || (repeat <= MAX_STYLED_REPEAT && rowElement.elements().stream().anyMatch(cell -> hasContent(cell, styles, true)));
            int copies = hasContent || height != null ? Math.min(repeat, hasContent ? CellReference.MAX_ROW : MAX_STYLED_REPEAT) : 0;
            for (int copy = 0; copy < copies && row + copy <= CellReference.MAX_ROW; copy++) {
                Cancellation.check();
                if (height != null) {
                    sheet.rowHeights().put(row + copy, height);
                }

                if (hasContent) {
                    readRow(sheet, row + copy, rowElement, defaults, read, copy > 0);
                }
            }

            row += repeat;
        }

        if (headerFirst != null && headerLast >= headerFirst && headerLast <= CellReference.MAX_ROW) {
            sheet.setPageSetup(sheet.pageSetup().withRepeatRows(new SheetPageSetup.Rows(headerFirst, headerLast)));
        }

        SheetPageSetup setup = styles.pageSetup(attribute(table, TABLE, "style-name"));
        String area = printArea(attribute(table, TABLE, "print-ranges"));
        if (area != null) {
            setup = setup.withPrintArea(area);
        }

        sheet.setPageSetup(setup.withRepeatRows(sheet.pageSetup().repeatRows()));
    }

    /** The elements with this name below a table, also inside header rows, row groups and column groups. */
    private static List<XElement> descendants(XElement table, XName name) {
        XName tableName = TABLE.name("table");
        List<XElement> result = new ArrayList<>();
        for (XElement element : table.descendants(name)) {
            XElement owner = element.parent();
            while (owner != null && owner.name() != tableName) {
                owner = owner.parent();
            }
            if (owner == table) {
                result.add(element);
            }
        }
        return result;
    }

    /** Digits only, as C# int.TryParse with NumberStyles.None; null when it is none or overflows. */
    private static Integer digits(String text) {
        if (text == null || text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        String trimmed = text.replaceFirst("^0+(?=.)", "");
        return trimmed.length() > 10 || Long.parseLong(trimmed) > Integer.MAX_VALUE ? null : Integer.parseInt(trimmed);
    }

    /** A repeat or span count, at most the sheet's rows, so that adding it to a row or column cannot overflow. */
    private static int repeat(XElement element, String attribute) {
        Integer count = digits(attribute(element, TABLE, attribute));
        return count != null && count > 0 ? Math.min(count, CellReference.MAX_ROW) : 1;
    }

    /** Whether a cell carries anything the model keeps: a value, a formula, an image, a merge or (with {@code withStyle}) a style. */
    private static boolean hasContent(XElement cell, Styles styles, boolean withStyle) {
        return cell.attribute(OFFICE.name("value-type")) != null || cell.attribute(TABLE.name("formula")) != null
            || cell.element(TEXT.name("p")) != null || cell.element(DRAW.name("frame")) != null
            || cell.attribute(TABLE.name("number-columns-spanned")) != null || cell.attribute(TABLE.name("number-rows-spanned")) != null
            || (withStyle && !styles.cell(attribute(cell, TABLE, "style-name")).equals(CellStyle.DEFAULT));
    }

    /** The cell style of a cell without its own: the row's default, else the column's. */
    private record Defaults(String[] columns, String row) {
        String forColumn(int column) {
            return row != null ? row : columns[column];
        }
    }

    private static void readRow(Worksheet sheet, int row, XElement rowElement, Defaults defaults, ReadState read, boolean isCopy) throws IOException {
        Styles styles = read.styles;
        int column = 1;
        for (XElement cell : rowElement.elements()) {
            if (cell.name() != TABLE.name("table-cell") && cell.name() != TABLE.name("covered-table-cell")) {
                continue;
            }

            int repeat = repeat(cell, "number-columns-repeated");
            boolean hasValue = hasContent(cell, styles, false);
            int copies = hasValue ? repeat : hasContent(cell, styles, true) && repeat <= MAX_STYLED_REPEAT ? repeat : 0;
            for (int copy = 0; copy < copies && column + copy <= CellReference.MAX_COLUMN; copy++) {
                if (isCopy || copy > 0) {
                    read.copy();
                }

                readCell(sheet, row, column + copy, cell, defaults, read);
            }

            column += repeat;
            if (column > CellReference.MAX_COLUMN) {
                break;
            }
        }
    }

    private static void readCell(Worksheet sheet, int row, int column, XElement element, Defaults defaults, ReadState read) throws IOException {
        Styles styles = read.styles;
        String styleName = attribute(element, TABLE, "style-name");
        CellStyle style = styles.cell(styleName != null ? styleName : defaults.forColumn(column));
        Object value = value(element, styles);
        String open = attribute(element, TABLE, "formula");
        String formula = open != null ? OdsFormula.toExcel(open).formula() : null;
        if (value != null || formula != null || !style.equals(CellStyle.DEFAULT)) {
            WorksheetCell cell = sheet.cell(row, column);
            cell.setStyle(style);
            if (formula != null) {
                cell.setFormulaResult(formula, value);
            } else {
                // shortcut: a formula OdsFormula cannot translate (a named range, a 3-D reference) keeps only its value.
                cell.setReadValue(value);
            }
        }

        int columns = repeat(element, "number-columns-spanned");
        int rows = repeat(element, "number-rows-spanned");
        if ((columns > 1 || rows > 1) && sheet.mergedRanges().size() < MAX_MERGES && ++read.mergeAttempts <= MAX_MERGE_ATTEMPTS) {
            CellRange range = new CellRange(row, column, Math.min(row + rows - 1, CellReference.MAX_ROW), Math.min(column + columns - 1, CellReference.MAX_COLUMN));
            if (sheet.mergedRanges().stream().noneMatch(existing -> existing.overlaps(range))) {
                sheet.merge(range.toString());
            }
        }

        for (XElement frame : element.elements(DRAW.name("frame"))) {
            readImage(sheet, row, column, frame, read.zip, read.media);
        }
    }

    private static Object value(XElement cell, Styles styles) {
        String type = attribute(cell, OFFICE, "value-type");
        switch (type == null ? "" : type) {
            case "float", "percentage", "currency" -> {
                // NaN and infinities are no cell values; as for XLSX, the value is dropped, not the file.
                Double number = NetFormat.tryParseDouble(attribute(cell, OFFICE, "value"));
                return number != null && Double.isFinite(number) ? number : null;
            }
            case "date" -> {
                return date(attribute(cell, OFFICE, "date-value"));
            }
            case "time" -> {
                try {
                    Duration duration = Duration.parse(Objects.requireNonNullElse(attribute(cell, OFFICE, "time-value"), ""));
                    return (duration.getSeconds() + duration.getNano() / 1e9) / 86_400;
                } catch (DateTimeParseException | ArithmeticException invalid) {
                    return null;
                }
            }
            case "boolean" -> {
                String flag = attribute(cell, OFFICE, "boolean-value");
                return "true".equals(flag) || "1".equals(flag);
            }
            case "string" -> {
                String text = attribute(cell, OFFICE, "string-value");
                return text != null ? text : text(cell, styles);
            }
            default -> {
                return cell.element(TEXT.name("p")) != null ? text(cell, styles) : null;
            }
        }
    }

    /** An {@code office:date-value}: a day or a day with a time; null when it is neither. */
    // shortcut: ISO dates only; .NET's DateTime.TryParse also takes an offset (converted to local time) and other
    // invariant forms, which ODF does not write.
    private static LocalDateTime date(String text) {
        if (text == null) {
            return null;
        }
        try {
            return text.contains("T") ? LocalDateTime.parse(text.strip()) : LocalDate.parse(text.strip()).atStartOfDay();
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    /** The runs of a cell's text; its length stays within {@link ReaderGuard#maxTextLength()}. */
    private static final class TextRuns {
        final List<StringBuilder> texts = new ArrayList<>();
        final List<CellFont> fonts = new ArrayList<>();
        private long length;

        /** The run to append {@code count} characters to. */
        StringBuilder forLength(int count, CellFont font) {
            length += count;
            if (length > ReaderGuard.maxTextLength()) {
                throw new DocumentValidationException("ODS: a cell's text is longer than " + ReaderGuard.maxTextLength() + " characters.");
            }

            if (texts.isEmpty() || !Objects.equals(fonts.get(fonts.size() - 1), font)) {
                texts.add(new StringBuilder());
                fonts.add(font);
            }

            return texts.get(texts.size() - 1);
        }

        void append(String text, CellFont font) {
            if (!text.isEmpty()) {
                forLength(text.length(), font).append(text);
            }
        }
    }

    /**
     * The paragraphs of a cell, one per line, with ODF's whitespace rules: runs of whitespace are one space, none at the
     * start of a paragraph; {@code text:s}, {@code text:tab} and {@code text:line-break} are kept. Rich text when a span
     * has a font of its own.
     */
    private static Object text(XElement cell, Styles styles) {
        TextRuns runs = new TextRuns();
        List<XElement> paragraphs = cell.elements(TEXT.name("p"));
        for (int index = 0; index < paragraphs.size(); index++) {
            if (index > 0) {
                runs.append("\n", null);
            }

            boolean[] space = {true};
            walk(paragraphs.get(index), null, runs, styles, space);
        }

        if (runs.fonts.stream().anyMatch(Objects::nonNull)) {
            List<RichTextRun> rich = new ArrayList<>();
            for (int index = 0; index < runs.texts.size(); index++) {
                rich.add(new RichTextRun(runs.texts.get(index).toString(), runs.fonts.get(index)));
            }
            return new RichText(rich);
        }

        StringBuilder plain = new StringBuilder();
        runs.texts.forEach(plain::append);
        return plain.toString();
    }

    private static void walk(XElement element, CellFont font, TextRuns runs, Styles styles, boolean[] space) {
        for (XNode node : element.nodes()) {
            if (node instanceof XText text) {
                StringBuilder builder = new StringBuilder();
                for (char c : text.value().toCharArray()) {
                    if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                        if (!space[0]) {
                            builder.append(' ');
                            space[0] = true;
                        }
                    } else {
                        builder.append(c);
                        space[0] = false;
                    }
                }

                runs.append(builder.toString(), font);
            } else if (node instanceof XElement child) {
                if (child.name() == TEXT.name("s")) {
                    Integer count = digits(attribute(child, TEXT, "c"));
                    int spaces = count != null && count > 0 ? Math.min(count, ReaderGuard.maxTextLength() + 1) : 1;
                    runs.forLength(spaces, font).append(" ".repeat(spaces));
                    space[0] = false;
                } else if (child.name() == TEXT.name("tab")) {
                    runs.append("\t", font);
                    space[0] = false;
                } else if (child.name() == TEXT.name("line-break")) {
                    runs.append("\n", font);
                    space[0] = true;
                } else if (child.name() == TEXT.name("span") || child.name() == TEXT.name("a")) {
                    CellFont own = styles.text(attribute(child, TEXT, "style-name"));
                    walk(child, own != null ? own : font, runs, styles, space);
                }
            }
        }
    }

    private static void readImage(Worksheet sheet, int row, int column, XElement frame, ZipReader zip, ReaderGuard.MediaBudget media) throws IOException {
        XElement image = frame.element(DRAW.name("image"));
        String href = image == null ? null : attribute(image, XLINK, "href");
        ZipReader.Entry entry = href == null || href.contains("://") ? null : zip.entry(href.replaceFirst("^[./]+", ""));
        if (entry == null) {
            return;
        }

        byte[] bytes = media.read(entry, ReaderGuard.MAX_DECODED_BYTES);
        XElement description = frame.element(SVG.name("desc"));
        XElement title = frame.element(SVG.name("title"));
        try {
            sheet.images().add(new WorksheetImage(bytes, row, column)
                .withWidthPixels(pixels(attribute(frame, SVG, "width")))
                .withHeightPixels(pixels(attribute(frame, SVG, "height")))
                .withAlternativeText(description != null ? description.value() : title != null ? title.value() : null));
        } catch (ImageException exception) {
            // Neither PNG nor JPEG (SVG, EMF, ...): the model has no place for it.
        }
    }

    private static Integer pixels(String length) {
        Double points = points(length);
        return points != null && points > 0 ? (int) Math.clamp(NetMath.round(points / 0.75), 1, 100_000) : null;
    }

    /** The first range of {@code table:print-ranges} ({@code 'My Sheet'.A1:'My Sheet'.D20}, {@code $Sheet1.$A$1:.$D$20}) as {@code A1:D20}. */
    private static String printArea(String ranges) {
        if (ranges == null || ranges.isBlank()) {
            return null;
        }

        String first = splitOutsideQuotes(ranges.strip(), ' ').get(0);
        List<String> parts = new ArrayList<>();
        for (String part : splitOutsideQuotes(first, ':')) {
            int dot = lastIndexOutsideQuotes(part, '.');
            parts.add(part.substring(dot + 1).replace("$", ""));
        }
        try {
            return CellRange.parse(String.join(":", parts)).toString();
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static List<String> splitOutsideQuotes(String text, char separator) {
        List<String> parts = new ArrayList<>();
        boolean quoted = false;
        int start = 0;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == '\'') {
                quoted = !quoted;
            } else if (text.charAt(index) == separator && !quoted) {
                parts.add(text.substring(start, index));
                start = index + 1;
            }
        }

        parts.add(text.substring(start));
        return parts;
    }

    private static int lastIndexOutsideQuotes(String text, char character) {
        boolean quoted = false;
        int last = -1;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == '\'') {
                quoted = !quoted;
            } else if (text.charAt(index) == character && !quoted) {
                last = index;
            }
        }

        return last;
    }

    /** An ODF length ({@code 2cm}, {@code 0.5in}, {@code 12pt}, {@code 5mm}, {@code 1pc}, {@code 10px}) in points. */
    static Double points(String length) {
        if (length == null || length.isBlank()) {
            return null;
        }

        String text = length.strip();
        int unitStart = text.length();
        while (unitStart > 0 && isAsciiLetter(text.charAt(unitStart - 1))) {
            unitStart--;
        }

        Double value = NetFormat.tryParseDouble(text.substring(0, unitStart));
        if (value == null || !Double.isFinite(value)) {
            return null;
        }

        Double points = switch (text.substring(unitStart).toLowerCase(java.util.Locale.ROOT)) {
            case "pt" -> value;
            case "cm" -> value * 72 / 2.54;
            case "mm" -> value * 72 / 25.4;
            case "in" -> value * 72;
            case "pc" -> value * 12;
            case "px" -> value * 0.75;
            default -> null;
        };

        // 1e308cm overflows to infinity in points.
        return points != null && Double.isFinite(points) ? points : null;
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    private static String trimQuotes(String text) {
        return text.replaceAll("^['\"]+|['\"]+$", "");
    }

    /** The styles of styles.xml and content.xml by family and name, resolved with their parents. */
    private static final class Styles {
        private record Key(String family, String name) {}

        private final Map<Key, XElement> styles = new HashMap<>();
        private final Map<String, XElement> data = new HashMap<>();
        private final Map<String, XElement> masters = new HashMap<>();
        private final Map<String, XElement> layouts = new HashMap<>();
        private final Map<String, String> fonts = new HashMap<>();
        private final Map<String, CellStyle> cells = new HashMap<>();

        Styles(XElement stylesPart, XElement content) {
            for (XElement part : new XElement[] {stylesPart, content}) {
                if (part == null) {
                    continue;
                }

                XElement faces = part.element(OFFICE.name("font-face-decls"));
                for (XElement face : faces == null ? List.<XElement>of() : faces.elements(STYLE.name("font-face"))) {
                    String name = attribute(face, STYLE, "name");
                    if (name != null) {
                        String family = attribute(face, SVG, "font-family");
                        fonts.put(name, trimQuotes(family != null ? family : name));
                    }
                }

                for (XElement container : new XElement[] {part.element(OFFICE.name("styles")), part.element(OFFICE.name("automatic-styles"))}) {
                    for (XElement element : container == null ? List.<XElement>of() : container.elements()) {
                        String name = attribute(element, STYLE, "name");
                        if (name == null) {
                            continue;
                        }

                        if (element.name() == STYLE.name("style")) {
                            String family = attribute(element, STYLE, "family");
                            styles.put(new Key(family != null ? family : "", name), element);
                        } else if (element.name().namespace() == NUMBER) {
                            data.put(name, element);
                        } else if (element.name() == STYLE.name("page-layout")) {
                            layouts.put(name, element);
                        }
                    }
                }

                XElement masterStyles = part.element(OFFICE.name("master-styles"));
                for (XElement master : masterStyles == null ? List.<XElement>of() : masterStyles.elements(STYLE.name("master-page"))) {
                    String name = attribute(master, STYLE, "name");
                    if (name != null) {
                        masters.put(name, master);
                    }
                }
            }
        }

        /** The style and its parents, nearest first (a loop of parents ends at the first repeat). */
        private List<XElement> chain(String family, String name) {
            List<XElement> chain = new ArrayList<>();
            XElement style;
            while (name != null && (style = styles.get(new Key(family, name))) != null && !chain.contains(style) && chain.size() < 32) {
                chain.add(style);
                name = attribute(style, STYLE, "parent-style-name");
            }

            return chain;
        }

        /** The nearest value of a property in the style's chain. */
        private static String property(List<XElement> chain, String properties, XName attribute) {
            for (XElement style : chain) {
                XElement element = style.element(STYLE.name(properties));
                String value = element == null ? null : element.attributeValue(attribute);
                if (value != null) {
                    return value;
                }
            }
            return null;
        }

        CellStyle cell(String name) {
            if (name == null) {
                return CellStyle.DEFAULT;
            }

            CellStyle cached = cells.get(name);
            if (cached != null) {
                return cached;
            }

            List<XElement> chain = chain("table-cell", name);
            String background = property(chain, "table-cell-properties", FO.name("background-color"));
            Color fill = background == null ? null : Color.tryParseHex(background).orElse(null);
            String all = property(chain, "table-cell-properties", FO.name("border"));
            String align = property(chain, "paragraph-properties", FO.name("text-align"));
            Double marginPoints = points(property(chain, "paragraph-properties", FO.name("margin-left")));
            double margin = marginPoints != null ? marginPoints : 0;
            String dataStyle = null;
            for (XElement element : chain) {
                dataStyle = attribute(element, STYLE, "data-style-name");
                if (dataStyle != null) {
                    break;
                }
            }
            CellFont font = font(chain);
            CellStyle style = new CellStyle()
                .withFont(font != null ? font : CellFont.DEFAULT)
                .withFill(fill)
                .withBorder(new CellBorders()
                    .withTop(border(orElse(property(chain, "table-cell-properties", FO.name("border-top")), all)))
                    .withBottom(border(orElse(property(chain, "table-cell-properties", FO.name("border-bottom")), all)))
                    .withLeft(border(orElse(property(chain, "table-cell-properties", FO.name("border-left")), all)))
                    .withRight(border(orElse(property(chain, "table-cell-properties", FO.name("border-right")), all))))
                .withHorizontalAlignment(switch (align == null ? "" : align) {
                    case "start", "left" -> CellHorizontalAlignment.LEFT;
                    case "center" -> CellHorizontalAlignment.CENTER;
                    case "end", "right" -> CellHorizontalAlignment.RIGHT;
                    default -> CellHorizontalAlignment.GENERAL;
                })
                .withVerticalAlignment(switch (Objects.requireNonNullElse(property(chain, "table-cell-properties", STYLE.name("vertical-align")), "")) {
                    case "top" -> CellVerticalAlignment.TOP;
                    case "middle" -> CellVerticalAlignment.CENTER;
                    default -> CellVerticalAlignment.BOTTOM;
                })
                .withWrapText("wrap".equals(property(chain, "table-cell-properties", FO.name("wrap-option"))))
                .withIndent((int) Math.clamp(NetMath.round(margin / (3 * 7 * 0.75)), 0, 250))
                .withNumberFormat(numberFormat(dataStyle));
            cells.put(name, style);
            return style;
        }

        private static String orElse(String value, String fallback) {
            return value != null ? value : fallback;
        }

        CellFont text(String name) {
            if (name == null) {
                return null;
            }
            CellFont font = font(chain("text", name));
            return font != null && !font.equals(CellFont.DEFAULT) ? font : null;
        }

        private CellFont font(List<XElement> chain) {
            if (chain.isEmpty()) {
                return null;
            }

            String face = property(chain, "text-properties", STYLE.name("font-name"));
            String family;
            if (face != null) {
                family = fonts.getOrDefault(face, face);
            } else {
                String css = property(chain, "text-properties", FO.name("font-family"));
                family = css == null ? null : trimQuotes(css);
            }
            Double size = points(property(chain, "text-properties", FO.name("font-size")));
            String hex = property(chain, "text-properties", FO.name("color"));
            String weight = Objects.requireNonNullElse(property(chain, "text-properties", FO.name("font-weight")), "");
            String posture = Objects.requireNonNullElse(property(chain, "text-properties", FO.name("font-style")), "");
            return new CellFont()
                .withName(family)
                .withSize(size != null && size >= 1 && size <= 409 ? size : null)
                .withBold(weight.equals("bold") || weight.equals("700") || weight.equals("800") || weight.equals("900"))
                .withItalic(posture.equals("italic") || posture.equals("oblique"))
                .withColor(hex == null ? null : Color.tryParseHex(hex).orElse(null));
        }

        private static CellBorderLine border(String value) {
            // "0.75pt solid #000000"; none, hidden and a zero width draw nothing.
            if (value == null) {
                return null;
            }

            List<String> parts = new ArrayList<>();
            for (String part : value.split(" ")) {
                if (!part.isEmpty()) {
                    parts.add(part);
                }
            }
            if (parts.contains("none") || parts.contains("hidden")) {
                return null;
            }

            double width = 0.75;
            for (String part : parts) {
                Double points = points(part);
                if (points != null) {
                    width = points;
                    break;
                }
            }
            if (width <= 0) {
                return null;
            }

            Color color = null;
            for (String part : parts) {
                if (part.startsWith("#")) {
                    color = Color.tryParseHex(part).orElse(null);
                    break;
                }
            }
            return new CellBorderLine(width <= 1 ? CellBorderStyle.THIN : width <= 2 ? CellBorderStyle.MEDIUM : CellBorderStyle.THICK, color);
        }

        /**
         * A data style as an Excel code; null for General, booleans and the writer's short date (an automatic-order
         * m/d/yyyy). LibreOffice marks other dates automatic-order too when they match its language's default
         * (dd.mm.yyyy hh:mm in German); those keep their code.
         */
        private String numberFormat(String name) {
            XElement style = name == null ? null : data.get(name);
            if (style == null || style.name() == NUMBER.name("boolean-style")) {
                return null;
            }

            String code = OdsNumberFormat.toExcel(style, data::get);
            boolean isShortDate = "true".equals(attribute(style, NUMBER, "automatic-order"))
                && ("m/d/yyyy".equals(code) || "m/d/yyyy h:mm".equals(code));
            return code == null || code.equals("General") || isShortDate ? null : code;
        }

        Double columnWidth(String name) {
            Double points = points(property(chain("table-column", name), "table-column-properties", STYLE.name("column-width")));
            if (points == null) {
                return null;
            }

            // The writer's rule backwards: points / 5.55 is the stored width; Excel shows it less its 5 px padding.
            return Math.clamp(NetMath.round(((points / 5.55 * 7) - 5) / 7, 2), 0, 255);
        }

        Double rowHeight(String name) {
            List<XElement> chain = chain("table-row", name);
            if (!"false".equals(property(chain, "table-row-properties", STYLE.name("use-optimal-row-height")))) {
                return null;
            }
            Double points = points(property(chain, "table-row-properties", STYLE.name("row-height")));
            return points != null && points > 0 && points <= 409 ? points : null;
        }

        SheetPageSetup pageSetup(String tableStyle) {
            SheetPageSetup setup = new SheetPageSetup();
            String master = null;
            for (XElement style : chain("table", tableStyle)) {
                master = attribute(style, STYLE, "master-page-name");
                if (master != null) {
                    break;
                }
            }
            XElement page = master == null ? null : masters.get(master);
            String layoutName = page == null ? null : attribute(page, STYLE, "page-layout-name");
            XElement layout = layoutName == null ? null : layouts.get(layoutName);
            XElement properties = layout == null ? null : layout.element(STYLE.name("page-layout-properties"));
            if (properties == null) {
                return setup;
            }

            Double width = points(attribute(properties, FO, "page-width"));
            Double height = points(attribute(properties, FO, "page-height"));
            boolean landscape = "landscape".equals(attribute(properties, STYLE, "print-orientation")) || (width != null && height != null && width > height);
            double w = width != null ? width : 0;
            double h = height != null ? height : 0;
            double shortSide = Math.min(w, h);
            double longSide = Math.max(w, h);
            Integer wide = scale(properties, "X");
            Integer tall = scale(properties, "Y");
            PageMargins defaults = SheetPageSetup.DEFAULT_MARGINS;
            boolean fit = wide != null || tall != null;
            return setup
                .withOrientation(landscape ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT)
                .withPaperSize(Math.abs(shortSide - 612) < 2 && Math.abs(longSide - 792) < 2 ? SheetPaperSize.LETTER : SheetPaperSize.A4)
                .withMargins(new PageMargins(margin(properties, "top", defaults.top()), margin(properties, "right", defaults.right()),
                    margin(properties, "bottom", defaults.bottom()), margin(properties, "left", defaults.left())))
                .withFitToPagesWide(fit ? (wide != null ? wide : 0) : null)
                .withFitToPagesTall(fit ? (tall != null ? tall : 0) : null);
        }

        /** A margin; one beyond the largest page (200 inches) is no margin. */
        private static Length margin(XElement properties, String side, Length fallback) {
            Double points = points(attribute(properties, FO, "margin-" + side));
            return points != null && points >= 0 && points <= 14_400 ? Length.fromPoints(points) : fallback;
        }

        private static Integer scale(XElement properties, String axis) {
            String value = attribute(properties, STYLE, "scale-to-" + axis);
            if (value == null) {
                for (XAttribute attribute : properties.attributes()) {
                    if (attribute.name().localName().equals("scale-to-" + axis)) {
                        value = attribute.value();
                        break;
                    }
                }
            }
            return digits(value);
        }
    }
}
