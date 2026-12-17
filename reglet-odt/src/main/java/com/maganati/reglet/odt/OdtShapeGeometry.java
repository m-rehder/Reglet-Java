package com.maganati.reglet.odt;

import com.maganati.reglet.Length;
import com.maganati.reglet.ShapePathCommand;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The outlines of ODF drawing objects as the steps of a freeform shape: {@code svg:d}, {@code draw:points} and the
 * {@code draw:enhanced-geometry} of a custom shape with its equations (ODF 1.3 part 3, 19.145 and 19.171), and the place
 * {@code draw:transform} gives a shape.
 */
final class OdtShapeGeometry {
    /** The share of the radius at which the control points of a quarter ellipse lie. */
    private static final double QUARTER = 0.5522847498;

    /** Hundredths of a millimetre per point. */
    private static final double HUNDREDTHS = 2540.0 / 72.0;

    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace SVG = XNamespace.get(OdtNamespaces.SVG);

    private static final Pattern SVG_TOKEN = pattern("[A-Za-z]|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?");
    private static final Pattern ENHANCED_TOKEN = pattern("[?$]\\w+|[-+]?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?|[a-z]+\\w*|[A-Z]");
    private static final Pattern FORMULA_TOKEN = pattern("[?$]\\w+|(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?|[A-Za-z]\\w*|[^\\s]");
    private static final Pattern TRANSFORM_STEP = pattern("([A-Za-z]+)\\s*\\(([^)]*)\\)");

    private OdtShapeGeometry() {}

    /** A pattern with .NET's meaning of the classes (any Unicode digit, letter or space). */
    private static Pattern pattern(String text) {
        return Pattern.compile(text, Pattern.UNICODE_CHARACTER_CLASS);
    }

    private static List<String> tokens(Pattern pattern, String text) {
        return pattern.matcher(text != null ? text : "").results().map(MatchResult::group).toList();
    }

    private static String attr(XElement element, XNamespace ns, String name) {
        return element.attributeValue(ns.name(name));
    }

    /** The unturned box of a shape, in points, and its clockwise rotation in degrees. */
    record Place(double x, double y, double width, double height, double rotation) {}

    /** The way of a connector and the box around it. */
    record Route(Place place, List<ShapePathStep> steps) {}

    /** The outline of a custom shape and whether it is filled. */
    record Enhanced(List<ShapePathStep> steps, boolean filled) {}

    /** The place a transform gives a shape (null when it cannot be read); {@code exact} is false when a part was left out. */
    record Transformed(Place place, boolean exact) {}

    private record Step(ShapePathCommand command, double x, double y, double x1, double y1, double x2, double y2) {
        boolean inRange() {
            return Math.abs(x) + Math.abs(y) + Math.abs(x1) + Math.abs(y1) + Math.abs(x2) + Math.abs(y2) < 1e12;
        }
    }

    /** Collects steps in the coordinates of a view box. */
    private static final class Outline {
        private final List<Step> steps = new ArrayList<>();
        double x;
        double y;
        private double startX;
        private double startY;

        void move(double toX, double toY) {
            startX = toX;
            startY = toY;
            add(ShapePathCommand.MOVE_TO, toX, toY, 0, 0, 0, 0);
        }

        void line(double toX, double toY) {
            add(ShapePathCommand.LINE_TO, toX, toY, 0, 0, 0, 0);
        }

        void curve(double x1, double y1, double x2, double y2, double toX, double toY) {
            add(ShapePathCommand.CUBIC_TO, toX, toY, x1, y1, x2, y2);
        }

        void quadratic(double cx, double cy, double toX, double toY) {
            curve(x + (2 * (cx - x) / 3), y + (2 * (cy - y) / 3), toX + (2 * (cx - toX) / 3), toY + (2 * (cy - toY) / 3), toX, toY);
        }

        void close() {
            add(ShapePathCommand.CLOSE, startX, startY, 0, 0, 0, 0);
        }

