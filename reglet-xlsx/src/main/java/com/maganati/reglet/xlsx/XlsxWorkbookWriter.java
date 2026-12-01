package com.maganati.reglet.xlsx;

import com.maganati.reglet.CellBorderLine;
import com.maganati.reglet.CellBorders;
import com.maganati.reglet.CellFont;
import com.maganati.reglet.CellHorizontalAlignment;
import com.maganati.reglet.CellRange;
import com.maganati.reglet.CellStyle;
import com.maganati.reglet.CellVerticalAlignment;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.LengthUnit;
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
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CellReference;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetDate;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.OpcRelationship;
import com.maganati.reglet.internal.WriterOutput;
import com.maganati.reglet.internal.xml.XmlWriter;
import com.maganati.reglet.xlsx.internal.XlsxConstants;
import com.maganati.reglet.xlsx.internal.XlsxFormula;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Writes a {@link Workbook} as an XLSX package (SpreadsheetML, ADR-0043): sheets, shared strings, styles, merged
 * ranges, column widths, row heights, images, page setup, print area and repeated rows. Formulas are written without a
 * cached value and Excel recalculates them on load.
 */
public final class XlsxWorkbookWriter {
    private static final String MAIN = XlsxConstants.MAIN;

    /** Creates the writer. */
    public XlsxWorkbookWriter() {}

    /** Writes the workbook with the default options. */
    public WriteResult write(Workbook workbook, OutputStream output) throws IOException {
        return write(workbook, output, null);
    }

    /**
     * Writes the workbook to the stream; the stream stays open.
     *
     * @param workbook the workbook; it needs at least one sheet
     * @param output the target stream
     * @param options writer options; null uses {@link XlsxWriteOptions#DEFAULT}
     * @throws DocumentValidationException the workbook has no sheet
     */
    public WriteResult write(Workbook workbook, OutputStream output, XlsxWriteOptions options) throws IOException {
        Objects.requireNonNull(workbook, "workbook");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        if (workbook.worksheets().isEmpty()) {
            throw new DocumentValidationException("XLSX: a workbook needs at least one sheet.");
        }

        // A workbook read from a file may carry names Excel refuses; Excel would repair (rename) them.
        TreeSet<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Worksheet sheet : workbook.worksheets()) {
            if (!Workbook.isValidSheetName(sheet.name()) || !names.add(sheet.name())) {
                throw new DocumentValidationException("XLSX: '" + sheet.name() + "' is not a valid or unique sheet name; Excel would refuse it.");
            }
        }

