package com.maganati.reglet.docx;

import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.EmbeddedObjectKind;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.InvalidXmlCharacterBehavior;
import com.maganati.reglet.Length;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.internal.BlockScan;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.OpcPackageWriter;
import com.maganati.reglet.internal.OpcRelationship;
import com.maganati.reglet.internal.XmlText;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@link EmbeddedObject} as a Word object (ADR-0029): {@code w:object} with a VML shape for the preview picture and
 * {@code o:OLEObject} that points at the data in {@code word/embeddings/}.
 */
final class DocxEmbeddedObjects {
    static final String OLE_OBJECT_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/oleObject";
    static final String PACKAGE_RELATIONSHIP = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/package";
    static final String OLE_OBJECT_CONTENT_TYPE = "application/vnd.openxmlformats-officedocument.oleObject";
    static final String VML = "urn:schemas-microsoft-com:vml";
    static final String OFFICE = "urn:schemas-microsoft-com:office:office";
    private static final String RELATIONSHIPS_NAMESPACE = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private DocxEmbeddedObjects() {}

    /** The numbered parts of one object and the relationships that point at them. */
    record Parts(int number, String dataRelationship, String previewRelationship) {}

    /** Writes the data and preview part of every embedded object of the body and registers them. */
    static Map<EmbeddedObject, Parts> register(OpcPackageWriter opc, PortableDocument document, UnsupportedFeatureHandler handler, int[] next) {
        Map<EmbeddedObject, Parts> result = new IdentityHashMap<>();
        int number = 0;
        for (Section section : document.sections()) {
            for (EmbeddedObject obj : BlockScan.enumerate(EmbeddedObject.class, section.blocks())) {
                number++;
                boolean isOle = obj.kind() == EmbeddedObjectKind.OLE_STORAGE;
                String extension = isOle ? "bin" : packageExtension(obj);
                String dataPart = isOle ? "word/embeddings/oleObject" + number + ".bin" : "word/embeddings/Package" + number + "." + extension;
                opc.addBinaryPart(dataPart, obj.rawData());
                opc.addOverride("/" + dataPart, isOle ? OLE_OBJECT_CONTENT_TYPE : packageContentType(extension));
                String dataId = "rId" + next[0]++;
                opc.addRelationship(DocxConstants.DOCUMENT_PART,
                        new OpcRelationship(dataId, isOle ? OLE_OBJECT_RELATIONSHIP : PACKAGE_RELATIONSHIP, dataPart.substring("word/".length())));

                ImageBlock preview = obj.preview();
                if (preview != null && preview.mediaType() == ImageMediaType.SVG) {
                    // Word shows no SVG in the VML picture of an object.
                    handler.report("DOCX: the SVG preview of an embedded object (from an EMF or WMF) is written as a placeholder.");
                    preview = null;
                }
                boolean jpeg = preview != null && preview.mediaType() == ImageMediaType.JPEG;
                String previewExtension = jpeg ? "jpeg" : "png";
                String previewPart = "word/media/object" + number + "." + previewExtension;
                opc.addDefault(previewExtension, jpeg ? DocxConstants.JPEG_CONTENT_TYPE : DocxConstants.PNG_CONTENT_TYPE);
                opc.addBinaryPart(previewPart, preview == null ? EmbeddedObject.PLACEHOLDER_PREVIEW_PNG : preview.rawData());
                String previewId = "rId" + next[0]++;
                opc.addRelationship(DocxConstants.DOCUMENT_PART,
                        new OpcRelationship(previewId, DocxConstants.IMAGE_RELATIONSHIP, previewPart.substring("word/".length())));

                result.put(obj, new Parts(number, dataId, previewId));
            }
        }
        return result;
    }

    /**
     * The file extension of an embedded package: the one given, or, when none was given ("bin"), the one its ProgID
     * names. Word picks the program by the part's extension and content type.
     */
    private static String packageExtension(EmbeddedObject obj) {
        if (!obj.fileExtension().equals("bin")) {
            return obj.fileExtension();
        }
        String id = obj.progId();
        if (id != null) {
            if (DocxPackageBuilder.startsWithIgnoreCase(id, "Excel.Sheet")) {
                return "xlsx";
            }
            if (DocxPackageBuilder.startsWithIgnoreCase(id, "Word.Document")) {
                return "docx";
            }
            if (DocxPackageBuilder.startsWithIgnoreCase(id, "PowerPoint.")) {
                return "pptx";
            }
        }
        return "bin";
    }

