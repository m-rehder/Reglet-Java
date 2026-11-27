package io.github.mrehder.reglet.xlsx.internal;

import java.util.Map;

/** Namespaces, relationship and content types of SpreadsheetML (ECMA-376 part 1, 18). */
public final class XlsxConstants {
    private XlsxConstants() {}

    public static final String MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    public static final String RELATIONSHIPS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    public static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/spreadsheetDrawing";
    public static final String DRAWING_MAIN = "http://schemas.openxmlformats.org/drawingml/2006/main";

    public static final String OFFICE_DOCUMENT_TYPE = RELATIONSHIPS + "/officeDocument";
    public static final String WORKSHEET_TYPE = RELATIONSHIPS + "/worksheet";
    public static final String STYLES_TYPE = RELATIONSHIPS + "/styles";
    public static final String SHARED_STRINGS_TYPE = RELATIONSHIPS + "/sharedStrings";
    public static final String DRAWING_TYPE = RELATIONSHIPS + "/drawing";
    public static final String IMAGE_TYPE = RELATIONSHIPS + "/image";
    public static final String THEME_TYPE = RELATIONSHIPS + "/theme";

    public static final String WORKBOOK_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";
    public static final String WORKSHEET_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml";
    public static final String STYLES_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml";
    public static final String SHARED_STRINGS_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml";
    public static final String DRAWING_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.drawing+xml";

    /** Excel's default font, used where a cell font leaves name or size open. */
    public static final String DEFAULT_FONT_NAME = "Calibri";
    public static final double DEFAULT_FONT_SIZE = 11;

    /** The widest digit of the default font (Calibri 11) in pixels at 96 dpi, Excel's unit of column width. */
    public static final int MAX_DIGIT_WIDTH = 7;

    /** EMU per pixel at 96 dpi. */
    public static final long EMU_PER_PIXEL = 9525;

    /**
     * The stored column width for a width as Excel shows it (ECMA-376 part 1, 18.3.1.13): the characters plus 5 pixels
     * of cell padding, in digit widths, truncated to 1/256.
     */
    public static double storedWidth(double displayed) {
        return displayed <= 0 ? 0 : Math.min(255, truncate(((displayed * MAX_DIGIT_WIDTH) + 5) / MAX_DIGIT_WIDTH * 256) / 256);
    }

    /** The width Excel shows for a stored width: whole pixels less the padding, in characters to 1/100. */
    public static double displayedWidth(double stored) {
        double pixels = truncate(((256 * stored) + truncate(128.0 / MAX_DIGIT_WIDTH)) / 256 * MAX_DIGIT_WIDTH);
        return Math.max(0, truncate(((pixels - 5) / MAX_DIGIT_WIDTH * 100) + 0.5) / 100);
    }

    private static double truncate(double value) {
        return value < 0 ? Math.ceil(value) : Math.floor(value);
    }

    /** Built-in number formats by id (ECMA-376 18.8.30) for reading; the writer writes every code as custom. */
    public static final Map<Integer, String> BUILT_IN_FORMATS = Map.ofEntries(
        Map.entry(1, "0"), Map.entry(2, "0.00"), Map.entry(3, "#,##0"), Map.entry(4, "#,##0.00"), Map.entry(9, "0%"),
        Map.entry(10, "0.00%"), Map.entry(11, "0.00E+00"), Map.entry(12, "# ?/?"), Map.entry(13, "# ??/??"),
        Map.entry(14, "m/d/yyyy"), Map.entry(15, "d-mmm-yy"), Map.entry(16, "d-mmm"), Map.entry(17, "mmm-yy"),
        Map.entry(18, "h:mm AM/PM"), Map.entry(19, "h:mm:ss AM/PM"), Map.entry(20, "h:mm"), Map.entry(21, "h:mm:ss"),
        Map.entry(22, "m/d/yyyy h:mm"), Map.entry(37, "#,##0 ;(#,##0)"), Map.entry(38, "#,##0 ;[Red](#,##0)"),
        Map.entry(39, "#,##0.00;(#,##0.00)"), Map.entry(40, "#,##0.00;[Red](#,##0.00)"), Map.entry(45, "mm:ss"),
        Map.entry(46, "[h]:mm:ss"), Map.entry(47, "mmss.0"), Map.entry(48, "##0.0E+0"), Map.entry(49, "@"));
}