        /** An arc of the ellipse around (cx, cy); the angles count clockwise on the page, in radians. */
        void arc(double cx, double cy, double rx, double ry, double start, double sweep, boolean move) {
            double fromX = cx + (rx * Math.cos(start));
            double fromY = cy + (ry * Math.sin(start));
            if (move) {
                move(fromX, fromY);
            } else {
                line(fromX, fromY);
            }

            double turn = Math.clamp(sweep, -2 * Math.PI, 2 * Math.PI);
            int parts = Math.max(1, (int) Math.ceil((Math.abs(turn) / (Math.PI / 2)) - 1e-9));
            double step = turn / parts;
            double reach = 4.0 / 3.0 * Math.tan(step / 4);
            for (int part = 0; part < parts; part++) {
                double from = start + (part * step);
                double to = from + step;
                curve(cx + (rx * (Math.cos(from) - (reach * Math.sin(from)))), cy + (ry * (Math.sin(from) + (reach * Math.cos(from)))),
                        cx + (rx * (Math.cos(to) + (reach * Math.sin(to)))), cy + (ry * (Math.sin(to) - (reach * Math.cos(to)))),
                        cx + (rx * Math.cos(to)), cy + (ry * Math.sin(to)));
            }
        }

        private void add(ShapePathCommand command, double toX, double toY, double x1, double y1, double x2, double y2) {
            x = toX;
            y = toY;
            steps.add(new Step(command, toX, toY, x1, y1, x2, y2));
        }

        /** Left, top, right and bottom of the box around all points, control points included; null without any. */
        double[] bounds() {
            if (steps.isEmpty()) {
                return null;
            }
            double[] box = {Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
            for (Step step : steps) {
                include(box, step.x(), step.y());
                if (step.command() == ShapePathCommand.CUBIC_TO) {
                    include(box, step.x1(), step.y1());
                    include(box, step.x2(), step.y2());
                }
            }
            return box;
        }

        private static void include(double[] box, double px, double py) {
            box[0] = Math.min(box[0], px);
            box[1] = Math.min(box[1], py);
            box[2] = Math.max(box[2], px);
            box[3] = Math.max(box[3], py);
        }

        /** The steps scaled from the view box to the size of the shape; null without any or with a value out of range. */
        List<ShapePathStep> scale(double[] box, Length width, Length height, boolean mirrorX, boolean mirrorY) {
            if (steps.isEmpty() || steps.get(0).command() != ShapePathCommand.MOVE_TO || !steps.stream().allMatch(Step::inRange)) {
                return null;
            }
            List<ShapePathStep> result = new ArrayList<>(steps.size());
            for (Step step : steps) {
                result.add(switch (step.command()) {
                    case CLOSE -> new ShapePathStep(step.command(), Length.ZERO, Length.ZERO);
                    case CUBIC_TO -> new ShapePathStep(step.command(), at(step.x(), box[0], box[2], width, mirrorX), at(step.y(), box[1], box[3], height, mirrorY),
                            at(step.x1(), box[0], box[2], width, mirrorX), at(step.y1(), box[1], box[3], height, mirrorY),
                            at(step.x2(), box[0], box[2], width, mirrorX), at(step.y2(), box[1], box[3], height, mirrorY));
                    default -> new ShapePathStep(step.command(), at(step.x(), box[0], box[2], width, mirrorX), at(step.y(), box[1], box[3], height, mirrorY));
                });
            }
            return result;
        }

        private static Length at(double value, double origin, double span, Length size, boolean mirror) {
            return Length.fromPoints((mirror ? span - (value - origin) : value - origin) * size.points() / span);
        }
    }

