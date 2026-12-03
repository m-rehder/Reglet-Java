package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.internal.BlockScan;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * {@link Chart} as an ODF chart object (ADR-0025): {@code draw:object} in a frame, the chart itself is a sub-document
 * {@code Object N/content.xml} with {@code chart:chart} and a local table that holds the values.
 */
final class OdtCharts {
    static final String CHART_NS = "urn:oasis:names:tc:opendocument:xmlns:chart:1.0";
    private static final String CHART_MEDIA_TYPE = "application/vnd.oasis.opendocument.chart";

    private OdtCharts() {}

    /** The charts of the body in document order (also in tables, lists and text boxes) with their object names. */
    static Map<Chart, String> collect(PortableDocument document) {
        Map<Chart, String> ids = new LinkedHashMap<>();
        for (Section section : document.sections()) {
            for (Chart chart : enumerate(Chart.class, section.blocks())) {
                ids.put(chart, "Object " + (ids.size() + 1));
            }
        }
        return ids;
    }

    /** All blocks of the type in document order (also in tables, lists, text boxes and diagrams). */
    static <T extends Block> List<T> enumerate(Class<T> type, List<? extends Block> blocks) {
        return BlockScan.enumerate(type, blocks, block -> block instanceof ShapeGroup diagram ? OdtDiagrams.content(diagram) : null);
    }

    static boolean hasChart(List<Block> blocks) {
        return !enumerate(Chart.class, blocks).isEmpty();
    }

    static void writeParts(OdtPackageWriter packageWriter, Map<Chart, String> charts, InvalidXmlCharacterBehavior xmlBehavior) {
        charts.forEach((chart, name) -> {
            packageWriter.addDirectoryEntry(name, CHART_MEDIA_TYPE);
            packageWriter.addXmlPart(name + "/content.xml", writer -> writeContent(writer, chart, xmlBehavior));
        });
    }

    private static String cm(Length length) {
        return NetFormat.fixed(length.points() / 72 * 2.54, 4) + "cm";
    }

    private static String hex(Color color) {
        return String.format("#%02x%02x%02x", color.red(), color.green(), color.blue());
    }

    private static String num(double value) {
        return NetFormat.roundTrip(value);
    }

