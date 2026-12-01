package com.maganati.reglet.xlsx;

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
import com.maganati.reglet.internal.CellFormatter;
import com.maganati.reglet.internal.CellReference;
import com.maganati.reglet.internal.NetDate;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.xlsx.internal.Palette;
import com.maganati.reglet.xlsx.internal.XlsxConstants;
import com.maganati.reglet.xlsx.internal.XlsxFormula;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Reads an XLSX workbook into a {@link Workbook} (ADR-0043), narrow on purpose: sheets, cells with value, formula
 * (and the value Excel cached for it), number format and style, merged ranges, column widths, row heights and the page
 * setup with print area and repeated rows, PNG and JPEG images, theme and indexed colours (with tint) and the cells of
 * shared formulas. Use {@link WorksheetCell#formattedText()} for the text Excel shows. Conditional formats, comments and
 * the other features ADR-0043 leaves out are not read.
 */
public final class XlsxWorkbookReader {
    private static final XNamespace S = XNamespace.get(XlsxConstants.MAIN);
    private static final XNamespace R = XNamespace.get(XlsxConstants.RELATIONSHIPS);
    private static final XNamespace XDR = XNamespace.get(XlsxConstants.DRAWING);
    private static final XNamespace A = XNamespace.get(XlsxConstants.DRAWING_MAIN);

    /** The most merged ranges read per sheet (Excel files rarely have more than a few hundred). */
    private static final int MAX_MERGES = 10_000;

    private record Relationship(String type, String target) {}

    private record SharedFormula(String formula, int row, int column) {}

    /** Creates the reader. */
    public XlsxWorkbookReader() {}

    /**
     * Reads a workbook from the stream; the stream stays open. Interrupting the thread cancels the read.
     *
     * @throws DocumentValidationException the stream is not a readable XLSX package
     */
    public Workbook read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        return ReaderGuard.run("XLSX", () -> {
            byte[] bytes = ReaderGuard.readAllBounded(input, "XLSX");
            ZipReader zip = new ZipReader(bytes);
            String workbookPart = "xl/workbook.xml";
            for (Relationship relationship : relationships(zip, "").values()) {
                if (relationship.type().equals(XlsxConstants.OFFICE_DOCUMENT_TYPE)) {
                    workbookPart = relationship.target();
                    break;
                }
            }
            XElement workbookXml = load(zip, workbookPart);
            if (workbookXml == null) {
                throw new DocumentValidationException("XLSX: the package has no workbook.");
            }
            Map<String, Relationship> relationships = relationships(zip, workbookPart);

            XElement stylesXml = part(zip, relationships, XlsxConstants.STYLES_TYPE);
            Palette palette = new Palette(part(zip, relationships, XlsxConstants.THEME_TYPE), stylesXml);
            Styles styles = new Styles(stylesXml, palette);
            XElement stringsXml = part(zip, relationships, XlsxConstants.SHARED_STRINGS_TYPE);
            List<Object> sharedStrings = new ArrayList<>();
            if (stringsXml != null) {
                for (XElement item : stringsXml.elements(S.name("si"))) {
                    sharedStrings.add(readString(item, palette));
                }
            }
            long[] mediaBudget = {ReaderGuard.MAX_MEDIA_BYTES_PER_DOCUMENT};

            Workbook workbook = new Workbook();
            XElement sheetsXml = workbookXml.element(S.name("sheets"));
            for (XElement sheetElement : sheetsXml == null ? List.<XElement>of() : sheetsXml.elements(S.name("sheet"))) {
                Cancellation.check();
                String name = sheetElement.attributeValue(XName.of("name"));
                Worksheet sheet = workbook.addReadWorksheet(name != null ? name : "");
                String id = sheetElement.attributeValue(R.name("id"));
                Relationship target = id != null ? relationships.get(id) : null;
                XElement sheetXml = target != null ? load(zip, target.target()) : null;
                if (sheetXml != null) {
                    readSheet(sheet, sheetXml, styles, sharedStrings);
                    readImages(zip, target.target(), sheetXml, sheet, mediaBudget);
                }
            }

            readDefinedNames(workbook, workbookXml);
            return workbook;
        });
    }

    private static XElement part(ZipReader zip, Map<String, Relationship> relationships, String type) throws IOException {
        for (Relationship relationship : relationships.values()) {
            if (relationship.type().equals(type)) {
                return load(zip, relationship.target());
            }
        }
        return null;
    }

    private static List<XElement> children(XElement parent, String container, String name) {
        XElement element = parent == null ? null : parent.element(S.name(container));
        return element == null ? List.of() : element.elements(S.name(name));
    }

    private static boolean isTrue(String value) {
        return "1".equals(value) || "true".equals(value);
    }

    private static String attribute(XElement element, String name) {
        return element == null ? null : element.attributeValue(XName.of(name));
    }

    private static void readSheet(Worksheet sheet, XElement xml, Styles styles, List<Object> sharedStrings) {
        for (XElement column : children(xml, "cols", "col")) {
            Integer min = integer(column, "min");
            Integer max = integer(column, "max");
            Double width = number(column, "width");
            // A col element for "all remaining columns" carries no width a caller set column by column.
            if (min != null && min >= 1 && min <= CellReference.MAX_COLUMN && max != null && max >= min && max - min < 1000
                    && width != null && isTrue(attribute(column, "customWidth"))) {
                for (int index = min; index <= max; index++) {
                    sheet.columnWidths().put(index, XlsxConstants.displayedWidth(width));
                }
            }
        }

        Map<String, SharedFormula> sharedFormulas = new HashMap<>();
        int rowNumber = 0;
        for (XElement row : children(xml, "sheetData", "row")) {
            Integer r = integer(row, "r");
            rowNumber = r != null ? r : rowNumber + 1;
            Double height = number(row, "ht");
            // A hidden row is height 0, as the model and both writers keep it.
            if (isTrue(attribute(row, "hidden")) && rowNumber >= 1 && rowNumber <= CellReference.MAX_ROW) {
                sheet.rowHeights().put(rowNumber, 0.0);
            } else if (isTrue(attribute(row, "customHeight")) && height != null) {
                sheet.rowHeights().put(rowNumber, height);
            }

            int columnNumber = 0;
            for (XElement element : row.elements(S.name("c"))) {
                CellReference.Address address = CellReference.tryParse(attribute(element, "r"));
                int cellRow = address != null ? address.row() : rowNumber;
                int cellColumn = address != null ? address.column() : columnNumber + 1;
                columnNumber = cellColumn;
                readCell(sheet.cell(cellRow, cellColumn), element, styles, sharedStrings, sharedFormulas);
            }
        }

        // An overlapping or malformed merge in a foreign file is skipped rather than failing the whole read. Each merge
        // is checked against the earlier ones, so a hostile file with very many merges is cut off at MAX_MERGES.
        List<XElement> merges = children(xml, "mergeCells", "mergeCell");
        for (XElement merge : merges.subList(0, Math.min(MAX_MERGES, merges.size()))) {
            String reference = attribute(merge, "ref");
            CellRange parsed = reference != null && reference.contains(":") ? tryParseRange(reference) : null;
            if (parsed != null && !parsed.isSingleCell() && sheet.mergedRanges().stream().noneMatch(existing -> existing.overlaps(parsed))) {
                sheet.merge(parsed.toString());
            }
        }

        SheetPageSetup setup = new SheetPageSetup();
        XElement margins = xml.element(S.name("pageMargins"));
        if (margins != null) {
            setup = setup.withMargins(new PageMargins(inches(margins, "top", 0.75), inches(margins, "right", 0.7),
                    inches(margins, "bottom", 0.75), inches(margins, "left", 0.7)));
        }

        XElement pageSetup = xml.element(S.name("pageSetup"));
        if (pageSetup != null) {
            setup = setup
                    .withOrientation("landscape".equals(attribute(pageSetup, "orientation")) ? PageOrientation.LANDSCAPE : PageOrientation.PORTRAIT)
                    .withPaperSize("1".equals(attribute(pageSetup, "paperSize")) ? SheetPaperSize.LETTER : SheetPaperSize.A4);
            XElement properties = xml.element(S.name("sheetPr"));
            XElement fit = properties == null ? null : properties.element(S.name("pageSetUpPr"));
            if (isTrue(attribute(fit, "fitToPage"))) {
                Integer wide = integer(pageSetup, "fitToWidth");
                Integer tall = integer(pageSetup, "fitToHeight");
                setup = setup.withFitToPagesWide(Math.max(0, wide != null ? wide : 1)).withFitToPagesTall(Math.max(0, tall != null ? tall : 1));
            }
        }

        sheet.setPageSetup(setup);
    }

    private static Length inches(XElement margins, String name, double fallback) {
        Double value = number(margins, name);
        return Length.fromInches(value != null && value >= 0 ? value : fallback);
    }

    private static void readCell(WorksheetCell cell, XElement element, Styles styles, List<Object> sharedStrings, Map<String, SharedFormula> sharedFormulas) {
        Integer styleIndex = integer(element, "s");
        cell.setStyle(styles.cell(styleIndex != null ? styleIndex : 0));
        String type = attribute(element, "t");
        XElement v = element.element(S.name("v"));
        String raw = v == null ? null : v.value();
        Object value;
        if ("s".equals(type)) {
            Integer index = NetFormat.tryParseInt(raw);
            value = index != null && index >= 0 && index < sharedStrings.size() ? sharedStrings.get(index) : null;
        } else if ("inlineStr".equals(type)) {
            XElement inline = element.element(S.name("is"));
            value = inline != null ? readString(inline, styles.palette) : null;
        } else if ("str".equals(type) || "e".equals(type)) {
            value = raw;
        } else if ("b".equals(type)) {
            value = isTrue(raw);
        } else {
            Double number = NetFormat.tryParseDouble(raw);
            value = number != null && Double.isFinite(number)
                    ? CellFormatter.isDateFormat(cell.style().numberFormat()) && number >= -657434 && number < 2958466 ? NetDate.fromOADate(number) : number
                    : null;
        }

        XElement formula = element.element(S.name("f"));
        String text = formula == null ? null : formula.value();
        String group = attribute(formula, "si");
        if (formula != null && "shared".equals(attribute(formula, "t")) && group != null) {
            if (text != null && !text.isEmpty()) {
                // The first cell of a shared formula carries its text; the others take it shifted by their offset.
                sharedFormulas.put(group, new SharedFormula(text, cell.row(), cell.column()));
            } else {
                SharedFormula master = sharedFormulas.get(group);
                if (master != null) {
                    text = XlsxFormula.shift(master.formula(), cell.row() - master.row(), cell.column() - master.column());
                }
            }
        }

        if (text != null && !text.isEmpty()) {
            cell.setFormulaResult(XlsxFormula.fromFile(text), value);
        } else if (value != null) {
            cell.setReadValue(value);
        }
    }

    private static void readDefinedNames(Workbook workbook, XElement workbookXml) {
        for (XElement name : children(workbookXml, "definedNames", "definedName")) {
            Integer index = integer(name, "localSheetId");
            if (index == null || index < 0 || index >= workbook.worksheets().size()) {
                continue;
            }

            Worksheet sheet = workbook.worksheets().get(index);
            // 'Sheet'!$A$1:$F$40 (a second area after a comma is not modelled).
            List<String> areas = new ArrayList<>();
            for (String area : name.value().split(",", -1)) {
                areas.add(area.substring(area.lastIndexOf('!') + 1).replace("$", ""));
            }
            String kind = attribute(name, "name");
            if ("_xlnm.Print_Area".equals(kind)) {
                String range = areas.isEmpty() ? null : tryRange(areas.get(0));
                if (range != null) {
                    sheet.setPageSetup(sheet.pageSetup().withPrintArea(range));
                }
            } else if ("_xlnm.Print_Titles".equals(kind)) {
                for (String area : areas) {
                    String[] parts = area.split(":", -1);
                    Integer first = parts.length == 2 ? digits(parts[0]) : null;
                    Integer last = parts.length == 2 ? digits(parts[1]) : null;
                    if (first != null && last != null && first >= 1 && first <= last && last <= CellReference.MAX_ROW) {
                        sheet.setPageSetup(sheet.pageSetup().withRepeatRows(new SheetPageSetup.Rows(first, last)));
                    }
                }
            }
        }
    }

    /** int.TryParse with NumberStyles.None: ASCII digits only, null on overflow. */
    private static Integer digits(String text) {
        if (text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return null;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    /** A range: {@code A1:B2}, or whole rows ({@code 1:3}) and columns ({@code $A:$C}), as LibreOffice saves a merge of the whole sheet. */
    private static CellRange tryParseRange(String text) {
        String[] parts = text.replace("$", "").split(":", -1);
        if (parts.length == 2 && allOf(parts, 7, true)) {
            int firstRow = Integer.parseInt(parts[0]);
            int lastRow = Integer.parseInt(parts[1]);
            if (firstRow >= 1 && lastRow >= firstRow && lastRow <= CellReference.MAX_ROW) {
                return new CellRange(firstRow, 1, lastRow, CellReference.MAX_COLUMN);
            }
        }

        if (parts.length == 2 && allOf(parts, 3, false)) {
            CellReference.Address first = CellReference.tryParse(parts[0] + "1");
            CellReference.Address last = CellReference.tryParse(parts[1] + "1");
            if (first != null && last != null && last.column() >= first.column()) {
                return new CellRange(1, first.column(), CellReference.MAX_ROW, last.column());
            }
        }

        String range = tryRange(text);
        return range == null ? null : CellRange.parse(range);
    }

    /** Whether every part has 1 to {@code maxLength} ASCII digits (or letters). */
    private static boolean allOf(String[] parts, int maxLength, boolean digits) {
        for (String part : parts) {
            if (part.isEmpty() || part.length() > maxLength
                    || !part.chars().allMatch(c -> digits ? c >= '0' && c <= '9' : (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z'))) {
                return false;
            }
        }
        return true;
    }

    private static String tryRange(String text) {
        try {
            return CellRange.parse(text).toString();
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String texts(XElement parent) {
        StringBuilder builder = new StringBuilder();
        for (XElement text : parent.elements(S.name("t"))) {
            builder.append(text.value());
        }
        return builder.toString();
    }

    /** A shared or inline string: plain text, or rich text when it has runs. */
    private static Object readString(XElement item, Palette palette) {
        List<XElement> runs = item.elements(S.name("r"));
        if (runs.isEmpty()) {
            return texts(item);
        }

        List<RichTextRun> result = new ArrayList<>();
        for (XElement run : runs) {
            XElement properties = run.element(S.name("rPr"));
            result.add(new RichTextRun(texts(run), properties != null ? readFont(properties, "rFont", palette) : null));
        }
        return new RichText(result);
    }

    private static boolean flag(XElement font, String name) {
        XElement element = font.element(S.name(name));
        if (element == null) {
            return false;
        }
        String value = attribute(element, "val");
        return value == null || isTrue(value);
    }

    private static CellFont readFont(XElement font, String nameElement, Palette palette) {
        Double size = number(font.element(S.name("sz")), "val");
        return new CellFont()
                .withName(attribute(font.element(S.name(nameElement)), "val"))
                .withSize(size != null && size >= 1 && size <= 409 ? size : null)
                .withBold(flag(font, "b"))
                .withItalic(flag(font, "i"))
                .withColor(palette.resolve(font.element(S.name("color"))));
    }

    private static Integer integer(XElement element, String attribute) {
        return NetFormat.tryParseInt(attribute(element, attribute));
    }

    private static Double number(XElement element, String attribute) {
        Double value = NetFormat.tryParseDouble(attribute(element, attribute));
        return value != null && Double.isFinite(value) ? value : null;
    }

    private static XElement load(ZipReader zip, String part) throws IOException {
        ZipReader.Entry entry = zip.entry(part);
        if (entry == null) {
            return null;
        }

        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return ReaderGuard.loadXml(stream).root();
        }
    }

    private static Map<String, Relationship> relationships(ZipReader zip, String part) throws IOException {
        Map<String, Relationship> result = new LinkedHashMap<>();
        XElement xml = load(zip, OpcPackageWriter.relsPartName(part));
        for (XElement relationship : xml == null ? List.<XElement>of() : xml.elements()) {
            String id = attribute(relationship, "Id");
            String target = attribute(relationship, "Target");
            if (id != null && target != null && !"External".equals(attribute(relationship, "TargetMode"))) {
                String type = attribute(relationship, "Type");
                result.put(id, new Relationship(type != null ? type : "", OpcPackageWriter.resolveTarget(part, target)));
            }
        }

        return result;
    }

    private static Integer integerValue(XElement element) {
        return element == null ? null : NetFormat.tryParseInt(element.value());
    }

    /**
     * The pictures of a sheet's drawing: PNG or JPEG anchored at one cell (size from the anchor) or two cells (size
     * from the picture's own extent). Other media, shapes and charts are skipped.
     */
    private static void readImages(ZipReader zip, String sheetPart, XElement sheetXml, Worksheet sheet, long[] budget) throws IOException {
        Map<String, Relationship> sheetRelationships = relationships(zip, sheetPart);
        for (XElement drawingElement : sheetXml.elements(S.name("drawing"))) {
            String id = drawingElement.attributeValue(R.name("id"));
            Relationship drawing = id != null ? sheetRelationships.get(id) : null;
            XElement drawingXml = drawing != null ? load(zip, drawing.target()) : null;
            if (drawingXml == null) {
                continue;
            }

            Map<String, Relationship> drawingRelationships = relationships(zip, drawing.target());
            for (XElement anchor : drawingXml.elements()) {
                boolean oneCell = anchor.name().equals(XDR.name("oneCellAnchor"));
                if (!oneCell && !anchor.name().equals(XDR.name("twoCellAnchor"))) {
                    continue;
                }
                XElement picture = anchor.element(XDR.name("pic"));
                XElement from = anchor.element(XDR.name("from"));
                XElement blipFill = picture == null ? null : picture.element(XDR.name("blipFill"));
                XElement blip = blipFill == null ? null : blipFill.element(A.name("blip"));
                String embed = blip == null ? null : blip.attributeValue(R.name("embed"));
                Relationship media = embed != null ? drawingRelationships.get(embed) : null;
                ZipReader.Entry entry = media != null ? zip.entry(media.target()) : null;
                Integer column = from == null ? null : integerValue(from.element(XDR.name("col")));
                Integer row = from == null ? null : integerValue(from.element(XDR.name("row")));
                if (entry == null || column == null || row == null
                        || column < 0 || column >= CellReference.MAX_COLUMN || row < 0 || row >= CellReference.MAX_ROW) {
                    continue;
                }

                XElement extent;
                if (oneCell) {
                    extent = anchor.element(XDR.name("ext"));
                } else {
                    XElement shape = picture.element(XDR.name("spPr"));
                    XElement transform = shape == null ? null : shape.element(A.name("xfrm"));
                    extent = transform == null ? null : transform.element(A.name("ext"));
                }
                byte[] bytes = ReaderGuard.readBoundedBytes(entry, budget[0]);
                budget[0] -= bytes.length;
                if (budget[0] < 0) {
                    throw new DocumentValidationException("XLSX: the images exceed the media limit of a workbook.");
                }

                XElement properties = picture.element(XDR.name("nvPicPr"));
                XElement nonVisual = properties == null ? null : properties.element(XDR.name("cNvPr"));
                try {
                    sheet.images().add(new WorksheetImage(bytes, row + 1, column + 1)
                            .withWidthPixels(pixels(extent, "cx"))
                            .withHeightPixels(pixels(extent, "cy"))
                            .withAlternativeText(attribute(nonVisual, "descr")));
                } catch (ImageException exception) {
                    // Neither PNG nor JPEG (EMF, GIF, ...): the model has no place for it.
                }
            }
        }
    }

    private static Integer pixels(XElement extent, String name) {
        String text = attribute(extent, name);
        long emu;
        try {
            emu = text == null ? 0 : Long.parseLong(text.strip().startsWith("+") ? text.strip().substring(1) : text.strip());
        } catch (NumberFormatException invalid) {
            return null;
        }
        return emu > 0 ? (int) Math.clamp(NetMath.round(emu / (double) XlsxConstants.EMU_PER_PIXEL), 1, Integer.MAX_VALUE) : null;
    }

    /** The cell formats of styles.xml as {@link CellStyle}s, by index. */
    private static final class Styles {
        private final List<CellStyle> cells = new ArrayList<>();
        final Palette palette;

        Styles(XElement xml, Palette palette) {
            this.palette = palette;
            Map<Integer, String> formats = new HashMap<>();
            for (XElement format : children(xml, "numFmts", "numFmt")) {
                Integer id = integer(format, "numFmtId");
                String code = attribute(format, "formatCode");
                if (id != null && code != null) {
                    formats.putIfAbsent(id, code);
                }
            }
            List<CellFont> fonts = new ArrayList<>();
            for (XElement font : children(xml, "fonts", "font")) {
                fonts.add(fonts.isEmpty() ? CellFont.DEFAULT : readFont(font, "name", palette));
            }
            List<Color> fills = new ArrayList<>();
            for (XElement fill : children(xml, "fills", "fill")) {
                XElement pattern = fill.element(S.name("patternFill"));
                fills.add(pattern != null && "solid".equals(attribute(pattern, "patternType")) ? palette.resolve(pattern.element(S.name("fgColor"))) : null);
            }
            List<CellBorders> borders = new ArrayList<>();
            for (XElement border : children(xml, "borders", "border")) {
                borders.add(new CellBorders()
                        .withLeft(side(border.element(S.name("left")), palette))
                        .withRight(side(border.element(S.name("right")), palette))
                        .withTop(side(border.element(S.name("top")), palette))
                        .withBottom(side(border.element(S.name("bottom")), palette)));
            }

            for (XElement xf : children(xml, "cellXfs", "xf")) {
                Integer formatId = integer(xf, "numFmtId");
                int id = formatId != null ? formatId : 0;
                XElement alignment = xf.element(S.name("alignment"));
                CellFont font = at(fonts, integer(xf, "fontId"));
                CellBorders border = at(borders, integer(xf, "borderId"));
                Integer indent = integer(alignment, "indent");
                String code = formats.containsKey(id) ? formats.get(id) : XlsxConstants.BUILT_IN_FORMATS.get(id);
                cells.add(new CellStyle()
                        .withNumberFormat(code)
                        .withFont(font != null ? font : CellFont.DEFAULT)
                        .withFill(at(fills, integer(xf, "fillId")))
                        .withBorder(border != null ? border : CellBorders.NONE)
                        .withHorizontalAlignment(switch (String.valueOf(attribute(alignment, "horizontal"))) {
                            case "left" -> CellHorizontalAlignment.LEFT;
                            case "center", "centerContinuous" -> CellHorizontalAlignment.CENTER;
                            case "right" -> CellHorizontalAlignment.RIGHT;
                            default -> CellHorizontalAlignment.GENERAL;
                        })
                        .withVerticalAlignment(switch (String.valueOf(attribute(alignment, "vertical"))) {
                            case "top" -> CellVerticalAlignment.TOP;
                            case "center" -> CellVerticalAlignment.CENTER;
                            default -> CellVerticalAlignment.BOTTOM;
                        })
                        .withWrapText(isTrue(attribute(alignment, "wrapText")))
                        .withIndent(Math.clamp(indent != null ? indent : 0, 0, 250)));
            }
        }

        CellStyle cell(int index) {
            return index >= 0 && index < cells.size() ? cells.get(index) : CellStyle.DEFAULT;
        }

        private static <T> T at(List<T> list, Integer index) {
            return index != null && index >= 0 && index < list.size() ? list.get(index) : null;
        }

        private static CellBorderLine side(XElement side, Palette palette) {
            String style = attribute(side, "style");
            if (style == null || style.equals("none")) {
                return null;
            }
            Color color = palette.resolve(side.element(S.name("color")));
            return switch (style) {
                case "medium", "mediumDashed", "mediumDashDot", "mediumDashDotDot", "slantDashDot" -> new CellBorderLine(CellBorderStyle.MEDIUM, color);
                case "thick", "double" -> new CellBorderLine(CellBorderStyle.THICK, color);
                default -> new CellBorderLine(CellBorderStyle.THIN, color);
            };
        }
    }
}
