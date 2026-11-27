package io.github.mrehder.reglet.internal;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

/** Date helpers with the semantics of .NET {@code DateTime}. Internal API. */
public final class NetDate {
    private static final LocalDateTime OA_EPOCH = LocalDateTime.of(1899, 12, 30, 0, 0);
    private static final long MILLIS_PER_DAY = 86_400_000L;

    private NetDate() {}

    /**
     * {@code DateTime.ToOADate()}: days since 1899-12-30 with the time as fraction, in whole milliseconds
     * (truncated); before the epoch the fraction stays positive, as OLE Automation dates have it.
     */
    public static double toOADate(LocalDateTime value) {
        long millis = OA_EPOCH.until(value, ChronoUnit.MILLIS);
        if (millis < 0) {
            millis -= (millis % MILLIS_PER_DAY) * 2;
        }
        return (double) millis / MILLIS_PER_DAY;
    }

    /**
     * {@code DateTime.FromOADate(value)}: rounded to whole milliseconds; before the epoch the fraction counts forward
     * from the day, as OLE Automation dates have it.
     *
     * @throws IllegalArgumentException the value is outside -657435 to 2958466 (exclusive)
     */
    public static LocalDateTime fromOADate(double value) {
        if (!(value < 2958466 && value > -657435)) {
            throw new IllegalArgumentException("Not a legal OleAut date.");
        }
        long millis = (long) (value * MILLIS_PER_DAY + (value >= 0 ? 0.5 : -0.5));
        if (millis < 0) {
            millis -= (millis % MILLIS_PER_DAY) * 2;
        }
        return OA_EPOCH.plus(millis, ChronoUnit.MILLIS);
    }
}
