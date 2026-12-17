package com.maganati.reglet.pdf;

import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleUnaryOperator;

/** Draws a chart (column, bar, line, area, pie, scatter) with axes, grid, legend and titles into a content stream. */
final class PdfChartPainter {
    private static final double MARGIN = 8;
    private static final double TITLE_SIZE = 12;
    private static final double TEXT_SIZE = 8;
    private static final double KAPPA = 0.5522847498;
    private static final Color GRID_COLOR = Color.fromHex("#D9D9D9");
    private static final Color AXIS_COLOR = Color.fromHex("#808080");
    private static final Color TEXT_COLOR = Color.fromHex("#404040");

    /** A nice axis scale. */
    record Scale(double min, double max, double step) {}

    private record LegendItem(String name, Color color) {}

    private record LegendCell(String name, Color color, double width) {}

    private record Point(double x, double y) {}

    private record RenderedSeries(int index, List<Point> top, List<Point> bottom) {}

    private final PdfContentWriter content;
    private final Chart chart;
    private final PdfFontHandle font;
    private final PdfFontHandle bold;
    private final Consumer<String> report;
    private final double width;
    private final double height;
    private final double originX;
    private final double originY;
    private boolean reported;

    private PdfChartPainter(PdfContentWriter content, Chart chart, PdfFontHandle font, PdfFontHandle bold, Consumer<String> report, double width, double height,
            double x, double y) {
        this.content = content;
        this.chart = chart;
        this.font = font;
        this.bold = bold;
        this.report = report;
        this.width = width;
        this.height = height;
        this.originX = x;
        this.originY = y;
    }

    static void paint(PdfContentWriter content, Chart chart, PdfFontHandle font, PdfFontHandle bold, Consumer<String> report, double width, double height,
            double x, double y) {
        new PdfChartPainter(content, chart, font, bold, report, width, height, x, y).paint();
    }

    static Scale niceScale(double min, double max) {
        return niceScale(min, max, 5);
    }

    static Scale niceScale(double min, double max, int targetTicks) {
        if (max < min) {
            double swap = min;
            min = max;
            max = swap;
        }
        if (max - min < 1e-12) {
            double pad = max == 0 ? 1 : Math.abs(max) * 0.1;
            min -= pad;
            max += pad;
        }
        double raw = (max - min) / Math.max(1, targetTicks);
        double magnitude = Math.pow(10, Math.floor(Math.log10(raw)));
        double normalized = raw / magnitude;
        double step = (normalized <= 1 ? 1 : normalized <= 2 ? 2 : normalized <= 5 ? 5 : 10) * magnitude;
        return new Scale(NetMath.round(Math.floor(min / step + 1e-9) * step, 12), NetMath.round(Math.ceil(max / step - 1e-9) * step, 12), step);
    }

    private static String number(double value, double step) {
        int decimals = step >= 1 ? 0 : Math.clamp((int) Math.ceil(-Math.log10(step) - 1e-9), 0, 8);
        String text = NetFormat.fixedPoint(NetMath.round(value, 10), decimals);
        return text.equals("-0") ? "0" : text;
    }

    private static Color mix(Color color, double share) {
        return new Color((int) (color.red() * share + 255 * (1 - share)), (int) (color.green() * share + 255 * (1 - share)),
                (int) (color.blue() * share + 255 * (1 - share)));
    }

    // Top-down coordinates (y from the top edge) to PDF coordinates.
    private double x(double x) {
        return originX + x;
    }

    private double y(double y) {
        return originY + height - y;
    }

    private String safe(String text) {
        if (font.canEncode(text)) {
            return text;
        }
        if (!reported) {
            report.accept("PDF: a chart text has characters the font cannot show; they are replaced by a question mark.");
            reported = true;
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            builder.append(font.canEncode(String.valueOf(c)) ? c : '?');
        }
        return builder.toString();
    }

    private double width(String text, double size) {
        return font.measure(safe(text), size);
    }

    private void text(String text, double size, Color color, double x, double y) {
        text(text, size, color, x, y, 0, false);
    }