        XlsxWriteOptions effective = options != null ? options : XlsxWriteOptions.DEFAULT;
        List<WriteWarning> warnings = new ArrayList<>();
        return WriterOutput.write(output, stream -> {
            writePackage(workbook, stream, effective, warnings);
            return null;
        }, warnings, effective);
    }

    private static void writePackage(Workbook workbook, OutputStream stream, XlsxWriteOptions options, List<WriteWarning> warnings) {
        try (OpcPackageWriter opc = new OpcPackageWriter(stream, options.invalidXmlCharacters(), "XLSX")) {
            opc.addDefault("png", "image/png");
            opc.addDefault("jpeg", "image/jpeg");
            opc.addRelationship("", new OpcRelationship("rId1", XlsxConstants.OFFICE_DOCUMENT_TYPE, "xl/workbook.xml"));
            opc.addOverride("xl/workbook.xml", XlsxConstants.WORKBOOK_CONTENT_TYPE);

            StyleTable styles = new StyleTable();
            SharedStrings strings = new SharedStrings();
            int imageIndex = 0;
            List<Worksheet> sheets = workbook.worksheets();
            for (int index = 0; index < sheets.size(); index++) {
                Cancellation.check();
                Worksheet sheet = sheets.get(index);
                String part = "xl/worksheets/sheet" + (index + 1) + ".xml";
                opc.addOverride(part, XlsxConstants.WORKSHEET_CONTENT_TYPE);
                opc.addRelationship("xl/workbook.xml", new OpcRelationship("rId" + (index + 1), XlsxConstants.WORKSHEET_TYPE, "worksheets/sheet" + (index + 1) + ".xml"));

                String drawingRelationship = null;
                if (!sheet.images().isEmpty()) {
                    String drawing = "xl/drawings/drawing" + (index + 1) + ".xml";
                    drawingRelationship = "rId1";
                    opc.addOverride(drawing, XlsxConstants.DRAWING_CONTENT_TYPE);
                    opc.addRelationship(part, new OpcRelationship(drawingRelationship, XlsxConstants.DRAWING_TYPE, "../drawings/drawing" + (index + 1) + ".xml"));
                    List<String> images = new ArrayList<>();
                    for (WorksheetImage image : sheet.images()) {
                        imageIndex++;
                        String extension = image.info().mediaType() == ImageMediaType.PNG ? "png" : "jpeg";
                        opc.addBinaryPart("xl/media/image" + imageIndex + "." + extension, image.rawData());
                        String id = "rId" + (images.size() + 1);
                        opc.addRelationship(drawing, new OpcRelationship(id, XlsxConstants.IMAGE_TYPE, "../media/image" + imageIndex + "." + extension));
                        images.add(id);
                    }

                    opc.writeXmlPart(drawing, writer -> writeDrawing(writer, sheet, images));
                }

                boolean selected = index == 0;
                String relationship = drawingRelationship;
                opc.writeXmlPart(part, writer -> writeWorksheet(writer, sheet, selected, styles, strings, relationship, warnings));
            }

            int count = sheets.size();
            opc.addRelationship("xl/workbook.xml", new OpcRelationship("rId" + (count + 1), XlsxConstants.STYLES_TYPE, "styles.xml"));
            opc.addOverride("xl/styles.xml", XlsxConstants.STYLES_CONTENT_TYPE);
            opc.writeXmlPart("xl/styles.xml", styles::write);
            if (strings.count() > 0) {
                opc.addRelationship("xl/workbook.xml", new OpcRelationship("rId" + (count + 2), XlsxConstants.SHARED_STRINGS_TYPE, "sharedStrings.xml"));
                opc.addOverride("xl/sharedStrings.xml", XlsxConstants.SHARED_STRINGS_CONTENT_TYPE);
                opc.writeXmlPart("xl/sharedStrings.xml", strings::write);
            }

            opc.writeXmlPart("xl/workbook.xml", writer -> writeWorkbook(writer, workbook));
        }
    }

    private record DefinedName(String name, int sheet, String value) {}

    private static void writeWorkbook(XmlWriter writer, Workbook workbook) {
        writer.writeStartElement("workbook", MAIN);
        writer.writeAttributeString("xmlns", "r", null, XlsxConstants.RELATIONSHIPS);
        writer.writeStartElement("bookViews", MAIN);
        writer.writeStartElement("workbookView", MAIN);
        writer.writeEndElement();
        writer.writeEndElement();

        List<Worksheet> sheets = workbook.worksheets();
        writer.writeStartElement("sheets", MAIN);
        for (int index = 0; index < sheets.size(); index++) {
            writer.writeStartElement("sheet", MAIN);
            writer.writeAttributeString("name", sheets.get(index).name());
            writer.writeAttributeString("sheetId", number(index + 1));
            writer.writeAttributeString("r", "id", XlsxConstants.RELATIONSHIPS, "rId" + (index + 1));
            writer.writeEndElement();
        }

        writer.writeEndElement();

        List<DefinedName> names = new ArrayList<>();
        for (int index = 0; index < sheets.size(); index++) {
            Worksheet sheet = sheets.get(index);
            String quoted = "'" + sheet.name().replace("'", "''") + "'!";
            SheetPageSetup setup = sheet.pageSetup();
            if (setup.printArea() != null) {
                CellRange range = CellRange.parse(setup.printArea());
                names.add(new DefinedName("_xlnm.Print_Area", index,
                        quoted + absolute(range.firstRow(), range.firstColumn()) + ":" + absolute(range.lastRow(), range.lastColumn())));
            }

            if (setup.repeatRows() != null) {
                names.add(new DefinedName("_xlnm.Print_Titles", index,
                        quoted + "$" + number(setup.repeatRows().first()) + ":$" + number(setup.repeatRows().last())));
            }
        }

        if (!names.isEmpty()) {
            writer.writeStartElement("definedNames", MAIN);
            for (DefinedName name : names) {
                writer.writeStartElement("definedName", MAIN);
                writer.writeAttributeString("name", name.name());
                writer.writeAttributeString("localSheetId", number(name.sheet()));
                writer.writeString(name.value());
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        // No cached formula results are written, so Excel must calculate everything when it opens the file.
        writer.writeStartElement("calcPr", MAIN);
        writer.writeAttributeString("calcId", "191029");
        writer.writeAttributeString("fullCalcOnLoad", "1");
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static String absolute(int row, int column) {
        return "$" + CellReference.columnName(column) + "$" + number(row);
    }

    private static void writeWorksheet(
            XmlWriter writer,
            Worksheet sheet,
            boolean selected,
            StyleTable styles,
            SharedStrings strings,
            String drawingRelationship,
            List<WriteWarning> warnings) {
        writer.writeStartElement("worksheet", MAIN);
        writer.writeAttributeString("xmlns", "r", null, XlsxConstants.RELATIONSHIPS);

        SheetPageSetup setup = sheet.pageSetup();
        boolean fit = setup.fitToPagesWide() != null || setup.fitToPagesTall() != null;
        if (fit) {
            writer.writeStartElement("sheetPr", MAIN);
            writer.writeStartElement("pageSetUpPr", MAIN);
            writer.writeAttributeString("fitToPage", "1");
            writer.writeEndElement();
            writer.writeEndElement();
        }

        List<WorksheetCell> cells = List.copyOf(sheet.cells());
        writer.writeStartElement("dimension", MAIN);
        if (cells.isEmpty()) {
            writer.writeAttributeString("ref", "A1");
        } else {
            int minRow = cells.stream().mapToInt(WorksheetCell::row).min().getAsInt();
            int minColumn = cells.stream().mapToInt(WorksheetCell::column).min().getAsInt();
            int maxRow = cells.stream().mapToInt(WorksheetCell::row).max().getAsInt();
            int maxColumn = cells.stream().mapToInt(WorksheetCell::column).max().getAsInt();
            writer.writeAttributeString("ref", new CellRange(minRow, minColumn, maxRow, maxColumn).toString());
        }
        writer.writeEndElement();

        writer.writeStartElement("sheetViews", MAIN);
        writer.writeStartElement("sheetView", MAIN);
        if (selected) {
            writer.writeAttributeString("tabSelected", "1");
        }

        writer.writeAttributeString("workbookViewId", "0");
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("sheetFormatPr", MAIN);
        writer.writeAttributeString("defaultRowHeight", "15");
        writer.writeEndElement();

        if (!sheet.columnWidths().isEmpty()) {
            writer.writeStartElement("cols", MAIN);
            for (Map.Entry<Integer, Double> entry : sheet.columnWidths().entrySet()) {
                int column = entry.getKey();
                double width = entry.getValue();
                if (column < 1 || column > CellReference.MAX_COLUMN || !Double.isFinite(width) || width < 0 || width > 255) {
                    throw new DocumentValidationException("XLSX: column " + column + " of '" + sheet.name() + "' needs a width of 0–255 characters.");
                }

                writer.writeStartElement("col", MAIN);
                writer.writeAttributeString("min", number(column));
                writer.writeAttributeString("max", number(column));
                writer.writeAttributeString("width", number(XlsxConstants.storedWidth(width)));
                writer.writeAttributeString("customWidth", "1");
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        writer.writeStartElement("sheetData", MAIN);
        TreeMap<Integer, List<WorksheetCell>> byRow = new TreeMap<>();
        for (WorksheetCell cell : cells) {
            byRow.computeIfAbsent(cell.row(), row -> new ArrayList<>()).add(cell);
        }
        TreeSet<Integer> rows = new TreeSet<>(byRow.keySet());
        rows.addAll(sheet.rowHeights().keySet());
        for (int row : rows) {
            if (row < 1 || row > CellReference.MAX_ROW) {
                throw new DocumentValidationException("XLSX: row " + row + " of '" + sheet.name() + "' is outside 1–" + CellReference.MAX_ROW + ".");
            }

            writer.writeStartElement("row", MAIN);
            writer.writeAttributeString("r", number(row));
            Double height = sheet.rowHeights().get(row);
            if (height != null) {
                if (!Double.isFinite(height) || height < 0 || height > 409) {
                    throw new DocumentValidationException("XLSX: row " + row + " of '" + sheet.name() + "' needs a height of 0–409 points.");
                }

                writer.writeAttributeString("ht", number(height));
                writer.writeAttributeString("customHeight", "1");
                if (height == 0) {
                    // As Excel saves a hidden row; LibreOffice ignores a height of 0 without it.
                    writer.writeAttributeString("hidden", "1");
                }
            }

            for (WorksheetCell cell : byRow.getOrDefault(row, List.of())) {
                if (cell.isTooLong()) {
                    warnings.add(new WriteWarning("XLSX: the text of " + sheet.name() + "!" + cell.reference() + " is longer than Excel's 32,767 characters; Excel cuts it."));
                }

                writeCell(writer, cell, styles, strings);
            }

            writer.writeEndElement();
        }

        writer.writeEndElement();

        if (!sheet.mergedRanges().isEmpty()) {
            writer.writeStartElement("mergeCells", MAIN);
            writer.writeAttributeString("count", number(sheet.mergedRanges().size()));
            for (CellRange range : sheet.mergedRanges()) {
                writer.writeStartElement("mergeCell", MAIN);
                writer.writeAttributeString("ref", range.toString());
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        PageMargins margins = setup.margins();
        writer.writeStartElement("pageMargins", MAIN);
        writer.writeAttributeString("left", inches(margins.left()));
        writer.writeAttributeString("right", inches(margins.right()));
        writer.writeAttributeString("top", inches(margins.top()));
        writer.writeAttributeString("bottom", inches(margins.bottom()));
        writer.writeAttributeString("header", "0.3");
        writer.writeAttributeString("footer", "0.3");
        writer.writeEndElement();

        writer.writeStartElement("pageSetup", MAIN);
        writer.writeAttributeString("paperSize", setup.paperSize() == SheetPaperSize.LETTER ? "1" : "9");
        if (fit) {
            writer.writeAttributeString("fitToWidth", number(setup.fitToPagesWide() != null ? setup.fitToPagesWide() : 1));
            writer.writeAttributeString("fitToHeight", number(setup.fitToPagesTall() != null ? setup.fitToPagesTall() : 1));
        }

        writer.writeAttributeString("orientation", setup.orientation() == PageOrientation.LANDSCAPE ? "landscape" : "portrait");
        writer.writeEndElement();

        if (drawingRelationship != null) {
            writer.writeStartElement("drawing", MAIN);
            writer.writeAttributeString("r", "id", XlsxConstants.RELATIONSHIPS, drawingRelationship);
            writer.writeEndElement();
        }

        writer.writeEndElement();

        List<String> hidden = new ArrayList<>();
        for (CellRange range : sheet.mergedRanges()) {
            for (WorksheetCell cell : cells) {
                if ((cell.value() != null || cell.formula() != null)
                        && cell.row() >= range.firstRow() && cell.row() <= range.lastRow()
                        && cell.column() >= range.firstColumn() && cell.column() <= range.lastColumn()
                        && !(cell.row() == range.firstRow() && cell.column() == range.firstColumn())) {
                    hidden.add(cell.reference());
                }
            }
        }
        if (!hidden.isEmpty()) {
            warnings.add(new WriteWarning("XLSX: in '" + sheet.name() + "' the cells " + String.join(", ", hidden) + " lie inside a merged range; Excel shows only its top-left cell."));
        }
    }

    private static void writeCell(XmlWriter writer, WorksheetCell cell, StyleTable styles, SharedStrings strings) {
        writer.writeStartElement("c", MAIN);
        writer.writeAttributeString("r", cell.reference());
        int style = styles.index(cell.style(), cell.value());
        if (style != 0) {
            writer.writeAttributeString("s", number(style));
        }

        if (cell.formula() != null) {
            writer.writeStartElement("f", MAIN);
            writer.writeString(XlsxFormula.toFile(cell.formula()));
            writer.writeEndElement();
            writer.writeEndElement();
            return;
        }

        Object value = cell.value();
        if (value instanceof String || value instanceof RichText) {
            writer.writeAttributeString("t", "s");
            writer.writeElementString("v", MAIN, number(strings.index(value)));
        } else if (value instanceof Boolean flag) {
            writer.writeAttributeString("t", "b");
            writer.writeElementString("v", MAIN, flag ? "1" : "0");
        } else if (value instanceof Double number) {
            writer.writeElementString("v", MAIN, number(number.doubleValue()));
        } else if (value instanceof LocalDateTime date) {
            writer.writeElementString("v", MAIN, number(NetDate.toOADate(date)));
        }

        writer.writeEndElement();
    }

    private static void writeDrawing(XmlWriter writer, Worksheet sheet, List<String> relationships) {
        String xdr = XlsxConstants.DRAWING;
        String a = XlsxConstants.DRAWING_MAIN;
        writer.writeStartElement("xdr", "wsDr", xdr);
        writer.writeAttributeString("xmlns", "a", null, a);
        writer.writeAttributeString("xmlns", "r", null, XlsxConstants.RELATIONSHIPS);
        for (int index = 0; index < sheet.images().size(); index++) {
            WorksheetImage image = sheet.images().get(index);
            long width = (image.widthPixels() != null ? image.widthPixels() : image.info().pixelWidth()) * XlsxConstants.EMU_PER_PIXEL;
            long height = (image.heightPixels() != null ? image.heightPixels() : image.info().pixelHeight()) * XlsxConstants.EMU_PER_PIXEL;
            writer.writeStartElement("xdr", "oneCellAnchor", xdr);
            writer.writeStartElement("xdr", "from", xdr);
            writer.writeElementString("xdr", "col", xdr, number(image.column() - 1));
            writer.writeElementString("xdr", "colOff", xdr, "0");
            writer.writeElementString("xdr", "row", xdr, number(image.row() - 1));
            writer.writeElementString("xdr", "rowOff", xdr, "0");
            writer.writeEndElement();
            writer.writeStartElement("xdr", "ext", xdr);
            writer.writeAttributeString("cx", number(width));
            writer.writeAttributeString("cy", number(height));
            writer.writeEndElement();

            writer.writeStartElement("xdr", "pic", xdr);
            writer.writeStartElement("xdr", "nvPicPr", xdr);
            writer.writeStartElement("xdr", "cNvPr", xdr);
            writer.writeAttributeString("id", number(index + 2));
            writer.writeAttributeString("name", "Picture " + (index + 1));
            if (image.alternativeText() != null) {
                writer.writeAttributeString("descr", image.alternativeText());
            }

            writer.writeEndElement();
            writer.writeStartElement("xdr", "cNvPicPr", xdr);
            writer.writeStartElement("a", "picLocks", a);
            writer.writeAttributeString("noChangeAspect", "1");
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();

            writer.writeStartElement("xdr", "blipFill", xdr);
            writer.writeStartElement("a", "blip", a);
            writer.writeAttributeString("r", "embed", XlsxConstants.RELATIONSHIPS, relationships.get(index));
            writer.writeEndElement();
            writer.writeStartElement("a", "stretch", a);
            writer.writeStartElement("a", "fillRect", a);
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();

            writer.writeStartElement("xdr", "spPr", xdr);
            writer.writeStartElement("a", "xfrm", a);
            writer.writeStartElement("a", "off", a);
            writer.writeAttributeString("x", "0");
            writer.writeAttributeString("y", "0");
            writer.writeEndElement();
            writer.writeStartElement("a", "ext", a);
            writer.writeAttributeString("cx", number(width));
            writer.writeAttributeString("cy", number(height));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeStartElement("a", "prstGeom", a);
            writer.writeAttributeString("prst", "rect");
            writer.writeStartElement("a", "avLst", a);
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();

            writer.writeStartElement("xdr", "clientData", xdr);
            writer.writeEndElement();
            writer.writeEndElement();
        }

        writer.writeEndElement();
    }

    static String number(double value) {
        return NetFormat.roundTrip(value);
    }

    static String number(long value) {
        return Long.toString(value);
    }

    private static String inches(Length length) {
        return number(NetMath.round(length.to(LengthUnit.INCHES), 4));
    }

    private static void writeVal(XmlWriter writer, String name, String value) {
        writer.writeStartElement(name, MAIN);
        writer.writeAttributeString("val", value);
        writer.writeEndElement();
    }

    private static void writeColor(XmlWriter writer, String name, Color color) {
        writer.writeStartElement(name, MAIN);
        writer.writeAttributeString("rgb", "FF" + color.toString().substring(1));
        writer.writeEndElement();
    }

    /** The shared string table: each distinct text or rich text once. */
    private static final class SharedStrings {
        private final Map<String, Integer> plain = new HashMap<>();
        private final Map<RichText, Integer> rich = new IdentityHashMap<>();
        private final List<Object> items = new ArrayList<>();

        int count() {
            return items.size();
        }

        int index(Object value) {
            if (value instanceof RichText text) {
                return rich.computeIfAbsent(text, key -> {
                    items.add(key);
                    return items.size() - 1;
                });
            }

            return plain.computeIfAbsent((String) value, key -> {
                items.add(key);
                return items.size() - 1;
            });
        }

        void write(XmlWriter writer) {
            writer.writeStartElement("sst", MAIN);
            writer.writeAttributeString("count", number(items.size()));
            writer.writeAttributeString("uniqueCount", number(items.size()));
            for (Object item : items) {
                writer.writeStartElement("si", MAIN);
                if (item instanceof RichText text) {
                    for (RichTextRun run : text.runs()) {
                        writer.writeStartElement("r", MAIN);
                        CellFont font = run.font();
                        if (font != null) {
                            writer.writeStartElement("rPr", MAIN);
                            // CT_RPrElt order: rFont, b, i, color, sz.
                            if (font.name() != null) {
                                writeVal(writer, "rFont", font.name());
                            }

                            if (font.bold()) {
                                writer.writeElementString("b", MAIN, null);
                            }

                            if (font.italic()) {
                                writer.writeElementString("i", MAIN, null);
                            }

                            if (font.color() != null) {
                                writeColor(writer, "color", font.color());
                            }

                            if (font.size() != null) {
                                writeVal(writer, "sz", number(font.size()));
                            }

                            writer.writeEndElement();
                        }

                        writeText(writer, run.text());
                        writer.writeEndElement();
                    }
                } else {
                    writeText(writer, (String) item);
                }

                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        private static void writeText(XmlWriter writer, String text) {
            writer.writeStartElement("t", MAIN);
            if (!text.isEmpty() && (NetChar.isWhiteSpace(text.charAt(0)) || NetChar.isWhiteSpace(text.charAt(text.length() - 1)) || text.indexOf('\n') >= 0)) {
                writer.writeAttributeString("xml", "space", null, "preserve");
            }

            writer.writeString(text);
            writer.writeEndElement();
        }
    }

    private record CellFormat(int format, int font, int fill, int border, CellStyle style) {}

    private record StyleKey(CellStyle style, int format) {}

    /**
     * The style sheet: number formats, fonts, fills, borders and cell formats, each distinct one once. Index 0 of each is
     * the default Excel expects (fills 0 and 1 are reserved).
     */
    private static final class StyleTable {
        private final List<String> formats = new ArrayList<>();
        private final List<CellFont> fonts = new ArrayList<>(List.of(CellFont.DEFAULT));
        private final List<Color> fills = new ArrayList<>(java.util.Arrays.<Color>asList(null, null));
        private final List<CellBorders> borders = new ArrayList<>(List.of(CellBorders.NONE));
        private final List<CellFormat> cells = new ArrayList<>(List.of(new CellFormat(0, 0, 0, 0, CellStyle.DEFAULT)));
        private final Map<StyleKey, Integer> index = new LinkedHashMap<>();

        int index(CellStyle style, Object value) {
            String code = style.numberFormat();
            int format = code != null && !code.equalsIgnoreCase("General")
                    ? formatId(code)
                    : value instanceof LocalDateTime date ? (date.toLocalTime().equals(LocalTime.MIDNIGHT) ? 14 : 22) : 0;
            if (format == 0 && style.equals(CellStyle.DEFAULT)) {
                return 0;
            }

            StyleKey key = new StyleKey(style, format);
            Integer existing = index.get(key);
            if (existing != null) {
                return existing;
            }

            int fill = style.fill() != null ? add(fills, style.fill(), 2) : 0;
            int result = cells.size();
            cells.add(new CellFormat(format, add(fonts, style.font(), 0), fill, add(borders, style.border(), 0), style));
            index.put(key, result);
            return result;
        }

        private int formatId(String code) {
            int position = formats.indexOf(code);
            if (position < 0) {
                position = formats.size();
                formats.add(code);
            }

            return 164 + position;
        }

        private static <T> int add(List<T> list, T item, int start) {
            for (int position = start; position < list.size(); position++) {
                if (Objects.equals(list.get(position), item)) {
                    return position;
                }
            }

            list.add(item);
            return list.size() - 1;
        }

        void write(XmlWriter writer) {
            writer.writeStartElement("styleSheet", MAIN);
            if (!formats.isEmpty()) {
                writer.writeStartElement("numFmts", MAIN);
                writer.writeAttributeString("count", number(formats.size()));
                for (int position = 0; position < formats.size(); position++) {
                    writer.writeStartElement("numFmt", MAIN);
                    writer.writeAttributeString("numFmtId", number(164 + position));
                    writer.writeAttributeString("formatCode", formats.get(position));
                    writer.writeEndElement();
                }

                writer.writeEndElement();
            }

            writer.writeStartElement("fonts", MAIN);
            writer.writeAttributeString("count", number(fonts.size()));
            for (CellFont font : fonts) {
                // CT_Font order: b, i, sz, color, name, family.
                writer.writeStartElement("font", MAIN);
                if (font.bold()) {
                    writer.writeElementString("b", MAIN, null);
                }

                if (font.italic()) {
                    writer.writeElementString("i", MAIN, null);
                }

                writeVal(writer, "sz", number(font.size() != null ? font.size() : XlsxConstants.DEFAULT_FONT_SIZE));
                if (font.color() != null) {
                    writeColor(writer, "color", font.color());
                }

                writeVal(writer, "name", font.name() != null ? font.name() : XlsxConstants.DEFAULT_FONT_NAME);
                writer.writeEndElement();
            }

            writer.writeEndElement();

            writer.writeStartElement("fills", MAIN);
            writer.writeAttributeString("count", number(fills.size()));
            for (int position = 0; position < fills.size(); position++) {
                writer.writeStartElement("fill", MAIN);
                writer.writeStartElement("patternFill", MAIN);
                if (position == 0) {
                    writer.writeAttributeString("patternType", "none");
                } else if (position == 1) {
                    writer.writeAttributeString("patternType", "gray125");
                } else {
                    writer.writeAttributeString("patternType", "solid");
                    writeColor(writer, "fgColor", fills.get(position));
                    writer.writeStartElement("bgColor", MAIN);
                    writer.writeAttributeString("indexed", "64");
                    writer.writeEndElement();
                }

                writer.writeEndElement();
                writer.writeEndElement();
            }

            writer.writeEndElement();

            writer.writeStartElement("borders", MAIN);
            writer.writeAttributeString("count", number(borders.size()));
            for (CellBorders border : borders) {
                writer.writeStartElement("border", MAIN);
                writeSide(writer, "left", border.left());
                writeSide(writer, "right", border.right());
                writeSide(writer, "top", border.top());
                writeSide(writer, "bottom", border.bottom());
                writeSide(writer, "diagonal", null);
                writer.writeEndElement();
            }

            writer.writeEndElement();

            writer.writeStartElement("cellStyleXfs", MAIN);
            writer.writeAttributeString("count", "1");
            writer.writeStartElement("xf", MAIN);
            writer.writeAttributeString("numFmtId", "0");
            writer.writeAttributeString("fontId", "0");
            writer.writeAttributeString("fillId", "0");
            writer.writeAttributeString("borderId", "0");
            writer.writeEndElement();
            writer.writeEndElement();

            writer.writeStartElement("cellXfs", MAIN);
            writer.writeAttributeString("count", number(cells.size()));
            for (CellFormat cell : cells) {
                CellStyle style = cell.style();
                writer.writeStartElement("xf", MAIN);
                writer.writeAttributeString("numFmtId", number(cell.format()));
                writer.writeAttributeString("fontId", number(cell.font()));
                writer.writeAttributeString("fillId", number(cell.fill()));
                writer.writeAttributeString("borderId", number(cell.border()));
                writer.writeAttributeString("xfId", "0");
                if (cell.format() != 0) {
                    writer.writeAttributeString("applyNumberFormat", "1");
                }
                if (cell.font() != 0) {
                    writer.writeAttributeString("applyFont", "1");
                }
                if (cell.fill() != 0) {
                    writer.writeAttributeString("applyFill", "1");
                }
                if (cell.border() != 0) {
                    writer.writeAttributeString("applyBorder", "1");
                }
                boolean aligned = style.horizontalAlignment() != CellHorizontalAlignment.GENERAL
                        || style.verticalAlignment() != CellVerticalAlignment.BOTTOM || style.wrapText() || style.indent() > 0;
                if (aligned) {
                    writer.writeAttributeString("applyAlignment", "1");
                    writer.writeStartElement("alignment", MAIN);
                    // Excel indents only left or right aligned cells; an indented General cell is aligned left, as Excel's
                    // own dialog does when an indent is set.
                    CellHorizontalAlignment horizontal = style.horizontalAlignment() == CellHorizontalAlignment.GENERAL && style.indent() > 0
                            ? CellHorizontalAlignment.LEFT
                            : style.horizontalAlignment();
                    if (horizontal != CellHorizontalAlignment.GENERAL) {
                        writer.writeAttributeString("horizontal", horizontal.name().toLowerCase(Locale.ROOT));
                    }

                    if (style.verticalAlignment() != CellVerticalAlignment.BOTTOM) {
                        writer.writeAttributeString("vertical", style.verticalAlignment().name().toLowerCase(Locale.ROOT));
                    }

                    if (style.wrapText()) {
                        writer.writeAttributeString("wrapText", "1");
                    }

                    if (style.indent() > 0) {
                        writer.writeAttributeString("indent", number(style.indent()));
                    }

                    writer.writeEndElement();
                }

                writer.writeEndElement();
            }

            writer.writeEndElement();

            writer.writeStartElement("cellStyles", MAIN);
            writer.writeAttributeString("count", "1");
            writer.writeStartElement("cellStyle", MAIN);
            writer.writeAttributeString("name", "Normal");
            writer.writeAttributeString("xfId", "0");
            writer.writeAttributeString("builtinId", "0");
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
        }

        private static void writeSide(XmlWriter writer, String side, CellBorderLine line) {
            writer.writeStartElement(side, MAIN);
            if (line != null) {
                writer.writeAttributeString("style", line.style().name().toLowerCase(Locale.ROOT));
                if (line.color() != null) {
                    writeColor(writer, "color", line.color());
                } else {
                    writer.writeStartElement("color", MAIN);
                    writer.writeAttributeString("indexed", "64");
                    writer.writeEndElement();
                }
            }

            writer.writeEndElement();
        }
    }
}
