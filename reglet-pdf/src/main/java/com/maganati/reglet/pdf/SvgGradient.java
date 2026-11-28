package com.maganati.reglet.pdf;

import com.maganati.reglet.Color;
import java.util.List;

/** A linear or radial SVG gradient as a PDF shading; {@code samples} replace the stops for a sampled function. */
record SvgGradient(boolean radial, List<Double> coordinates, List<Stop> stops, boolean extend, List<Color> samples) {
    /** A colour stop at an offset between 0 and 1. */
    record Stop(double offset, Color color) {}

    SvgGradient(boolean radial, List<Double> coordinates, List<Stop> stops) {
        this(radial, coordinates, stops, true, null);
    }
}