    private void text(String text, double size, Color color, double x, double y, double align) {
        text(text, size, color, x, y, align, false);
    }

    private void text(String text, double size, Color color, double x, double y, double align, boolean useBold) {
        text = safe(text);
        if (text.isEmpty()) {
            return;
        }
        PdfFontHandle handle = useBold ? bold : font;
        PdfPageRenderer.writeLineTo(content, handle, text, size, color, x(x - align * handle.measure(text, size)), y(y), 0, 100, null);
    }

    private String shorten(String text, double available, double size) {
        if (width(text, size) <= available) {
            return text;
        }
        // Binary search for the longest prefix that fits: trying every length measured a 5,000-character label
        // millions of times, on every page that repeats the chart.
        int fits = 0;
        int tooLong = text.length();
        while (tooLong - fits > 1) {
            int length = (fits + tooLong) / 2;
            if (width(text.substring(0, length) + "…", size) <= available) {
                fits = length;
            } else {
                tooLong = length;
            }
        }
        return fits == 0 ? "" : text.substring(0, fits) + "…";
    }

    private void paint() {
        content.saveState();
        content.fillRectangle(originX, originY, width, height, Color.WHITE);
        double top = MARGIN;
        if (chart.title() != null && !chart.title().isEmpty()) {
            text(chart.title(), TITLE_SIZE, Color.BLACK, width / 2, top + font.metrics().ascentEm() * TITLE_SIZE, 0.5, true);
            top += font.metrics().lineHeightEm() * TITLE_SIZE + 6;
        }
        List<LegendItem> legend = legendItems();
        double bottom = height - MARGIN;
        double right = width - MARGIN;
        if (!legend.isEmpty() && chart.legend() == ChartLegendPosition.BOTTOM) {
            bottom -= drawBottomLegend(legend, bottom);
        } else if (!legend.isEmpty() && chart.legend() == ChartLegendPosition.RIGHT) {
            right -= drawRightLegend(legend, top, bottom, right);
        }
        if (chart.kind() == ChartKind.PIE) {
            drawPie(top, bottom, MARGIN, right);
        } else {
            drawAxesChart(top, bottom, MARGIN, right);
        }
        content.restoreState();
    }

    private List<LegendItem> legendItems() {
        List<LegendItem> items = new ArrayList<>();
        if (chart.legend() == ChartLegendPosition.NONE) {
            return items;
        }
        if (chart.kind() == ChartKind.PIE) {
            for (int i = 0; i < chart.series().get(0).values().size(); i++) {
                String name = chart.categories() != null ? chart.categories().get(i) : null;
                items.add(new LegendItem(name != null ? name : Integer.toString(i + 1), Chart.DEFAULT_PALETTE.get(i % Chart.DEFAULT_PALETTE.size())));
            }
            return items;
        }
        if (chart.series().size() == 1 && (chart.series().get(0).name() == null || chart.series().get(0).name().isEmpty())) {
            return items;
        }
        for (int i = 0; i < chart.series().size(); i++) {
            items.add(new LegendItem(chart.series().get(i).name(), chart.seriesColor(i)));
        }
        return items;
    }

    private double drawBottomLegend(List<LegendItem> items, double bottom) {
        final double swatch = 8;
        final double gap = 14;
        List<List<LegendCell>> rows = new ArrayList<>();
        rows.add(new ArrayList<>());
        double rowWidth = 0.0;
        for (LegendItem item : items) {
            double cellWidth = swatch + 4 + width(item.name(), TEXT_SIZE);
            List<LegendCell> last = rows.get(rows.size() - 1);
            if (!last.isEmpty() && rowWidth + gap + cellWidth > width - 2 * MARGIN) {
                last = new ArrayList<>();
                rows.add(last);
                rowWidth = 0;
            }
            rowWidth += (!last.isEmpty() ? gap : 0) + cellWidth;
            last.add(new LegendCell(item.name(), item.color(), cellWidth));
        }
        double lineHeight = 13.0;
        double total = rows.size() * lineHeight + 4;
        double rowY = bottom - total + 4;
        for (List<LegendCell> row : rows) {
            double sum = 0;
            for (LegendCell cell : row) {
                sum += cell.width();
            }
            double cellX = (width - (sum + gap * (row.size() - 1))) / 2;
            for (LegendCell cell : row) {
                content.fillRectangle(x(cellX), y(rowY + lineHeight / 2 + swatch / 2 - 1), swatch, swatch, cell.color());
                text(cell.name(), TEXT_SIZE, TEXT_COLOR, cellX + swatch + 4, rowY + lineHeight / 2 + TEXT_SIZE * 0.35);
                cellX += cell.width() + gap;
            }
            rowY += lineHeight;
        }
        return total;
    }

