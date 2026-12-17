package com.maganati.reglet.css;

import com.maganati.reglet.ImageMediaType;

/**
 * A picture with its size in points before CSS sizes it; {@code alt} is the element's, the alternate text of its figure: empty
 * for a decoration, null without one.
 */
record CssImage(byte[] data, ImageMediaType type, double width, double height, String alt) {}
