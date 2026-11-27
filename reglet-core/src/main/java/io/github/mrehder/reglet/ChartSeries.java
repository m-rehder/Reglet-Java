package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** One data series of a {@link Chart}. */
public final class ChartSeries implements Cloneable {
    private Color color;

    private final String name;
    private final List<Double> values;
    private final List<Double> xValues;

    /** Creates a series without x values. */
    public ChartSeries(String name, Collection<Double> values) {
        this(name, values, null);
    }

    /**
     * Creates a series.
     *
     * @param xValues the x values of a scatter; null otherwise
     * @throws IllegalArgumentException there is no value, a value is not finite, or the x values do not match
     */
    public ChartSeries(String name, Collection<Double> values, Collection<Double> xValues) {
        this.name = Objects.requireNonNull(name, "name");
        this.values = List.copyOf(values);
        if (this.values.isEmpty() || this.values.stream().anyMatch(value -> !Double.isFinite(value))) {
            throw new IllegalArgumentException("A series needs at least one value and every value must be finite.");
        }
        this.xValues = xValues == null ? null : List.copyOf(xValues);
        if (this.xValues != null && (this.xValues.size() != this.values.size() || this.xValues.stream().anyMatch(value -> !Double.isFinite(value)))) {
            throw new IllegalArgumentException("The x values must be finite and as many as the values.");
        }
    }

    /** The name shown in the legend. */
    public String name() {
        return name;
    }

    /** The values. */
    public List<Double> values() {
        return values;
    }

    /** The x values of a scatter; null otherwise. */
    public List<Double> xValues() {
        return xValues;
    }

    /** The color of the series; the palette color when null. */
    public Color color() {
        return color;
    }

    /** Returns a copy with {@link #color()} set. */
    public ChartSeries withColor(Color value) {
        ChartSeries copy = copy();
        copy.color = value;
        return copy;
    }

    private ChartSeries copy() {
        try {
            return (ChartSeries) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