    private double drawRightLegend(List<LegendItem> items, double top, double bottom, double right) {
        final double swatch = 8;
        double widest = Double.NEGATIVE_INFINITY;
        for (LegendItem item : items) {
            widest = Math.max(widest, width(item.name(), TEXT_SIZE));
        }
        double legendWidth = swatch + 4 + widest + 8;
        double itemX = right - legendWidth + 8;
        double total = items.size() * 13.0;
        double itemY = top + Math.max(0, (bottom - top - total) / 2);
        for (LegendItem item : items) {
            content.fillRectangle(x(itemX), y(itemY + 6.5 + swatch / 2 - 1), swatch, swatch, item.color());
            text(item.name(), TEXT_SIZE, TEXT_COLOR, itemX + swatch + 4, itemY + 6.5 + TEXT_SIZE * 0.35);
            itemY += 13;
        }
        return legendWidth;
    }

    private static double min(List<Double> values) {
        if (values.isEmpty()) {
            throw new java.util.NoSuchElementException("Sequence contains no elements");
        }
        return Collections.min(values);
    }

    private static double max(List<Double> values) {
        if (values.isEmpty()) {
            throw new java.util.NoSuchElementException("Sequence contains no elements");
        }
        return Collections.max(values);
    }

    private Scale valueScale() {
        double low = Double.POSITIVE_INFINITY;
        double high = Double.NEGATIVE_INFINITY;
        boolean barLike = chart.kind() == ChartKind.COLUMN || chart.kind() == ChartKind.BAR || chart.kind() == ChartKind.AREA;
        if (chart.kind() != ChartKind.SCATTER && chart.stacked() && barLike) {
            int count = 0;
            for (ChartSeries series : chart.series()) {
                count = Math.max(count, series.values().size());
            }
            low = 0;
            high = 0;
            for (int i = 0; i < count; i++) {
                double positive = 0;
                double negative = 0;
                for (ChartSeries series : chart.series()) {
                    if (i < series.values().size()) {
                        double value = series.values().get(i);
                        positive += value > 0 ? value : 0;
                        negative += value < 0 ? value : 0;
                    }
                }
                high = Math.max(high, positive);
                low = Math.min(low, negative);
            }
        } else {
            for (ChartSeries series : chart.series()) {
                low = Math.min(low, min(series.values()));
                high = Math.max(high, max(series.values()));
            }
        }
        if (barLike) {
            low = Math.min(low, 0);
            high = Math.max(high, 0);
        }
        Scale scale = niceScale(chart.minimum() != null ? chart.minimum() : low, chart.maximum() != null ? chart.maximum() : high);
        if (chart.minimum() != null || chart.maximum() != null) {
            double minValue = chart.minimum() != null ? chart.minimum() : scale.min();
            double maxValue = chart.maximum() != null ? chart.maximum() : scale.max();
            if (maxValue <= minValue) {
                maxValue = minValue + scale.step();
            }
            return new Scale(minValue, maxValue, scale.step());
        }
        return scale;
    }

