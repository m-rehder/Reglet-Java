package io.github.mrehder.reglet;

/**
 * Page margins.
 *
 * @param top top margin
 * @param right right margin
 * @param bottom bottom margin
 * @param left left margin
 */
public record PageMargins(Length top, Length right, Length bottom, Length left) {
    /** Equal margin on all sides (default: 1 inch). */
    public static final PageMargins NORMAL = new PageMargins(Length.fromInches(1));

    /**
     * Creates margins with individual values.
     *
     * @throws IllegalArgumentException a margin is negative
     */
    public PageMargins {
        if (top.points() < 0 || right.points() < 0 || bottom.points() < 0 || left.points() < 0) {
            throw new IllegalArgumentException("Page margins must not be negative.");
        }
    }

    /** Creates uniform margins. */
    public PageMargins(Length all) {
        this(all, all, all, all);
    }
}