    /** The outline of {@code draw:path}, {@code draw:polygon} or {@code draw:polyline}; null when it cannot be read. */
    static List<ShapePathStep> path(XElement element, Length width, Length height) {
        double[] box = box(attr(element, SVG, "viewBox"));
        if (box == null || box[2] <= 0 || box[3] <= 0) {
            return null;
        }

        Outline outline = new Outline();
        String points = attr(element, DRAW, "points");
        if (points != null) {
            double[] values = numbers(points);
            for (int index = 0; index + 1 < values.length; index += 2) {
                if (index == 0) {
                    outline.move(values[0], values[1]);
                } else {
                    outline.line(values[index], values[index + 1]);
                }
            }
            if (element.name().localName().equals("polygon") && values.length > 1) {
                outline.close();
            }
        } else if (!readSvgPath(attr(element, SVG, "d"), outline)) {
            return null;
        }
        return outline.scale(box, width, height, false, false);
    }

    private static Double end(XElement element, String name) {
        Length length = OdtDocumentReader.parseLength(attr(element, SVG, name));
        return length != null ? length.points() : null;
    }

    /**
     * The way of a connector that is not straight and the box around it, in points: LibreOffice writes it in {@code svg:d} in
     * hundredths of a millimetre. Null without one that leads from the start to the end of the connector.
     */
    static Route connector(XElement element) {
        String data = attr(element, SVG, "d");
        if (!element.name().localName().equals("connector") || data == null) {
            return null;
        }
        Double x1 = end(element, "x1");
        Double y1 = end(element, "y1");
        Double x2 = end(element, "x2");
        Double y2 = end(element, "y2");
        Outline outline = new Outline();
        if (x1 == null || y1 == null || x2 == null || y2 == null || !readSvgPath(data, outline) || outline.steps.isEmpty()) {
            return null;
        }

        double[] bounds = outline.bounds();
        double startX = outline.steps.get(0).x();
        double startY = outline.steps.get(0).y();
        double toX = x1 + ((outline.x - startX) / HUNDREDTHS);
        double toY = y1 + ((outline.y - startY) / HUNDREDTHS);
        double width = bounds[2] - bounds[0];
        double height = bounds[3] - bounds[1];
        if (!(Math.abs(toX - x2) < 1 && Math.abs(toY - y2) < 1)) {
            return null;
        }
        List<ShapePathStep> steps = outline.scale(new double[] {bounds[0], bounds[1], Math.max(width, 1e-6), Math.max(height, 1e-6)},
                Length.fromPoints(width / HUNDREDTHS), Length.fromPoints(height / HUNDREDTHS), false, false);
        return steps == null ? null : new Route(new Place(x1 + ((bounds[0] - startX) / HUNDREDTHS), y1 + ((bounds[1] - startY) / HUNDREDTHS),
                width / HUNDREDTHS, height / HUNDREDTHS, 0), steps);
    }

