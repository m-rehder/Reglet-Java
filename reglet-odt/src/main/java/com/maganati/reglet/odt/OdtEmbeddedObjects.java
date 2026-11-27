package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.EmbeddedObjectKind;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Length;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.xml.XmlWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link EmbeddedObject} as an ODF OLE object (ADR-0029): a frame with {@code draw:object-ole} that points at the data
 * part {@code Object N} and a preview picture {@code ObjectReplacements/Object N}.
 */
final class OdtEmbeddedObjects {
    static final String OLE_MEDIA_TYPE = "application/vnd.sun.star.oleobject";

    private OdtEmbeddedObjects() {}

    /** The storable objects of the body in document order with their part names; numbered after the charts. */
    static Map<EmbeddedObject, String> collect(PortableDocument document, int firstNumber) {
        Map<EmbeddedObject, String> names = new LinkedHashMap<>();
        int number = firstNumber;
        for (Section section : document.sections()) {
            for (EmbeddedObject obj : OdtCharts.enumerate(EmbeddedObject.class, section.blocks())) {
                if (obj.kind() == EmbeddedObjectKind.OLE_STORAGE) {
                    names.put(obj, "Object " + number++);
                }
            }
        }
        return names;
    }

    /** Whether the body has an object that cannot be stored (an Open XML package). */
    static boolean hasUnstorable(PortableDocument document) {
        for (Section section : document.sections()) {
            for (EmbeddedObject obj : OdtCharts.enumerate(EmbeddedObject.class, section.blocks())) {
                if (obj.kind() != EmbeddedObjectKind.OLE_STORAGE) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean has(List<Block> blocks) {
        return !OdtCharts.enumerate(EmbeddedObject.class, blocks).isEmpty();
    }

    static void writeParts(OdtPackageWriter packageWriter, Map<EmbeddedObject, String> objects) {
        objects.forEach((obj, name) -> {
            packageWriter.addBinaryPart(name, OLE_MEDIA_TYPE, obj.rawData());
            boolean jpeg = obj.preview() != null && obj.preview().mediaType() == ImageMediaType.JPEG;
            packageWriter.addBinaryPart("ObjectReplacements/" + name, jpeg ? "image/jpeg" : "image/png",
                    obj.preview() != null ? obj.preview().rawData() : EmbeddedObject.PLACEHOLDER_PREVIEW_PNG);
        });
    }

    private static String cm(Length length) {
        return NetFormat.fixed(length.points() / 72 * 2.54, 4) + "cm";
    }

    /** The paragraph with the frame, the object and its preview. */
    static void writePlacement(XmlWriter writer, EmbeddedObject obj, String objectName) {
        writer.writeStartElement("text", "p", OdtNamespaces.TEXT);
        writer.writeStartElement("draw", "frame", OdtNamespaces.DRAW);
        writer.writeAttributeString("draw", "name", OdtNamespaces.DRAW, objectName);
        writer.writeAttributeString("text", "anchor-type", OdtNamespaces.TEXT, "as-char");
        writer.writeAttributeString("svg", "width", OdtNamespaces.SVG, cm(obj.width()));
        writer.writeAttributeString("svg", "height", OdtNamespaces.SVG, cm(obj.height()));
        writeLink(writer, "object-ole", "./" + objectName);
        writeLink(writer, "image", "./ObjectReplacements/" + objectName);
        writer.writeEndElement();
        writer.writeEndElement();
    }

    private static void writeLink(XmlWriter writer, String element, String href) {
        writer.writeStartElement("draw", element, OdtNamespaces.DRAW);
        writer.writeAttributeString("xlink", "href", OdtNamespaces.XLINK, href);
        writer.writeAttributeString("xlink", "type", OdtNamespaces.XLINK, "simple");
        writer.writeAttributeString("xlink", "show", OdtNamespaces.XLINK, "embed");
        writer.writeAttributeString("xlink", "actuate", OdtNamespaces.XLINK, "onLoad");
        writer.writeEndElement();
    }
}
