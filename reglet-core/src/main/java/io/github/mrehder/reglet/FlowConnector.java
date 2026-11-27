package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.Guard;
import java.util.Objects;

/** An arrow between two nodes of a {@link Diagram}, drawn as a path (not glued to the nodes). */
public final class FlowConnector implements Cloneable {
    private FlowRoute route = FlowRoute.ELBOW;
    private String label;
    private Color color;
    private ShapeDash dash = ShapeDash.SOLID;
    private boolean arrowEnd = true;
    private boolean arrowStart;

    private final String from;
    private final FlowSide fromSide;
    private final String to;
    private final FlowSide toSide;

    /** Creates a connector. */
    public FlowConnector(String from, FlowSide fromSide, String to, FlowSide toSide) {
        this.from = Guard.notBlank(from, "from");
        this.to = Guard.notBlank(to, "to");
        this.fromSide = Objects.requireNonNull(fromSide, "fromSide");
        this.toSide = Objects.requireNonNull(toSide, "toSide");
    }

    /** The id of the node it leaves. */
    public String from() {
        return from;
    }

    /** The side it leaves. */
    public FlowSide fromSide() {
        return fromSide;
    }

    /** The id of the node it reaches. */
    public String to() {
        return to;
    }

    /** The side it reaches. */
    public FlowSide toSide() {
        return toSide;
    }

    /** The path; elbow by default. */
    public FlowRoute route() {
        return route;
    }

    /** Returns a copy with {@link #route()} set. */
    public FlowConnector withRoute(FlowRoute value) {
        Objects.requireNonNull(value, "route");
        FlowConnector copy = copy();
        copy.route = value;
        return copy;
    }

    /** A short text next to the start ("Yes", "No"); null for none. */
    public String label() {
        return label;
    }

    /** Returns a copy with {@link #label()} set. */
    public FlowConnector withLabel(String value) {
        FlowConnector copy = copy();
        copy.label = value;
        return copy;
    }

    /** The color of line and arrowheads; black when null. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public FlowConnector withColor(Color value) {
        FlowConnector copy = copy();
        copy.color = value;
        return copy;
    }

    /** The dash pattern of the line. */
    public ShapeDash dash() {
        return dash;
    }

    /** Returns a copy with {@link #dash()} set. */
    public FlowConnector withDash(ShapeDash value) {
        Objects.requireNonNull(value, "dash");
        FlowConnector copy = copy();
        copy.dash = value;
        return copy;
    }

    /** Whether an arrowhead stands at the end (default true). */
    public boolean arrowEnd() {
        return arrowEnd;
    }

    /** Returns a copy with {@link #arrowEnd()} set. */
    public FlowConnector withArrowEnd(boolean value) {
        FlowConnector copy = copy();
        copy.arrowEnd = value;
        return copy;
    }

    /** Whether an arrowhead stands at the start (default false). */
    public boolean arrowStart() {
        return arrowStart;
    }

    /** Returns a copy with {@link #arrowStart()} set. */
    public FlowConnector withArrowStart(boolean value) {
        FlowConnector copy = copy();
        copy.arrowStart = value;
        return copy;
    }

    private FlowConnector copy() {
        try {
            return (FlowConnector) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
