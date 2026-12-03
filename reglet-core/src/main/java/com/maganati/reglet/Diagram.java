package com.maganati.reglet;

import com.maganati.reglet.internal.DiagramLayout;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A flow diagram (ADR-0030): nodes with fixed positions and connectors between them, in an area of fixed size. It is drawn as a group of shapes; the connectors are paths with arrowheads, not glued to the nodes. The caller places the nodes; there is no automatic layout and the elbow route does not avoid other nodes. */
public final class Diagram extends Block implements ShapeGroup, Cloneable {
    private String altText;

    /** The most nodes in one diagram. */
    public static final int MAX_NODES = 1000;
    /** The most connectors in one diagram. */
    public static final int MAX_CONNECTORS = 4000;

    private final Length width;
    private final Length height;
    private final List<FlowNode> nodes;
    private final List<FlowConnector> connectors;
    private List<PlacedShape> shapes;

    /** Creates a diagram without connectors. */
    public Diagram(Length width, Length height, Collection<FlowNode> nodes) {
        this(width, height, nodes, null);
    }

    /**
     * Creates a diagram.
     *
     * @throws IllegalArgumentException the size is not positive, there are too many or no nodes, an id is used twice, a
     *     node lies outside, or a connector refers to an unknown node
     */
    public Diagram(Length width, Length height, Collection<FlowNode> nodes, Collection<FlowConnector> connectors) {
        if (!Double.isFinite(width.points()) || !Double.isFinite(height.points()) || width.points() <= 0 || height.points() <= 0) {
            throw new IllegalArgumentException("The size of a diagram must be finite and positive.");
        }
        this.width = width;
        this.height = height;
        this.nodes = List.copyOf(nodes);
        this.connectors = connectors == null ? List.of() : List.copyOf(connectors);
        if (this.nodes.isEmpty() || this.nodes.size() > MAX_NODES || this.connectors.size() > MAX_CONNECTORS) {
            throw new IllegalArgumentException("A diagram has 1 to " + MAX_NODES + " nodes and at most " + MAX_CONNECTORS + " connectors.");
        }
        Set<String> ids = new HashSet<>();
        for (FlowNode node : this.nodes) {
            if (!ids.add(node.id())) {
                throw new IllegalArgumentException("The node id '" + node.id() + "' is used twice.");
            }
            if (node.x().points() + node.width().points() > width.points() + 0.001
                || node.y().points() + node.height().points() > height.points() + 0.001) {
                throw new IllegalArgumentException("The node '" + node.id() + "' lies outside the diagram.");
            }
        }
        for (FlowConnector connector : this.connectors) {
            if (!ids.contains(connector.from()) || !ids.contains(connector.to())) {
                throw new IllegalArgumentException("The connector from '" + connector.from() + "' to '" + connector.to() + "' refers to an unknown node.");
            }
        }
    }

    /** The width of the area. */
    public Length width() {
        return width;
    }

    /** The height of the area. */
    public Length height() {
        return height;
    }

    /** The nodes. */
    public List<FlowNode> nodes() {
        return nodes;
    }

    /** The connectors. */
    public List<FlowConnector> connectors() {
        return connectors;
    }

    /** Internal API: the shapes the diagram is drawn as, with their positions in the area, in drawing order. */
    @Override
    public List<PlacedShape> shapes() {
        List<PlacedShape> result = shapes;
        if (result == null) {
            result = DiagramLayout.build(this);
            shapes = result;
        }
        return result;
    }

    /** Internal API: true, a diagram is a figure. */
    @Override
    public boolean isFigure() {
        return true;
    }

    /** Internal API: a number in the round-trip form ({@code ToString("R")}). */
    public static String num(double value) {
        return NetFormat.roundTrip(value);
    }

    /** Alternative text for accessibility. */
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public Diagram withAltText(String value) {
        Diagram copy = copy();
        copy.altText = value;
        return copy;
    }

    private Diagram copy() {
        try {
            return (Diagram) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
