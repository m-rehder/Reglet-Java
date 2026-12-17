package com.maganati.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A document section with page settings and blocks. */
public final class Section implements Cloneable {
    private PageSize pageSize = PageSize.A4;
    private PageOrientation orientation = PageOrientation.PORTRAIT;
    private PageMargins margins = PageMargins.NORMAL;
    private HeaderFooter header;
    private HeaderFooter footer;
    private Length headerDistance;
    private Length footerDistance;
    private boolean headerPushesBody = true;
    private HeaderFooter firstHeader;
    private HeaderFooter firstFooter;
    private HeaderFooter evenHeader;
    private HeaderFooter evenFooter;
    private Integer pageNumberStart;
    private LineNumbering lineNumbering;
    private SectionStartType startType = SectionStartType.NEXT_PAGE;
    private Integer textColumns;
    private List<Block> blocks;
    private PageBorders pageBorders;
    private ListNumberFormat pageNumberFormat;

    /** Creates a section with exactly one block. */
    public Section(Block block) {
        this(List.of(block));
    }

    /** Creates a section with several blocks. */
    public Section(Collection<? extends Block> blocks) {
        this.blocks = List.copyOf(blocks);
    }

    /** Paper size. */
    public PageSize pageSize() {
        return pageSize;
    }

    /** Returns a copy with {@link #pageSize()} set. */
    public Section withPageSize(PageSize value) {
        Objects.requireNonNull(value, "pageSize");
        Section copy = copy();
        copy.pageSize = value;
        return copy;
    }

    /** Orientation (portrait or landscape). */
    public PageOrientation orientation() {
        return orientation;
    }

    /** Returns a copy with {@link #orientation()} set. */
    public Section withOrientation(PageOrientation value) {
        Objects.requireNonNull(value, "orientation");
        Section copy = copy();
        copy.orientation = value;
        return copy;
    }

    /** Page margins. */
    public PageMargins margins() {
        return margins;
    }

    /** Returns a copy with {@link #margins()} set. */
    public Section withMargins(PageMargins value) {
        Objects.requireNonNull(value, "margins");
        Section copy = copy();
        copy.margins = value;
        return copy;
    }

    /** Optional header. */
    public HeaderFooter header() {
        return header;
    }

    /** Returns a copy with {@link #header()} set. */
    public Section withHeader(HeaderFooter value) {
        Section copy = copy();
        copy.header = value;
        return copy;
    }

    /** Optional footer. */
    public HeaderFooter footer() {
        return footer;
    }

    /** Returns a copy with {@link #footer()} set. */
    public Section withFooter(HeaderFooter value) {
        Section copy = copy();
        copy.footer = value;
        return copy;
    }

    /** Distance of the header from the top edge of the sheet (Word's {@code w:pgMar w:header}); null means 0.5 in. Larger than the top margin, the PDF starts the header there and the body below max(top margin, distance + header height), as Word does. */
    public Length headerDistance() {
        return headerDistance;
    }

