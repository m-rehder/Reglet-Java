package com.maganati.reglet.internal;

import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.Length;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.VerticalFloatAlignment;

/** The position of a floating image or shape, as the writers read it. Internal API. */
public record FloatPlacement(HorizontalAnchor horizontalRelativeTo, VerticalAnchor verticalRelativeTo,
    HorizontalFloatAlignment horizontalAlignment, VerticalFloatAlignment verticalAlignment, Length offsetX, Length offsetY) {

    public static FloatPlacement of(ImageBlock image) {
        return new FloatPlacement(image.horizontalRelativeTo(), image.verticalRelativeTo(), image.horizontalAlignment(),
            image.verticalAlignment(), image.offsetX(), image.offsetY());
    }

    public static FloatPlacement of(DrawingShape shape) {
        return new FloatPlacement(shape.horizontalRelativeTo(), shape.verticalRelativeTo(), shape.horizontalAlignment(),
            shape.verticalAlignment(), shape.offsetX(), shape.offsetY());
    }

    /** Whether the position depends on the page rather than on the text flow. */
    public boolean isPageRelative() {
        return verticalRelativeTo == VerticalAnchor.PAGE || verticalRelativeTo == VerticalAnchor.MARGIN;
    }
}