    private static boolean isAsciiLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    /** Reads SVG path data without elliptical arcs, which no ODF writer uses here; false for anything else. */
    private static boolean readSvgPath(String data, Outline outline) {
        List<String> tokens = tokens(SVG_TOKEN, data);
        int index = 0;
        double lastX = 0;
        double lastY = 0;
        char last = ' ';
        while (index < tokens.size()) {
            char name = tokens.get(index++).charAt(0);
            char command = Character.toUpperCase(name);
            if (command == 'Z') {
                outline.close();
                last = command;
                continue;
            }

            int count = switch (command) {
                case 'M', 'L', 'T' -> 2;
                case 'H', 'V' -> 1;
                case 'S', 'Q' -> 4;
                case 'C' -> 6;
                default -> 0;
            };
            if (count == 0) {
                return false;
            }

            boolean first = true;
            do {
                double[] p = new double[count];
                for (int i = 0; i < count; i++) {
                    Double value = index < tokens.size() ? NetFormat.tryParseDouble(tokens.get(index++)) : null;
                    if (value == null) {
                        return false;
                    }
                    p[i] = name == command ? value : value + (command == 'V' || (command != 'H' && i % 2 == 1) ? outline.y : outline.x);
                }

                // The control point of a smooth curve mirrors the last one of a curve of the same kind before it.
                boolean smooth = (last == 'C' || last == 'S') && command == 'S' || (last == 'Q' || last == 'T') && command == 'T';
                double mirrorX = smooth ? (2 * outline.x) - lastX : outline.x;
                double mirrorY = smooth ? (2 * outline.y) - lastY : outline.y;
                switch (command) {
                    case 'M', 'L' -> {
                        if (command == 'M' && first) {
                            outline.move(p[0], p[1]);
                        } else {
                            outline.line(p[0], p[1]);
                        }
                    }
                    case 'H' -> outline.line(p[0], outline.y);
                    case 'V' -> outline.line(outline.x, p[0]);
                    case 'C' -> {
                        lastX = p[2];
                        lastY = p[3];
                        outline.curve(p[0], p[1], p[2], p[3], p[4], p[5]);
                    }
                    case 'S' -> {
                        lastX = p[0];
                        lastY = p[1];
                        outline.curve(mirrorX, mirrorY, p[0], p[1], p[2], p[3]);
                    }
                    case 'Q' -> {
                        lastX = p[0];
                        lastY = p[1];
                        outline.quadratic(p[0], p[1], p[2], p[3]);
                    }
                    default -> {
                        lastX = mirrorX;
                        lastY = mirrorY;
                        outline.quadratic(mirrorX, mirrorY, p[0], p[1]);
                    }
                }
                last = command;
                first = false;
            } while (index < tokens.size() && !isAsciiLetter(tokens.get(index).charAt(0)));
        }
        return true;
    }

    private static boolean isCommand(String token) {
        return token.length() == 1 && token.charAt(0) >= 'A' && token.charAt(0) <= 'Z';
    }

    /** The outline of a custom shape and whether it is filled; null when its path cannot be read. */
    // shortcut: the stretch points of a shape are not used, so its corners are stretched with it; add them when that shows.
    static Enhanced enhanced(XElement geometry, Length width, Length height) {
        double logicalWidth = width.points() * HUNDREDTHS;
        double logicalHeight = height.points() * HUNDREDTHS;
        double[] box = box(attr(geometry, SVG, "viewBox"));
        if (box == null || box[2] <= 0 || box[3] <= 0) {
            // Shapes from Office Open XML have no view box: their path counts in its own size or in hundredths of a millimetre.
            String size = null;
            for (XAttribute attribute : geometry.attributes()) {
                if (attribute.name().localName().equals("sub-view-size")) {
                    size = attribute.value();
                    break;
                }
            }
            double[] own = numbers(size);
            box = own.length >= 2 && own[0] > 0 && own[1] > 0 ? new double[] {0, 0, own[0], own[1]} : new double[] {0, 0, logicalWidth, logicalHeight};
        }

        Formulas formulas = new Formulas(geometry, box, logicalWidth, logicalHeight);
        List<String> tokens = tokens(ENHANCED_TOKEN, attr(geometry, DRAW, "enhanced-path"));
        Outline outline = new Outline();
        int index = 0;
        boolean filled = false;
        boolean unfilled = false;
        boolean drawn = false;
        while (index < tokens.size()) {
            String command = tokens.get(index++);
            int count = 0;
            switch (command) {
                case "Z" -> {
                    outline.close();
                    continue;
                }
                case "F" -> {
                    unfilled = true;
                    continue;
                }
                case "S" -> {
                    continue;
                }
                case "N" -> {
                    filled |= drawn && !unfilled;
                    drawn = false;
                    unfilled = false;
                    continue;
                }
                case "M", "L", "X", "Y" -> count = 2;
                case "Q" -> count = 4;
                case "C", "T", "U" -> count = 6;
                case "A", "B", "W", "V" -> count = 8;
                default -> {
                    return null;
                }
            }

            drawn = true;
            int pass = 0;
            do {
                double[] p = new double[count];
                for (int i = 0; i < count; i++) {
                    if (index >= tokens.size() || !Double.isFinite(p[i] = formulas.value(tokens.get(index++)))) {
                        return null;
                    }
                }
                if (!draw(outline, command, p, pass)) {
                    return null;
                }
                pass++;
            } while (index < tokens.size() && !isCommand(tokens.get(index)));
        }

        List<ShapePathStep> steps = outline.scale(box, width, height, "true".equals(attr(geometry, DRAW, "mirror-horizontal")),
                "true".equals(attr(geometry, DRAW, "mirror-vertical")));
        return steps == null ? null : new Enhanced(steps, filled || (drawn && !unfilled));
    }

