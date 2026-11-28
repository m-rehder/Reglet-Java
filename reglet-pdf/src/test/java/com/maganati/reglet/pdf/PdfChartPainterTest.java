package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Port of ChartChecks.NiceScale: round axis limits that cover the data. */
class PdfChartPainterTest {
    @Test
    void niceScale() {
        double[][] cases = {{0, 19, 0, 20, 5}, {0, 45, 0, 50, 10}, {-3, 19, -5, 20, 5}, {0.12, 0.97, 0, 1, 0.2}, {0, 1000, 0, 1000, 200}, {7, 7, 6, 8, 0.5}};
        for (double[] item : cases) {
            PdfChartPainter.Scale scale = PdfChartPainter.niceScale(item[0], item[1]);
            assertEquals(item[2], scale.min(), 1e-9, scale.toString());
            assertEquals(item[3], scale.max(), 1e-9, scale.toString());
            assertEquals(item[4], scale.step(), 1e-9, scale.toString());
            assertTrue(scale.min() <= item[0] && scale.max() >= item[1]);
        }
    }
}
