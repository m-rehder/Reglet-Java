package com.maganati.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class NetFormatTest {
    // Expected values produced by .NET 10: d.ToString("0.###") / ("0.##") / ("0"), InvariantCulture.
    @Test
    void matchesDotNet() {
        double[] values = {109.35749999999999, 0.0005, -0.0004, -0.0, 12.3456, 2.5, 0.125, 1e20, 1e-7, -3,
            1234567.891, 0.1 + 0.2, 1.0005, 2.675};
        String[][] expected = {
            {"109.358", "109.36", "109"}, {"0.001", "0", "0"}, {"-0", "-0", "-0"}, {"-0", "-0", "-0"},
            {"12.346", "12.35", "12"}, {"2.5", "2.5", "3"}, {"0.125", "0.13", "0"},
            {"100000000000000000000", "100000000000000000000", "100000000000000000000"}, {"0", "0", "0"},
            {"-3", "-3", "-3"}, {"1234567.891", "1234567.89", "1234568"}, {"0.3", "0.3", "0"},
            {"1.001", "1", "1"}, {"2.675", "2.68", "3"},
        };
        for (int i = 0; i < values.length; i++) {
            assertEquals(expected[i][0], NetFormat.fixed(values[i], 3), "0.### of " + values[i]);
            assertEquals(expected[i][1], NetFormat.fixed(values[i], 2), "0.## of " + values[i]);
            assertEquals(expected[i][2], NetFormat.fixed(values[i], 0), "0 of " + values[i]);
        }
    }

    // Expected values produced by .NET 10: d.ToString("R", InvariantCulture).
    @Test
    void roundTripMatchesDotNet() {
        assertEquals("109.35749999999999", NetFormat.roundTrip(109.35749999999999));
        assertEquals("1E+20", NetFormat.roundTrip(1e20));
        assertEquals("1E-07", NetFormat.roundTrip(1e-7));
        assertEquals("0.30000000000000004", NetFormat.roundTrip(0.1 + 0.2));
        assertEquals("-0", NetFormat.roundTrip(-0.0));
        assertEquals("-3", NetFormat.roundTrip(-3));
        assertEquals("1234567.891", NetFormat.roundTrip(1234567.891));
        assertEquals("0.0005", NetFormat.roundTrip(0.0005));
        assertEquals("0.0001", NetFormat.roundTrip(0.0001));
        assertEquals("9.9E-05", NetFormat.roundTrip(0.000099));
        assertEquals("12345678901234566", NetFormat.roundTrip(12345678901234566.0));
        assertEquals("1E+17", NetFormat.roundTrip(1e17));
    }
}
