package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DrawingShape;
import io.github.mrehder.reglet.Length;

/** A shape of an expanded diagram and the position of its top left corner in the diagram. Internal API. */
public record PlacedShape(DrawingShape shape, Length x, Length y) {}
