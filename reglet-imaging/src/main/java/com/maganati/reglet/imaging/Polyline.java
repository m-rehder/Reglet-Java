package com.maganati.reglet.imaging;

import java.util.List;

/** A flattened figure. */
record Polyline(List<Point> points, boolean closed) {}
