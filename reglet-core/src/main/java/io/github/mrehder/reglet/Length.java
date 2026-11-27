package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.NetFormat;

/**
 * Canonical length value. Stored internally in points; other units are converted with low loss
 * (1 inch = 72 points). Negative values are allowed (e.g. for indents); non-finite values are rejected.
 *
 * @param points value in points (1/72 inch); must be finite
 */
public record Length(double points) {
    private static final double POINTS_PER_INCH = 72.0;
    private static final double MILLIMETERS_PER_INCH = 25.4;
    private static final double POINTS_PER_MILLIMETER = POINTS_PER_INCH / MILLIMETERS_PER_INCH;
    private static final double POINTS_PER_CENTIMETER = POINTS_PER_MILLIMETER * 10.0;

    /** Length of zero points. */
    public static final Length ZERO = new Length(0.0);

    /**
     * Creates a length from a point value.
     *
     * @throws IllegalArgumentException the value is not finite
     */
    public Length {
        if (!Double.isFinite(points)) {
            throw new IllegalArgumentException("Length must be a finite value: " + points);
        }
    }

    /** Creates a length from points. */
    public static Length fromPoints(double points) {
        return new Length(points);
    }

    /** Creates a length from millimeters. */
    public static Length fromMillimeters(double millimeters) {
        return new Length(millimeters * POINTS_PER_MILLIMETER);
    }

    /** Creates a length from centimeters. */
    public static Length fromCentimeters(double centimeters) {
        return new Length(centimeters * POINTS_PER_CENTIMETER);
    }

    /** Creates a length from inches. */
    public static Length fromInches(double inches) {
        return new Length(inches * POINTS_PER_INCH);
    }

    /** Creates a length from value and unit. */
    public static Length from(double value, LengthUnit unit) {
        return switch (unit) {
            case POINTS -> fromPoints(value);
            case MILLIMETERS -> fromMillimeters(value);
            case CENTIMETERS -> fromCentimeters(value);
            case INCHES -> fromInches(value);
        };
    }

    /** Converts the length into the specified unit. */
    public double to(LengthUnit unit) {
        return switch (unit) {
            case POINTS -> points;
            case MILLIMETERS -> points / POINTS_PER_MILLIMETER;
            case CENTIMETERS -> points / POINTS_PER_CENTIMETER;
            case INCHES -> points / POINTS_PER_INCH;
        };
    }

    @Override
    public String toString() {
        return NetFormat.fixed(points, 3) + "pt";
    }
}