    /** The paragraph with the frame and the object. */
    static void writePlacement(XmlWriter writer, Chart chart, String objectName, InvalidXmlCharacterBehavior xmlBehavior) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeStartElement("draw", "frame", OdtNamespaces.DRAW);
        writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, "Chart " + objectName.substring("Object ".length()));
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, "as-char");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, cm(chart.width()));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, cm(chart.height()));
        writer.writeStartElement("draw", "object", OdtNamespaces.DRAW);
        writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, "./" + objectName);
        writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
        writer.writeAttributeString("xlink", "show", OdtNamespaces.XLINK, "embed");
        writer.writeAttributeString("xlink", "actuate", OdtNamespaces.XLINK, "onLoad");
        writer.writeEndElement();
        String alt = chart.altText() != null ? chart.altText() : chart.title();
        if (alt != null && !alt.isEmpty()) {
            writer.writeElementString("svg", "title", OdtNamespaces.SVG, XmlText.clean(alt, xmlBehavior));
        }
        writer.writeEndElement();
        writer.writeEndElement();
    }

    // A … Z, AA … AZ, BA …: the reader takes up to three letters.
    private static String column(int index) {
        return (index < 26 ? "" : column((index / 26) - 1)) + (char) ('A' + (index % 26));
    }

    // The address form of ODF: absolute, the table name only before the first cell ("local-table.$B$2:.$B$5").
    private static String range(int firstColumn, int firstRow, int lastColumn, int lastRow) {
        return "local-table.$" + column(firstColumn) + "$" + firstRow + ":.$" + column(lastColumn) + "$" + lastRow;
    }

    private static String cell(int column, int row) {
        return "local-table.$" + column(column) + "$" + row;
    }

    private static void writeContent(XmlWriter writer, Chart chart, InvalidXmlCharacterBehavior xmlBehavior) {
        UnaryOperator<String> clean = text -> XmlText.clean(text, xmlBehavior);
        ChartKind kind = chart.kind();
        boolean scatter = kind == ChartKind.SCATTER;
        boolean pie = kind == ChartKind.PIE;
        int count = chart.series().stream().mapToInt(series -> series.values().size()).max().orElseThrow();
        int seriesCount = chart.series().size();
        List<String> categories = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            categories.add(chart.categories() != null && i < chart.categories().size() ? chart.categories().get(i) : Integer.toString(i + 1));
        }

        // Local table: scatter has an x and a y column per series, the others one category column and one per series.
        int columns = scatter ? 2 * seriesCount : 1 + seriesCount;

        writer.writeStartElement("office", "document-content", OdtNamespaces.OFFICE);
        writer.writeAttributeString("office", "version", OdtNamespaces.OFFICE, "1.3");

        // Automatic styles: the chart, the axes and one per series (the pie colors its slices).
        writer.writeStartElement("office", "automatic-styles", OdtNamespaces.OFFICE);
        style(writer, "chart", null, w -> {
            w.writeAttributeString("chart", "stacked", CHART_NS,
                    chart.stacked() && (kind == ChartKind.COLUMN || kind == ChartKind.BAR || kind == ChartKind.AREA) ? "true" : "false");
            w.writeAttributeString("chart", "vertical", CHART_NS, kind == ChartKind.BAR ? "true" : "false");
            w.writeAttributeString("chart", "symbol-type", CHART_NS, kind == ChartKind.LINE || kind == ChartKind.SCATTER ? "automatic" : "none");
            w.writeAttributeString("chart", "include-hidden-cells", CHART_NS, "false");
            w.writeAttributeString("chart", "series-source", CHART_NS, "columns");
        });
        for (int i = 0; i < seriesCount; i++) {
            String color = hex(chart.seriesColor(i));
            style(writer, "ser" + i, w -> {
                if (kind == ChartKind.LINE) {
                    w.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "solid");
                    w.writeAttributeString("svg", "stroke-width", OdtNamespaces.SVG, "0.07cm");
                    w.writeAttributeString("svg", "stroke-color", OdtNamespaces.SVG, color);
                } else if (scatter) {
                    w.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "none");
                    w.writeAttributeString("draw", "fill-color", OdtNamespaces.DRAW, color);
                } else {
                    w.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "none");
                    w.writeAttributeString("draw", "fill", OdtNamespaces.DRAW, "solid");
                    w.writeAttributeString("draw", "fill-color", OdtNamespaces.DRAW, color);
                }
            }, w -> {
                if (kind == ChartKind.LINE || kind == ChartKind.SCATTER) {
                    w.writeAttributeString("chart", "symbol-type", CHART_NS, "automatic");
                }
            });
        }

        if (pie) {
            for (int i = 0; i < count; i++) {
                String color = hex(Chart.DEFAULT_PALETTE.get(i % Chart.DEFAULT_PALETTE.size()));
                style(writer, "pt" + i, w -> {
                    w.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "none");
                    w.writeAttributeString("draw", "fill", OdtNamespaces.DRAW, "solid");
                    w.writeAttributeString("draw", "fill-color", OdtNamespaces.DRAW, color);
                }, w -> w.writeAttributeString("chart", "data-label-number", CHART_NS, "percentage"));
            }
        }

        style(writer, "wall", w -> {
            w.writeAttributeString("draw", "stroke", OdtNamespaces.DRAW, "none");
            w.writeAttributeString("draw", "fill", OdtNamespaces.DRAW, "none");
        }, null);
        style(writer, "axisX", null, w -> {
            w.writeAttributeString("chart", "display-label", CHART_NS, "true");
            if (kind == ChartKind.BAR) {
                w.writeAttributeString("chart", "reverse-direction", CHART_NS, "true");
            }
        });
        style(writer, "axisY", null, w -> {
            w.writeAttributeString("chart", "display-label", CHART_NS, "true");
            if (chart.minimum() != null) {
                w.writeAttributeString("chart", "minimum", CHART_NS, num(chart.minimum()));
            }
            if (chart.maximum() != null) {
                w.writeAttributeString("chart", "maximum", CHART_NS, num(chart.maximum()));
            }
        });
        writer.writeEndElement();

        writer.writeStartElement("office", "body", OdtNamespaces.OFFICE);
        writer.writeStartElement("office", "chart", OdtNamespaces.OFFICE);
        writer.writeStartElement("chart", "chart", CHART_NS);
        writer.writeAttributeString("chart", "class", CHART_NS, "chart:" + switch (kind) {
            case COLUMN, BAR -> "bar";
            case LINE -> "line";
            case AREA -> "area";
            case PIE -> "circle";
            default -> "scatter";
        });
        writer.writeAttributeString("chart", "style-name", CHART_NS, "chart");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, cm(chart.width()));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, cm(chart.height()));

        if (chart.title() != null && !chart.title().isEmpty()) {
            writer.writeStartElement("chart", "title", CHART_NS);
            writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
            writer.writeString(clean.apply(chart.title()));
            writer.writeEndElement();
            writer.writeEndElement();
        }

        String firstName = chart.series().get(0).name();
        boolean hasLegend = chart.legend() != ChartLegendPosition.NONE && (pie || seriesCount > 1 || (firstName != null && !firstName.isEmpty()));
        if (hasLegend) {
            writer.writeStartElement("chart", "legend", CHART_NS);
            writer.writeAttributeString("chart", "legend-position", CHART_NS, chart.legend() == ChartLegendPosition.RIGHT ? "end" : "bottom");
            writer.writeEndElement();
        }

        writer.writeStartElement("chart", "plot-area", CHART_NS);
        writer.writeAttributeString("chart", "style-name", CHART_NS, "chart");
        writer.writeAttributeString("table", "cell-range-address", OdtNamespaces.TABLE, range(0, 1, columns - 1, count + 1));
        writer.writeAttributeString("chart", "data-source-has-labels", CHART_NS, "both");

        if (!pie) {
            axis(writer, "x", "axisX", chart.categoryAxisTitle(), scatter ? null : range(0, 2, 0, count + 1), clean, false);
            axis(writer, "y", "axisY", chart.valueAxisTitle(), null, clean, true);
        } else {
            // The slice names come from the categories of the first column; the schema keeps them in an x axis
            // (before the series), as LibreOffice writes a pie chart.
            writer.writeStartElement("chart", "axis", CHART_NS);
            writer.writeAttributeString("chart", "dimension", CHART_NS, "x");
            writer.writeAttributeString("chart", "name", CHART_NS, "primary-x");
            writer.writeStartElement("chart", "categories", CHART_NS);
            writer.writeAttributeString("table", "cell-range-address", OdtNamespaces.TABLE, range(0, 2, 0, count + 1));
            writer.writeEndElement();
            writer.writeEndElement();
        }

        for (int s = 0; s < seriesCount; s++) {
            int valueColumn = scatter ? 2 * s + 1 : 1 + s;
            int points = chart.series().get(s).values().size();
            writer.writeStartElement("chart", "series", CHART_NS);
            writer.writeAttributeString("chart", "style-name", CHART_NS, "ser" + s);
            writer.writeAttributeString("chart", "values-cell-range-address", CHART_NS, range(valueColumn, 2, valueColumn, points + 1));
            writer.writeAttributeString("chart", "label-cell-address", CHART_NS, cell(valueColumn, 1));
            writer.writeAttributeString("chart", "attached-axis", CHART_NS, "primary-y");
            if (pie) {
                writer.writeAttributeString("chart", "class", CHART_NS, "chart:circle");
                for (int i = 0; i < count; i++) {
                    writer.writeStartElement("chart", "data-point", CHART_NS);
                    writer.writeAttributeString("chart", "style-name", CHART_NS, "pt" + i);
                    writer.writeEndElement();
                }
            }

            if (scatter) {
                writer.writeStartElement("chart", "domain", CHART_NS);
                writer.writeAttributeString("table", "cell-range-address", OdtNamespaces.TABLE, range(2 * s, 2, 2 * s, points + 1));
                writer.writeEndElement();
            }

            writer.writeEndElement();
        }

        if (!pie) {
            writer.writeStartElement("chart", "wall", CHART_NS);
            writer.writeAttributeString("chart", "style-name", CHART_NS, "wall");
            writer.writeEndElement();
        }

        writer.writeEndElement(); // plot-area

        // The values themselves.
        writer.writeStartElement("table", "table", OdtNamespaces.TABLE);
        writer.writeAttributeString("table", "name", OdtNamespaces.TABLE, "local-table");
        writer.writeStartElement("table", "table-header-columns", OdtNamespaces.TABLE);
        writer.writeElementString("table", "table-column", OdtNamespaces.TABLE, null);
        writer.writeEndElement();
        writer.writeStartElement("table", "table-columns", OdtNamespaces.TABLE);
        writer.writeStartElement("table", "table-column", OdtNamespaces.TABLE);
        writer.writeAttributeString("table", "number-columns-repeated", OdtNamespaces.TABLE, Integer.toString(Math.max(1, columns - 1)));
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("table", "table-header-rows", OdtNamespaces.TABLE);
        writer.writeStartElement("table", "table-row", OdtNamespaces.TABLE);
        if (scatter) {
            for (ChartSeries series : chart.series()) {
                stringCell(writer, "x", clean);
                stringCell(writer, series.name(), clean);
            }
        } else {
            writer.writeElementString("table", "table-cell", OdtNamespaces.TABLE, null);
            for (ChartSeries series : chart.series()) {
                stringCell(writer, series.name(), clean);
            }
        }
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("table", "table-rows", OdtNamespaces.TABLE);
        for (int i = 0; i < count; i++) {
            writer.writeStartElement("table", "table-row", OdtNamespaces.TABLE);
            if (scatter) {
                for (ChartSeries series : chart.series()) {
                    numberCell(writer, i < series.values().size() ? series.xValues().get(i) : null);
                    numberCell(writer, i < series.values().size() ? series.values().get(i) : null);
                }
            } else {
                stringCell(writer, categories.get(i), clean);
                for (ChartSeries series : chart.series()) {
                    numberCell(writer, i < series.values().size() ? (Double) (pie ? Math.max(0, series.values().get(i)) : series.values().get(i)) : null);
                }
            }
            writer.writeEndElement();
        }
        writer.writeEndElement();
        writer.writeEndElement(); // table
        writer.writeEndElement(); // chart:chart
        writer.writeEndElement(); // office:chart
        writer.writeEndElement(); // office:body
        writer.writeEndElement(); // document-content
    }

    private static void style(XmlWriter writer, String name, Consumer<XmlWriter> graphic, Consumer<XmlWriter> chart) {
        writer.writeStartElement("style", "style", OdtNamespaces.STYLE);
        writer.writeAttributeString("style", "name", OdtNamespaces.STYLE, name);
        writer.writeAttributeString("style", "family", OdtNamespaces.STYLE, "chart");
        if (chart != null) {
            writer.writeStartElement("style", "chart-properties", OdtNamespaces.STYLE);
            chart.accept(writer);
            writer.writeEndElement();
        }
        if (graphic != null) {
            writer.writeStartElement("style", "graphic-properties", OdtNamespaces.STYLE);
            graphic.accept(writer);
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void axis(XmlWriter writer, String dimension, String style, String title, String categories,
            UnaryOperator<String> clean, boolean grid) {
        writer.writeStartElement("chart", "axis", CHART_NS);
        writer.writeAttributeString("chart", "dimension", CHART_NS, dimension);
        writer.writeAttributeString("chart", "name", CHART_NS, "primary-" + dimension);
        writer.writeAttributeString("chart", "style-name", CHART_NS, style);
        if (title != null && !title.isEmpty()) {
            writer.writeStartElement("chart", "title", CHART_NS);
            writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
            writer.writeString(clean.apply(title));
            writer.writeEndElement();
            writer.writeEndElement();
        }
        if (categories != null) {
            writer.writeStartElement("chart", "categories", CHART_NS);
            writer.writeAttributeString("table", "cell-range-address", OdtNamespaces.TABLE, categories);
            writer.writeEndElement();
        }
        if (grid) {
            writer.writeStartElement("chart", "grid", CHART_NS);
            writer.writeAttributeString("chart", "class", CHART_NS, "major");
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }

    private static void stringCell(XmlWriter writer, String text, UnaryOperator<String> clean) {
        writer.writeStartElement("table", "table-cell", OdtNamespaces.TABLE);
        writer.writeAttributeString("office", "value-type", OdtNamespaces.OFFICE, "string");
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeString(clean.apply(text));
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void numberCell(XmlWriter writer, Double value) {
        writer.writeStartElement("table", "table-cell", OdtNamespaces.TABLE);
        if (value != null) {
            writer.writeAttributeString("office", "value-type", OdtNamespaces.OFFICE, "float");
            writer.writeAttributeString("office", "value", OdtNamespaces.OFFICE, num(value));
            writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
            writer.writeString(num(value));
            writer.writeEndElement();
        }
        writer.writeEndElement();
    }
}