    private static String packageContentType(String extension) {
        return switch (extension) {
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            default -> "application/octet-stream";
        };
    }

    /** Writes the paragraph with the object. */
    static void write(XmlWriter writer, EmbeddedObject obj, Parts parts, long availableWidth, InvalidXmlCharacterBehavior xmlBehavior) {
        // An object wider than the text area (a table cell) is scaled down with its proportions.
        double scale = Math.min(1, availableWidth / 20.0 / obj.width().points());
        double width = NetMath.round(obj.width().points() * scale, 2);
        double height = NetMath.round(obj.height().points() * scale, 2);
        String wml = DocxConstants.WORDPROCESSING_ML;
        writer.writeStartElement("w", "p", wml);
        writer.writeStartElement("w", "r", wml);
        writer.writeStartElement("w", "object", wml);
        writer.writeAttributeString("w", "dxaOrig", wml, Long.toString(DocxUnits.scaled(width, 20)));
        writer.writeAttributeString("w", "dyaOrig", wml, Long.toString(DocxUnits.scaled(height, 20)));

        String shapeId = "_x0000_i" + (1024 + parts.number());
        writer.writeStartElement("v", "shape", VML);
        writer.writeAttributeString("id", shapeId);
        writer.writeAttributeString("type", "#_x0000_t75");
        writer.writeAttributeString("style", "width:" + points(width) + "pt;height:" + points(height) + "pt");
        writer.writeAttributeString("o", "ole", OFFICE, "");
        writer.writeStartElement("v", "imagedata", VML);
        writer.writeAttributeString("r", "id", RELATIONSHIPS_NAMESPACE, parts.previewRelationship());
        writer.writeAttributeString("o", "title", OFFICE, "");
        writer.writeEndElement();
        writer.writeEndElement();

        writer.writeStartElement("o", "OLEObject", OFFICE);
        writer.writeAttributeString("Type", "Embed");
        if (!obj.progId().isEmpty()) {
            writer.writeAttributeString("ProgID", XmlText.clean(obj.progId(), xmlBehavior));
        }

        writer.writeAttributeString("ShapeID", shapeId);
        writer.writeAttributeString("DrawAspect", "Content");
        writer.writeAttributeString("ObjectID", "_" + (1_000_000_000 + parts.number()));
        writer.writeAttributeString("r", "id", RELATIONSHIPS_NAMESPACE, parts.dataRelationship());
        writer.writeEndElement();

        writer.writeEndElement(); // object
        writer.writeEndElement(); // r
        writer.writeEndElement(); // p
    }

    /** Points with two decimals, as integer arithmetic so every platform writes the same text. */
    private static String points(double points) {
        long hundredths = (long) NetMath.round(points * 100);
        return (hundredths / 100) + "." + String.format(Locale.ROOT, "%02d", hundredths % 100);
    }

    /** A length of a VML style value ({@code 150pt}, {@code 2in}, {@code 4cm}, {@code 40mm}, {@code 200px}), or null. */
    static Length parseStyleLength(String style, String property) {
        if (style == null) {
            return null;
        }

        Matcher match = Pattern.compile("(?:^|;)\\s*" + property + "\\s*:\\s*([0-9]*\\.?[0-9]+)\\s*(pt|in|cm|mm|px)?\\s*(?:;|$)").matcher(style);
        if (!match.find()) {
            return null;
        }
        Double parsed = NetFormat.tryParseDouble(match.group(1));
        if (parsed == null || !Double.isFinite(parsed) || parsed <= 0) {
            return null;
        }

        double value = parsed;
        String unit = match.group(2) != null ? match.group(2) : "";
        double points = switch (unit) {
            case "in" -> value * 72;
            case "cm" -> value * 72 / 2.54;
            case "mm" -> value * 72 / 25.4;
            case "px" -> value * 0.75;
            default -> value;
        };
        return points > 0 && points < 1_000_000 ? Length.fromPoints(points) : null;
    }
}