    private void drawAxesChart(double top, double bottom, double left, double right) {
        boolean horizontal = chart.kind() == ChartKind.BAR;
        boolean scatter = chart.kind() == ChartKind.SCATTER;
        Scale scale = valueScale();
        double min = scale.min();
        double max = scale.max();
        double step = scale.step();
        List<Double> ticks = new ArrayList<>();
        for (double tick = min; tick <= max + step * 1e-6; tick = NetMath.round(tick + step, 12)) {
            ticks.add(tick);
        }
        // The x scale of a scatter is a value scale as well.
        Scale xScale;
        if (scatter) {
            double xLow = Double.POSITIVE_INFINITY;
            double xHigh = Double.NEGATIVE_INFINITY;
            for (ChartSeries series : chart.series()) {
                xLow = Math.min(xLow, min(series.xValues()));
                xHigh = Math.max(xHigh, max(series.xValues()));
            }
            xScale = niceScale(xLow, xHigh);
        } else {
            xScale = new Scale(0.0, 0.0, 1.0);
        }
        List<Double> xTicks = new ArrayList<>();
        if (scatter) {
            for (double tick = xScale.min(); tick <= xScale.max() + xScale.step() * 1e-6; tick = NetMath.round(tick + xScale.step(), 12)) {
                xTicks.add(tick);
            }
        }
        int categories = 0;
        if (!scatter) {
            for (ChartSeries series : chart.series()) {
                categories = Math.max(categories, series.values().size());
            }
            categories = Math.max(categories, 1);
        }
        List<String> categoryLabels = new ArrayList<>();
        for (int i = 0; i < categories; i++) {
            List<String> names = chart.categories();
            categoryLabels.add(names != null && i < names.size() ? names.get(i) : Integer.toString(i + 1));
        }

        // Room for the axis labels and titles.
        double valueLabelWidth = Double.NEGATIVE_INFINITY;
        for (double tick : ticks) {
            valueLabelWidth = Math.max(valueLabelWidth, width(number(tick, step), TEXT_SIZE));
        }
        double categoryLabelWidth = 0;
        if (horizontal) {
            categoryLabelWidth = Double.NEGATIVE_INFINITY;
            for (String label : categoryLabels) {
                categoryLabelWidth = Math.max(categoryLabelWidth, width(label, TEXT_SIZE));
            }
        }
        String leftAxisTitle = horizontal ? chart.categoryAxisTitle() : chart.valueAxisTitle();
        String bottomAxisTitle = horizontal ? chart.valueAxisTitle() : chart.categoryAxisTitle();
        double leftSpace = left + (horizontal ? categoryLabelWidth + 6 : valueLabelWidth + 6) + (leftAxisTitle != null && !leftAxisTitle.isEmpty() ? TEXT_SIZE + 6 : 0);
        double bottomSpace = (TEXT_SIZE + 6) + (bottomAxisTitle != null && !bottomAxisTitle.isEmpty() ? TEXT_SIZE + 6 : 0);
        double plotLeft = leftSpace;
        double plotRight = right - 6;
        double plotTop = top + 4;
        double plotBottom = bottom - bottomSpace;
        if (plotRight - plotLeft < 20 || plotBottom - plotTop < 20) {
            return;
        }
        DoubleUnaryOperator valueToPosition = value -> horizontal ? plotLeft + (value - min) / (max - min) * (plotRight - plotLeft)
                : plotBottom - (value - min) / (max - min) * (plotBottom - plotTop);
        DoubleUnaryOperator xToPosition = value -> plotLeft + (value - xScale.min()) / (xScale.max() - xScale.min()) * (plotRight - plotLeft);

        // Grid lines and value axis labels.
        for (double tick : ticks) {
            double position = valueToPosition.applyAsDouble(tick);
            if (horizontal) {
                line(position, plotTop, position, plotBottom, GRID_COLOR, 0.5);
                text(number(tick, step), TEXT_SIZE, TEXT_COLOR, position, plotBottom + 4 + TEXT_SIZE, 0.5);
            } else {
                line(plotLeft, position, plotRight, position, GRID_COLOR, 0.5);
                text(number(tick, step), TEXT_SIZE, TEXT_COLOR, plotLeft - 4, position + TEXT_SIZE * 0.35, 1);
            }
        }
        if (scatter) {
            for (double tick : xTicks) {
                double position = xToPosition.applyAsDouble(tick);
                line(position, plotTop, position, plotBottom, GRID_COLOR, 0.5);
                text(number(tick, xScale.step()), TEXT_SIZE, TEXT_COLOR, position, plotBottom + 4 + TEXT_SIZE, 0.5);
            }
        }

        // Bars and areas are cut at the axis range; lines and markers only when the range is fixed.
        content.saveState();
        if (chart.kind() == ChartKind.COLUMN || chart.kind() == ChartKind.BAR || chart.kind() == ChartKind.AREA || chart.minimum() != null
                || chart.maximum() != null) {
            content.rectangle(x(plotLeft), y(plotBottom), plotRight - plotLeft, plotBottom - plotTop).clip();
        }
        double span = horizontal ? plotBottom - plotTop : plotRight - plotLeft;
        double band = span / Math.max(1, categories);
        switch (chart.kind()) {
            case COLUMN, BAR -> drawBars(horizontal, categories, band, plotLeft, plotTop, valueToPosition, Math.clamp(0, min, max));
            case LINE, AREA -> drawLines(chart.kind() == ChartKind.AREA, categories, band, plotLeft, valueToPosition, Math.clamp(0, min, max));
            case SCATTER -> {
                for (int s = 0; s < chart.series().size(); s++) {
                    ChartSeries series = chart.series().get(s);
                    for (int i = 0; i < series.values().size(); i++) {
                        marker(xToPosition.applyAsDouble(series.xValues().get(i)), valueToPosition.applyAsDouble(series.values().get(i)), 3.5, chart.seriesColor(s));
                    }
                }
            }
            default -> {
            }
        }
        content.restoreState();

        // Axes on top of the data and the category labels.
        double zero = valueToPosition.applyAsDouble(Math.clamp(0, min, max));
        if (horizontal) {
            line(zero, plotTop, zero, plotBottom, AXIS_COLOR, 1);
            line(plotLeft, plotBottom, plotRight, plotBottom, AXIS_COLOR, 1);
        } else {
            line(plotLeft, plotTop, plotLeft, plotBottom, AXIS_COLOR, 1);
            line(plotLeft, scatter ? plotBottom : zero, plotRight, scatter ? plotBottom : zero, AXIS_COLOR, 1);
        }
        if (!scatter) {
            for (int i = 0; i < categories; i++) {
                if (horizontal) {
                    String label = shorten(categoryLabels.get(i), categoryLabelWidth + 2, TEXT_SIZE);
                    text(label, TEXT_SIZE, TEXT_COLOR, plotLeft - 4, plotTop + (i + 0.5) * band + TEXT_SIZE * 0.35, 1);
                } else {
                    String label = shorten(categoryLabels.get(i), band - 2, TEXT_SIZE);
                    text(label, TEXT_SIZE, TEXT_COLOR, plotLeft + (i + 0.5) * band, plotBottom + 4 + TEXT_SIZE, 0.5);
                }
            }
        }
        drawAxisTitles(plotLeft, plotRight, plotTop, plotBottom, horizontal);
    }

