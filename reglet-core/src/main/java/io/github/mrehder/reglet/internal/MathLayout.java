package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.MathDelimiter;
import io.github.mrehder.reglet.MathFraction;
import io.github.mrehder.reglet.MathNary;
import io.github.mrehder.reglet.MathNode;
import io.github.mrehder.reglet.MathRadical;
import io.github.mrehder.reglet.MathRow;
import io.github.mrehder.reglet.MathScript;
import io.github.mrehder.reglet.MathText;
import io.github.mrehder.reglet.MathTextStyle;
import java.util.ArrayList;
import java.util.List;

/**
 * A simple TeX-like layout of a formula (ADR-0031). The width of text comes from the caller, so the PDF
 * can use the metrics of the document font and the ODT writer an estimate for the frame size. Positions
 * are measured from the left edge, upward from the baseline of the formula. Internal API.
 */
public final class MathLayout {
    private static final String BINARY_OPERATORS = "+-−=±×÷<>≤≥≠≈·∓∗";

    /** Measures text: (text, italic, size) → width. */
    @FunctionalInterface
    public interface Measure {
        double width(String text, boolean italic, double size);
    }

    /** A point of a path. */
    public record Point(double x, double y) {}

    /** A thing a laid-out formula consists of. */
    public sealed interface Item permits Glyphs, Rule, Path {}

    /** A run of text with its baseline start point and size. */
    public record Glyphs(String text, boolean italic, double x, double y, double size) implements Item {}

    /** A filled bar (fraction bar, root bar): left edge, bottom edge, width and thickness. */
    public record Rule(double x, double y, double width, double thickness) implements Item {}

    /** An open stroked path (the hook of a root sign). */
    public record Path(List<Point> points, double thickness) implements Item {}

    /** A laid-out part: its size and what to draw, relative to its own left edge and baseline. */
    public static final class Box {
        public double width;
        public double ascent;
        public double descent;
        public final List<Item> items = new ArrayList<>();

        public double height() {
            return ascent + descent;
        }

        void add(Box child, double x, double y) {
            for (Item item : child.items) {
                items.add(switch (item) {
                    case Glyphs g -> new Glyphs(g.text(), g.italic(), g.x() + x, g.y() + y, g.size());
                    case Rule r -> new Rule(r.x() + x, r.y() + y, r.width(), r.thickness());
                    case Path p -> new Path(p.points().stream().map(point -> new Point(point.x() + x, point.y() + y)).toList(), p.thickness());
                });
            }
            ascent = Math.max(ascent, child.ascent + y);
            descent = Math.max(descent, child.descent - y);
            width = Math.max(width, x + child.width);
        }
    }

    private final Measure measure;

    public MathLayout(Measure measure) {
        this.measure = measure;
    }

