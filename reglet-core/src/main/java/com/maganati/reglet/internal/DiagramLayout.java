package com.maganati.reglet.internal;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.Diagram;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.FlowConnector;
import com.maganati.reglet.FlowNode;
import com.maganati.reglet.FlowNodeKind;
import com.maganati.reglet.FlowRoute;
import com.maganati.reglet.FlowSide;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathCommand;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Turns a {@link Diagram} into positioned {@link DrawingShape}s (ADR-0030). Internal API. */
public final class DiagramLayout {
    private static final double KAPPA = 0.5522847498;
    private static final double STUB = 12;
    private static final double ARROW_LENGTH = 8;
    private static final double ARROW_HALF_WIDTH = 3.5;
    private static final double LABEL_SIZE = 9;
    private static final double CHAR_WIDTH = 0.5;
    private static final double INSET = 7.2;
    private static final Color DEFAULT_FILL = new Color(0xDD, 0xEB, 0xF7);
    private static final Color DEFAULT_OUTLINE = new Color(0x1F, 0x4E, 0x79);
    private static final Color BLACK = new Color(0, 0, 0);

    /** A point of a route. */
    public record Point(double x, double y) {}

    private DiagramLayout() {}

    public static List<PlacedShape> build(Diagram diagram) {
        List<PlacedShape> shapes = new ArrayList<>();
        Map<String, FlowNode> byId = new HashMap<>();
        for (FlowNode node : diagram.nodes()) {
            byId.put(node.id(), node);
        }
        for (FlowNode node : diagram.nodes()) {
            addNode(shapes, node);
        }
        for (FlowConnector connector : diagram.connectors()) {
            addConnector(shapes, connector, byId.get(connector.from()), byId.get(connector.to()));
        }
        return List.copyOf(shapes);
    }

    private static Length l(double points) {
        return Length.fromPoints(points);
    }

    private static Length r(double points) {
        return Length.fromPoints(NetMath.round(points, 3));
    }

    private static void addNode(List<PlacedShape> shapes, FlowNode node) {
        double x = node.x().points();
        double y = node.y().points();
        double w = node.width().points();
        double h = node.height().points();
        Color fill = node.fill() != null ? node.fill() : DEFAULT_FILL;
        Color outline = node.outline() != null ? node.outline() : DEFAULT_OUTLINE;
        if (node.kind() == FlowNodeKind.PROCESS) {
            shapes.add(new PlacedShape(new DrawingShape(ShapeKind.TEXT_BOX, node.width(), node.height(), textBlocks(node.text(), node, w, h), null)
                .withFill(fill).withOutline(outline).withAltText(node.text().isEmpty() ? null : node.text()), node.x(), node.y()));
            return;
        }
        double slant = Math.min(h * 0.3, w / 4);
        List<ShapePathStep> path = switch (node.kind()) {
            case DECISION -> polygon(new double[][] {{w / 2, 0}, {w, h / 2}, {w / 2, h}, {0, h / 2}});
            case INPUT_OUTPUT -> polygon(new double[][] {{slant, 0}, {w, 0}, {w - slant, h}, {0, h}});
            default -> pill(w, h);
        };
        shapes.add(new PlacedShape(new DrawingShape(ShapeKind.FREEFORM, node.width(), node.height(), null, path)
            .withFill(fill).withOutline(outline), node.x(), node.y()));
        // The text sits in a box without fill or outline inside the symbol.
        double ix;
        double iy;
        double iw;
        double ih;
        switch (node.kind()) {
            case DECISION -> {
                ix = x + w * 0.2;
                iy = y + h * 0.2;
                iw = w * 0.6;
                ih = h * 0.6;
            }
            case INPUT_OUTPUT -> {
                ix = x + slant;
                iy = y;
                iw = w - 2 * slant;
                ih = h;
            }
            default -> {
                ix = x + h / 4;
                iy = y;
                iw = w - h / 2;
                ih = h;
            }
        }
        if (!node.text().isEmpty()) {
            shapes.add(new PlacedShape(new DrawingShape(ShapeKind.TEXT_BOX, r(iw), r(ih), textBlocks(node.text(), node, iw, ih), null), r(ix), r(iy)));
        }
    }

