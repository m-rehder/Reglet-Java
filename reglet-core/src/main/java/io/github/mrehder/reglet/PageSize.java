package io.github.mrehder.reglet;

/**
 * Paper size of a page.
 *
 * @param width width of the page
 * @param height height of the page
 */
public record PageSize(Length width, Length height) {
    /** DIN A4 (210 × 297 mm). */
    public static final PageSize A4 = new PageSize(Length.fromMillimeters(210), Length.fromMillimeters(297));
    /** DIN A5 (148 × 210 mm). */
    public static final PageSize A5 = new PageSize(Length.fromMillimeters(148), Length.fromMillimeters(210));
    /** DIN A3 (297 × 420 mm). */
    public static final PageSize A3 = new PageSize(Length.fromMillimeters(297), Length.fromMillimeters(420));
    /** US Letter (8.5 × 11 in). */
    public static final PageSize LETTER = new PageSize(Length.fromInches(8.5), Length.fromInches(11));
    /** US Legal (8.5 × 14 in). */
    public static final PageSize LEGAL = new PageSize(Length.fromInches(8.5), Length.fromInches(14));

    /**
     * Creates a paper size from width and height.
     *
     * @throws IllegalArgumentException width or height is not positive
     */
    public PageSize {
        if (width.points() <= 0 || height.points() <= 0) {
            throw new IllegalArgumentException("Paper width and height must be positive.");
        }
    }
}