    /** One command of an enhanced path; false when it cannot be drawn. */
    private static boolean draw(Outline outline, String command, double[] p, int pass) {
        switch (command) {
            case "M", "L" -> {
                if (command.equals("M") && pass == 0) {
                    outline.move(p[0], p[1]);
                } else {
                    outline.line(p[0], p[1]);
                }
            }
            case "C" -> outline.curve(p[0], p[1], p[2], p[3], p[4], p[5]);
            case "Q" -> outline.quadratic(p[0], p[1], p[2], p[3]);
            case "X", "Y" -> {
                // A quarter ellipse that leaves along the x axis (X) or the y axis (Y); further ones take turns.
                double x = outline.x;
                double y = outline.y;
                if (command.equals("X") == (pass % 2 == 0)) {
                    outline.curve(x + (QUARTER * (p[0] - x)), y, p[0], p[1] + (QUARTER * (y - p[1])), p[0], p[1]);
                } else {
                    outline.curve(x, y + (QUARTER * (p[1] - y)), p[0] + (QUARTER * (x - p[0])), p[1], p[0], p[1]);
                }
            }
            case "T", "U" -> outline.arc(p[0], p[1], p[2], p[3], p[4] * Math.PI / 180, (p[5] - p[4]) * Math.PI / 180, command.equals("U"));
            default -> {
                // The box of the ellipse and the directions of the start and the end; A and B run against the clock.
                double cx = (p[0] + p[2]) / 2;
                double cy = (p[1] + p[3]) / 2;
                double rx = Math.abs(p[2] - p[0]) / 2;
                double ry = Math.abs(p[3] - p[1]) / 2;
                if (rx == 0 || ry == 0) {
                    return false;
                }
                double start = Math.atan2((p[5] - cy) / ry, (p[4] - cx) / rx);
                double sweep = Math.atan2((p[7] - cy) / ry, (p[6] - cx) / rx) - start;
                boolean clockwise = command.equals("W") || command.equals("V");
                sweep += clockwise && sweep <= 0 ? 2 * Math.PI : !clockwise && sweep >= 0 ? -2 * Math.PI : 0;
                outline.arc(cx, cy, rx, ry, start, sweep, command.equals("B") || command.equals("V"));
            }
        }
        return true;
    }

    private static double number(String[] values, int index, double missing) {
        Double value = index < values.length ? NetFormat.tryParseDouble(values[index]) : (Double) missing;
        return value != null ? value : Double.NaN;
    }

