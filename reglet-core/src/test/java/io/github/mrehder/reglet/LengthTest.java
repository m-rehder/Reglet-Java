package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class LengthTest {
    @Test
    void convertsUnits() {
        assertEquals(72.0, Length.fromInches(1).points(), 1e-9);
        assertEquals(25.4, Length.fromInches(1).to(LengthUnit.MILLIMETERS), 1e-9);
        assertEquals(2.54, Length.from(72, LengthUnit.POINTS).to(LengthUnit.CENTIMETERS), 1e-9);
    }

    @Test
    void rejectsNonFinite() {
        assertThrows(IllegalArgumentException.class, () -> new Length(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Length.fromPoints(Double.POSITIVE_INFINITY));
    }

    @Test
    void formatsLikeDotNet() {
        assertEquals("12.346pt", Length.fromPoints(12.3456).toString());
        assertEquals("0.001pt", Length.fromPoints(0.0005).toString());
        assertEquals("-3pt", Length.fromPoints(-3).toString());
    }
}
