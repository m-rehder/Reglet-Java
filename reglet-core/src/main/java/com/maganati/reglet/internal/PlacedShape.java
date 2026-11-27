package com.maganati.reglet.internal;

import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Length;

/** A shape of an expanded diagram and the position of its top left corner in the diagram. Internal API. */
public record PlacedShape(DrawingShape shape, Length x, Length y) {}