    /**
     * The place of a shape with {@code draw:transform}: its unturned box and the clockwise rotation in degrees about its
     * centre. A slant is left out (not exact).
     *
     * @param length the points of a length, NaN for an invalid one
     */
    static Transformed transform(String transform, double width, double height, ToDoubleFunction<String> length) {
        boolean exact = true;
        double a = 1;
        double b = 0;
        double c = 0;
        double d = 1;
        double e = 0;
        double f = 0;
        String rest = NetText.trim(TRANSFORM_STEP.matcher(transform).replaceAll("").replace(',', ' '), ' ');
        Matcher steps = TRANSFORM_STEP.matcher(transform);
        boolean any = false;
        while (steps.find()) {
            any = true;
            String[] values = Arrays.stream(steps.group(2).split("[ ,\t]")).filter(value -> !value.isEmpty()).toArray(String[]::new);
            double[] next;
            switch (steps.group(1)) {
                case "rotate" -> {
                    // ODF turns against the clock.
                    double angle = -number(values, 0, Double.NaN);
                    next = new double[] {Math.cos(angle), Math.sin(angle), -Math.sin(angle), Math.cos(angle), 0, 0};
                }
                case "translate" -> next = new double[] {1, 0, 0, 1, distance(values, 0, length), distance(values, 1, length)};
                case "scale" -> next = new double[] {number(values, 0, Double.NaN), 0, 0, number(values, 1, number(values, 0, Double.NaN)), 0, 0};
                case "skewX", "skewY" -> {
                    exact &= Math.abs(number(values, 0, Double.NaN)) < 0.01;
                    continue;
                }
                default -> next = new double[] {number(values, 0, Double.NaN), number(values, 1, Double.NaN), number(values, 2, Double.NaN),
                        number(values, 3, Double.NaN), distance(values, 4, length), distance(values, 5, length)};
            }

            // The steps work on the shape one after the other, from left to right.
            double[] m = {(next[0] * a) + (next[2] * b), (next[1] * a) + (next[3] * b),
                    (next[0] * c) + (next[2] * d), (next[1] * c) + (next[3] * d),
                    (next[0] * e) + (next[2] * f) + next[4], (next[1] * e) + (next[3] * f) + next[5]};
            a = m[0];
            b = m[1];
            c = m[2];
            d = m[3];
            e = m[4];
            f = m[5];
        }
        if (!any || !rest.isEmpty()) {
            return new Transformed(null, true);
        }

        double newWidth = width * Math.sqrt((a * a) + (b * b));
        double newHeight = height * Math.sqrt((c * c) + (d * d));
        double centerX = (a * width / 2) + (c * height / 2) + e;
        double centerY = (b * width / 2) + (d * height / 2) + f;
        double rotation = Math.atan2(b, a) * 180 / Math.PI;
        return new Transformed(Double.isFinite(newWidth + newHeight + centerX + centerY + rotation)
                ? new Place(centerX - (newWidth / 2), centerY - (newHeight / 2), newWidth, newHeight, rotation) : null, exact);
    }

    private static double distance(String[] values, int index, ToDoubleFunction<String> length) {
        return index >= values.length ? 0 : length.applyAsDouble(values[index]);
    }

    private static double[] numbers(String text) {
        return Arrays.stream((text != null ? text : "").split("[ ,\t\r\n]")).filter(part -> !part.isEmpty())
                .mapToDouble(part -> NetFormat.tryParseDouble(part) instanceof Double value ? value : Double.NaN).toArray();
    }

    private static double[] box(String viewBox) {
        double[] box = numbers(viewBox);
        return box.length == 4 && Arrays.stream(box).allMatch(Double::isFinite) ? box : null;
    }

    /** The values of the equations, modifiers and names a custom shape path refers to; NaN for anything invalid. */
    private static final class Formulas {
        /** The most parentheses, functions and equations inside one another. */
        private static final int MAX_DEPTH = 256;

        private final double[] box;
        private final double logicalWidth;
        private final double logicalHeight;
        private final double[] modifiers;
        private final Map<String, String> equations = new HashMap<>();
        private final Map<String, Double> values = new HashMap<>();
        private int depth;

        Formulas(XElement geometry, double[] box, double logicalWidth, double logicalHeight) {
            this.box = box;
            this.logicalWidth = logicalWidth;
            this.logicalHeight = logicalHeight;
            modifiers = numbers(attr(geometry, DRAW, "modifiers"));
            for (XElement equation : geometry.elements(DRAW.name("equation"))) {
                String name = attr(equation, DRAW, "name");
                String formula = attr(equation, DRAW, "formula");
                equations.putIfAbsent(name != null ? name : "", formula != null ? formula : "");
            }
        }

