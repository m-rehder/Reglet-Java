package com.maganati.reglet.docx;

import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.Length;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Reads a DrawingML chart part ({@code c:chartSpace}) into a {@link Chart} (ADR-0025). Reads what the writer writes and
 * the common parts of what Word writes (cached or literal values); other plot kinds, combinations, 3-D charts and
 * formatting beyond series colors are reported and left out.
 */
final class DocxChartReader {
    private static final XNamespace C = XNamespace.get(DocxCharts.CHART_NAMESPACE);
    private static final XNamespace A = XNamespace.get(DocxConstants.DRAWING_MAIN_NAMESPACE);

    private DocxChartReader() {}

    /** The chart, or null after a warning when it cannot be mapped. */
    static Chart read(XElement part, Length width, Length height, String altText, ReaderGuard.ChartBudget budget, Consumer<String> warn) {
        try {
            return readChart(part, width, height, altText, budget, warn);
        } catch (DocumentValidationException exception) {
            warn.accept("DOCX: a chart above the data point limit of the document is not mapped when reading.");
            return null;
        }
    }

    private static String cval(XElement parent, String child) {
        XElement element = parent != null ? parent.element(C.name(child)) : null;
        return element != null ? element.attributeValue(XName.of("val")) : null;
    }

    private static Chart readChart(XElement part, Length width, Length height, String altText, ReaderGuard.ChartBudget budget, Consumer<String> warn) {
        XElement chart = part.element(C.name("chart"));
        XElement plotArea = chart != null ? chart.element(C.name("plotArea")) : null;
        if (plotArea == null) {
            warn.accept("DOCX: a chart without a plot area is not mapped when reading.");
            return null;
        }

        List<XElement> plots = new ArrayList<>();
        for (XElement element : plotArea.elements()) {
            if (element.name().namespace().equals(C) && element.name().localName().endsWith("Chart")) {
                plots.add(element);
            }
        }
        if (plots.isEmpty()) {
            warn.accept("DOCX: a chart without a plot is not mapped when reading.");
            return null;
        }

        XElement plot = plots.get(0);
        if (plots.size() > 1) {
            warn.accept("DOCX: a chart with several plot types is read with its first plot only.");
        }

        ChartKind kind;
        boolean stacked = false;
        switch (plot.name().localName()) {
            case "barChart" -> {
                kind = "bar".equals(cval(plot, "barDir")) ? ChartKind.BAR : ChartKind.COLUMN;
                String barGrouping = cval(plot, "grouping");
                stacked = "stacked".equals(barGrouping) || "percentStacked".equals(barGrouping);
                if ("percentStacked".equals(barGrouping)) {
                    warn.accept("DOCX: a percent-stacked chart is read as stacked.");
                }
            }
            case "lineChart" -> kind = ChartKind.LINE;
            case "areaChart" -> {
                kind = ChartKind.AREA;
                String grouping = cval(plot, "grouping");
                stacked = "stacked".equals(grouping) || "percentStacked".equals(grouping);
            }
            case "pieChart", "doughnutChart" -> kind = ChartKind.PIE;
            case "scatterChart" -> kind = ChartKind.SCATTER;
            default -> {
                warn.accept("DOCX: the chart type 'c:" + plot.name().localName() + "' is not mapped when reading.");
                return null;
            }
        }

        List<ChartSeries> series = new ArrayList<>();
        List<String> categories = null;
        int index = 0;
        for (XElement ser : plot.elements(C.name("ser"))) {
            int thisIndex = index++;
            List<String> namePoints = points(budget, ser.element(C.name("tx")));
            String name = namePoints.isEmpty() || namePoints.get(0) == null ? "" : namePoints.get(0);
            List<Double> values = numbers(budget, ser.element(C.name(kind == ChartKind.SCATTER ? "yVal" : "val")));
            if (values.isEmpty()) {
                continue;
            }

            List<Double> xValues = kind == ChartKind.SCATTER ? numbers(budget, ser.element(C.name("xVal"))) : null;
            XElement cat = ser.element(C.name("cat"));
            if (categories == null && kind != ChartKind.SCATTER && cat != null) {
                categories = new ArrayList<>();
                for (String point : points(budget, cat)) {
                    categories.add(point != null ? point : "");
                }
            }

            Color color = seriesColor(ser, kind == ChartKind.LINE);
            if (Objects.equals(color, Chart.DEFAULT_PALETTE.get(thisIndex % Chart.DEFAULT_PALETTE.size()))) {
                color = null;
            }

            try {
                series.add(new ChartSeries(name, values, xValues != null && xValues.size() == values.size() ? xValues : null).withColor(color));
            } catch (IllegalArgumentException exception) {
                warn.accept("DOCX: a chart series with invalid values is not mapped when reading.");
                continue;
            }

            if (kind == ChartKind.PIE) {
                break;
            }
        }

        if (series.isEmpty()) {
            warn.accept("DOCX: a chart without values is not mapped when reading.");
            return null;
        }

        if (kind == ChartKind.SCATTER && series.stream().anyMatch(s -> s.xValues() == null)) {
            warn.accept("DOCX: a scatter series without x values is not mapped when reading.");
            return null;
        }

        List<XElement> valueAxes = plotArea.elements(C.name("valAx"));
        List<XElement> catAxes = plotArea.elements(C.name("catAx"));
        List<XElement> dateAxes = plotArea.elements(C.name("dateAx"));
        XElement categoryAxis = !catAxes.isEmpty() ? catAxes.get(0) : !dateAxes.isEmpty() ? dateAxes.get(0) : null;
        String categoryTitle;
        String valueTitle;
        XElement valueAxis;
        if (kind == ChartKind.SCATTER) {
            XElement x = valueAxes.stream().filter(a -> "b".equals(cval(a, "axPos"))).findFirst().orElse(valueAxes.isEmpty() ? null : valueAxes.get(0));
            XElement y = valueAxes.stream().filter(a -> a != x).findFirst().orElse(null);
            categoryTitle = title(x);
            valueTitle = title(y);
            valueAxis = y;
        } else {
            categoryTitle = title(categoryAxis);
            valueAxis = valueAxes.isEmpty() ? null : valueAxes.get(0);
            valueTitle = title(valueAxis);
        }

        XElement scaling = valueAxis != null ? valueAxis.element(C.name("scaling")) : null;
        Double minimum = number(cval(scaling, "min"));
        Double maximum = number(cval(scaling, "max"));

        ChartLegendPosition legend = ChartLegendPosition.NONE;
        XElement legendElement = chart.element(C.name("legend"));
        if (legendElement != null) {
            String position = cval(legendElement, "legendPos");
            position = position != null ? position : "r";
            legend = position.equals("r") || position.equals("tr") ? ChartLegendPosition.RIGHT : ChartLegendPosition.BOTTOM;
        }

        boolean titleDeleted = "1".equals(cval(chart, "autoTitleDeleted"));
        String chartTitle = titleDeleted ? null : title(chart);

        // The categories must cover the longest series; otherwise they are numbered.
        int longest = 0;
        for (ChartSeries s : series) {
            longest = Math.max(longest, s.values().size());
        }
        if (categories != null && categories.size() < longest) {
            categories = null;
        }

        try {
            return new Chart(kind, series, kind == ChartKind.SCATTER ? null : categories, width, height)
                    .withTitle(chartTitle)
                    .withLegend(legend)
                    .withCategoryAxisTitle(categoryTitle)
                    .withValueAxisTitle(valueTitle)
                    .withMinimum(minimum)
                    .withMaximum(maximum)
                    .withStacked(stacked)
                    .withAltText(Objects.equals(altText, chartTitle) ? null : altText);
        } catch (IllegalArgumentException exception) {
            warn.accept("DOCX: a chart with invalid data is not mapped when reading.");
            return null;
        }
    }