    private void drawAxisTitles(double plotLeft, double plotRight, double plotTop, double plotBottom, boolean horizontal) {
        String bottomTitle = horizontal ? chart.valueAxisTitle() : chart.categoryAxisTitle();
        String leftTitle = horizontal ? chart.categoryAxisTitle() : chart.valueAxisTitle();
        if (bottomTitle != null && !bottomTitle.isEmpty()) {
            text(bottomTitle, TEXT_SIZE, Color.BLACK, (plotLeft + plotRight) / 2, plotBottom + 4 + 2 * TEXT_SIZE + 6, 0.5, true);
        }
        if (leftTitle != null && !leftTitle.isEmpty()) {
            // Rotated a quarter turn counter-clockwise, centered on the plot height.
            content.saveState();
            String text = safe(leftTitle);
            double textWidth = bold.measure(text, TEXT_SIZE);
            content.concatMatrix(0, 1, -1, 0, x(MARGIN + TEXT_SIZE), y((plotTop + plotBottom) / 2 + textWidth / 2));
            PdfPageRenderer.writeLineTo(content, bold, text, TEXT_SIZE, Color.BLACK, 0, 0, 0, 100, null);
            content.restoreState();
        }
    }

    private void drawBars(boolean horizontal, int categories, double band, double plotLeft, double plotTop, DoubleUnaryOperator position, double baseline) {
        int seriesCount = chart.series().size();
        double groupShare = band * 0.8;
        double barSize = chart.stacked() ? groupShare : groupShare / seriesCount;
        for (int i = 0; i < categories; i++) {
            double positive = 0.0;
            double negative = 0.0;
            for (int s = 0; s < seriesCount; s++) {
                List<Double> values = chart.series().get(s).values();
                if (i >= values.size()) {
                    continue;
                }
                double from = baseline;
                double to = values.get(i);
                if (chart.stacked()) {
                    from = to >= 0 ? positive : negative;
                    to += from;
                    if (values.get(i) >= 0) {
                        positive = to;
                    } else {
                        negative = to;
                    }
                }
                double offset = (chart.stacked() ? 0 : s * barSize) + (band - groupShare) / 2;
                double a = position.applyAsDouble(from);
                double b = position.applyAsDouble(to);
                Color color = chart.seriesColor(s);
                if (horizontal) {
                    double barY = plotTop + i * band + offset;
                    content.fillRectangle(x(Math.min(a, b)), y(barY + barSize), Math.abs(b - a), barSize, color);
                } else {
                    double barX = plotLeft + i * band + offset;
                    content.fillRectangle(x(barX), y(Math.max(a, b)), barSize, Math.abs(b - a), color);
                }
            }
        }
    }

