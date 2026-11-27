package com.maganati.reglet.docx;

import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.Color;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link Chart} as a native DrawingML chart (ADR-0025): an inline {@code c:chart} in the body and a chart part
 * {@code word/charts/chartN.xml} that holds the values as literals. There is no embedded workbook, so Word shows the
 * chart but cannot edit its data.
 */
final class DocxCharts {
    static final String CHART_NAMESPACE = "http://schemas.openxmlformats.org/drawingml/2006/chart";
    static final String CHART_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/chart";
    static final String CHART_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.drawingml.chart+xml";
    private static final String DRAWING_MAIN = DocxConstants.DRAWING_MAIN_NAMESPACE;
    private static final String RELATIONSHIPS_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private DocxCharts() {}

    /** The paragraph with the inline chart that points at the relationship. */
    static void writeInline(XmlWriter writer, Chart chart, String relationshipId, int drawingId, InvalidXmlCharacterBehavior xmlBehavior, long availableWidth) {
        // A chart wider than the text area (a table cell) is scaled down with its proportions.
        double scale = Math.min(1, availableWidth / 20.0 / chart.width().points());
        Length width = Length.fromPoints(chart.width().points() * scale);
        Length height = Length.fromPoints(chart.height().points() * scale);
        String wml = DocxConstants.WORDPROCESSING_ML;
        String wp = DocxConstants.DRAWING_WORDPROCESSING_NAMESPACE;
        writer.writeStartElement("w", "p", wml);
        writer.writeStartElement("w", "r", wml);
        writer.writeStartElement("w", "drawing", wml);
        writer.writeStartElement("wp", "inline", wp);
        for (String distance : new String[] { "distT", "distB", "distL", "distR" }) {
            writer.writeAttributeString(distance, "0");
        }

        writer.writeStartElement("wp", "extent", wp);
        writer.writeAttributeString("cx", Long.toString(DocxUnits.emu(width.points())));
        writer.writeAttributeString("cy", Long.toString(DocxUnits.emu(height.points())));
        writer.writeEndElement();
        writer.writeStartElement("wp", "effectExtent", wp);
        for (String side : new String[] { "l", "t", "r", "b" }) {
            writer.writeAttributeString(side, "0");
        }
        writer.writeEndElement();
        writer.writeStartElement("wp", "docPr", wp);
        writer.writeAttributeString("id", Integer.toString(drawingId));
        writer.writeAttributeString("name", "Chart " + drawingId);
        String alt = chart.altText() != null ? chart.altText() : chart.title();
        if (alt != null && !alt.isEmpty()) {
            writer.writeAttributeString("descr", XmlText.clean(alt, xmlBehavior));
        }
        writer.writeEndElement();
        writer.writeElementString("wp", "cNvGraphicFramePr", wp, null);
        writer.writeStartElement("a", "graphic", DRAWING_MAIN);
        writer.writeStartElement("a", "graphicData", DRAWING_MAIN);
        writer.writeAttributeString("uri", CHART_NAMESPACE);
        writer.writeStartElement("c", "chart", CHART_NAMESPACE);
        writer.writeAttributeString("r", "id", RELATIONSHIPS_NAMESPACE, relationshipId);
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement();
        writer.writeEndElement(); // inline
        writer.writeEndElement(); // drawing
        writer.writeEndElement(); // r
        writer.writeEndElement(); // p
    }

    /** Writes the chart part. */
    static void writePart(XmlWriter writer, Chart chart, InvalidXmlCharacterBehavior xmlBehavior) {
        new PartWriter(writer, chart, xmlBehavior).write();
    }

    private static final class PartWriter {
        private static final String C = CHART_NAMESPACE;
        private static final String A = DRAWING_MAIN;

        private final XmlWriter writer;
        private final Chart chart;
        private final InvalidXmlCharacterBehavior xmlBehavior;

        PartWriter(XmlWriter writer, Chart chart, InvalidXmlCharacterBehavior xmlBehavior) {
            this.writer = writer;
            this.chart = chart;
            this.xmlBehavior = xmlBehavior;
        }

        private static String hex(Color color) {
            return color.toString().substring(1);
        }

