package io.github.mrehder.reglet;

import java.util.Objects;

/** How a worksheet prints: paper, orientation, scaling, margins, print area and repeated rows. */
public final class SheetPageSetup implements Cloneable {
    private PageOrientation orientation = PageOrientation.PORTRAIT;
    private SheetPaperSize paperSize = SheetPaperSize.A4;
    private Integer fitToPagesWide;
    private Integer fitToPagesTall;
    private PageMargins margins = DEFAULT_MARGINS;
    private String printArea;
    private Rows repeatRows;

    /** Creates an instance with default values. */
    public SheetPageSetup() {}

    /** Excel's default margins: 0.75 in top and bottom, 0.7 in left and right. */
    public static final PageMargins DEFAULT_MARGINS = new PageMargins(Length.fromInches(0.75), Length.fromInches(0.7), Length.fromInches(0.75), Length.fromInches(0.7));

    /**
     * A span of rows.
     *
     * @param first the first 1-based row
     * @param last the last 1-based row
     */
    public record Rows(int first, int last) {}

    /** Portrait or landscape. */
    public PageOrientation orientation() {
        return orientation;
    }

    /** Returns a copy with {@link #orientation()} set. */
    public SheetPageSetup withOrientation(PageOrientation value) {
        Objects.requireNonNull(value, "orientation");
        SheetPageSetup copy = copy();
        copy.orientation = value;
        return copy;
    }

    /** The paper size. */
    public SheetPaperSize paperSize() {
        return paperSize;
    }

    /** Returns a copy with {@link #paperSize()} set. */
    public SheetPageSetup withPaperSize(SheetPaperSize value) {
        Objects.requireNonNull(value, "paperSize");
        SheetPageSetup copy = copy();
        copy.paperSize = value;
        return copy;
    }

    /** Fits the print to this many pages wide; null prints at 100 %. With {@link #fitToPagesTall()} 0 the sheet is one page wide and as many pages tall as it needs. */
    public Integer fitToPagesWide() {
        return fitToPagesWide;
    }

    /** Returns a copy with {@link #fitToPagesWide()} set. */
    public SheetPageSetup withFitToPagesWide(Integer value) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException("fitToPagesWide must not be negative.");
        }
        SheetPageSetup copy = copy();
        copy.fitToPagesWide = value;
        return copy;
    }

    /** Fits the print to this many pages tall, 0 meaning as many as needed; null with a width means 1. */
    public Integer fitToPagesTall() {
        return fitToPagesTall;
    }

    /** Returns a copy with {@link #fitToPagesTall()} set. */
    public SheetPageSetup withFitToPagesTall(Integer value) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException("fitToPagesTall must not be negative.");
        }
        SheetPageSetup copy = copy();
        copy.fitToPagesTall = value;
        return copy;
    }

    /** The page margins. */
    public PageMargins margins() {
        return margins;
    }

    /** Returns a copy with {@link #margins()} set. */
    public SheetPageSetup withMargins(PageMargins value) {
        Objects.requireNonNull(value, "margins");
        SheetPageSetup copy = copy();
        copy.margins = value;
        return copy;
    }

    /** The printed range, such as {@code A1:F40}; null prints the used range. */
    public String printArea() {
        return printArea;
    }

    /** Returns a copy with {@link #printArea()} set. */
    public SheetPageSetup withPrintArea(String value) {
        SheetPageSetup copy = copy();
        copy.printArea = value == null ? null : CellRange.parse(value).toString();
        return copy;
    }

    /** The first and last 1-based row repeated at the top of every printed page; null means none. */
    public Rows repeatRows() {
        return repeatRows;
    }

    /** Returns a copy with {@link #repeatRows()} set. */
    public SheetPageSetup withRepeatRows(Rows value) {
        if (value != null && (value.first() < 1 || value.first() > value.last() || value.last() > io.github.mrehder.reglet.internal.CellReference.MAX_ROW)) {
            throw new IllegalArgumentException("repeatRows is out of range.");
        }
        SheetPageSetup copy = copy();
        copy.repeatRows = value;
        return copy;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof SheetPageSetup other && Objects.equals(orientation, other.orientation) && Objects.equals(paperSize, other.paperSize) && Objects.equals(fitToPagesWide, other.fitToPagesWide) && Objects.equals(fitToPagesTall, other.fitToPagesTall) && Objects.equals(margins, other.margins) && Objects.equals(printArea, other.printArea) && Objects.equals(repeatRows, other.repeatRows);
    }

    @Override
    public int hashCode() {
        return Objects.hash(orientation, paperSize, fitToPagesWide, fitToPagesTall, margins, printArea, repeatRows);
    }

    private SheetPageSetup copy() {
        try {
            return (SheetPageSetup) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