        /** A number, {@code $n}, {@code ?name} or a named value. */
        double value(String token) {
            if (token.charAt(0) == '$') {
                Integer index = OdtComments.parseCount(token.substring(1));
                return index != null && index < modifiers.length ? modifiers[index] : Double.NaN;
            }

            if (token.charAt(0) == '?') {
                String name = token.substring(1);
                Double known = values.get(name);
                if (known == null) {
                    values.put(name, Double.NaN); // what an equation that refers to itself finds
                    String formula = equations.get(name);
                    known = formula != null ? new Parser(formula).evaluate() : Double.NaN;
                    values.put(name, known);
                }
                return known;
            }

            return switch (token) {
                case "pi" -> Math.PI;
                case "left" -> box[0];
                case "top" -> box[1];
                case "right" -> box[0] + box[2];
                case "bottom" -> box[1] + box[3];
                case "width" -> box[2];
                case "height" -> box[3];
                case "xstretch", "ystretch" -> 0;
                case "hasstroke", "hasfill" -> 1;
                case "logwidth" -> logicalWidth;
                case "logheight" -> logicalHeight;
                default -> NetFormat.tryParseDouble(token) instanceof Double number ? number : Double.NaN;
            };
        }

        /** Evaluates one {@code draw:formula}: + - * /, parentheses, the functions of ODF and the values above. */
        private final class Parser {
            private final List<String> tokens;
            private int index;

            Parser(String text) {
                tokens = tokens(FORMULA_TOKEN, text);
            }

            double evaluate() {
                double value = sum();
                return index == tokens.size() ? value : Double.NaN;
            }

            private boolean take(String token) {
                if (index >= tokens.size() || !tokens.get(index).equals(token)) {
                    return false;
                }
                index++;
                return true;
            }

            private double sum() {
                double value = product();
                while (true) {
                    if (take("+")) {
                        value += product();
                    } else if (take("-")) {
                        value -= product();
                    } else {
                        return value;
                    }
                }
            }

            private double product() {
                double value = factor();
                while (true) {
                    if (take("*")) {
                        value *= factor();
                    } else if (take("/")) {
                        value /= factor();
                    } else {
                        return value;
                    }
                }
            }

            private double factor() {
                if (depth >= MAX_DEPTH) {
                    return Double.NaN;
                }
                depth++;
                double value = operand();
                depth--;
                return value;
            }

            private double operand() {
                if (take("-")) {
                    return -factor();
                }
                if (take("+")) {
                    return factor();
                }
                if (take("(")) {
                    double inner = sum();
                    return take(")") ? inner : Double.NaN;
                }
                if (index >= tokens.size()) {
                    return Double.NaN;
                }

                String token = tokens.get(index++);
                if (!take("(")) {
                    return value(token);
                }

                List<Double> arguments = new ArrayList<>();
                do {
                    arguments.add(sum());
                } while (take(","));
                return take(")") ? call(token, arguments) : Double.NaN;
            }
        }

        private static double call(String name, List<Double> arguments) {
            double x = arguments.get(0);
            double y = arguments.size() > 1 ? arguments.get(1) : Double.NaN;
            return switch (name + arguments.size()) {
                case "abs1" -> Math.abs(x);
                case "sqrt1" -> Math.sqrt(x);
                case "sin1" -> Math.sin(x);
                case "cos1" -> Math.cos(x);
                case "tan1" -> Math.tan(x);
                case "atan1" -> Math.atan(x);
                case "atan22" -> Math.atan2(x, y);
                case "min2" -> Math.min(x, y);
                case "max2" -> Math.max(x, y);
                case "if3" -> x > 0 ? y : arguments.get(2);
                default -> Double.NaN;
            };
        }
    }
}
