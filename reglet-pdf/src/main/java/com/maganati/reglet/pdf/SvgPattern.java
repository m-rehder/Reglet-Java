package com.maganati.reglet.pdf;

import java.util.List;

/** A tiling pattern of an SVG: the tile box, its matrix and the tile's operators. */
record SvgPattern(double x, double y, double width, double height, List<Double> matrix, String content) {}