        private static String num(double value) {
            return NetFormat.roundTrip(value);
        }

        private String clean(String text) {
            return XmlText.clean(text, xmlBehavior);
        }

        private void val(String element, String value) {
            writer.writeStartElement("c", element, C);
            writer.writeAttributeString("val", value);
            writer.writeEndElement();
        }

        void write() {
            writer.writeStartElement("c", "chartSpace", C);
            writer.writeAttributeString("xmlns", "a", null, A);
            writer.writeAttributeString("xmlns", "r", null, RELATIONSHIPS_NAMESPACE);
            val("roundedCorners", "0");
            writer.writeStartElement("c", "chart", C);
            boolean titled = chart.title() != null && !chart.title().isEmpty();
            if (titled) {
                title(chart.title(), true);
            }

            val("autoTitleDeleted", titled ? "0" : "1");
            writer.writeStartElement("c", "plotArea", C);
            writer.writeElementString("c", "layout", C, null);
            switch (chart.kind()) {
                case COLUMN, BAR -> bars();
                case LINE -> lines();
                case AREA -> areas();
                case PIE -> pie();
                default -> scatter();
            }

            if (chart.kind() != ChartKind.PIE) {
                axes();
            }

            writer.writeEndElement(); // plotArea
            if (hasLegend()) {
                writer.writeStartElement("c", "legend", C);
                val("legendPos", chart.legend() == ChartLegendPosition.RIGHT ? "r" : "b");
                val("overlay", "0");
                writer.writeEndElement();
            }

            val("plotVisOnly", "1");
            val("dispBlanksAs", "gap");
            writer.writeEndElement(); // chart

            // The text of the axes and the legend is 9 pt like in the PDF.
            writer.writeStartElement("c", "txPr", C);
            writer.writeElementString("a", "bodyPr", A, null);
            writer.writeElementString("a", "lstStyle", A, null);
            writer.writeStartElement("a", "p", A);
            writer.writeStartElement("a", "pPr", A);
            writer.writeStartElement("a", "defRPr", A);
            writer.writeAttributeString("sz", "900");
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeStartElement("a", "endParaRPr", A);
            writer.writeAttributeString("lang", "en-US");
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement(); // chartSpace
        }

        // As in the PDF: a single unnamed series needs no legend, a pie always names its slices.
        private boolean hasLegend() {
            String firstName = chart.series().get(0).name();
            return chart.legend() != ChartLegendPosition.NONE
                    && (chart.kind() == ChartKind.PIE || chart.series().size() > 1 || (firstName != null && !firstName.isEmpty()));
        }

        private void title(String text, boolean main) {
            writer.writeStartElement("c", "title", C);
            writer.writeStartElement("c", "tx", C);
            writer.writeStartElement("c", "rich", C);
            writer.writeElementString("a", "bodyPr", A, null);
            writer.writeStartElement("a", "p", A);
            writer.writeStartElement("a", "r", A);
            writer.writeStartElement("a", "rPr", A);
            writer.writeAttributeString("lang", "en-US");
            writer.writeAttributeString("sz", main ? "1200" : "900");
            writer.writeAttributeString("b", "1");
            writer.writeEndElement();
            writer.writeElementString("a", "t", A, clean(text));
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            writer.writeEndElement();
            val("overlay", "0");
            writer.writeEndElement();
        }

        private void seriesHeader(int index) {
            val("idx", Integer.toString(index));
            val("order", Integer.toString(index));
            writer.writeStartElement("c", "tx", C);
            String name = chart.series().get(index).name();
            writer.writeElementString("c", "v", C, clean(name != null ? name : ""));
            writer.writeEndElement();
        }

        private void fill(Color color, boolean line) {
            writer.writeStartElement("c", "spPr", C);
            if (line) {
                writer.writeStartElement("a", "ln", A);
                writer.writeAttributeString("w", "28575");
                solidFill(color);
                writer.writeEndElement();
            } else {
                solidFill(color);
            }
            writer.writeEndElement();
        }

        private void solidFill(Color color) {
            writer.writeStartElement("a", "solidFill", A);
            writer.writeStartElement("a", "srgbClr", A);
            writer.writeAttributeString("val", hex(color));
            writer.writeEndElement();
            writer.writeEndElement();
        }

