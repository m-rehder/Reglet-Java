package com.maganati.reglet.ods;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorderStyle;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellRange;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.CellVerticalAlignment;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.RichText;
import com.maganati.reglet.RichTextRun;
import com.maganati.reglet.SheetPageSetup;
import com.maganati.reglet.SheetPaperSize;
import com.maganati.reglet.Workbook;
import com.maganati.reglet.Worksheet;
import com.maganati.reglet.WorksheetCell;
import com.maganati.reglet.WorksheetImage;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CellReference;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.internal.xml.XNode;
import com.maganati.reglet.internal.xml.XText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Writes a {@link Workbook} as ODS (OpenDocument Spreadsheet, LibreOffice Calc; ADR-0047): sheets, text, rich text,
 * numbers, dates, booleans, formulas (translated to OpenFormula without cached values; LibreOffice calculates them on
 * load), cell styles (font, fill, borders, alignment, wrap, indent), merged ranges, column widths and row heights,
 * number formats as ODF data styles, images anchored at cells, and the page setup (paper, orientation, margins, fit to
 * pages, print area, repeated rows).
 */
public final class OdsWorkbookWriter {
    static final String OFFICE = "urn:oasis:names:tc:opendocument:xmlns:office:1.0";
    static final String STYLE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";
    static final String TEXT = "urn:oasis:names:tc:opendocument:xmlns:text:1.0";
    static final String TABLE = "urn:oasis:names:tc:opendocument:xmlns:table:1.0";
    static final String FO = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0";
    static final String SVG = "urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0";
    static final String NUMBER = "urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0";
    static final String DRAW = "urn:oasis:names:tc:opendocument:xmlns:drawing:1.0";
    static final String XLINK = "http://www.w3.org/1999/xlink";

    /** OpenFormula; without this declaration LibreOffice does not read {@code of:=} and every formula is Err:510. */
    static final String OPEN_FORMULA = "urn:oasis:names:tc:opendocument:xmlns:of:1.2";

    /** The workbook's default font, as for XLSX (LibreOffice shows Carlito where Calibri is missing). */
    private static final String DEFAULT_FONT = "Calibri";
    private static final double DEFAULT_FONT_SIZE = 11;

    /** One indent step of Excel: three digit widths of the default font (7 px each at 96 dpi). */
    private static final double INDENT_POINTS = 3 * 7 * 0.75;

    /** Creates the writer. */
    public OdsWorkbookWriter() {}

    /** Writes the workbook with the default options. */
    public WriteResult write(Workbook workbook, OutputStream output) throws IOException {
        return write(workbook, output, null);
    }

    /**
     * Writes the workbook to the stream; the stream stays open. Interrupting the thread cancels the write.
     *
     * @param workbook the workbook; it needs at least one sheet
     * @param output the target stream
     * @param options writer options; null uses {@link OdsWriteOptions#DEFAULT}
     * @throws DocumentValidationException the workbook has no sheet, or a sheet name is invalid or used twice
     */
    public WriteResult write(Workbook workbook, OutputStream output, OdsWriteOptions options) throws IOException {
        Objects.requireNonNull(workbook, "workbook");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        if (workbook.worksheets().isEmpty()) {
            throw new DocumentValidationException("ODS: a workbook needs at least one sheet.");
        }

        // The same names as for XLSX: LibreOffice refuses the same characters, and a workbook stays writable as both.
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Worksheet sheet : workbook.worksheets()) {
            if (!Workbook.isValidSheetName(sheet.name()) || !names.add(sheet.name())) {
                throw new DocumentValidationException("ODS: '" + sheet.name() + "' is not a valid or unique sheet name.");
            }
        }

        OdsWriteOptions effective = options != null ? options : OdsWriteOptions.DEFAULT;
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            Styles styles = Styles.collect(workbook, handler, warnings);
            try (OdsPackageWriter writer = new OdsPackageWriter(stream, effective.invalidXmlCharacters())) {
                writer.addXmlPart("styles.xml", xml -> writeStyles(xml, styles));
                writer.addXmlPart("content.xml", xml -> writeContent(xml, workbook, styles));
                for (Picture picture : styles.pictureOrder) {
                    writer.addBinaryPart(picture.path(), mediaType(picture.image()), picture.image().rawData());
                }
            }

