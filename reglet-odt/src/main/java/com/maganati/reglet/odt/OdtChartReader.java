package com.maganati.reglet.odt;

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
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Reads an ODF chart sub-document ({@code office:chart} with {@code chart:chart} and its local table) into a
 * {@link Chart} (ADR-0025). Values come from the local table through the cell ranges of the series; cell addresses are
 * read in the forms ODF and LibreOffice write ({@code local-table.$B$2:.$B$5}, {@code B2:B5}, {@code .B2:.B5}).
 */
final class OdtChartReader {
    private static final XNamespace CHART = XNamespace.get(OdtCharts.CHART_NS);
    private static final XNamespace TABLE = XNamespace.get(OdtNamespaces.TABLE);
    private static final XNamespace OFFICE = XNamespace.get(OdtNamespaces.OFFICE);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);
    private static final XNamespace DRAW = XNamespace.get(OdtNamespaces.DRAW);
    private static final XNamespace SVG = XNamespace.get(OdtNamespaces.SVG);
    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);

    private record Cell(String text, Double number) {
        static final Cell DEFAULT = new Cell(null, null);
    }

    private record StyleProperties(XElement chart, XElement graphic) {}

    private record Address(int column, int row) {}

    private OdtChartReader() {}

    static boolean isChart(XElement content) {
        XElement body = content.element(OFFICE.name("body"));
        return body != null && body.element(OFFICE.name("chart")) != null;
    }

    static Chart read(XElement content, Length width, Length height, String altText, ReaderGuard.ChartBudget budget, Consumer<String> warn) {
        try {
            return readChart(content, width, height, altText, budget, warn);
        } catch (DocumentValidationException exception) {
            warn.accept("ODT: a chart above the data point limit of the document is not mapped when reading.");
            return null;
        }
    }

    private static String attribute(XElement element, XNamespace ns, String name) {
        return element == null ? null : element.attributeValue(ns.name(name));
    }

    private static Chart readChart(XElement content, Length width, Length height, String altText, ReaderGuard.ChartBudget budget, Consumer<String> warn) {
        XElement officeBody = content.element(OFFICE.name("body"));
        XElement body = officeBody != null ? officeBody.element(OFFICE.name("chart")) : null;
        XElement root = body != null ? body.element(CHART.name("chart")) : null;
        XElement plot = root != null ? root.element(CHART.name("plot-area")) : null;
        if (plot == null) {
            warn.accept("ODT: a chart object without a plot area is not mapped when reading.");
            return null;
        }

        Map<String, StyleProperties> styles = automaticStyles(content);
        List<XElement> tables = root.descendants(TABLE.name("table"));
        List<List<Cell>> grid = readTable(budget, tables.isEmpty() ? null : tables.get(0));
        String chartClass = attribute(root, CHART, "class");
        String plotStyle = attribute(plot, CHART, "style-name");
        XElement plotProperties = properties(styles, plotStyle != null ? plotStyle : attribute(root, CHART, "style-name"));

        ChartKind kind;
        switch (chartClass == null ? "" : chartClass) {
            case "chart:bar" -> kind = "true".equals(attribute(plotProperties, CHART, "vertical")) ? ChartKind.BAR : ChartKind.COLUMN;
            case "chart:line" -> kind = ChartKind.LINE;
            case "chart:area" -> kind = ChartKind.AREA;
            case "chart:circle" -> kind = ChartKind.PIE;
            case "chart:scatter" -> kind = ChartKind.SCATTER;
            default -> {
                warn.accept("ODT: the chart class '" + chartClass + "' is not mapped when reading.");
                return null;
            }
        }

        boolean stacked = "true".equals(attribute(plotProperties, CHART, "stacked"));
        List<ChartSeries> series = new ArrayList<>();
        int index = 0;
        for (XElement element : plot.elements(CHART.name("series"))) {
            int thisIndex = index++;
            String valuesRange = attribute(element, CHART, "values-cell-range-address");
            List<Cell> valueCells = valuesRange != null ? cells(budget, grid, valuesRange) : null;
            if (valueCells == null || valueCells.isEmpty()) {
                continue;
            }

            List<Double> values = new ArrayList<>();
            for (Cell cell : valueCells) {
                values.add(cell.number() != null ? cell.number() : 0.0);
            }
            String label = attribute(element, CHART, "label-cell-address");
            String name = "";
            if (label != null) {
                List<Cell> labelCells = cells(budget, grid, label);
                String text = labelCells != null && !labelCells.isEmpty() ? labelCells.get(0).text() : null;
                name = text != null ? text : "";
            }
            List<Double> xValues = null;
            if (kind == ChartKind.SCATTER) {
                String domain = attribute(element.element(CHART.name("domain")), TABLE, "cell-range-address");
                List<Cell> xs = domain != null ? cells(budget, grid, domain) : null;
                if (xs != null && xs.size() == values.size()) {
                    xValues = new ArrayList<>();
                    for (Cell cell : xs) {
                        xValues.add(cell.number() != null ? cell.number() : 0.0);
                    }
                } else {
                    continue;
                }
            }

            XElement graphic = null;
            String styleName = attribute(element, CHART, "style-name");
            if (styleName != null && styles.containsKey(styleName)) {
                graphic = styles.get(styleName).graphic();
            }

            String colorText = kind == ChartKind.LINE ? attribute(graphic, SVG, "stroke-color") : null;
            if (colorText == null) {
                colorText = attribute(graphic, DRAW, "fill-color");
            }
            if (colorText == null) {
                colorText = attribute(graphic, SVG, "stroke-color");
            }
            Color color = colorText != null && colorText.startsWith("#") ? Color.tryParseHex(colorText).orElse(null) : null;
            if (color != null && color.equals(Chart.DEFAULT_PALETTE.get(thisIndex % Chart.DEFAULT_PALETTE.size()))) {
                color = null;
            }

            try {
                series.add(new ChartSeries(name, values, xValues).withColor(color));
            } catch (IllegalArgumentException exception) {
                continue;
            }

            if (kind == ChartKind.PIE) {
                break;
            }
        }

        if (series.isEmpty()) {
            warn.accept("ODT: a chart without values is not mapped when reading.");
            return null;
        }

        // Categories: the categories element of the x axis, else of the plot area (a pie).
        List<String> categories = null;
        List<XElement> axes = plot.elements(CHART.name("axis"));
        XElement xAxis = axes.stream().filter(a -> "x".equals(attribute(a, CHART, "dimension"))).findFirst().orElse(null);
        XElement categoryElement = xAxis != null && xAxis.element(CHART.name("categories")) != null ? xAxis.element(CHART.name("categories"))
                : plot.element(CHART.name("categories"));
        String categoryRange = attribute(categoryElement, TABLE, "cell-range-address");
        if (kind != ChartKind.SCATTER && categoryRange != null) {
            List<Cell> found = cells(budget, grid, categoryRange);
            if (found != null) {
                categories = new ArrayList<>();
                for (Cell cell : found) {
                    categories.add(cell.text() != null ? cell.text() : "");
                }
            }
        }

        int longest = series.stream().mapToInt(s -> s.values().size()).max().orElse(0);
        if (categories != null && categories.size() < longest) {
            categories = null;
        }

        XElement yAxis = axes.stream().filter(a -> "y".equals(attribute(a, CHART, "dimension"))).findFirst().orElse(null);
        XElement yProperties = properties(styles, attribute(yAxis, CHART, "style-name"));

        ChartLegendPosition legend = ChartLegendPosition.NONE;
        XElement legendElement = root.element(CHART.name("legend"));
        if (legendElement != null) {
            String position = attribute(legendElement, CHART, "legend-position");
            position = position != null ? position : "end";
            legend = position.equals("end") || position.equals("right") ? ChartLegendPosition.RIGHT : ChartLegendPosition.BOTTOM;
        }

        String chartTitle = title(root);
        try {
            return new Chart(kind, series, kind == ChartKind.SCATTER ? null : categories, width, height)
                    .withTitle(chartTitle)
                    .withLegend(legend)
                    .withCategoryAxisTitle(title(xAxis))
                    .withValueAxisTitle(title(yAxis))
                    .withMinimum(limit(yProperties, "minimum"))
                    .withMaximum(limit(yProperties, "maximum"))
                    .withStacked(stacked)
                    .withAltText(altText != null && altText.equals(chartTitle) ? null : altText);
        } catch (IllegalArgumentException exception) {
            warn.accept("ODT: a chart with invalid data is not mapped when reading.");
            return null;
        }
    }

    private static XElement properties(Map<String, StyleProperties> styles, String name) {
        return name != null && styles.containsKey(name) ? styles.get(name).chart() : null;
    }

    private static Double limit(XElement properties, String name) {
        Double value = NetFormat.tryParseDouble(attribute(properties, CHART, name));
        return value != null && Double.isFinite(value) ? value : null;
    }

    private static String title(XElement element) {
        XElement title = element != null ? element.element(CHART.name("title")) : null;
        if (title == null) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        for (XElement paragraph : title.elements(TEXT.name("p"))) {
            parts.add(paragraph.value());
        }
        String value = String.join(" ", parts);
        return value.isEmpty() ? null : value;
    }

    private static Map<String, StyleProperties> automaticStyles(XElement content) {
        Map<String, StyleProperties> result = new HashMap<>();
        for (XElement container : content.elements(OFFICE.name("automatic-styles"))) {
            for (XElement style : container.elements(STYLE.name("style"))) {
                String name = style.attributeValue(STYLE.name("name"));
                if (name != null) {
                    result.put(name, new StyleProperties(style.element(STYLE.name("chart-properties")), style.element(STYLE.name("graphic-properties"))));
                }
            }
        }
        return result;
    }

    /** The local table as rows of cells (repeated cells and rows expanded, bounded). */
    private static List<List<Cell>> readTable(ReaderGuard.ChartBudget budget, XElement table) {
        List<List<Cell>> rows = new ArrayList<>();
        if (table == null) {
            return rows;
        }

        for (XElement row : table.descendants(TABLE.name("table-row"))) {
            List<Cell> cells = new ArrayList<>();
            for (XElement cell : row.elements()) {
                if (cell.name() != TABLE.name("table-cell") && cell.name() != TABLE.name("covered-table-cell")) {
                    continue;
                }
                Integer parsed = NetFormat.tryParseInt(cell.attributeValue(TABLE.name("number-columns-repeated")));
                int repeats = parsed != null ? Math.min(parsed, 256) : 1;
                List<String> texts = new ArrayList<>();
                for (XElement paragraph : cell.elements(TEXT.name("p"))) {
                    texts.add(paragraph.value());
                }
                String text = String.join("\n", texts);
                Double value = NetFormat.tryParseDouble(cell.attributeValue(OFFICE.name("value")));
                Double number = value != null && Double.isFinite(value) ? value : null;
                budget.take(Math.max(repeats, 1));
                for (int i = 0; i < Math.max(repeats, 1); i++) {
                    cells.add(new Cell(text.isEmpty() ? null : text, number));
                }
            }

            Integer rowParsed = NetFormat.tryParseInt(row.attributeValue(TABLE.name("number-rows-repeated")));
            int rowRepeats = rowParsed != null ? Math.min(rowParsed, 256) : 1;
            for (int i = 0; i < Math.max(rowRepeats, 1) && rows.size() < 100_000; i++) {
                rows.add(cells);
            }
        }
        return rows;
    }

    private static Address parse(String part) {
        String text = part.replace("$", "");
        int dot = text.lastIndexOf('.');
        if (dot >= 0) {
            text = text.substring(dot + 1);
        }
        int length = 0;
        while (length < text.length() && ((text.charAt(length) >= 'A' && text.charAt(length) <= 'Z') || (text.charAt(length) >= 'a' && text.charAt(length) <= 'z'))) {
            length++;
        }
        String letters = text.substring(0, length);
        Integer row = NetFormat.tryParseInt(text.substring(length));
        if (letters.isEmpty() || letters.length() > 3 || row == null || row < 1) {
            return null;
        }
        int column = 0;
        for (char letter : letters.toUpperCase(Locale.ROOT).toCharArray()) {
            column = column * 26 + letter - 64;
        }
        return new Address(column - 1, row - 1);
    }

    /** "local-table.$B$2:.$B$5", "B2:B5", ".B2:.B5", "local-table.B2" → the cells in column order. */
    private static List<Cell> cells(ReaderGuard.ChartBudget budget, List<List<Cell>> grid, String address) {
        String[] parts = address.split(":", -1);
        Address first = parse(parts[0]);
        Address last = first == null ? null : parts.length > 1 ? parse(parts[1]) : first;
        if (first == null || last == null) {
            return null;
        }

        List<Cell> result = new ArrayList<>();
        for (int column = Math.min(first.column(), last.column()); column <= Math.max(first.column(), last.column()); column++) {
            for (int row = Math.min(first.row(), last.row()); row <= Math.max(first.row(), last.row()); row++) {
                if (result.size() == 100_000) {
                    return null;
                }
                result.add(row < grid.size() && column < grid.get(row).size() ? grid.get(row).get(column) : Cell.DEFAULT);
            }
        }

        budget.take(result.size());
        return result;
    }
}
