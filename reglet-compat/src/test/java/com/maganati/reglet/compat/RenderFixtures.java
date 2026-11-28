package com.maganati.reglet.compat;

import com.maganati.reglet.Block;
import com.maganati.reglet.Chart;
import com.maganati.reglet.ChartKind;
import com.maganati.reglet.ChartSeries;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageScaleMode;
import com.maganati.reglet.Length;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** RenderFixtures: the fixed document models of the golden and render tests. */
final class RenderFixtures {
    private RenderFixtures() {}

    static Map<String, PortableDocument> all() {
        Map<String, PortableDocument> all = new LinkedHashMap<>();
        all.put("short-text", PortableDocument.create().metadata("Short", "Reglet").heading("Heading", 1).paragraph(p -> p.text("Hello ").bold("World")).build());
        all.put("long-table", PortableDocument.create().heading("Table", 2).table(table -> {
            table.header("Metric", "Value", "Unit");
            for (int index = 1; index <= 20; index++) {
                table.row("Metric " + index, String.valueOf(index * 1000), "Piece");
            }
            table.columnWidths(Length.fromCentimeters(5), Length.fromCentimeters(4), Length.fromCentimeters(3));
        }).build());
        all.put("multiple-pages", PortableDocument.create().heading("Many pages", 1).paragraph(String.join(" ", Collections.nCopies(12, "A longer paragraph that is wrapped.")))
                .pageBreak().heading("Second part", 2).bulletList("one", "two", "three").numberedList("first", "second").pageBreak().paragraph("Last page").build());
        all.put("with-image", PortableDocument.create().heading("Image", 1).image(TestImages.rgbPng(32, 16, 0, 0, 0), ImageMediaType.PNG, "Square", null, null, ImageScaleMode.ORIGINAL)
                .paragraph("After the image").build());
        all.put("unicode", PortableDocument.create().metadata("Greetings", null, null, null, "de-DE", null).paragraph("Greetings – Ω ≤ café 42").build());
        all.put("edge-cases", PortableDocument.create().paragraph("").paragraph("leading  and   trailing spaces ").heading("Level 6", 6).bulletList("").build());
        all.put("chart", new PortableDocument(new DocumentMetadata(), new Section(List.<Block>of(
                new Chart(ChartKind.COLUMN, List.of(new ChartSeries("2025", List.of(3.0, 5.0, 4.0)), new ChartSeries("2026", List.of(4.0, 6.0, 7.0))), List.of("Q1", "Q2", "Q3"))
                        .withTitle("Revenue").withMinimum(0.0).withMaximum(8.0),
                new Chart(ChartKind.PIE, List.of(new ChartSeries("Share", List.of(1.0, 2.0, 3.0))), List.of("A", "B", "C"))))));
        return all;
    }
}