    /** Returns a copy with {@link #headerDistance()} set. */
    public Section withHeaderDistance(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("The header and footer distance must not be negative.");
        }
        Section copy = copy();
        copy.headerDistance = value;
        return copy;
    }

    /** Distance of the footer from the bottom edge of the sheet ({@code w:pgMar w:footer}); null means 0.5 in. */
    public Length footerDistance() {
        return footerDistance;
    }

    /** Returns a copy with {@link #footerDistance()} set. */
    public Section withFooterDistance(Length value) {
        if (value != null && value.points() < 0) {
            throw new IllegalArgumentException("The header and footer distance must not be negative.");
        }
        Section copy = copy();
        copy.footerDistance = value;
        return copy;
    }

    /** Whether a header taller than the top margin pushes the body down (true, the default, as in Word). False keeps the body at the top margin, and the header may overlap it (MigraDoc's behaviour). The PDF honours it; DOCX and ODT report it. */
    public boolean headerPushesBody() {
        return headerPushesBody;
    }

    /** Returns a copy with {@link #headerPushesBody()} set. */
    public Section withHeaderPushesBody(boolean value) {
        Section copy = copy();
        copy.headerPushesBody = value;
        return copy;
    }

    /** Optional header of the first page. */
    public HeaderFooter firstHeader() {
        return firstHeader;
    }

    /** Returns a copy with {@link #firstHeader()} set. */
    public Section withFirstHeader(HeaderFooter value) {
        Section copy = copy();
        copy.firstHeader = value;
        return copy;
    }

    /** Optional footer of the first page. */
    public HeaderFooter firstFooter() {
        return firstFooter;
    }

    /** Returns a copy with {@link #firstFooter()} set. */
    public Section withFirstFooter(HeaderFooter value) {
        Section copy = copy();
        copy.firstFooter = value;
        return copy;
    }

    /** Optional header of even pages. */
    public HeaderFooter evenHeader() {
        return evenHeader;
    }

    /** Returns a copy with {@link #evenHeader()} set. */
    public Section withEvenHeader(HeaderFooter value) {
        Section copy = copy();
        copy.evenHeader = value;
        return copy;
    }

    /** Optional footer of even pages. */
    public HeaderFooter evenFooter() {
        return evenFooter;
    }

    /** Returns a copy with {@link #evenFooter()} set. */
    public Section withEvenFooter(HeaderFooter value) {
        Section copy = copy();
        copy.evenFooter = value;
        return copy;
    }

    /** First page number of the section; null means continuous. */
    public Integer pageNumberStart() {
        return pageNumberStart;
    }

    /** Returns a copy with {@link #pageNumberStart()} set. */
    public Section withPageNumberStart(Integer value) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException("Starting page number must not be negative.");
        }
        Section copy = copy();
        copy.pageNumberStart = value;
        return copy;
    }

    /** The line numbering of the section; null means no line numbers (phase D). */
    public LineNumbering lineNumbering() {
        return lineNumbering;
    }

    /** Returns a copy with {@link #lineNumbering()} set. */
    public Section withLineNumbering(LineNumbering value) {
        Section copy = copy();
        copy.lineNumbering = value;
        return copy;
    }

    /** How the section starts (the break before it); {@link SectionStartType#NEXT_PAGE} is the default. */
    public SectionStartType startType() {
        return startType;
    }

    /** Returns a copy with {@link #startType()} set. */
    public Section withStartType(SectionStartType value) {
        Objects.requireNonNull(value, "startType");
        Section copy = copy();
        copy.startType = value;
        return copy;
    }

    /** Number of text columns (1 = single-column); null means single-column. */
    public Integer textColumns() {
        return textColumns;
    }

    /** Returns a copy with {@link #textColumns()} set. */
    public Section withTextColumns(Integer value) {
        if (value != null && (value < 1 || value > 12)) {
            throw new IllegalArgumentException("Column count must be between 1 and 12.");
        }
        Section copy = copy();
        copy.textColumns = value;
        return copy;
    }

    /** The blocks of the section. */
    public List<Block> blocks() {
        return blocks;
    }

    /** Returns a copy with {@link #blocks()} set. */
    public Section withBlocks(List<Block> value) {
        Section copy = copy();
        copy.blocks = List.copyOf(value);
        return copy;
    }

    /** The border around the text area of every page of the section (phase AJ, AJ05); null means no page border. DOCX writes {@code w:pgBorders}, the PDF draws the border, ODT has no portable page border and reports it. */
    public PageBorders pageBorders() {
        return pageBorders;
    }

    /** Returns a copy with {@link #pageBorders()} set. */
    public Section withPageBorders(PageBorders value) {
        Section copy = copy();
        copy.pageBorders = value;
        return copy;
    }

    /** How the section's page numbers are shown (Word's {@code w:pgNumType w:fmt}): i, ii, iii for {@link ListNumberFormat#LOWER_ROMAN}. Null (default) means Arabic numerals. */
    public ListNumberFormat pageNumberFormat() {
        return pageNumberFormat;
    }

    /** Returns a copy with {@link #pageNumberFormat()} set. */
    public Section withPageNumberFormat(ListNumberFormat value) {
        Section copy = copy();
        copy.pageNumberFormat = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof Section other && Objects.equals(pageSize, other.pageSize) && Objects.equals(orientation, other.orientation) && Objects.equals(margins, other.margins) && Objects.equals(header, other.header) && Objects.equals(footer, other.footer) && Objects.equals(headerDistance, other.headerDistance) && Objects.equals(footerDistance, other.footerDistance) && Objects.equals(headerPushesBody, other.headerPushesBody) && Objects.equals(firstHeader, other.firstHeader) && Objects.equals(firstFooter, other.firstFooter) && Objects.equals(evenHeader, other.evenHeader) && Objects.equals(evenFooter, other.evenFooter) && Objects.equals(pageNumberStart, other.pageNumberStart) && Objects.equals(lineNumbering, other.lineNumbering) && Objects.equals(startType, other.startType) && Objects.equals(textColumns, other.textColumns) && Objects.equals(blocks, other.blocks) && Objects.equals(pageBorders, other.pageBorders) && Objects.equals(pageNumberFormat, other.pageNumberFormat);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pageSize, orientation, margins, header, footer, headerDistance, footerDistance, headerPushesBody, firstHeader, firstFooter, evenHeader, evenFooter, pageNumberStart, lineNumbering, startType, textColumns, blocks, pageBorders, pageNumberFormat);
    }

    private Section copy() {
        try {
            return (Section) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
