package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeArrow;
import com.maganati.reglet.ShapeArrowSize;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.VerticalFloatAlignment;
import com.maganati.reglet.internal.BlockScan;
import com.maganati.reglet.internal.FloatPlacement;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.TextBoxContent;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shapes and text boxes in ODT (ADR-0022): the graphic styles (one per distinct look, named from the look itself so
 * content.xml and styles.xml agree), the dash definitions and the geometry attributes of the draw elements.
 */
final class OdtShapes {
    private static final String DASH_NAME = "PDDash";
    private static final String DOT_NAME = "PDDot";

    private OdtShapes() {}

    /** A shape with whether its text is centred vertically (a diagram node). */
    record Entry(DrawingShape shape, boolean centered) {}

    /** All shapes of the document (body and bands, also in lists, tables and other text boxes). */
    static List<Entry> enumerate(PortableDocument document) {
        List<Entry> result = new ArrayList<>();
        for (Section section : document.sections()) {
            collect(section.blocks(), result);
            for (HeaderFooter band : OdtBands.of(section)) {
                collect(band.blocks(), result);
            }
        }
        return result;
    }

    private static void collect(List<Block> blocks, List<Entry> result) {
        for (Block block : blocks) {
            if (block instanceof DrawingShape shape) {
                result.add(new Entry(shape, false));
            } else if (block instanceof ShapeGroup diagram) {
                for (PlacedShape placed : OdtDiagrams.shapes(diagram)) {
                    // The text of a diagram node is centred vertically (LibreOffice ignores the space above it); the
                    // text of a positioned area starts at the top of its box.
                    result.add(new Entry(placed.shape(), diagram.isFigure() && placed.shape().kind() == ShapeKind.TEXT_BOX));
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collect(item.blocks(), result);
                }
            } else if (block instanceof TableBlock table) {
                for (TableRow row : table.rows()) {
                    for (TableCell cell : row.cells()) {
                        collect(cell.blocks(), result);
                    }
                }
            }
        }
    }

    /**
     * A text box holding a table or a list is a Writer text frame (its style has the parent "Frame"): LibreOffice reads any
     * other frame as a drawing shape with text, which drops a table and shows a list without its labels. Its outline is
     * then the frame's fo:border.
     */
    static boolean isTextFrame(DrawingShape shape) {
        return shape.kind() == ShapeKind.TEXT_BOX && shape.content() != null
                && shape.content().stream().anyMatch(block -> block instanceof TableBlock || block instanceof ListBlock);
    }