        private int categoryCount() {
            int max = 0;
            for (var series : chart.series()) {
                max = Math.max(max, series.values().size());
            }
            return max;
        }

        private void categories() {
            int count = categoryCount();
            writer.writeStartElement("c", "cat", C);
            writer.writeStartElement("c", "strLit", C);
            val("ptCount", Integer.toString(count));
            List<String> names = chart.categories();
            for (int i = 0; i < count; i++) {
                point(i, clean(names != null && i < names.size() ? names.get(i) : Integer.toString(i + 1)));
            }
            writer.writeEndElement();
            writer.writeEndElement();
        }

        private void point(int index, String value) {
            writer.writeStartElement("c", "pt", C);
            writer.writeAttributeString("idx", Integer.toString(index));
            writer.writeElementString("c", "v", C, value);
            writer.writeEndElement();
        }

        private void numbers(String element, List<Double> values, int count) {
            writer.writeStartElement("c", element, C);
            writer.writeStartElement("c", "numLit", C);
            writer.writeElementString("c", "formatCode", C, "General");
            val("ptCount", Integer.toString(count));
            for (int i = 0; i < values.size(); i++) {
                point(i, num(values.get(i)));
            }
            writer.writeEndElement();
            writer.writeEndElement();
        }

        private void bars() {
            writer.writeStartElement("c", "barChart", C);
            val("barDir", chart.kind() == ChartKind.BAR ? "bar" : "col");
            val("grouping", chart.stacked() ? "stacked" : "clustered");
            val("varyColors", "0");
            for (int i = 0; i < chart.series().size(); i++) {
                writer.writeStartElement("c", "ser", C);
                seriesHeader(i);
                fill(chart.seriesColor(i), false);
                val("invertIfNegative", "0");
                categories();
                numbers("val", chart.series().get(i).values(), chart.series().get(i).values().size());
                writer.writeEndElement();
            }

            val("gapWidth", "50");
            if (chart.stacked()) {
                val("overlap", "100");
            }

            val("axId", "111111111");
            val("axId", "222222222");
            writer.writeEndElement();
        }

        private void lines() {
            writer.writeStartElement("c", "lineChart", C);
            val("grouping", "standard");
            val("varyColors", "0");
            for (int i = 0; i < chart.series().size(); i++) {
                writer.writeStartElement("c", "ser", C);
                seriesHeader(i);
                fill(chart.seriesColor(i), true);
                marker(chart.seriesColor(i), "circle");
                categories();
                numbers("val", chart.series().get(i).values(), chart.series().get(i).values().size());
                val("smooth", "0");
                writer.writeEndElement();
            }

            val("marker", "1");
            val("axId", "111111111");
            val("axId", "222222222");
            writer.writeEndElement();
        }

        private void marker(Color color, String symbol) {
            writer.writeStartElement("c", "marker", C);
            val("symbol", symbol);
            val("size", "6");
            fill(color, false);
            writer.writeEndElement();
        }

        private void areas() {
            writer.writeStartElement("c", "areaChart", C);
            val("grouping", chart.stacked() ? "stacked" : "standard");
            val("varyColors", "0");
            for (int i = 0; i < chart.series().size(); i++) {
                writer.writeStartElement("c", "ser", C);
                seriesHeader(i);
                fill(chart.seriesColor(i), false);
                categories();
                numbers("val", chart.series().get(i).values(), chart.series().get(i).values().size());
                writer.writeEndElement();
            }

            val("axId", "111111111");
            val("axId", "222222222");
            writer.writeEndElement();
        }