    private void drawLines(boolean area, int categories, double band, double plotLeft, DoubleUnaryOperator position, double baseline) {
        double[] cumulative = new double[categories];
        List<RenderedSeries> rendered = new ArrayList<>();
        for (int s = 0; s < chart.series().size(); s++) {
            List<Double> values = chart.series().get(s).values();
            List<Point> top = new ArrayList<>();
            List<Point> low = new ArrayList<>();
            for (int i = 0; i < Math.min(values.size(), categories); i++) {
                double before = area && chart.stacked() ? cumulative[i] : baseline;
                double after = area && chart.stacked() ? cumulative[i] + values.get(i) : values.get(i);
                cumulative[i] = area && chart.stacked() ? after : 0;
                double pointX = plotLeft + (i + 0.5) * band;
                top.add(new Point(pointX, position.applyAsDouble(after)));
                low.add(new Point(pointX, position.applyAsDouble(before)));
            }
            rendered.add(new RenderedSeries(s, top, low));
        }
        // A stacked area is drawn from the last series to the first so the lower ones stay visible.
        if (area && chart.stacked()) {
            Collections.reverse(rendered);
        }
        for (RenderedSeries series : rendered) {
            List<Point> top = series.top();
            List<Point> low = series.bottom();
            if (top.isEmpty()) {
                continue;
            }
            Color color = chart.seriesColor(series.index());
            if (area) {
                content.saveState().setFillColor(mix(color, 0.55));
                content.moveTo(x(top.get(0).x()), y(low.get(0).y()));
                for (Point point : top) {
                    content.lineTo(x(point.x()), y(point.y()));
                }
                for (int i = low.size() - 1; i >= 0; i--) {
                    content.lineTo(x(low.get(i).x()), y(low.get(i).y()));
                }
                content.closePath().fill().restoreState();
            }
            content.saveState().setStrokeColor(color).setLineWidth(2);
            content.moveTo(x(top.get(0).x()), y(top.get(0).y()));
            for (Point point : top.subList(1, top.size())) {
                content.lineTo(x(point.x()), y(point.y()));
            }
            content.stroke().restoreState();
            if (!area) {
                for (Point point : top) {
                    marker(point.x(), point.y(), 3, color);
                }
            }
        }
    }