    /** The estimate of the text width used where no font is at hand (ODT frame size). */
    public static double estimateWidth(String text, boolean italic, double size) {
        double sum = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            sum += Character.isDigit(c) || c == ' ' ? 0.5 : Character.isLetter(c) ? 0.55 : BINARY_OPERATORS.indexOf(c) >= 0 ? 0.6 : 0.4;
        }
        return sum * size;
    }

    private static Box box(double width, double ascent, double descent) {
        Box box = new Box();
        box.width = width;
        box.ascent = ascent;
        box.descent = descent;
        return box;
    }

    public Box layout(MathNode node, double size) {
        return switch (node) {
            case MathText text when text.text().equals("−") || text.text().equals("-") -> {
                // The minus sign is drawn as a bar: the standard fonts have no U+2212.
                Box box = box(0.55 * size, 0.75 * size, 0.25 * size);
                box.items.add(new Rule(0.05 * size, 0.25 * size - 0.03 * size, 0.45 * size, 0.06 * size));
                yield box;
            }
            case MathText text -> {
                boolean italic = text.style() == MathTextStyle.ITALIC;
                Box box = box(measure.width(text.text(), italic, size), 0.75 * size, 0.25 * size);
                box.items.add(new Glyphs(text.text(), italic, 0, 0, size));
                yield box;
            }
            case MathRow row -> sequence(row.items(), size);
            case MathFraction fraction -> {
                Box num = layout(fraction.numerator(), size);
                Box den = layout(fraction.denominator(), size);
                final double axis = 0.25;
                double thickness = 0.05 * size;
                double gap = 0.15 * size;
                double width = Math.max(num.width, den.width) + 0.2 * size;
                Box box = new Box();
                box.width = width;
                box.items.add(new Rule(0, axis * size - thickness / 2, width, thickness));
                box.add(num, (width - num.width) / 2, axis * size + thickness / 2 + gap + num.descent);
                box.add(den, (width - den.width) / 2, axis * size - thickness / 2 - gap - den.ascent);
                box.ascent = Math.max(box.ascent, axis * size + thickness);
                yield box;
            }
            case MathScript script -> {
                Box box = layout(script.base(), size);
                yield scripts(box, script.subscript(), script.superscript(), size, box.width);
            }
            case MathRadical radical -> radical(radical, size);
            case MathNary nary -> nary(nary, size);
            case MathDelimiter delimiter -> delimited(delimiter, size);
        };
    }

    private Box sequence(List<MathNode> items, double size) {
        Box box = new Box();
        double x = 0;
        for (MathNode item : items) {
            Box child = layout(item, size);
            boolean isOperator = item instanceof MathText text && text.text().length() == 1 && BINARY_OPERATORS.indexOf(text.text().charAt(0)) >= 0;
            if (isOperator) {
                x += 0.2 * size;
            }
            box.add(child, x, 0);
            x += child.width + (isOperator ? 0.2 * size : 0);
        }
        box.width = x;
        return box;
    }

    private Box scripts(Box box, MathNode subscript, MathNode superscript, double size, double x) {
        double small = size * 0.7;
        Box sup = superscript == null ? null : layout(superscript, small);
        Box sub = subscript == null ? null : layout(subscript, small);
        double supShift = Math.max(0.4 * size, box.ascent - 0.45 * small);
        double subShift = Math.max(0.22 * size, box.descent + 0.1 * size);
        if (sup != null && sub != null) {
            double gap = (supShift - sup.descent) - (-subShift + sub.ascent);
            if (gap < 0.15 * size) {
                subShift += 0.15 * size - gap;
            }
        }
        double width = x;
        if (sup != null) {
            box.add(sup, x, supShift);
            width = Math.max(width, x + sup.width);
        }
        if (sub != null) {
            box.add(sub, x, -subShift);
            width = Math.max(width, x + sub.width);
        }
        box.width = width + 0.05 * size;
        return box;
    }

    private Box radical(MathRadical radical, double size) {
        Box body = layout(radical.radicand(), size);
        Box degree = radical.degree() == null ? null : layout(radical.degree(), size * 0.5);
        double top = body.ascent + 0.15 * size;
        double bottom = -body.descent;
        double lead = degree == null ? 0 : Math.max(0, degree.width - 0.3 * size);
        double thickness = 0.05 * size;
        Box box = new Box();
        List<Point> hook = List.of(
            new Point(lead, bottom + 0.45 * (top - bottom)),
            new Point(lead + 0.15 * size, bottom + 0.4 * (top - bottom)),
            new Point(lead + 0.3 * size, bottom),
            new Point(lead + 0.55 * size, top));
        box.items.add(new Path(hook, thickness));
        box.items.add(new Rule(lead + 0.55 * size, top - thickness, body.width + 0.15 * size, thickness));
        box.add(body, lead + 0.6 * size, 0);
        if (degree != null) {
            box.add(degree, 0, bottom + 0.6 * (top - bottom));
        }
        box.ascent = Math.max(box.ascent, top);
        box.width = lead + 0.6 * size + body.width + 0.15 * size;
        return box;
    }

    private Box nary(MathNary nary, double size) {
        Box opBox = operatorShape(nary.operator(), size);
        Box head;
        if (nary.limitsAbove()) {
            double small = size * 0.7;
            Box upper = nary.upper() == null ? null : layout(nary.upper(), small);
            Box lower = nary.lower() == null ? null : layout(nary.lower(), small);
            double width = Math.max(opBox.width, Math.max(upper != null ? upper.width : 0, lower != null ? lower.width : 0));
            head = new Box();
            head.width = width;
            head.add(opBox, (width - opBox.width) / 2, 0);
            if (upper != null) {
                head.add(upper, (width - upper.width) / 2, opBox.ascent + 0.1 * size + upper.descent);
            }
            if (lower != null) {
                head.add(lower, (width - lower.width) / 2, -opBox.descent - 0.1 * size - lower.ascent);
            }
        } else {
            head = scripts(opBox, nary.lower(), nary.upper(), size, opBox.width);
            head.width += 0.1 * size;
        }
        Box body = layout(nary.body(), size);
        Box box = new Box();
        box.add(head, 0, 0);
        box.add(body, head.width + 0.15 * size, 0);
        return box;
    }

    /** The big operator as vector strokes (no math font is needed), centred on the formula axis. */
    private static Box operatorShape(char op, double size) {
        boolean integral = op == '∫' || op == '∬' || op == '∭' || op == '∮';
        int count = op == '∬' ? 2 : op == '∭' ? 3 : 1;
        double w = integral ? 0.55 * size : 0.9 * size;
        double h = integral ? 1.9 * size : 1.25 * size;
        double thickness = (integral ? 0.075 : 0.07) * size;
        double bottom = 0.25 * size - h / 2;
        Box box = box(w + (count - 1) * 0.35 * w, bottom + h, -bottom);
        switch (op) {
            case '∑' -> line(box, w, h, bottom, thickness, 0, 1, 0.9, 1, 1, 0, 1, 0.55, 0.5, 0, 0, 1, 0, 1, 0.1);
            case '∏' -> {
                line(box, w, h, bottom, thickness, 0, 0, 1, 1, 1);
                line(box, w, h, bottom, thickness, 0, 0.15, 1, 0.15, 0);
                line(box, w, h, bottom, thickness, 0, 0.85, 1, 0.85, 0);
            }
            case '⋃' -> line(box, w, h, bottom, thickness, 0, 0, 1, 0, 0.4, 0.1, 0.15, 0.3, 0.02, 0.5, 0, 0.7, 0.02, 0.9, 0.15, 1, 0.4, 1, 1);
            case '⋂' -> line(box, w, h, bottom, thickness, 0, 0, 0, 0, 0.6, 0.1, 0.85, 0.3, 0.98, 0.5, 1, 0.7, 0.98, 0.9, 0.85, 1, 0.6, 1, 0);
            default -> {
                for (int i = 0; i < count; i++) {
                    line(box, w, h, bottom, thickness, i * 0.35 * w,
                        0.88, 0.88, 0.78, 0.98, 0.65, 0.97, 0.57, 0.85, 0.5, 0.55, 0.43, 0.15, 0.35, 0.03, 0.22, 0.02, 0.12, 0.12);
                }
                if (op == '∮') {
                    double[] ring = new double[26];
                    for (int k = 0; k < 13; k++) {
                        ring[2 * k] = 0.5 + 0.45 * Math.cos(k * Math.PI / 6);
                        ring[2 * k + 1] = 0.45 + 0.1 * Math.sin(k * Math.PI / 6) * 1.8;
                    }
                    line(box, w, h, bottom, thickness, 0, ring);
                }
            }
        }
        return box;
    }

    /** A stroked path through unit points (x0, y0, x1, y1, …) scaled to the operator box. */
    private static void line(Box box, double w, double h, double bottom, double thickness, double dx, double... xy) {
        List<Point> points = new ArrayList<>();
        for (int i = 0; i < xy.length; i += 2) {
            points.add(new Point(dx + xy[i] * w, bottom + xy[i + 1] * h));
        }
        box.items.add(new Path(List.copyOf(points), thickness));
    }

    private static double bracketWidth(char bracket) {
        return switch (bracket) {
            case '|' -> 0.2;
            case '‖' -> 0.3;
            case '⌊', '⌋', '⌈', '⌉', '⟨', '⟩' -> 0.4;
            default -> 0.35;
        };
    }

    private Box delimited(MathDelimiter delimiter, double size) {
        Box content = new Box();
        double x = 0;
        for (int i = 0; i < delimiter.items().size(); i++) {
            if (i > 0) {
                Box comma = layout(new MathText(",", MathTextStyle.NORMAL), size);
                content.add(comma, x, 0);
                x += comma.width + 0.15 * size;
            }
            Box child = layout(delimiter.items().get(i), size);
            content.add(child, x, 0);
            x += child.width;
        }
        content.width = x;
        double glyph = Math.max(size, content.height());
        double center = (content.ascent - content.descent) / 2;
        Box box = new Box();
        double left = 0;
        if (delimiter.open() != null) {
            char open = delimiter.open();
            box.items.add(new Glyphs(String.valueOf(open), false, 0, center - 0.25 * glyph, glyph));
            left = bracketWidth(open) * glyph;
            box.width = left;
        }
        box.add(content, left, 0);
        box.width = left + content.width;
        if (delimiter.close() != null) {
            char close = delimiter.close();
            box.items.add(new Glyphs(String.valueOf(close), false, box.width, center - 0.25 * glyph, glyph));
            box.width += bracketWidth(close) * glyph;
        }
        box.ascent = Math.max(box.ascent, center + 0.5 * glyph);
        box.descent = Math.max(box.descent, 0.5 * glyph - center);
        return box;
    }
}