        private void pie() {
            writer.writeStartElement("c", "pieChart", C);
            val("varyColors", "1");
            writer.writeStartElement("c", "ser", C);
            seriesHeader(0);
            List<Double> values = chart.series().get(0).values();
            for (int i = 0; i < values.size(); i++) {
                writer.writeStartElement("c", "dPt", C);
                val("idx", Integer.toString(i));
                val("bubble3D", "0");
                fill(Chart.DEFAULT_PALETTE.get(i % Chart.DEFAULT_PALETTE.size()), false);
                writer.writeEndElement();
            }

            writer.writeStartElement("c", "dLbls", C);
            String[][] labels = {
                { "showLegendKey", "0" }, { "showVal", "0" }, { "showCatName", "0" }, { "showSerName", "0" }, { "showPercent", "1" }, { "showBubbleSize", "0" },
            };
            for (String[] label : labels) {
                val(label[0], label[1]);
            }
            writer.writeEndElement();
            categories();
            List<Double> clamped = new ArrayList<>();
            for (double value : values) {
                clamped.add(Math.max(0, value));
            }
            numbers("val", clamped, values.size());
            writer.writeEndElement();
            val("firstSliceAng", "0");
            writer.writeEndElement();
        }

        private void scatter() {
            writer.writeStartElement("c", "scatterChart", C);
            val("scatterStyle", "lineMarker");
            val("varyColors", "0");
            for (int i = 0; i < chart.series().size(); i++) {
                writer.writeStartElement("c", "ser", C);
                seriesHeader(i);

                // Markers only: the line is switched off.
                writer.writeStartElement("c", "spPr", C);
                writer.writeStartElement("a", "ln", A);
                writer.writeAttributeString("w", "19050");
                writer.writeElementString("a", "noFill", A, null);
                writer.writeEndElement();
                writer.writeEndElement();
                marker(chart.seriesColor(i), "circle");
                List<Double> xValues = chart.series().get(i).xValues();
                numbers("xVal", xValues, xValues.size());
                numbers("yVal", chart.series().get(i).values(), chart.series().get(i).values().size());
                val("smooth", "0");
                writer.writeEndElement();
            }

            val("axId", "111111111");
            val("axId", "222222222");
            writer.writeEndElement();
        }

        private void axes() {
            boolean horizontal = chart.kind() == ChartKind.BAR;
            if (chart.kind() == ChartKind.SCATTER) {
                valueAxis("111111111", "222222222", "b", chart.categoryAxisTitle(), null, null, false);
                valueAxis("222222222", "111111111", "l", chart.valueAxisTitle(), chart.minimum(), chart.maximum(), false);
                return;
            }

            writer.writeStartElement("c", "catAx", C);
            val("axId", "111111111");
            writer.writeStartElement("c", "scaling", C);
            val("orientation", horizontal ? "maxMin" : "minMax");
            writer.writeEndElement();
            val("delete", "0");
            val("axPos", horizontal ? "l" : "b");
            if (chart.categoryAxisTitle() != null && !chart.categoryAxisTitle().isEmpty()) {
                title(chart.categoryAxisTitle(), false);
            }

            val("majorTickMark", "out");
            val("minorTickMark", "none");
            val("tickLblPos", "low");
            val("crossAx", "222222222");
            val("crosses", "autoZero");
            val("auto", "1");
            val("lblAlgn", "ctr");
            val("lblOffset", "100");
            writer.writeEndElement();
            valueAxis("222222222", "111111111", horizontal ? "b" : "l", chart.valueAxisTitle(), chart.minimum(), chart.maximum(), horizontal);
        }

        private void valueAxis(String id, String cross, String position, String title, Double minimum, Double maximum, boolean crossesMax) {
            writer.writeStartElement("c", "valAx", C);
            val("axId", id);
            writer.writeStartElement("c", "scaling", C);
            val("orientation", "minMax");
            if (maximum != null) {
                val("max", num(maximum));
            }
            if (minimum != null) {
                val("min", num(minimum));
            }
            writer.writeEndElement();
            val("delete", "0");
            val("axPos", position);
            writer.writeElementString("c", "majorGridlines", C, null);
            if (title != null && !title.isEmpty()) {
                title(title, false);
            }

            writer.writeStartElement("c", "numFmt", C);
            writer.writeAttributeString("formatCode", "General");
            writer.writeAttributeString("sourceLinked", "0");
            writer.writeEndElement();
            val("majorTickMark", "out");
            val("minorTickMark", "none");
            val("tickLblPos", "nextTo");
            val("crossAx", cross);
            val("crosses", crossesMax ? "max" : "autoZero");
            val("crossBetween", chart.kind() == ChartKind.SCATTER ? "midCat" : "between");
            writer.writeEndElement();
        }
    }
}
