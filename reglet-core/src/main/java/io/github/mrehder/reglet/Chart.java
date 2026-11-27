package io.github.mrehder.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A chart (ADR-0025), inline in the text flow like a shape. The PDF writer draws it, DOCX and ODT carry it as a native chart object. */
public final class Chart extends Block implements Cloneable {
    private String title;
    private ChartLegendPosition legend = ChartLegendPosition.BOTTOM;
    private String categoryAxisTitle;
    private String valueAxisTitle;
    private Double minimum;
    private Double maximum;
    private boolean stacked;
    private String altText;

    /** The palette used when a series has no color (readable for color-blind viewers). */
    public static final List<Color> DEFAULT_PALETTE = List.of(
        Color.fromHex("#0072B2"), Color.fromHex("#E69F00"), Color.fromHex("#009E73"), Color.fromHex("#CC79A7"),
        Color.fromHex("#56B4E9"), Color.fromHex("#D55E00"), Color.fromHex("#F0E442"), Color.fromHex("#999999"));

    private final ChartKind kind;
    private final List<ChartSeries> series;
    private final List<String> categories;
    private final Length width;
    private final Length height;

    /** Creates a chart in the default size (400 × 250 pt). */
    public Chart(ChartKind kind, Collection<ChartSeries> series, Collection<String> categories) {
        this(kind, series, categories, null, null);
    }

    /**
     * Creates a chart.
     *
     * @param categories the category labels; null for numbers
     * @param width the width; null for 400 pt
     * @param height the height; null for 250 pt
     * @throws IllegalArgumentException there is no series, a pie has several, a scatter series lacks x values or
     *     another kind has them, or the categories are fewer than the longest series
     */
    public Chart(ChartKind kind, Collection<ChartSeries> series, Collection<String> categories, Length width, Length height) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.series = List.copyOf(series);
        if (this.series.isEmpty()) {
            throw new IllegalArgumentException("A chart needs at least one series.");
        }
        if (kind == ChartKind.PIE && this.series.size() != 1) {
            throw new IllegalArgumentException("A pie shows exactly one series.");
        }
        if (this.series.stream().anyMatch(entry -> (entry.xValues() != null) != (kind == ChartKind.SCATTER))) {
            throw new IllegalArgumentException("Only a scatter has x values, and every series of a scatter needs them.");
        }
        this.width = width != null ? width : Length.fromPoints(400);
        this.height = height != null ? height : Length.fromPoints(250);
        if (this.width.points() <= 0 || this.height.points() <= 0) {
            throw new IllegalArgumentException("A chart needs a positive size.");
        }
        int longest = this.series.stream().mapToInt(entry -> entry.values().size()).max().orElse(0);
        this.categories = categories == null ? null : List.copyOf(categories);
        if (this.categories != null && this.categories.size() < longest && kind != ChartKind.SCATTER) {
            throw new IllegalArgumentException("There must be a category label for every value.");
        }
    }

    /** The kind. */
    public ChartKind kind() {
        return kind;
    }

    /** The series. */
    public List<ChartSeries> series() {
        return series;
    }

    /** The category labels; null for numbers. */
    public List<String> categories() {
        return categories;
    }

    /** The width. */
    public Length width() {
        return width;
    }

    /** The height. */
    public Length height() {
        return height;
    }

    /** The color of a series: its own, else the palette color of its index. */
    public Color seriesColor(int index) {
        Color own = series.get(index).color();
        return own != null ? own : DEFAULT_PALETTE.get(index % DEFAULT_PALETTE.size());
    }

    /** The title above the chart. */
    public String title() {
        return title;
    }

    /** Returns a copy with {@link #title()} set. */
    public Chart withTitle(String value) {
        Chart copy = copy();
        copy.title = value;
        return copy;
    }

    /** Where the legend stands; at the bottom by default (a single series without a name shows none). */
    public ChartLegendPosition legend() {
        return legend;
    }

    /** Returns a copy with {@link #legend()} set. */
    public Chart withLegend(ChartLegendPosition value) {
        Objects.requireNonNull(value, "legend");
        Chart copy = copy();
        copy.legend = value;
        return copy;
    }

    /** The title of the category axis (the x axis of a scatter). */
    public String categoryAxisTitle() {
        return categoryAxisTitle;
    }

    /** Returns a copy with {@link #categoryAxisTitle()} set. */
    public Chart withCategoryAxisTitle(String value) {
        Chart copy = copy();
        copy.categoryAxisTitle = value;
        return copy;
    }

    /** The title of the value axis. */
    public String valueAxisTitle() {
        return valueAxisTitle;
    }

    /** Returns a copy with {@link #valueAxisTitle()} set. */
    public Chart withValueAxisTitle(String value) {
        Chart copy = copy();
        copy.valueAxisTitle = value;
        return copy;
    }

    /** The lowest value of the value axis; computed from the data when null. */
    public Double minimum() {
        return minimum;
    }

    /** Returns a copy with {@link #minimum()} set. */
    public Chart withMinimum(Double value) {
        if (value != null && !Double.isFinite(value)) {
            throw new IllegalArgumentException("The minimum must be finite.");
        }
        Chart copy = copy();
        copy.minimum = value;
        return copy;
    }

    /** The highest value of the value axis; computed from the data when null. */
    public Double maximum() {
        return maximum;
    }

    /** Returns a copy with {@link #maximum()} set. */
    public Chart withMaximum(Double value) {
        if (value != null && !Double.isFinite(value)) {
            throw new IllegalArgumentException("The maximum must be finite.");
        }
        Chart copy = copy();
        copy.maximum = value;
        return copy;
    }

    /** Whether the series of a column, bar or area chart are stacked. */
    public boolean stacked() {
        return stacked;
    }

    /** Returns a copy with {@link #stacked()} set. */
    public Chart withStacked(boolean value) {
        Chart copy = copy();
        copy.stacked = value;
        return copy;
    }

    /** The description for screen readers. */
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public Chart withAltText(String value) {
        Chart copy = copy();
        copy.altText = value;
        return copy;
    }

    private Chart copy() {
        try {
            return (Chart) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
