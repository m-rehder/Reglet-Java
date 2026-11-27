package com.maganati.reglet.docx;

import com.maganati.reglet.internal.NetMath;

/**
 * Length conversions into OOXML units, kept in the ranges Word reads: a model length may be any finite value, a twip,
 * half-point or eighth-point value is an Int32 and an EMU coordinate at most 27,273,042,316,900 (ST_Coordinate).
 */
final class DocxUnits {
    private static final double MAX_COORDINATE = 27_273_042_316_900.0;

    private DocxUnits() {}

    /** {@code points} × {@code factor}, rounded and clamped to ±Int32.MaxValue (symmetric, so a hanging indent may take the magnitude). */
    static long scaled(double points, double factor) {
        return (long) Math.clamp(NetMath.roundAwayFromZero(points * factor), -(double) Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    /** Points as EMU (12,700 per point), clamped to ST_Coordinate. */
    static long emu(double points) {
        return (long) Math.clamp(NetMath.roundAwayFromZero(points * 12700.0), -MAX_COORDINATE, MAX_COORDINATE);
    }
}
