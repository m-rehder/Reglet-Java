package com.maganati.reglet.internal;

import java.util.List;

/** The device context of a metafile: what SaveDC keeps and RestoreDC brings back. */
final class MetafileState implements Cloneable {
    Metafile.Pen pen = Metafile.Pen.BLACK;
    Metafile.Brush brush = Metafile.Brush.WHITE;
    Metafile.Font font = Metafile.Font.DEFAULT;
    int textColor;
    int backColor = 0xFFFFFF;
    boolean opaque = true;
    boolean evenOdd = true;
    int textAlign;
    double miterLimit = 10;
    boolean clockwise;
    int mapMode = 1;
    double windowX;
    double windowY;
    double windowWidth = 1;
    double windowHeight = 1;
    double viewportX;
    double viewportY;
    double viewportWidth = 1;
    double viewportHeight = 1;
    Affine world = Affine.IDENTITY;
    /** The ids of the clipping paths; a new list for every change. */
    List<String> clip = List.of();
    int[] palette;
    double x;
    double y;

    MetafileState copy() {
        try {
            return (MetafileState) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