    private static Double number(String value) {
        Double number = NetFormat.tryParseDouble(value);
        return number != null && Double.isFinite(number) ? number : null;
    }

    /** The text of a {@code c:title} below the element (all runs, paragraphs joined by a space). */
    private static String title(XElement element) {
        XElement title = element != null ? element.element(C.name("title")) : null;
        XElement tx = title != null ? title.element(C.name("tx")) : null;
        XElement rich = tx != null ? tx.element(C.name("rich")) : null;
        if (rich == null) {
            return null;
        }

        List<String> paragraphs = new ArrayList<>();
        for (XElement p : rich.elements(A.name("p"))) {
            StringBuilder text = new StringBuilder();
            for (XElement t : p.descendants(A.name("t"))) {
                text.append(t.value());
            }
            paragraphs.add(text.toString());
        }
        String text = String.join(" ", paragraphs);
        return text.isEmpty() ? null : text;
    }

    /** The points of a literal or cached string/number list in index order; a gap is null. */
    private static List<String> points(ReaderGuard.ChartBudget budget, XElement element) {
        List<String> result = new ArrayList<>();
        if (element == null) {
            return result;
        }

        XElement direct = element.element(C.name("v"));
        if (element.name().localName().equals("tx") && direct != null) {
            result.add(direct.value());
            return result;
        }

        XElement list = null;
        for (XElement e : element.descendants()) {
            String local = e.name().localName();
            if (e.name().namespace().equals(C) && (local.equals("strCache") || local.equals("strLit") || local.equals("numCache") || local.equals("numLit"))) {
                list = e;
                break;
            }
        }
        if (list == null) {
            return result;
        }

        Integer declared = NetFormat.tryParseInt(cval(list, "ptCount"));
        int count = declared != null ? Math.clamp(declared, 0, 100_000) : 0;
        for (int i = 0; i < count; i++) {
            result.add(null);
        }

        for (XElement point : list.elements(C.name("pt"))) {
            Integer at = NetFormat.tryParseInt(point.attributeValue(XName.of("idx")));
            if (at == null || at < 0 || at >= 100_000) {
                continue;
            }

            while (result.size() <= at) {
                result.add(null);
            }

            XElement v = point.element(C.name("v"));
            result.set(at, v != null ? v.value() : null);
        }

        budget.take(result.size());
        return result;
    }

    private static List<Double> numbers(ReaderGuard.ChartBudget budget, XElement element) {
        List<Double> result = new ArrayList<>();
        for (String point : points(budget, element)) {
            Double number = number(point);
            result.add(number != null ? number : 0);
        }
        return result;
    }

    private static Color hex(XElement properties, boolean useLine) {
        XElement parent = useLine ? (properties != null ? properties.element(A.name("ln")) : null) : properties;
        XElement fill = parent != null ? parent.element(A.name("solidFill")) : null;
        XElement srgb = fill != null ? fill.element(A.name("srgbClr")) : null;
        String value = srgb != null ? srgb.attributeValue(XName.of("val")) : null;
        return value != null ? Color.tryParseHex(value).orElse(null) : null;
    }

    /** The solid color of a series: the line for a line chart, else the fill, else the marker fill. */
    private static Color seriesColor(XElement series, boolean line) {
        XElement properties = series.element(C.name("spPr"));
        XElement markerElement = series.element(C.name("marker"));
        XElement marker = markerElement != null ? markerElement.element(C.name("spPr")) : null;
        Color own = hex(properties, line);
        return own != null ? own : hex(marker, false);
    }
}
