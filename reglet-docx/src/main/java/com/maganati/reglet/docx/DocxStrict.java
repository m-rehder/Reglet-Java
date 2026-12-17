package com.maganati.reglet.docx;

import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ZipReader;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads "Strict Open XML" (ISO/IEC 29500 strict, Word's own file type) as the transitional package it corresponds to: the
 * same parts with the transitional namespaces and relationship types, and lengths and percentages with a unit ("36pt",
 * "50%") as the plain numbers transitional files hold. The result is also the preserved source, so a rewritten document is
 * transitional throughout.
 */
final class DocxStrict {
    private static final String PREFIX = "http://purl.oclc.org/ooxml/";
    private static final String DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/";
    private static final Pattern MEASURE = Pattern.compile("(-?[0-9]{1,9}(?:\\.[0-9]{1,9})?)(%|mm|cm|in|pt|pc|pi)");

    private DocxStrict() {}

    /** Whether the main part uses the strict namespaces (declared on its root element). */
    static boolean isStrict(ZipReader zip) throws IOException {
        ZipReader.Entry entry = zip.entry(DocxConstants.DOCUMENT_PART);
        if (entry == null) {
            return false;
        }
        try (InputStream stream = ReaderGuard.openBounded(entry)) {
            return contains(stream.readNBytes(16 * 1024), PREFIX + "wordprocessingml/main");
        }
    }

    /** The package with every XML part in its transitional form; other parts are copied. */
    static byte[] toTransitional(byte[] data) throws IOException {
        Map<String, byte[]> parts = new LinkedHashMap<>(ReaderGuard.readPackageParts(data, "DOCX"));
        parts.replaceAll((name, part) -> contains(part, PREFIX) && DocxFlatOpc.isXml(part) ? convert(part) : part);
        return DocxFlatOpc.zip(parts);
    }

    private static boolean contains(byte[] data, String text) {
        return new String(data, StandardCharsets.ISO_8859_1).contains(text);
    }

    private static byte[] convert(byte[] data) {
        XDocument document = ReaderGuard.loadXml(data);
        for (XElement element : document.descendants()) {
            element.setName(name(element.name()));
            List<XAttribute> attributes = new ArrayList<>();
            for (XAttribute attribute : element.attributes()) {
                if (!attribute.name().localName().equals("conformance") || element != document.root()) {
                    XName name = name(attribute.name());
                    attributes.add(new XAttribute(name, value(element.name(), name, attribute.value())));
                }
            }
            element.removeAttributes();
            element.add(attributes.toArray());
        }
        return document.toBytes();
    }

    private static XName name(XName name) {
        return XName.of(uri(name.namespaceName()), name.localName());
    }

    /** The transitional form of a strict namespace or relationship type: the year after the first segment, and two names with a hyphen. */
    private static String uri(String uri) {
        int slash = uri.startsWith(PREFIX) ? uri.indexOf('/', PREFIX.length()) : -1;
        if (slash < 0) {
            return uri;
        }
        return "http://schemas.openxmlformats.org/" + uri.substring(PREFIX.length(), slash) + "/2006"
            + uri.substring(slash).replace("extendedProperties", "extended-properties").replace("customProperties", "custom-properties");
    }

    private static String value(XName element, XName attribute, String value) {
        if (value.startsWith(PREFIX)) {
            return uri(value);
        }
        // Only these vocabularies state measures; a number format of a chart ("0%") or a custom part stays as it is.
        boolean word = element.namespaceName().equals(DocxConstants.WORDPROCESSING_ML) && attribute.namespaceName().equals(DocxConstants.WORDPROCESSING_ML);
        boolean drawing = element.namespaceName().startsWith(DRAWING);
        boolean chart = element.namespaceName().equals(DocxCharts.CHART_NAMESPACE);
        Matcher match = MEASURE.matcher(value);
        if (!word && !drawing || chart && !attribute.localName().equals("val") || !match.matches()) {
            return value;
        }
        double number = Double.parseDouble(match.group(1));
        String unit = match.group(2);
        if (unit.equals("%")) {
            // Table widths count fiftieths of a percent, drawings thousandths; text scale, zoom and charts whole percents.
            number *= word ? attribute.localName().equals("w") ? 50 : 1 : chart ? 1 : 1000;
        } else {
            double points = number * switch (unit) {
                case "mm" -> 72 / 25.4;
                case "cm" -> 72 / 2.54;
                case "in" -> 72;
                case "pc", "pi" -> 12;
                default -> 1;
            };
            number = points * (drawing ? 12700 : switch (element.localName()) {
                case "sz", "szCs", "kern", "position" -> 2;
                default -> 20;
            });
        }
        return NetFormat.fixed(NetMath.round(number), 0);
    }
}