    private void marker(double markerX, double markerY, double radius, Color color) {
        content.saveState().setFillColor(color);
        circle(x(markerX), y(markerY), radius);
        content.fill().restoreState();
    }

    private void circle(double cx, double cy, double r) {
        double k = r * KAPPA;
        content.moveTo(cx + r, cy).curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r).curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
                .curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r).curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy).closePath();
    }

    private void line(double x1, double y1, double x2, double y2, Color color, double lineWidth) {
        content.saveState().setStrokeColor(color).setLineWidth(lineWidth);
        content.moveTo(x(x1), y(y1)).lineTo(x(x2), y(y2)).stroke().restoreState();
    }

    private void drawPie(double top, double bottom, double left, double right) {
        List<Double> values = chart.series().get(0).values();
        if (values.stream().anyMatch(value -> value < 0)) {
            report.accept("PDF: a negative value of a pie is drawn as zero.");
        }
        List<Double> slices = values.stream().map(value -> Math.max(0, value)).toList();
        double total = 0;
        for (double slice : slices) {
            total += slice;
        }
        double radius = Math.min(right - left, bottom - top) / 2 - 6;
        if (total <= 0 || radius < 10) {
            return;
        }
        long positiveSlices = slices.stream().filter(value -> value > 0).count();
        double cx = (left + right) / 2;
        double cy = (top + bottom) / 2;
        double start = Math.PI / 2;
        for (int i = 0; i < slices.size(); i++) {
            double sweep = slices.get(i) / total * 2 * Math.PI;
            if (sweep <= 0) {
                continue;
            }
            Color color = Chart.DEFAULT_PALETTE.get(i % Chart.DEFAULT_PALETTE.size());
            content.saveState().setFillColor(color).setStrokeColor(Color.WHITE).setLineWidth(1);
            if (positiveSlices == 1) {
                circle(x(cx), y(cy), radius);
            } else {
                content.moveTo(x(cx), y(cy));
                arc(cx, cy, radius, start, -sweep);
                content.closePath();
            }
            content.fillAndStroke().restoreState();
            if (sweep / (2 * Math.PI) >= 0.05) {
                double middle = start - sweep / 2;
                double luminance = (0.299 * color.red() + 0.587 * color.green() + 0.114 * color.blue()) / 255;
                String share = NetFormat.fixed(sweep / (2 * Math.PI) * 100, 0) + "%";
                text(share, TEXT_SIZE + 1, luminance > 0.6 ? Color.BLACK : Color.WHITE, cx + Math.cos(middle) * radius * 0.62,
                        cy - Math.sin(middle) * radius * 0.62 + TEXT_SIZE * 0.35, 0.5, true);
            }
            start -= sweep;
        }
    }

    // An arc from the angle by the sweep (radians, mathematical direction; negative = clockwise) as Bézier segments.
    private void arc(double cx, double cy, double radius, double start, double sweep) {
        int segments = Math.max(1, (int) Math.ceil(Math.abs(sweep) / (Math.PI / 2)));
        double each = sweep / segments;
        double k = 4.0 / 3 * Math.tan(each / 4);
        double angle = start;
        content.lineTo(x(cx + radius * Math.cos(angle)), y(cy - radius * Math.sin(angle)));
        for (int i = 0; i < segments; i++) {
            double next = angle + each;
            double x1 = Math.cos(angle) - k * Math.sin(angle);
            double y1 = Math.sin(angle) + k * Math.cos(angle);
            double x2 = Math.cos(next) + k * Math.sin(next);
            double y2 = Math.sin(next) - k * Math.cos(next);
            content.curveTo(x(cx + radius * x1), y(cy - radius * y1), x(cx + radius * x2), y(cy - radius * y2), x(cx + radius * Math.cos(next)),
                    y(cy - radius * Math.sin(next)));
            angle = next;
        }
    }
}