    private static List<ShapePathStep> polygon(double[][] points) {
        List<ShapePathStep> steps = new ArrayList<>();
        steps.add(new ShapePathStep(ShapePathCommand.MOVE_TO, r(points[0][0]), r(points[0][1])));
        for (int i = 1; i < points.length; i++) {
            steps.add(new ShapePathStep(ShapePathCommand.LINE_TO, r(points[i][0]), r(points[i][1])));
        }
        steps.add(new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
        return steps;
    }

    private static List<ShapePathStep> pill(double w, double h) {
        double radius = Math.min(h / 2, w / 2);
        double k = KAPPA * radius;
        return List.of(
            new ShapePathStep(ShapePathCommand.MOVE_TO, r(radius), r(0)),
            new ShapePathStep(ShapePathCommand.LINE_TO, r(w - radius), r(0)),
            cubic(w - radius + k, 0, w, radius - k, w, radius),
            cubic(w, radius + k, w - radius + k, h, w - radius, h),
            new ShapePathStep(ShapePathCommand.LINE_TO, r(radius), r(h)),
            cubic(radius - k, h, 0, radius + k, 0, radius),
            cubic(0, radius - k, radius - k, 0, radius, 0),
            new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
    }

    private static ShapePathStep cubic(double x1, double y1, double x2, double y2, double x, double y) {
        return new ShapePathStep(ShapePathCommand.CUBIC_TO, r(x), r(y), r(x1), r(y1), r(x2), r(y2));
    }

    /** A centred paragraph in the box; the space above centres it vertically by an estimate of the wrapped height. */
    private static List<Block> textBlocks(String text, FlowNode node, double width, double height) {
        double size = node.fontSize().points();
        TextRun run = new TextRun(text).withFontSize(node.fontSize()).withColor(node.textColor() != null ? node.textColor() : BLACK);
        int lines = text.isEmpty() ? 1 : (int) Math.ceil(text.length() * size * CHAR_WIDTH / Math.max(size, width - 2 * INSET));
        double above = Math.max(0, (height - lines * size * 1.2) / 2 - INSET / 2);
        ParagraphStyle style = new ParagraphStyle().withAlignment(TextAlignment.CENTER).withSpaceBefore(r(above)).withSpaceAfter(Length.ZERO);
        return List.of(new Paragraph(run).withStyle(style));
    }

    private static Point anchor(FlowNode node, FlowSide side) {
        double x = node.x().points();
        double y = node.y().points();
        double w = node.width().points();
        double h = node.height().points();
        return switch (side) {
            case TOP -> new Point(x + w / 2, y);
            case RIGHT -> new Point(x + w, y + h / 2);
            case BOTTOM -> new Point(x + w / 2, y + h);
            case LEFT -> new Point(x, y + h / 2);
        };
    }

    private static Point direction(FlowSide side) {
        return switch (side) {
            case TOP -> new Point(0, -1);
            case RIGHT -> new Point(1, 0);
            case BOTTOM -> new Point(0, 1);
            case LEFT -> new Point(-1, 0);
        };
    }

    /**
     * The shapes of a diagram scaled by a factor below one: geometry, paths, outline widths, text sizes and paragraph
     * spacing, so that a diagram shrunk to fit keeps its text inside the boxes.
     */
    public static List<PlacedShape> scale(List<PlacedShape> shapes, double scale) {
        if (scale >= 1) {
            return shapes;
        }
        List<PlacedShape> result = new ArrayList<>();
        for (PlacedShape placed : shapes) {
            DrawingShape shape = placed.shape();
            List<Block> content = null;
            if (shape.content() != null) {
                content = new ArrayList<>();
                for (Block block : shape.content()) {
                    content.add(scaleText(block, scale));
                }
            }
            List<ShapePathStep> path = null;
            if (shape.path() != null) {
                path = new ArrayList<>();
                for (ShapePathStep step : shape.path()) {
                    path.add(new ShapePathStep(step.command(), s(step.x(), scale), s(step.y(), scale), s(step.x1(), scale),
                        s(step.y1(), scale), s(step.x2(), scale), s(step.y2(), scale)));
                }
            }
            DrawingShape scaled = new DrawingShape(shape.kind(), s(shape.width(), scale), s(shape.height(), scale), content, path)
                .withFill(shape.fill()).withOutline(shape.outline())
                .withOutlineWidth(Length.fromPoints(Math.max(0.1, shape.outlineWidth().points() * scale)))
                .withDash(shape.dash()).withStartArrow(shape.startArrow()).withEndArrow(shape.endArrow())
                .withStartArrowWidth(shape.startArrowWidth()).withStartArrowLength(shape.startArrowLength())
                .withEndArrowWidth(shape.endArrowWidth()).withEndArrowLength(shape.endArrowLength())
                .withLabelHorizontalAlignment(shape.labelHorizontalAlignment()).withLabelVerticalAlignment(shape.labelVerticalAlignment())
                .withLabelOffsetX(s(shape.labelOffsetX(), scale)).withLabelOffsetY(s(shape.labelOffsetY(), scale))
                .withRotation(shape.rotation()).withAltText(shape.altText());
            result.add(new PlacedShape(scaled, s(placed.x(), scale), s(placed.y(), scale)));
        }
        return result;
    }

    private static Length s(Length length, double scale) {
        return Length.fromPoints(length.points() * scale);
    }

    private static Block scaleText(Block block, double scale) {
        if (!(block instanceof Paragraph paragraph)) {
            return block;
        }
        List<Inline> inlines = new ArrayList<>();
        for (Inline inline : paragraph.inlines()) {
            if (inline instanceof TextRun run) {
                inlines.add(new TextRun(run.text()).withFontSize(run.fontSize() != null ? s(run.fontSize(), scale) : null)
                    .withColor(run.color()).withBold(run.bold()).withItalic(run.italic()));
            } else {
                inlines.add(inline);
            }
        }
        ParagraphStyle style = paragraph.style();
        return new Paragraph(inlines).withStyle(style
            .withSpaceBefore(style.spaceBefore() != null ? s(style.spaceBefore(), scale) : null)
            .withSpaceAfter(style.spaceAfter() != null ? s(style.spaceAfter(), scale) : null));
    }

    /** The points of the path between the two anchors. */
    public static List<Point> route(FlowConnector connector, FlowNode from, FlowNode to) {
        Point a = anchor(from, connector.fromSide());
        Point b = anchor(to, connector.toSide());
        if (connector.route() == FlowRoute.STRAIGHT) {
            return List.of(a, b);
        }
        Point da = direction(connector.fromSide());
        Point db = direction(connector.toSide());
        double stub = STUB;
        boolean facing = da.x() == -db.x() && da.y() == -db.y();
        if (facing) {
            double distance = (b.x() - a.x()) * da.x() + (b.y() - a.y()) * da.y();
            if (distance > 0) {
                stub = Math.min(STUB, distance / 2);
            }
        }
        Point p1 = new Point(a.x() + da.x() * stub, a.y() + da.y() * stub);
        Point p3 = new Point(b.x() + db.x() * stub, b.y() + db.y() * stub);
        List<Point> points = new ArrayList<>(List.of(a, p1));
        if (da.x() != 0 && db.x() != 0) {
            double mid = da.x() == db.x() ? (da.x() > 0 ? Math.max(p1.x(), p3.x()) : Math.min(p1.x(), p3.x())) : (p1.x() + p3.x()) / 2;
            points.add(new Point(mid, p1.y()));
            points.add(new Point(mid, p3.y()));
        } else if (da.y() != 0 && db.y() != 0) {
            double mid = da.y() == db.y() ? (da.y() > 0 ? Math.max(p1.y(), p3.y()) : Math.min(p1.y(), p3.y())) : (p1.y() + p3.y()) / 2;
            points.add(new Point(p1.x(), mid));
            points.add(new Point(p3.x(), mid));
        } else if (da.x() != 0) {
            points.add(new Point(p3.x(), p1.y()));
        } else {
            points.add(new Point(p1.x(), p3.y()));
        }
        points.add(p3);
        points.add(b);
        // Drop repeated points and points in the middle of a straight run.
        List<Point> result = new ArrayList<>();
        for (Point point : points) {
            if (!result.isEmpty()) {
                Point last = result.get(result.size() - 1);
                if (Math.abs(last.x() - point.x()) < 0.001 && Math.abs(last.y() - point.y()) < 0.001) {
                    continue;
                }
            }
            while (result.size() >= 2 && collinear(result.get(result.size() - 2), result.get(result.size() - 1), point)) {
                result.remove(result.size() - 1);
            }
            result.add(point);
        }
        return result;
    }

    private static boolean collinear(Point a, Point b, Point c) {
        return (Math.abs(a.x() - b.x()) < 0.001 && Math.abs(b.x() - c.x()) < 0.001)
            || (Math.abs(a.y() - b.y()) < 0.001 && Math.abs(b.y() - c.y()) < 0.001);
    }

    private static void addConnector(List<PlacedShape> shapes, FlowConnector connector, FlowNode from, FlowNode to) {
        List<Point> route = route(connector, from, to);
        Color color = connector.color() != null ? connector.color() : BLACK;
        List<Point> line = new ArrayList<>(route);
        if (line.size() < 2) {
            return;
        }
        List<List<Point>> triangles = new ArrayList<>();
        if (connector.arrowEnd()) {
            triangles.add(arrow(line, true));
        }
        if (connector.arrowStart()) {
            triangles.add(arrow(line, false));
        }
        // The line stops at the base of an arrowhead.
        if (connector.arrowEnd()) {
            line.set(line.size() - 1, shorten(line.get(line.size() - 1), line.get(line.size() - 2)));
        }
        if (connector.arrowStart()) {
            line.set(0, shorten(line.get(0), line.get(1)));
        }
        shapes.add(freeform(line, false, null, color, connector.dash()));
        for (List<Point> triangle : triangles) {
            shapes.add(freeform(triangle, true, color, null, ShapeDash.SOLID));
        }
        if (connector.label() != null && !connector.label().isEmpty()) {
            shapes.add(label(connector, route));
        }
    }

    private static Point shorten(Point end, Point previous) {
        double dx = previous.x() - end.x();
        double dy = previous.y() - end.y();
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length < 0.001) {
            return end;
        }
        double cut = Math.min(ARROW_LENGTH, length * 0.8);
        return new Point(end.x() + dx / length * cut, end.y() + dy / length * cut);
    }

    private static List<Point> arrow(List<Point> line, boolean atEnd) {
        Point tip = atEnd ? line.get(line.size() - 1) : line.get(0);
        Point from = atEnd ? line.get(line.size() - 2) : line.get(1);
        double dx = tip.x() - from.x();
        double dy = tip.y() - from.y();
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length < 0.001) {
            return List.of(tip, tip, tip);
        }
        double ux = dx / length;
        double uy = dy / length;
        double length2 = Math.min(ARROW_LENGTH, length);
        double baseX = tip.x() - ux * length2;
        double baseY = tip.y() - uy * length2;
        return List.of(tip, new Point(baseX - uy * ARROW_HALF_WIDTH, baseY + ux * ARROW_HALF_WIDTH),
            new Point(baseX + uy * ARROW_HALF_WIDTH, baseY - ux * ARROW_HALF_WIDTH));
    }