            return null;
        }, warnings, effective);
    }

    private record Picture(WorksheetImage image, String path) {}

    private static String mediaType(WorksheetImage image) {
        return image.info().mediaType() == ImageMediaType.PNG ? "image/png" : "image/jpeg";
    }

    private static void writeStyles(XmlWriter writer, Styles styles) {
        writer.writeStartElement("office", "document-styles", OFFICE);
        namespaces(writer);
        writer.writeAttributeString("office", "version", OFFICE, "1.3");
        writer.writeStartElement("office", "font-face-decls", OFFICE);
        fontFace(writer, DEFAULT_FONT);
        writer.writeEndElement();
        writer.writeStartElement("office", "styles", OFFICE);
        writer.writeStartElement("style", "default-style", STYLE);
        writer.writeAttributeString("style", "family", STYLE, "table-cell");
        writer.writeStartElement("style", "text-properties", STYLE);
        writer.writeAttributeString("style", "font-name", STYLE, DEFAULT_FONT);
        writer.writeAttributeString("fo", "font-size", FO, points(DEFAULT_FONT_SIZE));
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeStartElement("style", "style", STYLE);
        writer.writeAttributeString("style", "name", STYLE, "Default");
        writer.writeAttributeString("style", "family", STYLE, "table-cell");
        writer.writeEndElement();
        writer.writeEndElement();
        styles.writePageLayouts(writer);
        writer.writeEndElement();
    }

    private static void writeContent(XmlWriter writer, Workbook workbook, Styles styles) {
        writer.writeStartElement("office", "document-content", OFFICE);
        namespaces(writer);
        writer.writeAttributeString("office", "version", OFFICE, "1.3");
        writer.writeStartElement("office", "font-face-decls", OFFICE);
        for (String font : styles.fonts) {
            fontFace(writer, font);
        }

        writer.writeEndElement();
        styles.write(writer);
        writer.writeStartElement("office", "body", OFFICE);
        writer.writeStartElement("office", "spreadsheet", OFFICE);
        for (Worksheet sheet : workbook.worksheets()) {
            Cancellation.check();
            new SheetWriter(writer, sheet, styles).write();
        }

        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static long key(int row, int column) {
        return ((long) row << 16) | column;
    }

    /** One table: columns, rows with their cells, merges as covered cells and images. */
    private static final class SheetWriter {
        private final XmlWriter writer;
        private final Worksheet sheet;
        private final Styles styles;
        private final Map<Long, WorksheetCell> cells = new HashMap<>();
        private final Map<Long, List<WorksheetImage>> images = new HashMap<>();
        private final Map<Long, CellRange> anchors = new HashMap<>();
        private final Map<Integer, List<WorksheetCell>> byRow = new HashMap<>();
        private final Map<Integer, List<Integer>> anchorRows = new HashMap<>();
        private final Map<Integer, List<WorksheetImage>> imageRows = new HashMap<>();
        private final Set<Integer> contentRows = new java.util.HashSet<>();
        private final Map<Integer, List<CellRange>> starting = new HashMap<>();
        private final List<CellRange> active = new ArrayList<>();
        private int lastColumn;

        SheetWriter(XmlWriter writer, Worksheet sheet, Styles styles) {
            this.writer = writer;
            this.sheet = sheet;
            this.styles = styles;
        }

        void write() {
            writer.writeStartElement("table", "table", TABLE);
            writer.writeAttributeString("table", "name", TABLE, sheet.name());
            writer.writeAttributeString("table", "style-name", TABLE, styles.tables.get(sheet));
            SheetPageSetup setup = sheet.pageSetup();
            if (setup.printArea() != null) {
                // 'Sheet'.A1:'Sheet'.D20, as LibreOffice writes a print range.
                String quoted = "'" + sheet.name().replace("'", "''") + "'";
                List<String> parts = new ArrayList<>();
                for (String part : setup.printArea().split(":", -1)) {
                    parts.add(quoted + "." + part);
                }
                writer.writeAttributeString("table", "print-ranges", TABLE, String.join(":", parts));
            }

            int lastColumnOfCells = 1;
            int lastRow = 1;
            for (WorksheetCell cell : sheet.cells()) {
                cells.put(key(cell.row(), cell.column()), cell);
                byRow.computeIfAbsent(cell.row(), row -> new ArrayList<>()).add(cell);
                contentRows.add(cell.row());
                lastColumnOfCells = Math.max(lastColumnOfCells, cell.column());
                lastRow = Math.max(lastRow, cell.row());
            }
            for (int column : sheet.columnWidths().keySet()) {
                lastColumnOfCells = Math.max(lastColumnOfCells, column);
            }
            for (CellRange range : sheet.mergedRanges()) {
                lastColumnOfCells = Math.max(lastColumnOfCells, range.lastColumn());
                lastRow = Math.max(lastRow, range.lastRow());
                anchors.put(key(range.firstRow(), range.firstColumn()), range);
                anchorRows.computeIfAbsent(range.firstRow(), row -> new ArrayList<>()).add(range.firstColumn());
                contentRows.add(range.firstRow());
                starting.computeIfAbsent(range.firstRow(), row -> new ArrayList<>()).add(range);
            }
            lastColumn = lastColumnOfCells;
            for (WorksheetImage image : sheet.images()) {
                images.computeIfAbsent(key(image.row(), image.column()), at -> new ArrayList<>()).add(image);
                imageRows.computeIfAbsent(image.row(), row -> new ArrayList<>()).add(image);
                contentRows.add(image.row());
                lastColumn = Math.max(lastColumn, image.column());
                lastRow = Math.max(lastRow, image.row());
            }
            for (int row : sheet.rowHeights().keySet()) {
                lastRow = Math.max(lastRow, row);
            }
            if (setup.repeatRows() != null) {
                lastRow = Math.max(lastRow, setup.repeatRows().last());
            }

            // Columns: runs of equal width share one element.
            for (int column = 1; column <= lastColumn;) {
                String style = styles.columnStyle(sheet, column);
                int run = 1;
                while (column + run <= lastColumn && Objects.equals(styles.columnStyle(sheet, column + run), style)) {
                    run++;
                }

                writer.writeStartElement("table", "table-column", TABLE);
                if (style != null) {
                    writer.writeAttributeString("table", "style-name", TABLE, style);
                }

                repeated(writer, "number-columns-repeated", run);
                writer.writeEndElement();
                column += run;
            }

            // Repeated rows are wrapped in table:table-header-rows, so the rows before, inside and after are written apart.
            // The merges that cover the current row are swept from top to bottom: a merge of the whole sheet is one covered
            // cell repeated across the row and one row repeated down the sheet, not 1.7e10 covered cells.
            SheetPageSetup.Rows repeat = setup.repeatRows();
            if (repeat != null) {
                writeRows(1, repeat.first() - 1);
                writer.writeStartElement("table", "table-header-rows", TABLE);
                writeRows(repeat.first(), repeat.last());
                writer.writeEndElement();
                writeRows(repeat.last() + 1, lastRow);
            } else {
                writeRows(1, lastRow);
            }

            writer.writeEndElement();
        }

        private void writeRows(int from, int to) {
            for (int row = from; row <= to;) {
                Cancellation.check();
                int current = row;
                active.removeIf(range -> range.lastRow() < current);
                active.addAll(starting.getOrDefault(row, List.of()));
                String rowStyle = styles.rowStyle(sheet, row);
                boolean isHidden = Styles.isHidden(sheet, row);

                // Rows without content of their own, with the same height and under the same merges, are one element.
                int run = 1;
                if (!contentRows.contains(row) && !starting.containsKey(row)) {
                    int lastOfActive = active.isEmpty() ? Integer.MAX_VALUE : active.stream().mapToInt(CellRange::lastRow).min().getAsInt();
                    while (row + run <= to && row + run <= lastOfActive && !contentRows.contains(row + run) && !starting.containsKey(row + run)
                            && Objects.equals(styles.rowStyle(sheet, row + run), rowStyle) && Styles.isHidden(sheet, row + run) == isHidden) {
                        run++;
                    }
                }

                rowStart(writer, rowStyle, run, isHidden);
                writeRowCells(row);
                writer.writeEndElement();
                row += run;
            }
        }

        private void writeRowCells(int row) {
            // The covered columns of the row (merges do not overlap), and the columns with a cell, a merge's anchor or an image.
            List<int[]> covered = new ArrayList<>();
            for (CellRange range : active) {
                int first = range.firstRow() == row ? range.firstColumn() + 1 : range.firstColumn();
                if (first <= range.lastColumn()) {
                    covered.add(new int[] {first, range.lastColumn()});
                }
            }
            covered.sort((a, b) -> Integer.compare(a[0], b[0]));
            TreeSet<Integer> columns = new TreeSet<>();
            for (WorksheetCell cell : byRow.getOrDefault(row, List.of())) {
                columns.add(cell.column());
            }
            columns.addAll(anchorRows.getOrDefault(row, List.of()));
            for (WorksheetImage image : imageRows.getOrDefault(row, List.of())) {
                columns.add(image.column());
            }
            List<Integer> content = new ArrayList<>(columns);
            int next = 0;
            int span = 0;
            int[] empty = {0};
            for (int column = 1; column <= lastColumn;) {
                while (span < covered.size() && covered.get(span)[1] < column) {
                    span++;
                }

                boolean isCovered = span < covered.size() && covered.get(span)[0] <= column;
                int nextContent = next < content.size() ? content.get(next) : Integer.MAX_VALUE;
                if (nextContent == column) {
                    emptyCells(writer, empty);
                    writeOne(row, column, isCovered);
                    next++;
                    column++;
                } else if (isCovered) {
                    emptyCells(writer, empty);
                    int end = Math.min(covered.get(span)[1], nextContent - 1);
                    writer.writeStartElement("table", "covered-table-cell", TABLE);
                    repeated(writer, "number-columns-repeated", end - column + 1);
                    writer.writeEndElement();
                    column = end + 1;
                } else {
                    int stop = Math.min(Math.min(nextContent, span < covered.size() ? covered.get(span)[0] : Integer.MAX_VALUE), lastColumn + 1);
                    empty[0] += stop - column;
                    column = stop;
                }
            }

            emptyCells(writer, empty);
        }

        private void writeOne(int row, int column, boolean isCovered) {
            WorksheetCell cell = cells.get(key(row, column));
            writer.writeStartElement("table", isCovered ? "covered-table-cell" : "table-cell", TABLE);
            CellRange merged = anchors.get(key(row, column));
            if (merged != null) {
                repeated(writer, "number-rows-spanned", merged.lastRow() - merged.firstRow() + 1);
                repeated(writer, "number-columns-spanned", merged.lastColumn() - merged.firstColumn() + 1);
            }

            if (cell != null) {
                writeCell(writer, cell, styles);
            }

            for (WorksheetImage image : images.getOrDefault(key(row, column), List.of())) {
                writeImage(writer, image, styles);
            }

            writer.writeEndElement();
        }
    }

    /** An image whose top-left corner sits in its cell, as LibreOffice anchors one to a cell. */
    private static void writeImage(XmlWriter writer, WorksheetImage image, Styles styles) {
        String path = styles.imagePath(image);
        int number = styles.nextFrame();
        writer.writeStartElement("draw", "frame", DRAW);
        writer.writeAttributeString("draw", "z-index", DRAW, Integer.toString(number - 1));
        writer.writeAttributeString("draw", "name", DRAW, "Image " + number);
        writer.writeAttributeString("svg", "width", SVG, points((image.widthPixels() != null ? image.widthPixels() : image.info().pixelWidth()) * 0.75));
        writer.writeAttributeString("svg", "height", SVG, points((image.heightPixels() != null ? image.heightPixels() : image.info().pixelHeight()) * 0.75));
        writer.writeAttributeString("svg", "x", SVG, "0pt");
        writer.writeAttributeString("svg", "y", SVG, "0pt");
        writer.writeStartElement("draw", "image", DRAW);
        writer.writeAttributeString("xlink", "href", XLINK, path);
        writer.writeAttributeString("xlink", "type", XLINK, "simple");
        writer.writeAttributeString("xlink", "show", XLINK, "embed");
        writer.writeAttributeString("xlink", "actuate", XLINK, "onLoad");
        writer.writeAttributeString("draw", "mime-type", DRAW, mediaType(image));
        writer.writeStartElement("text", "p", TEXT);
        writer.writeEndElement();
        writer.writeEndElement();
        if (image.alternativeText() != null) {
            writer.writeElementString("svg", "desc", SVG, image.alternativeText());
        }

        writer.writeEndElement();
    }

    private static void rowStart(XmlWriter writer, String style, int repeated, boolean isHidden) {
        writer.writeStartElement("table", "table-row", TABLE);
        if (style != null) {
            writer.writeAttributeString("table", "style-name", TABLE, style);
        }

        if (isHidden) {
            writer.writeAttributeString("table", "visibility", TABLE, "collapse");
        }

        repeated(writer, "number-rows-repeated", repeated);
    }

    private static void emptyCells(XmlWriter writer, int[] count) {
        if (count[0] == 0) {
            return;
        }

        writer.writeStartElement("table", "table-cell", TABLE);
        repeated(writer, "number-columns-repeated", count[0]);
        writer.writeEndElement();
        count[0] = 0;
    }

    private static void repeated(XmlWriter writer, String attribute, int count) {
        if (count > 1) {
            writer.writeAttributeString("table", attribute, TABLE, Integer.toString(count));
        }
    }

    private static void writeCell(XmlWriter writer, WorksheetCell cell, Styles styles) {
        String style = styles.cellStyleName(cell);
        if (style != null) {
            writer.writeAttributeString("table", "style-name", TABLE, style);
        }

        String formula = styles.formulas.get(cell);
        if (formula != null) {
            writer.writeAttributeString("table", "formula", TABLE, formula);
        } else if (cell.formula() != null) {
            // A formula the translator cannot read is shown as its text (reported when the styles were collected).
            writer.writeAttributeString("office", "value-type", OFFICE, "string");
            writer.writeStartElement("text", "p", TEXT);
            writeText(writer, "=" + cell.formula(), true);
            writer.writeEndElement();
            return;
        }

        // A formula cell keeps the value a reader cached; LibreOffice calculates it again anyway.
        Object value = cell.value();
        if (value instanceof Double number) {
            writer.writeAttributeString("office", "value-type", OFFICE, "float");
            writer.writeAttributeString("office", "value", OFFICE, NetFormat.roundTrip(number));
        } else if (value instanceof LocalDateTime date) {
            writer.writeAttributeString("office", "value-type", OFFICE, "date");
            writer.writeAttributeString("office", "date-value", OFFICE, dateValue(date));
        } else if (value instanceof Boolean flag) {
            writer.writeAttributeString("office", "value-type", OFFICE, "boolean");
            writer.writeAttributeString("office", "boolean-value", OFFICE, flag ? "true" : "false");
        } else if (value instanceof String text) {
            writer.writeAttributeString("office", "value-type", OFFICE, "string");
            for (String line : text.split("\n", -1)) {
                writer.writeStartElement("text", "p", TEXT);
                writeText(writer, trimEndCarriageReturns(line), true);
                writer.writeEndElement();
            }
        } else if (value instanceof RichText rich) {
            writer.writeAttributeString("office", "value-type", OFFICE, "string");
            writeRichText(writer, rich, styles);
        }
    }

    private static String trimEndCarriageReturns(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\r') {
            end--;
        }
        return text.substring(0, end);
    }

    /** A date as {@code office:date-value}: the day alone, or with the time when it has one. */
    static String dateValue(LocalDateTime date) {
        String day = String.format("%04d-%02d-%02d", date.getYear(), date.getMonthValue(), date.getDayOfMonth());
        if (date.toLocalTime().equals(LocalTime.MIDNIGHT)) {
            return day;
        }

        // .NET "ss.FFFFFFF": up to seven digits of the second, trailing zeros (and the point) left out.
        String fraction = String.format("%07d", date.getNano() / 100).replaceFirst("0+$", "");
        return day + String.format("T%02d:%02d:%02d", date.getHour(), date.getMinute(), date.getSecond()) + (fraction.isEmpty() ? "" : "." + fraction);
    }

    private static void writeRichText(XmlWriter writer, RichText rich, Styles styles) {
        // Each line of the cell is its own paragraph; a run that holds a line break continues in the next one.
        writer.writeStartElement("text", "p", TEXT);
        boolean atStart = true;
        for (RichTextRun run : rich.runs()) {
            String[] parts = run.text().split("\n", -1);
            for (int index = 0; index < parts.length; index++) {
                if (index > 0) {
                    writer.writeEndElement();
                    writer.writeStartElement("text", "p", TEXT);
                    atStart = true;
                }

                String part = trimEndCarriageReturns(parts[index]);
                if (part.isEmpty()) {
                    continue;
                }

                String style = styles.textStyle(run.font());
                if (style != null) {
                    writer.writeStartElement("text", "span", TEXT);
                    writer.writeAttributeString("text", "style-name", TEXT, style);
                }

                writeText(writer, part, atStart);
                atStart = false;
                if (style != null) {
                    writer.writeEndElement();
                }
            }
        }

        writer.writeEndElement();
    }

    /**
     * Text with ODF's white-space rules: a space at the start of a paragraph and every space after another one are
     * {@code text:s}, a tab is {@code text:tab}; otherwise a reader collapses them.
     */
    private static void writeText(XmlWriter writer, String text, boolean atStart) {
        int start = 0;
        boolean previousSpace = atStart;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c == '\t' || (c == ' ' && previousSpace)) {
                writer.writeString(text.substring(start, index));
                if (c == '\t') {
                    writer.writeStartElement("text", "tab", TEXT);
                    writer.writeEndElement();
                    start = index + 1;
                    previousSpace = false;
                    continue;
                }

                int end = index;
                while (end < text.length() && text.charAt(end) == ' ') {
                    end++;
                }

                writer.writeStartElement("text", "s", TEXT);
                if (end - index > 1) {
                    writer.writeAttributeString("text", "c", TEXT, Integer.toString(end - index));
                }
                writer.writeEndElement();
                start = end;
                index = end - 1;
                previousSpace = true;
                continue;
            }

            previousSpace = c == ' ';
        }

        writer.writeString(text.substring(start));
    }

    private static void namespaces(XmlWriter writer) {
        writer.writeAttributeString("xmlns", "style", null, STYLE);
        writer.writeAttributeString("xmlns", "text", null, TEXT);
        writer.writeAttributeString("xmlns", "table", null, TABLE);
        writer.writeAttributeString("xmlns", "fo", null, FO);
        writer.writeAttributeString("xmlns", "svg", null, SVG);
        writer.writeAttributeString("xmlns", "number", null, NUMBER);
        writer.writeAttributeString("xmlns", "of", null, OPEN_FORMULA);
        writer.writeAttributeString("xmlns", "draw", null, DRAW);
        writer.writeAttributeString("xmlns", "xlink", null, XLINK);
    }

    private static void fontFace(XmlWriter writer, String name) {
        writer.writeStartElement("style", "font-face", STYLE);
        writer.writeAttributeString("style", "name", STYLE, name);
        // A CSS font family: quoted when it has a space; in double quotes when it has an apostrophe.
        writer.writeAttributeString("svg", "font-family", SVG, name.contains("'") ? "\"" + name + "\"" : name.contains(" ") ? "'" + name + "'" : name);
        writer.writeEndElement();
    }

    /**
     * A column width as LibreOffice reads Excel's: the stored width (digits plus Excel's 5 px padding, in 1/256, as the
     * XLSX writer stores it, ADR-0046) times 5.55 pt. Measured on LibreOffice 26.8 (20 → 4.055 cm, 8.43 → 1.79 cm,
     * 50 → 9.929 cm), so a workbook shows the same as XLSX and as ODS there, and LibreOffice saves it back as 20.
     */
    static double columnWidthPoints(double displayed) {
        return Math.min(255, Math.floor(((displayed * 7) + 5) / 7 * 256) / 256) * 5.55;
    }

    static String points(double points) {
        return NetFormat.fixed(points, 3) + "pt";
    }

    static String hex(Color color) {
        return String.format("#%02x%02x%02x", color.red(), color.green(), color.blue());
    }

    private record CellKey(CellStyle style, String data) {}

    /**
     * The automatic styles of a workbook, collected before the content is written: cell styles, text styles of rich
     * text runs, column and row styles, and the data styles of dates and booleans.
     */
    private static final class Styles {
        private final Map<CellKey, String> cells = new LinkedHashMap<>();
        private final Map<CellFont, String> texts = new LinkedHashMap<>();
        private final Map<Double, String> columns = new LinkedHashMap<>();
        private final Map<Double, String> rows = new LinkedHashMap<>();
        final TreeSet<String> fonts = new TreeSet<>(Set.of(DEFAULT_FONT));
        private final Map<String, String> dataNames = new HashMap<>();
        private final List<XElement> dataStyles = new ArrayList<>();
        private UnsupportedFeatureHandler handler;
        final Map<WorksheetCell, String> formulas = new IdentityHashMap<>();
        // One picture per distinct image data (a logo placed on every sheet is stored once), in the order first placed.
        private final Map<ByteBuffer, String> pictures = new HashMap<>();
        final List<Picture> pictureOrder = new ArrayList<>();
        private int frames;
        private final List<SheetPageSetup> pages = new ArrayList<>();
        final Map<Worksheet, String> tables = new IdentityHashMap<>();

        String imagePath(WorksheetImage image) {
            return pictures.get(ByteBuffer.wrap(image.rawData()));
        }

        /** The number of the next frame written, for its unique name and z-index. */
        int nextFrame() {
            return ++frames;
        }

        /** A page layout and a master page per distinct page setup (in styles.xml). */
        void writePageLayouts(XmlWriter writer) {
            writer.writeStartElement("office", "automatic-styles", OFFICE);
            for (int index = 0; index < pages.size(); index++) {
                SheetPageSetup page = pages.get(index);
                double width = page.paperSize() == SheetPaperSize.LETTER ? 612.0 : Length.fromMillimeters(210).points();
                double height = page.paperSize() == SheetPaperSize.LETTER ? 792.0 : Length.fromMillimeters(297).points();
                if (page.orientation() == PageOrientation.LANDSCAPE) {
                    double swap = width;
                    width = height;
                    height = swap;
                }

                writer.writeStartElement("style", "page-layout", STYLE);
                writer.writeAttributeString("style", "name", STYLE, "pm" + (index + 1));
                writer.writeStartElement("style", "page-layout-properties", STYLE);
                writer.writeAttributeString("fo", "page-width", FO, points(width));
                writer.writeAttributeString("fo", "page-height", FO, points(height));
                writer.writeAttributeString("style", "print-orientation", STYLE, page.orientation() == PageOrientation.LANDSCAPE ? "landscape" : "portrait");
                writer.writeAttributeString("fo", "margin-top", FO, points(page.margins().top().points()));
                writer.writeAttributeString("fo", "margin-bottom", FO, points(page.margins().bottom().points()));
                writer.writeAttributeString("fo", "margin-left", FO, points(page.margins().left().points()));
                writer.writeAttributeString("fo", "margin-right", FO, points(page.margins().right().points()));
                if (page.fitToPagesWide() != null || page.fitToPagesTall() != null) {
                    // Fit to N × M pages, as for XLSX: a missing count is 1, a 0 means as many as needed (left out).
                    int wide = page.fitToPagesWide() != null ? page.fitToPagesWide() : 1;
                    int tall = page.fitToPagesTall() != null ? page.fitToPagesTall() : 1;
                    if (wide > 0) {
                        writer.writeAttributeString("style", "scale-to-X", STYLE, Integer.toString(wide));
                    }

                    if (tall > 0) {
                        writer.writeAttributeString("style", "scale-to-Y", STYLE, Integer.toString(tall));
                    }
                }

                writer.writeEndElement();
                writer.writeEndElement();
            }

            writer.writeEndElement();
            writer.writeStartElement("office", "master-styles", OFFICE);
            for (int index = 0; index < pages.size(); index++) {
                writer.writeStartElement("style", "master-page", STYLE);
                writer.writeAttributeString("style", "name", STYLE, "PageStyle" + (index + 1));
                writer.writeAttributeString("style", "page-layout-name", STYLE, "pm" + (index + 1));

                // Without these LibreOffice Calc gives the page its default header and footer, and Excel's margins (to the
                // cells) grow by their height.
                writer.writeStartElement("style", "header", STYLE);
                writer.writeAttributeString("style", "display", STYLE, "false");
                writer.writeEndElement();
                writer.writeStartElement("style", "footer", STYLE);
                writer.writeAttributeString("style", "display", STYLE, "false");
                writer.writeEndElement();
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        static Styles collect(Workbook workbook, UnsupportedFeatureHandler handler, List<WriteWarning> warnings) {
            Styles styles = new Styles();
            styles.handler = handler;
            for (Worksheet sheet : workbook.worksheets()) {
                for (WorksheetCell cell : sheet.cells()) {
                    styles.cellStyleName(cell);
                    if (cell.value() instanceof RichText rich) {
                        for (RichTextRun run : rich.runs()) {
                            styles.textStyle(run.font());
                        }
                    }
                }

                // The same limits as for XLSX, so that a workbook is writable as both.
                for (Map.Entry<Integer, Double> entry : sheet.columnWidths().entrySet()) {
                    int column = entry.getKey();
                    double width = entry.getValue();
                    if (column < 1 || column > CellReference.MAX_COLUMN || !Double.isFinite(width) || width < 0 || width > 255) {
                        throw new DocumentValidationException("ODS: column " + column + " of '" + sheet.name() + "' needs a width of 0–255 characters.");
                    }

                    register(styles.columns, width, "co");
                }

                for (Map.Entry<Integer, Double> entry : sheet.rowHeights().entrySet()) {
                    int row = entry.getKey();
                    double height = entry.getValue();
                    if (row < 1 || row > CellReference.MAX_ROW || !Double.isFinite(height) || height < 0 || height > 409) {
                        throw new DocumentValidationException("ODS: row " + row + " of '" + sheet.name() + "' needs a height of 0–409 points.");
                    }

                    // A height of 0 hides the row (as in Excel); ODF needs a positive height, so the row is collapsed instead.
                    if (height > 0) {
                        register(styles.rows, height, "ro");
                    }
                }

                for (WorksheetCell cell : sheet.cells()) {
                    if (cell.formula() == null) {
                        continue;
                    }
                    OdsFormula.Result translated = OdsFormula.toOpenFormula(cell.formula());
                    if (translated.formula() != null) {
                        styles.formulas.put(cell, translated.formula());
                    } else {
                        handler.report("ODS: the formula of '" + sheet.name() + "'!" + cell.reference() + " uses " + translated.problem() + "; it is written as text.");
                    }
                }

                for (WorksheetImage image : sheet.images()) {
                    ByteBuffer data = ByteBuffer.wrap(image.rawData());
                    if (!styles.pictures.containsKey(data)) {
                        int number = styles.pictureOrder.size() + 1;
                        String extension = image.info().mediaType() == ImageMediaType.PNG ? "png" : "jpeg";
                        String path = "Pictures/image" + number + "." + extension;
                        styles.pictures.put(data, path);
                        styles.pictureOrder.add(new Picture(image, path));
                    }
                }

                // Equal page setups (without print area and repeated rows, which belong to the table) share one layout.
                SheetPageSetup page = sheet.pageSetup().withPrintArea(null).withRepeatRows(null);
                int index = styles.pages.indexOf(page);
                if (index < 0) {
                    styles.pages.add(page);
                    index = styles.pages.size() - 1;
                }

                styles.tables.put(sheet, "ta" + (index + 1));

                // Each merge looks only at the rows with values inside it, not at every cell of the sheet.
                TreeMap<Integer, List<WorksheetCell>> valued = new TreeMap<>();
                for (WorksheetCell cell : sheet.cells()) {
                    if (cell.value() != null) {
                        valued.computeIfAbsent(cell.row(), row -> new ArrayList<>()).add(cell);
                    }
                }
                List<String> hidden = new ArrayList<>();
                for (CellRange range : sheet.mergedRanges()) {
                    for (List<WorksheetCell> row : valued.subMap(range.firstRow(), true, range.lastRow(), true).values()) {
                        for (WorksheetCell cell : row) {
                            if (cell.column() >= range.firstColumn() && cell.column() <= range.lastColumn()
                                    && !(cell.row() == range.firstRow() && cell.column() == range.firstColumn())) {
                                hidden.add(cell.reference());
                            }
                        }
                    }
                }
                if (!hidden.isEmpty()) {
                    warnings.add(new WriteWarning("ODS: in '" + sheet.name() + "' the cells " + String.join(", ", hidden) + " lie inside a merged range; LibreOffice shows only its top-left cell."));
                }
            }

            return styles;
        }

        String columnStyle(Worksheet sheet, int column) {
            Double width = sheet.columnWidths().get(column);
            return width != null ? columns.get(width + 0.0) : null;
        }

        String rowStyle(Worksheet sheet, int row) {
            Double height = sheet.rowHeights().get(row);
            return height != null && height > 0 ? rows.get(height + 0.0) : null;
        }

        static boolean isHidden(Worksheet sheet, int row) {
            Double height = sheet.rowHeights().get(row);
            return height != null && height == 0;
        }

        /** The automatic style of a cell; null when it has none (default style, a text or number value). */
        String cellStyleName(WorksheetCell cell) {
            String data = dataStyle(cell.style().numberFormat(), cell.value());

            // An indented General cell is written left aligned, as Excel indents only left or right aligned text (ADR-0046).
            CellStyle style = cell.style().withNumberFormat(null);
            if (style.indent() > 0 && style.horizontalAlignment() == CellHorizontalAlignment.GENERAL) {
                style = style.withHorizontalAlignment(CellHorizontalAlignment.LEFT);
            }

            if (style.equals(CellStyle.DEFAULT) && data == null) {
                return null;
            }

            CellKey key = new CellKey(style, data);
            String name = cells.get(key);
            if (name == null) {
                name = "ce" + (cells.size() + 1);
                cells.put(key, name);
                font(style.font());
            }

            return name;
        }

        /**
         * The data style of a number format, or of a date or boolean without one; registered on first use. A format ODF
         * cannot show is reported once and the value's default is used.
         */
        private String dataStyle(String format, Object value) {
            String key;
            if (format != null && !format.equalsIgnoreCase("General")) {
                key = "code:" + format;
            } else if (value instanceof LocalDateTime date) {
                key = date.toLocalTime().equals(LocalTime.MIDNIGHT) ? "#date" : "#datetime";
            } else if (value instanceof Boolean) {
                key = "#bool";
            } else {
                return null;
            }

            if (dataNames.containsKey(key)) {
                String existing = dataNames.get(key);
                return existing != null ? existing : dataStyle(null, value);
            }

            String name = "N" + (dataNames.values().stream().filter(Objects::nonNull).count() + 1);
            List<XElement> elements;
            switch (key) {
                case "#date", "#datetime" -> elements = List.of(OdsNumberFormat.defaultDate(name, key.equals("#datetime")));
                case "#bool" -> elements = List.of(new XElement(XNamespace.get(NUMBER).name("boolean-style"),
                    new XAttribute(XNamespace.get(STYLE).name("name"), name), new XElement(XNamespace.get(NUMBER).name("boolean"))));
                default -> {
                    OdsNumberFormat.Result translated = OdsNumberFormat.toDataStyles(format, name);
                    elements = translated.styles();
                    if (translated.problem() != null) {
                        handler.report(elements == null
                            ? "ODS: the number format \"" + format + "\" uses " + translated.problem() + "; the value is shown without it."
                            : "ODS: the number format \"" + format + "\" uses " + translated.problem() + ", which is left out.");
                    }
                }
            }

            if (elements == null) {
                dataNames.put(key, null);
                return dataStyle(null, value);
            }

            dataNames.put(key, name);
            dataStyles.addAll(elements);
            return name;
        }

        String textStyle(CellFont font) {
            if (font == null || font.equals(CellFont.DEFAULT)) {
                return null;
            }

            String name = texts.get(font);
            if (name == null) {
                name = "T" + (texts.size() + 1);
                texts.put(font, name);
                font(font);
            }

            return name;
        }

        private void font(CellFont font) {
            if (font.name() != null && !font.name().isEmpty()) {
                fonts.add(font.name());
            }
        }

        private static void register(Map<Double, String> table, double value, String prefix) {
            // + 0.0: -0 and 0 are one width, as for .NET's double keys.
            table.putIfAbsent(value + 0.0, prefix + (table.size() + 1));
        }

        void write(XmlWriter writer) {
            writer.writeStartElement("office", "automatic-styles", OFFICE);
            for (XElement style : dataStyles) {
                writeElement(writer, style);
            }

            for (int index = 0; index < pages.size(); index++) {
                writer.writeStartElement("style", "style", STYLE);
                writer.writeAttributeString("style", "name", STYLE, "ta" + (index + 1));
                writer.writeAttributeString("style", "family", STYLE, "table");
                writer.writeAttributeString("style", "master-page-name", STYLE, "PageStyle" + (index + 1));
                writer.writeStartElement("style", "table-properties", STYLE);
                writer.writeAttributeString("table", "display", TABLE, "true");
                writer.writeEndElement();
                writer.writeEndElement();
            }

            for (Map.Entry<Double, String> entry : columns.entrySet()) {
                writer.writeStartElement("style", "style", STYLE);
                writer.writeAttributeString("style", "name", STYLE, entry.getValue());
                writer.writeAttributeString("style", "family", STYLE, "table-column");
                writer.writeStartElement("style", "table-column-properties", STYLE);
                writer.writeAttributeString("style", "column-width", STYLE, points(columnWidthPoints(entry.getKey())));
                writer.writeEndElement();
                writer.writeEndElement();
            }

            for (Map.Entry<Double, String> entry : rows.entrySet()) {
                writer.writeStartElement("style", "style", STYLE);
                writer.writeAttributeString("style", "name", STYLE, entry.getValue());
                writer.writeAttributeString("style", "family", STYLE, "table-row");
                writer.writeStartElement("style", "table-row-properties", STYLE);
                writer.writeAttributeString("style", "row-height", STYLE, points(entry.getKey()));
                writer.writeAttributeString("style", "use-optimal-row-height", STYLE, "false");
                writer.writeEndElement();
                writer.writeEndElement();
            }

            for (Map.Entry<CellKey, String> entry : cells.entrySet()) {
                writeCellStyle(writer, entry.getValue(), entry.getKey().style(), entry.getKey().data());
            }

            for (Map.Entry<CellFont, String> entry : texts.entrySet()) {
                writer.writeStartElement("style", "style", STYLE);
                writer.writeAttributeString("style", "name", STYLE, entry.getValue());
                writer.writeAttributeString("style", "family", STYLE, "text");
                textProperties(writer, entry.getKey());
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        /** A data style element with the document's prefixes (number, style, fo), attributes in their order. */
        private static void writeElement(XmlWriter writer, XElement element) {
            writer.writeStartElement(prefix(element.name().namespaceName()), element.name().localName(), element.name().namespaceName());
            for (XAttribute attribute : element.attributes()) {
                writer.writeAttributeString(prefix(attribute.name().namespaceName()), attribute.name().localName(), attribute.name().namespaceName(), attribute.value());
            }

            for (XNode node : element.nodes()) {
                if (node instanceof XElement child) {
                    writeElement(writer, child);
                } else if (node instanceof XText text) {
                    writer.writeString(text.value());
                }
            }

            writer.writeEndElement();
        }

        private static String prefix(String namespace) {
            return switch (namespace) {
                case NUMBER -> "number";
                case FO -> "fo";
                default -> "style";
            };
        }

        private static void writeCellStyle(XmlWriter writer, String name, CellStyle style, String data) {
            writer.writeStartElement("style", "style", STYLE);
            writer.writeAttributeString("style", "name", STYLE, name);
            writer.writeAttributeString("style", "family", STYLE, "table-cell");
            writer.writeAttributeString("style", "parent-style-name", STYLE, "Default");
            if (data != null) {
                writer.writeAttributeString("style", "data-style-name", STYLE, data);
            }

            writer.writeStartElement("style", "table-cell-properties", STYLE);
            if (style.fill() != null) {
                writer.writeAttributeString("fo", "background-color", FO, hex(style.fill()));
            }

            border(writer, "border-top", style.border().top());
            border(writer, "border-bottom", style.border().bottom());
            border(writer, "border-left", style.border().left());
            border(writer, "border-right", style.border().right());
            if (style.verticalAlignment() != CellVerticalAlignment.BOTTOM) {
                writer.writeAttributeString("style", "vertical-align", STYLE, style.verticalAlignment() == CellVerticalAlignment.TOP ? "top" : "middle");
            }

            if (style.wrapText()) {
                writer.writeAttributeString("fo", "wrap-option", FO, "wrap");
            }

            if (style.horizontalAlignment() != CellHorizontalAlignment.GENERAL) {
                writer.writeAttributeString("style", "text-align-source", STYLE, "fix");
            }

            writer.writeEndElement();

            if (style.horizontalAlignment() != CellHorizontalAlignment.GENERAL || style.indent() > 0) {
                writer.writeStartElement("style", "paragraph-properties", STYLE);
                if (style.horizontalAlignment() != CellHorizontalAlignment.GENERAL) {
                    writer.writeAttributeString("fo", "text-align", FO, switch (style.horizontalAlignment()) {
                        case CENTER -> "center";
                        case RIGHT -> "end";
                        default -> "start";
                    });
                }

                if (style.indent() > 0) {
                    writer.writeAttributeString("fo", "margin-left", FO, points(style.indent() * INDENT_POINTS));
                }

                writer.writeEndElement();
            }

            if (!style.font().equals(CellFont.DEFAULT)) {
                textProperties(writer, style.font());
            }

            writer.writeEndElement();
        }

        private static void border(XmlWriter writer, String side, CellBorderLine line) {
            if (line == null) {
                return;
            }

            double width = line.style() == CellBorderStyle.MEDIUM ? 1.75 : line.style() == CellBorderStyle.THICK ? 2.5 : 0.75;
            writer.writeAttributeString("fo", side, FO, points(width) + " solid " + hex(line.color() != null ? line.color() : new Color(0, 0, 0)));
        }

        private static void textProperties(XmlWriter writer, CellFont font) {
            writer.writeStartElement("style", "text-properties", STYLE);
            if (font.name() != null && !font.name().isEmpty()) {
                writer.writeAttributeString("style", "font-name", STYLE, font.name());
            }

            if (font.size() != null) {
                writer.writeAttributeString("fo", "font-size", FO, points(font.size()));
            }

            if (font.bold()) {
                writer.writeAttributeString("fo", "font-weight", FO, "bold");
            }

            if (font.italic()) {
                writer.writeAttributeString("fo", "font-style", FO, "italic");
            }

            if (font.color() != null) {
                writer.writeAttributeString("fo", "color", FO, hex(font.color()));
            }

            writer.writeEndElement();
        }
    }
}
