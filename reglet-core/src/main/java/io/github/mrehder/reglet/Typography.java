package io.github.mrehder.reglet;

/** Central typography baseline used by all writers. Changes here affect all formats the same way. */
public final class Typography {
    private Typography() {}

    /**
     * Line height relative to the font size for the PDF default fonts (WinAnsi). Default fonts have no
     * font file with layout metrics and therefore use the usual factor 1.2. Embedded TrueType fonts
     * compute with the metrics of the font file itself (ascender + descender + line gap from
     * {@code hhea}); that matches Word and LibreOffice.
     */
    public static final double LINE_HEIGHT_FACTOR = 1.2;

    /**
     * Default spacing after a paragraph when {@link ParagraphStyle#spaceAfter()} is {@code null} (not
     * set). List items (except the last paragraph of a list), table cells and headers/footers are
     * compact and receive 0.
     */
    public static final Length PARAGRAPH_SPACE_AFTER = Length.fromPoints(6);

    /**
     * Obsolete: the amount by which Word in an older compatibility mode reduced the space before of the
     * first paragraph after a section break. Reglet no longer applies this reduction.
     *
     * @deprecated Word in compatibility mode 15, which Reglet's DOCX declares, keeps the full space
     *     before after a section break.
     */
    @Deprecated
    public static final Length SPACE_BEFORE_REDUCTION_AT_SECTION_START = Length.fromPoints(6);

    /** Padding of a table cell left and right (Word default 108 twips). */
    public static final Length TABLE_CELL_PADDING_HORIZONTAL = Length.fromPoints(5.4);

    /** Line width of the table borders (black, outer and inner). */
    public static final Length TABLE_BORDER_WIDTH = Length.fromPoints(0.5);

    /** Padding of a table cell top and bottom. */
    public static final Length TABLE_CELL_PADDING_VERTICAL = Length.ZERO;

    /**
     * Distance of the header/footer from the sheet edge (Word default 0.5 inch). The area lies within
     * the page margin; the body still begins at the page margin.
     */
    public static final Length HEADER_FOOTER_DISTANCE = Length.fromInches(0.5);

    /** Space before a heading. */
    public static final Length HEADING_SPACE_BEFORE = Length.fromPoints(12);

    /** Space after a heading. */
    public static final Length HEADING_SPACE_AFTER = Length.fromPoints(6);

    private static final Length[] SIZES = {
        Length.fromPoints(16), Length.fromPoints(14), Length.fromPoints(12),
        Length.fromPoints(11), Length.fromPoints(11), Length.fromPoints(11),
    };

    /** Font size of a heading of the specified level (1–6). */
    public static Length headingSize(HeadingLevel level) {
        return SIZES[level.ordinal()];
    }
}
