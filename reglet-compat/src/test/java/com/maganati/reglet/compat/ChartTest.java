package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartLegendPosition;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** Port of ChartChecks: the chart model and its DOCX, ODT and PDF forms (NiceScale is PdfChartPainterTest in reglet-pdf). */
class ChartTest {
    private static final List<String> ABC = List.of("A", "B", "C");

    private static ChartSeries series(String name) {
        return new ChartSeries(name, List.of(1.0, 2.0, 3.0));
    }

    private static Chart chart(ChartKind kind, List<ChartSeries> series, List<String> categories) {
        return new Chart(kind, series, categories);
    }

    private record Written(byte[] bytes, WriteResult result) {}

    private static Written write(PortableDocument document, DocumentFormat format) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, format);
        return new Written(buffer.toByteArray(), result);
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) throws IOException {
        return DocumentReader.read(new ByteArrayInputStream(bytes), format);
    }

    private static List<Chart> charts(PortableDocument document) {
        return document.sections().get(0).blocks().stream().filter(Chart.class::isInstance).map(Chart.class::cast).toList();
    }

    @Test
    void rejectsInvalidCharts() {
        List<Supplier<Object>> invalid = List.of(() -> new ChartSeries("s", List.of()), () -> new ChartSeries("s", List.of(1.0, Double.NaN)),
                () -> new ChartSeries("s", List.of(1.0, 2.0), List.of(1.0)), () -> chart(ChartKind.COLUMN, List.of(), null),
                () -> chart(ChartKind.PIE, List.of(series("s"), series("s")), null), () -> chart(ChartKind.SCATTER, List.of(series("s")), null),
                () -> chart(ChartKind.COLUMN, List.of(new ChartSeries("s", List.of(1.0), List.of(1.0))), null), () -> chart(ChartKind.COLUMN, List.of(series("s")), List.of("a", "b")),
                () -> new Chart(ChartKind.COLUMN, List.of(series("s")), null, Length.ZERO, null), () -> chart(null, List.of(series("s")), null),
                () -> chart(ChartKind.COLUMN, List.of(series("s")), null).withMinimum(Double.POSITIVE_INFINITY));
        for (Supplier<Object> make : invalid) {
            assertThrows(RuntimeException.class, make::get); // ArgumentException in C#; a null kind is a NullPointerException
        }
        Chart chart = chart(ChartKind.COLUMN, List.of(series("s"), new ChartSeries("t", List.of(1.0)).withColor(Color.fromHex("#112233"))), null);
        assertTrue(chart.width().points() == 400 && chart.height().points() == 250, "default size");
        assertTrue(chart.seriesColor(0).equals(Chart.DEFAULT_PALETTE.get(0)) && chart.seriesColor(1).equals(Color.fromHex("#112233")));
        assertNull(chart(ChartKind.SCATTER, List.of(new ChartSeries("s", List.of(1.0), List.of(2.0))), null).categories(), "a scatter needs no categories");
    }

    private static Chart scatter() {
        return chart(ChartKind.SCATTER, List.of(new ChartSeries("s", List.of(1.0, 2.0), List.of(0.0, 5.0))), null);
    }

    private static Chart titled() {
        return chart(ChartKind.COLUMN, List.of(series("x"), series("y")), ABC).withTitle("Title & <more>").withAltText("Column chart").withValueAxisTitle("Value").withMinimum(0.0)
                .withMaximum(10.0);
    }

    private static int count(String text, String needle) {
        return text.split(java.util.regex.Pattern.quote(needle), -1).length - 1;
    }

    @Test
    void writesDocx() throws IOException {
        Chart pie = chart(ChartKind.PIE, List.of(new ChartSeries("p", List.of(1.0, 2.0, 3.0))), ABC);
        Block inCell = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Chart(ChartKind.COLUMN, List.of(series("s")), ABC, Length.fromPoints(400), Length.fromPoints(200)))))));
        List<Block> blocks = List.of(titled(), chart(ChartKind.BAR, List.of(series("s")), ABC).withStacked(true).withLegend(ChartLegendPosition.RIGHT),
                chart(ChartKind.LINE, List.of(series("s")), ABC), chart(ChartKind.AREA, List.of(series("a"), series("b")), ABC).withStacked(true), pie,
                scatter().withCategoryAxisTitle("x"), inCell);
        HeaderFooter header = new HeaderFooter(List.<Block>of(chart(ChartKind.PIE, List.of(series("s")), ABC)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(blocks).withHeader(header));
        Written written = write(document, DocumentFormat.DOCX);
        assertTrue(written.result().warnings().size() == 1 && written.result().warnings().get(0).message().contains("chart in a header"), written.result().warnings().toString());
        byte[] zip = written.bytes();
        for (int index = 1; index <= 7; index++) {
            Xml.parse(Packages.readText(zip, "word/charts/chart" + index + ".xml"));
        }
        assertFalse(Packages.hasPart(zip, "word/charts/chart8.xml"));
        assertEquals(7, count(Packages.readText(zip, "[Content_Types].xml"), "drawingml.chart+xml"));
        assertEquals(7, count(Packages.readText(zip, "word/_rels/document.xml.rels"), "relationships/chart\""));
        String body = Packages.readText(zip, "word/document.xml");
        assertTrue(count(body, "<c:chart ") == 7 && body.contains("descr=\"Column chart\""));
        String first = Packages.readText(zip, "word/charts/chart1.xml");
        assertTrue(first.contains("<c:barDir val=\"col\"") && first.contains("clustered") && first.contains("<c:max val=\"10\"") && first.contains("Title &amp; &lt;more&gt;")
                && first.contains("<c:numLit>") && !first.contains("externalData"));
        String second = Packages.readText(zip, "word/charts/chart2.xml");
        assertTrue(second.contains("<c:barDir val=\"bar\"") && second.contains("stacked") && second.contains("legendPos val=\"r\""));
        assertTrue(Packages.readText(zip, "word/charts/chart5.xml").contains("<c:pieChart>") && Packages.readText(zip, "word/charts/chart5.xml").contains("showPercent"));
        assertTrue(Packages.readText(zip, "word/charts/chart6.xml").contains("<c:scatterChart>") && Packages.readText(zip, "word/charts/chart6.xml").contains("<c:xVal>"));
        assertTrue(Packages.readText(zip, "word/charts/chart3.xml").contains("<c:legend>"), "a named series has a legend");
        byte[] plain = write(new PortableDocument(new DocumentMetadata(), new Section(chart(ChartKind.COLUMN, List.of(new ChartSeries("", List.of(1.0))), null))), DocumentFormat.DOCX).bytes();
        assertFalse(Packages.readText(plain, "word/charts/chart1.xml").contains("<c:legend>"), "a single unnamed series has no legend");
    }

    @Test
    void writesOdt() throws IOException {
        Block inCell = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(chart(ChartKind.LINE, List.of(series("s")), ABC))))));
        List<Block> blocks = List.of(titled(), chart(ChartKind.PIE, List.of(new ChartSeries("p", List.of(1.0, 2.0, 3.0))), ABC), scatter(), inCell);
        HeaderFooter footer = new HeaderFooter(List.<Block>of(chart(ChartKind.PIE, List.of(series("s")), ABC)));
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(blocks).withFooter(footer));
        Written written = write(document, DocumentFormat.ODT);
        assertTrue(written.result().warnings().size() == 1 && written.result().warnings().get(0).message().contains("chart in the footer"), written.result().warnings().toString());
        byte[] zip = written.bytes();
        for (int index = 1; index <= 4; index++) {
            Xml.parse(Packages.readText(zip, "Object " + index + "/content.xml"));
        }
        assertFalse(Packages.hasPart(zip, "Object 5/content.xml"));
        assertEquals(4, count(Packages.readText(zip, "META-INF/manifest.xml"), "application/vnd.oasis.opendocument.chart"));
        String body = Packages.readText(zip, "content.xml");
        assertTrue(count(body, "<draw:object ") == 4 && body.contains("Column chart"));
        String first = Packages.readText(zip, "Object 1/content.xml");
        assertTrue(first.contains("chart:class=\"chart:bar\"") && first.contains("$B$2:.$B$4") && first.contains("Title &amp; &lt;more&gt;") && first.contains("chart:maximum=\"10\""));
        assertTrue(Packages.readText(zip, "Object 2/content.xml").contains("chart:class=\"chart:circle\""));
        assertTrue(Packages.readText(zip, "Object 3/content.xml").contains("<chart:domain"));
    }

    @Test
    void writesPdf() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                chart(ChartKind.COLUMN, List.of(series("x"), series("y")), ABC).withTitle("Title").withAltText("Column chart"),
                chart(ChartKind.BAR, List.of(series("s")), ABC).withStacked(true), chart(ChartKind.LINE, List.of(series("s")), ABC),
                chart(ChartKind.AREA, List.of(series("a"), series("b")), ABC).withStacked(true), chart(ChartKind.PIE, List.of(new ChartSeries("p", List.of(1.0, 2.0, 3.0))), ABC), scatter(),
                new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Chart(ChartKind.COLUMN, List.of(series("s")), ABC, Length.fromPoints(150), Length.fromPoints(100))))))))));
        Written written = write(document, DocumentFormat.PDF);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        String pdf = new String(written.bytes(), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.contains("/Figure") && pdf.contains("Column chart"));
        Written negative = write(new PortableDocument(new DocumentMetadata(), new Section(chart(ChartKind.PIE, List.of(new ChartSeries("p", List.of(1.0, -2.0))), null))), DocumentFormat.PDF);
        assertTrue(negative.result().warnings().stream().anyMatch(warning -> warning.message().contains("negative value of a pie")));
    }

    private static List<Chart> sampleCharts() {
        List<String> quarters = List.of("Q1", "Q2", "Q3");
        return List.of(new Chart(ChartKind.COLUMN, List.of(new ChartSeries("x", List.of(1.0, 2.5, 3.0)), new ChartSeries("y", List.of(3.0, 1.0, 2.0)).withColor(Color.fromHex("#112233"))),
                        quarters, Length.fromPoints(300), Length.fromPoints(200)).withTitle("Title & <more>").withCategoryAxisTitle("Cat").withValueAxisTitle("Val").withMinimum(0.0)
                        .withMaximum(10.0).withAltText("Alt"),
                chart(ChartKind.BAR, List.of(new ChartSeries("", List.of(1.0, 2.0, 3.0))), quarters).withLegend(ChartLegendPosition.RIGHT).withStacked(true),
                chart(ChartKind.LINE, List.of(new ChartSeries("l", List.of(1.0, 2.0, 3.0))), quarters),
                chart(ChartKind.AREA, List.of(new ChartSeries("a", List.of(1.0, 2.0, 3.0)), new ChartSeries("b", List.of(2.0, 2.0, 2.0))), quarters).withStacked(true),
                chart(ChartKind.PIE, List.of(new ChartSeries("p", List.of(1.0, 2.0, 3.0))), quarters).withTitle("Pie"),
                chart(ChartKind.SCATTER, List.of(new ChartSeries("s", List.of(1.0, 4.0, 9.0), List.of(1.0, 2.0, 3.0))), null).withCategoryAxisTitle("x").withValueAxisTitle("y"));
    }

    private static void requireSame(Chart read, Chart original, String label) {
        assertEquals(original.kind(), read.kind(), label);
        assertEquals(original.series().stream().map(ChartSeries::name).toList(), read.series().stream().map(ChartSeries::name).toList(), label);
        for (int index = 0; index < original.series().size(); index++) {
            assertEquals(original.series().get(index).values(), read.series().get(index).values(), label);
            assertEquals(original.series().get(index).xValues(), read.series().get(index).xValues(), label);
            assertEquals(original.seriesColor(index), read.seriesColor(index), label);
        }
        assertEquals(original.categories(), read.categories(), label);
        assertTrue(java.util.Objects.equals(original.title(), read.title()) && java.util.Objects.equals(original.categoryAxisTitle(), read.categoryAxisTitle())
                && java.util.Objects.equals(original.valueAxisTitle(), read.valueAxisTitle()), label + ": titles");
        assertTrue(java.util.Objects.equals(original.minimum(), read.minimum()) && java.util.Objects.equals(original.maximum(), read.maximum()) && original.stacked() == read.stacked()
                && java.util.Objects.equals(original.altText(), read.altText()), label + ": limits, stacking, alt text");
        assertTrue(Math.abs(read.width().points() - original.width().points()) < 0.5 && Math.abs(read.height().points() - original.height().points()) < 0.5, label + ": size");
    }

    @Test
    void readsCharts() throws IOException {
        List<Chart> samples = sampleCharts();
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ReadResult read = read(write(new PortableDocument(new DocumentMetadata(), new Section(samples)), format).bytes(), format);
            assertTrue(read.warnings().isEmpty(), format + ": " + read.warnings());
            List<Chart> found = charts(read.document());
            assertEquals(samples.size(), found.size());
            for (int index = 0; index < samples.size(); index++) {
                requireSame(found.get(index), samples.get(index), format + " " + samples.get(index).kind());
            }
        }
    }

    @Test
    void manySeriesRoundTrip() throws IOException {
        // ODT column letters ran from A to Z and then on to '[': series 26 and later (scatter: 13) had no valid address.
        for (ChartKind kind : List.of(ChartKind.COLUMN, ChartKind.SCATTER)) {
            List<ChartSeries> series = new ArrayList<>();
            for (int index = 0; index < 30; index++) {
                series.add(new ChartSeries("s" + index, List.of((double) index, index + 0.5), kind == ChartKind.SCATTER ? List.of(1.0, 2.0) : null));
            }
            Chart chart = chart(kind, series, kind == ChartKind.SCATTER ? null : List.of("a", "b"));
            for (DocumentFormat format : List.of(DocumentFormat.ODT, DocumentFormat.DOCX)) {
                List<Chart> back = charts(read(write(new PortableDocument(new DocumentMetadata(), new Section(chart)), format).bytes(), format).document());
                assertEquals(1, back.size());
                assertTrue(back.get(0).series().size() == 30 && back.get(0).series().get(29).name().equals("s29") && back.get(0).series().get(29).values().equals(List.of(29.0, 29.5)),
                        format + " " + kind);
            }
        }
    }

    @Test
    void keepsChartsWhenChanged() throws IOException {
        List<Block> blocks = new ArrayList<>(List.of(new Paragraph(new TextRun("head"))));
        blocks.addAll(sampleCharts());
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            ReadResult read = read(write(new PortableDocument(new DocumentMetadata(), new Section(blocks)), format).bytes(), format);
            List<Block> changed = new ArrayList<>(read.document().sections().get(0).blocks());
            changed.add(new Paragraph(new TextRun("new")));
            Written again = write(new PortableDocument(read.document().metadata(), new Section(changed)), format);
            assertTrue(again.result().warnings().isEmpty(), format + ": " + again.result().warnings());
            assertEquals(6, charts(read(again.bytes(), format).document()).size());
        }
    }

    @Test
    void reportsAChartItCannotMap() throws IOException {
        byte[] zip = write(new PortableDocument(new DocumentMetadata(), new Section(chart(ChartKind.COLUMN, List.of(series("s")), ABC))), DocumentFormat.DOCX).bytes();
        byte[] changed = Packages.replacePart(zip, "word/charts/chart1.xml", Packages.readText(zip, "word/charts/chart1.xml").replace("c:barChart", "c:bar3DChart"));
        ReadResult read = read(changed, DocumentFormat.DOCX);
        assertTrue(read.warnings().stream().anyMatch(warning -> warning.message().contains("c:bar3DChart")), read.warnings().toString());
        assertTrue(charts(read.document()).isEmpty());
    }
}
