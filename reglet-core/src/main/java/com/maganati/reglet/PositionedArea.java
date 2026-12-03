package com.maganati.reglet;

import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import java.util.Collection;
import java.util.List;

/**
 * A block of fixed size in the text flow whose shapes and text boxes are placed by hand (ADR-0048): each item's
 * {@link DrawingShape#offsetX()} and {@link DrawingShape#offsetY()} are the position of its top left corner in the
 * area. The area takes exactly its height in the flow; the text of a text box sits at its place without an inset, and
 * what does not fit is clipped. The other placement properties of the items (wrap, anchors, alignment) are not used.
 * A form with a fixed grid is built from such areas, with tables that grow with the data between them.
 */
public final class PositionedArea extends Block implements ShapeGroup, Cloneable {
    /** The most items in one area. */
    public static final int MAX_ITEMS = 1000;

    private final Length width;
    private final Length height;
    private final List<DrawingShape> items;
    private String altText;
    private List<PlacedShape> shapes;

    /**
     * Creates a positioned area.
     *
     * @param width the width of the area; positive
     * @param height the height of the area; positive
     * @param items the shapes and text boxes, drawn in this order; their offsets are not negative
     * @throws IllegalArgumentException the size is not positive, there are more than {@link #MAX_ITEMS} items, or an
     *     offset is negative
     */
    public PositionedArea(Length width, Length height, Collection<DrawingShape> items) {
        if (!Double.isFinite(width.points()) || !Double.isFinite(height.points()) || width.points() <= 0 || height.points() <= 0) {
            throw new IllegalArgumentException("The size of a positioned area must be finite and positive.");
        }
        this.width = width;
        this.height = height;
        this.items = List.copyOf(items);
        if (this.items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException("A positioned area has at most " + MAX_ITEMS + " items.");
        }
        for (DrawingShape item : this.items) {
            if (!validOffset(item.offsetX()) || !validOffset(item.offsetY())) {
                throw new IllegalArgumentException("The offsets of an item are finite and not negative.");
            }
        }
    }

    private static boolean validOffset(Length offset) {
        return offset == null || Double.isFinite(offset.points()) && offset.points() >= 0;
    }

    /** The width of the area. */
    @Override
    public Length width() {
        return width;
    }

    /** The height of the area; the space it takes in the flow. */
    @Override
    public Length height() {
        return height;
    }

    /** The shapes and text boxes, in drawing order. */
    public List<DrawingShape> items() {
        return items;
    }

    /** Alternative text for accessibility. */
    @Override
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public PositionedArea withAltText(String value) {
        PositionedArea copy = copy();
        copy.altText = value;
        return copy;
    }

    /** Internal API: the items at their offsets, in drawing order. */
    @Override
    public List<PlacedShape> shapes() {
        List<PlacedShape> result = shapes;
        if (result == null) {
            result = items.stream()
                .map(item -> new PlacedShape(item, item.offsetX() == null ? Length.ZERO : item.offsetX(), item.offsetY() == null ? Length.ZERO : item.offsetY()))
                .toList();
            shapes = result;
        }
        return result;
    }

    /** Internal API: false, an area is a part of the text, not a figure. */
    @Override
    public boolean isFigure() {
        return false;
    }

    private PositionedArea copy() {
        try {
            return (PositionedArea) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