    /** The parent of the text frames' styles (styles.xml), when there is such a frame. */
    static void writeFrameStyle(XmlWriter writer, PortableDocument document) {
        if (enumerate(document).stream().anyMatch(entry -> isTextFrame(entry.shape()))) {
            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, "Frame");
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "graphic");
            writer.writeEndElement();
        }
    }

    /** The graphic style name of a shape; it encodes everything the style contains. */
    static String styleName(DrawingShape shape, boolean centered) {
        String fill = shape.fill() != null ? hex(shape.fill()) : "N";
        String outline = shape.outline() != null
                ? hex(shape.outline()) + (int) NetMath.round(shape.outlineWidth().points() * 10) : "N";
        String dash = switch (shape.dash()) {
            case DASH -> "D";
            case DOT -> "T";
            default -> "S";
        };
        String kind = shape.kind() == ShapeKind.TEXT_BOX ? "B" : "G";
        // Arrowheads only add to the name, so a shape without them keeps the name it always had.
        String arrows = hasArrows(shape) ? "_A" + shape.startArrow().ordinal() + shape.endArrow().ordinal() : "";
        // Sizes only add to the name too; ODT writes the width of a marker, the length follows it.
        if (hasArrows(shape) && (shape.startArrowWidth() != ShapeArrowSize.MEDIUM || shape.endArrowWidth() != ShapeArrowSize.MEDIUM)) {
            arrows += "_W" + shape.startArrowWidth().ordinal() + shape.endArrowWidth().ordinal();
        }
        String label = TextBoxContent.hasLabelPlacement(shape)
                ? "_L" + shape.labelHorizontalAlignment().ordinal() + shape.labelVerticalAlignment().ordinal()
                    + "_" + (long) NetMath.round(shape.labelOffsetX().points() * 100) + "_" + (long) NetMath.round(shape.labelOffsetY().points() * 100)
                : "";
        // Insets only add to the name, in hundredths of a point (top, right, bottom, left).
        PageMargins i = shape.kind() == ShapeKind.TEXT_BOX ? shape.textInsets() : null;
        String insets = i != null
                ? "_I" + (long) NetMath.round(i.top().points() * 100) + "_" + (long) NetMath.round(i.right().points() * 100)
                    + "_" + (long) NetMath.round(i.bottom().points() * 100) + "_" + (long) NetMath.round(i.left().points() * 100)
                : "";
        return "PDShape_" + kind + "_" + fill + "_" + outline + "_" + dash + "_" + wrapName(shape.wrap(), FloatPlacement.of(shape)) + arrows + label + insets
                + (shape.kind() == ShapeKind.TEXT_BOX && shape.growsWithText() ? "_G" : "") + (isTextFrame(shape) ? "_F" : "") + (centered ? "_M" : "");
    }

    /** The graphic style name of a floating group; it holds only the wrapping and the position. */
    static String groupStyleName(ShapeGroup group) {
        return "PDGroup_" + wrapName(group.wrap(), group.placement());
    }

    /** The wrapping and, when it is not the default, what the position counts from and the alignment. */
    private static String wrapName(ImageWrap wrap, FloatPlacement at) {
        String place = "" + at.horizontalRelativeTo().ordinal() + at.verticalRelativeTo().ordinal()
                + (at.horizontalAlignment() != null ? at.horizontalAlignment().ordinal() : 9) + (at.verticalAlignment() != null ? at.verticalAlignment().ordinal() : 9);
        return wrap == ImageWrap.NONE || place.equals("0099") ? Integer.toString(wrap.ordinal()) : wrap.ordinal() + "_" + place;
    }

    private static String hex(Color color) {
        return color.toString().substring(1);
    }

    /** Writes one graphic style per distinct look into the automatic styles. */
    static void writeStyles(XmlWriter writer, PortableDocument document) {
        Set<String> written = new HashSet<>();
        for (Entry entry : enumerate(document)) {
            DrawingShape shape = entry.shape();
            String name = styleName(shape, entry.centered());
            if (!written.add(name)) {
                continue;
            }

            writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
            writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
            writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "graphic");
            if (isTextFrame(shape)) {
                writer.writeAttributeString("style", "parent-style-name", OdtNamespaces.STYLE, "Frame");
            }
            writer.writeStartElement("style", "graphic-properties", OdtNamespaces.STYLE);
            writer.writeAttributeString("draw", "fill", OdtNamespaces.DRAW, shape.fill() == null ? "none" : "solid");
            if (shape.fill() != null) {
                writer.writeAttributeString("draw", "fill-color", OdtNamespaces.DRAW, shape.fill().toString());
            }

            if (shape.outline() != null) {
                writer.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, shape.dash() == ShapeDash.SOLID ? "solid" : "dash");
                if (shape.dash() != ShapeDash.SOLID) {
                    writer.writeAttributeString("draw", "stroke-dash", OdtNamespaces.DRAW, shape.dash() == ShapeDash.DASH ? DASH_NAME : DOT_NAME);
                }
                writer.writeAttributeString("svg", "stroke-color", OdtNamespaces.SVG, shape.outline().toString());
                writer.writeAttributeString("svg", "stroke-width", OdtNamespaces.SVG, cm(shape.outlineWidth().points()));
                if (hasArrows(shape)) {
                    writeArrow(writer, "start", shape.startArrow(), shape.startArrowWidth(), shape.outlineWidth().points());
                    writeArrow(writer, "end", shape.endArrow(), shape.endArrowWidth(), shape.outlineWidth().points());
                }
            } else {
                writer.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "none");
            }

            writer.writeAttributeString("draw", "shadow", OdtNamespaces.DRAW, "hidden");
            if (TextBoxContent.hasLabelPlacement(shape)) {
                // The text area is the box less the padding, so an offset is padding on the aligned side (half on each side when centred).
                writer.writeAttributeString("draw", "textarea-horizontal-align", OdtNamespaces.DRAW, shape.labelHorizontalAlignment().name().toLowerCase(Locale.ROOT));
                writer.writeAttributeString("draw", "textarea-vertical-align", OdtNamespaces.DRAW,
                        shape.labelVerticalAlignment() == VerticalFloatAlignment.CENTER ? "middle" : shape.labelVerticalAlignment().name().toLowerCase(Locale.ROOT));
                double dx = shape.labelOffsetX().points();
                double dy = shape.labelOffsetY().points();
                double[] across = switch (shape.labelHorizontalAlignment()) { case LEFT -> new double[] {dx, 0}; case RIGHT -> new double[] {0, -dx}; default -> new double[] {dx, -dx}; };
                double[] down = switch (shape.labelVerticalAlignment()) { case TOP -> new double[] {dy, 0}; case BOTTOM -> new double[] {0, -dy}; default -> new double[] {dy, -dy}; };
                writer.writeAttributeString("fo", "padding-left", OdtNamespaces.FO, cm(across[0]));
                writer.writeAttributeString("fo", "padding-right", OdtNamespaces.FO, cm(across[1]));
                writer.writeAttributeString("fo", "padding-top", OdtNamespaces.FO, cm(down[0]));
                writer.writeAttributeString("fo", "padding-bottom", OdtNamespaces.FO, cm(down[1]));
            }
            if (shape.kind() == ShapeKind.TEXT_BOX) {
                writer.writeAttributeString("draw", "auto-grow-height", OdtNamespaces.DRAW, shape.growsWithText() ? "true" : "false");
                PageMargins insets = shape.textInsets();
                if (insets != null) {
                    writer.writeAttributeString("fo", "padding-left", OdtNamespaces.FO, cm(insets.left().points()));
                    writer.writeAttributeString("fo", "padding-right", OdtNamespaces.FO, cm(insets.right().points()));
                    writer.writeAttributeString("fo", "padding-top", OdtNamespaces.FO, cm(insets.top().points()));
                    writer.writeAttributeString("fo", "padding-bottom", OdtNamespaces.FO, cm(insets.bottom().points()));
                } else {
                    // Each side on its own: LibreOffice ignores the fo:padding shorthand on a frame it reads as a drawing
                    // shape, and its text then touched the outline.
                    for (String side : List.of("left", "right", "top", "bottom")) {
                        writer.writeAttributeString("fo", "padding-" + side, OdtNamespaces.FO, "0.14cm");
                    }
                }
                writer.writeAttributeString("fo", "border", OdtNamespaces.FO, isTextFrame(shape) && shape.outline() != null
                        ? cm(shape.outlineWidth().points()) + " " + (shape.dash() == ShapeDash.DASH ? "dashed" : shape.dash() == ShapeDash.DOT ? "dotted" : "solid") + " " + shape.outline()
                        : "none");
                if (entry.centered()) {
                    writer.writeAttributeString("draw", "textarea-vertical-align", OdtNamespaces.DRAW, "middle");
                }
            }

            writeWrap(writer, shape.wrap(), FloatPlacement.of(shape));
            writer.writeEndElement();
            writer.writeEndElement();
        }

        for (Section section : document.sections()) {
            List<Block> blocks = new ArrayList<>();
            for (HeaderFooter band : OdtBands.of(section)) {
                blocks.addAll(band.blocks());
            }
            blocks.addAll(section.blocks());
            for (PositionedArea group : BlockScan.enumerate(PositionedArea.class, blocks)) {
                if (group.wrap() != ImageWrap.NONE && written.add(groupStyleName(group))) {
                    writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
                    writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, groupStyleName(group));
                    writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "graphic");
                    writer.writeStartElement("style", "graphic-properties", OdtNamespaces.STYLE);
                    writeWrap(writer, group.wrap(), group.placement());
                    writer.writeEndElement();
                    writer.writeEndElement();
                }
            }
        }
    }

    private static void writeWrap(XmlWriter writer, ImageWrap wrap, FloatPlacement placement) {
        if (wrap != ImageWrap.NONE) {
            // As for images (OF-B06): ODF has no top-and-bottom wrap, so no wrap does that.
            writer.writeAttributeString("style", "wrap", OdtNamespaces.STYLE, wrapValue(wrap));
            if (runsThrough(wrap)) {
                writer.writeAttributeString("style", "run-through", OdtNamespaces.STYLE, wrap == ImageWrap.IN_FRONT ? "foreground" : "background");
            }
            OdtContentWriter.writeFramePosition(writer, placement);
        }
    }

    static String wrapValue(ImageWrap wrap) {
        return switch (wrap) {
            case SQUARE -> "parallel";
            case THROUGH, BEHIND, IN_FRONT -> "run-through";
            default -> "none";
        };
    }

    static boolean runsThrough(ImageWrap wrap) {
        return wrap == ImageWrap.THROUGH || wrap == ImageWrap.BEHIND || wrap == ImageWrap.IN_FRONT;
    }

    /** Whether a shape draws arrowheads: a line or an open path with an outline. */
    private static boolean hasArrows(DrawingShape shape) {
        return (shape.kind() == ShapeKind.LINE || shape.kind() == ShapeKind.FREEFORM) && shape.outline() != null
                && (shape.startArrow() != ShapeArrow.NONE || shape.endArrow() != ShapeArrow.NONE);
    }

    /** A marker, named as LibreOffice names its own (so it shows them as its arrows), pointing up with its tip at the top. */
    private record Marker(ShapeArrow arrow, String name, String viewBox, String data) {}

    private static final List<Marker> MARKERS = List.of(
            new Marker(ShapeArrow.TRIANGLE, "Arrow", "0 0 20 30", "M10 0l-10 30h20z"),
            new Marker(ShapeArrow.STEALTH, "Arrow_20_concave", "0 0 20 30", "M10 0l10 30-10-8-10 8z"),
            new Marker(ShapeArrow.DIAMOND, "Square_20_45", "0 0 20 20", "M10 0l10 10-10 10-10-10z"),
            new Marker(ShapeArrow.OVAL, "Circle", "0 0 20 20", "M10 0c5.5 0 10 4.5 10 10s-4.5 10-10 10-10-4.5-10-10 4.5-10 10-10z"),
            new Marker(ShapeArrow.OPEN, "Line_20_Arrow", "0 0 20 30", "M10 0l10 28-3 2-7-20-7 20-3-2z"));

    private static void writeArrow(XmlWriter writer, String end, ShapeArrow arrow, ShapeArrowSize size, double lineWidth) {
        if (arrow == ShapeArrow.NONE) {
            return;
        }
        String name = MARKERS.stream().filter(marker -> marker.arrow() == arrow).findFirst().orElseThrow().name();
        writer.writeAttributeString("draw", "marker-" + end, OdtNamespaces.DRAW, name);
        // Two, three or five times the line, as Word draws a small, medium or large arrowhead, and a medium one no smaller
        // than LibreOffice's default.
        double factor = arrowFactor(size);
        writer.writeAttributeString("draw", "marker-" + end + "-width", OdtNamespaces.DRAW, cm(Math.max(factor * lineWidth, 0.2 * 72 / 2.54 * factor / 3)));
    }

    private static double arrowFactor(ShapeArrowSize size) {
        return size == ShapeArrowSize.SMALL ? 2.0 : size == ShapeArrowSize.LARGE ? 5.0 : 3.0;
    }

    /**
     * The size of an arrowhead from the width of its marker: the nearest of Word's two, three and five times the line, with
     * the least width the writer gives a medium one. Medium without a width.
     */
    static ShapeArrowSize arrowSizeOf(Double markerWidth, double lineWidth) {
        if (markerWidth == null || !(markerWidth > 0)) {
            return ShapeArrowSize.MEDIUM;
        }
        double factor = markerWidth / Math.max(lineWidth, 0.2 * 72 / 2.54 / 3);
        return factor < 2.5 ? ShapeArrowSize.SMALL : factor >= 4 ? ShapeArrowSize.LARGE : ShapeArrowSize.MEDIUM;
    }

    /** The markers the shapes of a document use, in {@code office:styles}; none when no shape has an arrowhead. */
    static void writeMarkerStyles(XmlWriter writer, PortableDocument document) {
        java.util.Set<ShapeArrow> used = java.util.EnumSet.noneOf(ShapeArrow.class);
        for (Entry entry : enumerate(document)) {
            if (hasArrows(entry.shape())) {
                used.add(entry.shape().startArrow());
                used.add(entry.shape().endArrow());
            }
        }
        for (Marker marker : MARKERS) {
            if (used.contains(marker.arrow())) {
                writer.writeStartElement("draw", "marker", OdtNamespaces.DRAW);
                writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, marker.name());
                writer.writeAttributeString("svg", "viewBox", OdtNamespaces.SVG, marker.viewBox());
                writer.writeAttributeString("svg", "d", OdtNamespaces.SVG, marker.data());
                writer.writeEndElement();
            }
        }
    }

    /** The arrowhead a LibreOffice marker stands for, by its name; an unknown marker is a triangle. */
    static ShapeArrow arrowOf(String marker) {
        if (marker == null || marker.isEmpty()) {
            return ShapeArrow.NONE;
        }
        String name = marker.replace("_20_", " ").toLowerCase(java.util.Locale.ROOT);
        return name.contains("circle") || name.contains("oval") ? ShapeArrow.OVAL
                : name.contains("diamond") || name.contains("square 45") ? ShapeArrow.DIAMOND
                : name.contains("line arrow") || name.contains("open") ? ShapeArrow.OPEN
                : name.contains("concave") || name.contains("stealth") ? ShapeArrow.STEALTH
                : ShapeArrow.TRIANGLE;
    }

    /** The dash patterns the outline styles refer to (relative lengths), in {@code office:styles}. */
    static void writeDashStyles(XmlWriter writer) {
        String[][] dashes = {{DASH_NAME, "400%", "300%"}, {DOT_NAME, "100%", "200%"}};
        for (String[] dash : dashes) {
            writer.writeStartElement("draw", "stroke-dash", OdtNamespaces.DRAW);
            writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, dash[0]);
            writer.writeAttributeString("draw", "style", OdtNamespaces.DRAW, "rect");
            writer.writeAttributeString("draw", "dots1", OdtNamespaces.DRAW, "1");
            writer.writeAttributeString("draw", "dots1-length", OdtNamespaces.DRAW, dash[1]);
            writer.writeAttributeString("draw", "distance", OdtNamespaces.DRAW, dash[2]);
            writer.writeEndElement();
        }
    }

    /**
     * The position attributes of a shape: the offset of an anchored one, and for a rotated one the transform that
     * turns it clockwise around its center. Lines carry rotated end points instead. {@code atX}/{@code atY} place a
     * child of a diagram group (ADR-0030) like an anchored shape.
     */
    static void writePlacement(XmlWriter writer, DrawingShape shape, Length atX, Length atY) {
        boolean anchored = shape.wrap() != ImageWrap.NONE || atX != null;
        double x = atX != null ? atX.points() : anchored && shape.offsetX() != null ? shape.offsetX().points() : 0;
        double y = atY != null ? atY.points() : anchored && shape.offsetY() != null ? shape.offsetY().points() : 0;
        if (shape.kind() == ShapeKind.LINE) {
            double cx = x + shape.width().points() / 2;
            double cy = y + shape.height().points() / 2;
            double[] first = rotate(x, y, cx, cy, shape.rotation());
            double[] second = rotate(x + shape.width().points(), y + shape.height().points(), cx, cy, shape.rotation());
            writer.writeAttributeString("svg", "x1", OdtNamespaces.SVG, cm(first[0]));
            writer.writeAttributeString("svg", "y1", OdtNamespaces.SVG, cm(first[1]));
            writer.writeAttributeString("svg", "x2", OdtNamespaces.SVG, cm(second[0]));
            writer.writeAttributeString("svg", "y2", OdtNamespaces.SVG, cm(second[1]));
            return;
        }

        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, cm(shape.width().points()));
        if (shape.kind() != ShapeKind.TEXT_BOX || !shape.growsWithText()) {
            // A box that grows with its text states its least height on its text box instead (as LibreOffice does).
            writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, cm(shape.height().points()));
        }
        if (shape.rotation() == 0) {
            if (anchored) {
                writer.writeAttributeString("svg", "x", OdtNamespaces.SVG, cm(x));
                writer.writeAttributeString("svg", "y", OdtNamespaces.SVG, cm(y));
            }
            return;
        }

        // draw:transform "rotate(a) translate(t)" turns the shape about its own top left corner and then moves it by t
        // (measured with LibreOffice). To turn about the center c the new center t + R(c) has to be the wanted one:
        // t = position + c - R(c).
        double angle = -shape.rotation() * Math.PI / 180.0;
        double halfWidth = shape.width().points() / 2;
        double halfHeight = shape.height().points() / 2;
        double[] r = rotate(halfWidth, halfHeight, 0, 0, shape.rotation());
        writer.writeAttributeString("draw", "transform", OdtNamespaces.DRAW,
                "rotate (" + NetFormat.fixed(angle, 5) + ") translate (" + cm(x + halfWidth - r[0]) + " " + cm(y + halfHeight - r[1]) + ")");
    }

    /** Rotates a point clockwise (page coordinates, y downwards) around a center. */
    static double[] rotate(double x, double y, double cx, double cy, double degrees) {
        double radians = degrees * Math.PI / 180.0;
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        double dx = x - cx;
        double dy = y - cy;
        return new double[] {cx + dx * cos - dy * sin, cy + dx * sin + dy * cos};
    }

    /** The {@code svg:d} data and the view box of a freeform, in tenths of a point. */
    static String[] path(DrawingShape shape) {
        StringBuilder data = new StringBuilder();
        for (ShapePathStep step : shape.path()) {
            data.append(switch (step.command()) {
                case MOVE_TO -> "M " + n(step.x()) + " " + n(step.y()) + " ";
                case LINE_TO -> "L " + n(step.x()) + " " + n(step.y()) + " ";
                case CUBIC_TO -> "C " + n(step.x1()) + " " + n(step.y1()) + " " + n(step.x2()) + " " + n(step.y2()) + " "
                        + n(step.x()) + " " + n(step.y()) + " ";
                default -> "Z ";
            });
        }
        return new String[] {"0 0 " + n(shape.width()) + " " + n(shape.height()), data.toString().stripTrailing()};
    }

    private static String n(Length value) {
        return Long.toString((long) NetMath.round(value.points() * 10));
    }

    static String cm(double points) {
        return NetFormat.fixed(points / (72.0 / 2.54), 3) + "cm";
    }
}
