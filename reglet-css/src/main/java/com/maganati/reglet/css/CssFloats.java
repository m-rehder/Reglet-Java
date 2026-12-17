package com.maganati.reglet.css;

import java.util.ArrayList;
import java.util.List;

/** The floats of a block formatting context, with the lowest bottom on each side kept, so a block beside no float costs nothing. */
final class CssFloats {
    /** A float placed in the context: its margin box in flow coordinates. */
    record Box(boolean left, double x0, double x1, double top, double bottom) {}

    /** The stretch the floats leave free. */
    record Space(double from, double to) {
        double width() {
            return to - from;
        }
    }

    final List<Box> boxes = new ArrayList<>();
    private double leftBottom;
    private double rightBottom;

    void add(Box box) {
        boxes.add(box);
        if (box.left) {
            leftBottom = Math.max(leftBottom, box.bottom);
        } else {
            rightBottom = Math.max(rightBottom, box.bottom);
        }
    }

    void truncate(int count) {
        if (count < boxes.size()) {
            var kept = List.copyOf(boxes.subList(0, count));
            boxes.clear();
            leftBottom = 0;
            rightBottom = 0;
            kept.forEach(this::add);
        }
    }

    /** The lowest bottom of the floats on a side (left, right or both), or 0 without any. */
    double bottom(String side) {
        return switch (side) {
            case "left" -> leftBottom;
            case "right" -> rightBottom;
            default -> Math.max(leftBottom, rightBottom);
        };
    }

    private static boolean beside(Box box, double y, double height) {
        return box.top < y + Math.max(height, CssLayout.EPSILON) - CssLayout.EPSILON && box.bottom > y + CssLayout.EPSILON;
    }

    /** The stretch from {@code left} over {@code width} left free by the floats between {@code y} and {@code y + height}. */
    Space space(double y, double height, double left, double width) {
        var from = left;
        var to = left + width;
        if (bottom("both") <= y + CssLayout.EPSILON) {
            return new Space(from, to);
        }

        for (var box : boxes) {
            if (beside(box, y, height)) {
                if (box.left) {
                    from = Math.max(from, box.x1);
                } else {
                    to = Math.min(to, box.x0);
                }
            }
        }

        return new Space(from, Math.max(from, to));
    }

    /** The nearest bottom of the floats beside that stretch: where to look next for more room. Null without any. */
    Double nextBottom(double y, double height) {
        if (bottom("both") <= y + CssLayout.EPSILON) {
            return null;
        }

        Double next = null;
        for (var box : boxes) {
            if (beside(box, y, height) && (next == null || box.bottom < next)) {
                next = box.bottom;
            }
        }

        return next;
    }
}