    private static PlacedShape freeform(List<Point> points, boolean closed, Color fill, Color outline, ShapeDash dash) {
        final double pad = 0.5;
        double minX = points.stream().mapToDouble(Point::x).min().orElseThrow() - pad;
        double minY = points.stream().mapToDouble(Point::y).min().orElseThrow() - pad;
        double width = points.stream().mapToDouble(Point::x).max().orElseThrow() + pad - minX;
        double height = points.stream().mapToDouble(Point::y).max().orElseThrow() + pad - minY;
        List<ShapePathStep> steps = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            steps.add(new ShapePathStep(i == 0 ? ShapePathCommand.MOVE_TO : ShapePathCommand.LINE_TO,
                r(points.get(i).x() - minX), r(points.get(i).y() - minY)));
        }
        if (closed) {
            steps.add(new ShapePathStep(ShapePathCommand.CLOSE, Length.ZERO, Length.ZERO));
        }
        return new PlacedShape(new DrawingShape(ShapeKind.FREEFORM, r(width), r(height), null, steps)
            .withFill(fill).withOutline(outline).withDash(dash), r(minX), r(minY));
    }

    private static PlacedShape label(FlowConnector connector, List<Point> route) {
        String text = connector.label();
        double width = text.length() * LABEL_SIZE * CHAR_WIDTH + 2 * INSET;
        double height = LABEL_SIZE * 1.2 + INSET;
        double ax = route.get(0).x();
        double ay = route.get(0).y();
        Point d = direction(connector.fromSide());
        double left = d.x() < 0 ? ax - 2 - width : ax + 2;
        double top = d.y() > 0 ? ay + 2 : ay - height - (d.y() < 0 ? 2 : 0);
        TextRun run = new TextRun(text).withFontSize(l(LABEL_SIZE)).withColor(connector.color() != null ? connector.color() : BLACK);
        ParagraphStyle style = new ParagraphStyle().withAlignment(d.x() < 0 ? TextAlignment.RIGHT : TextAlignment.LEFT)
            .withSpaceBefore(Length.ZERO).withSpaceAfter(Length.ZERO);
        return new PlacedShape(new DrawingShape(ShapeKind.TEXT_BOX, r(width), r(height), List.of(new Paragraph(run).withStyle(style)), null),
            r(Math.max(0, left)), r(Math.max(0, top)));
    }
}
