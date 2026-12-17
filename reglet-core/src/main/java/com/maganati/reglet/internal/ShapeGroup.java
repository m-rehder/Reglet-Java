package com.maganati.reglet.internal;

import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import java.util.List;

/**
 * A block drawn as shapes at fixed places in a box of its own size: a {@link com.maganati.reglet.Diagram} or a
 * {@link com.maganati.reglet.PositionedArea}. The writers place both alike. Internal API.
 */
public interface ShapeGroup {
    /** The width of the box. */
    Length width();

    /** The height of the box. */
    Length height();

    /** The shapes with the positions of their top left corners in the box, in drawing order. */
    List<PlacedShape> shapes();

    /** Alternative text for accessibility. */
    String altText();

    /**
     * A figure (a diagram): tagged as a figure, its text boxes inset by 4 pt, followed by a small space. Otherwise a
     * part of the text (a positioned area): its text sits exactly where it is placed and the box takes its own height.
     */
    boolean isFigure();

    /** The wrapping when the box floats; {@link ImageWrap#NONE} stands in the text flow. */
    default ImageWrap wrap() {
        return ImageWrap.NONE;
    }

    /** The position of a floating box; null for one in the text flow. */
    default FloatPlacement placement() {
        return null;
    }
}
