package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.EmbeddedObjectKind;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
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
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of EmbeddedObjectChecks (ADR-0029): opaque OLE bytes with a preview picture. */
class EmbeddedObjectTest {
    private static final byte[] OLE = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 1, 2, 3, 4, 5, 6, 7, 8};
    private static final byte[] PACKAGE = "PK\u0003\u0004FAKE-XLSX".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAAC0lEQVR42mNgAAIAAAUAAen63NgAAAAASUVORK5CYII=");

    private static EmbeddedObject ole(boolean preview) {
        return new EmbeddedObject(OLE, EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(150), Length.fromPoints(75)).withProgId("Package")
                .withPreview(preview ? new ImageBlock(PNG, ImageMediaType.PNG) : null);
    }

    private static EmbeddedObject sheet() {
        return new EmbeddedObject(PACKAGE, EmbeddedObjectKind.PACKAGE, Length.fromPoints(100), Length.fromPoints(50)).withProgId("Excel.Sheet.12").withFileExtension("XLSX");
    }

    private static PortableDocument doc(Block... objects) {
        List<Block> blocks = new ArrayList<>(List.of(new Paragraph(new TextRun("Before"))));
        blocks.addAll(List.of(objects));
        blocks.add(new Paragraph(new TextRun("After")));
        return new PortableDocument(new DocumentMetadata(), new Section(blocks));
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

    private static List<EmbeddedObject> objects(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(EmbeddedObject.class::isInstance).map(EmbeddedObject.class::cast).toList();
    }

    private static String part(byte[] zip, String name) {
        return Packages.hasPart(zip, name) ? Packages.readText(zip, name) : "";
    }

    @Test
    void rejectsInvalidObjects() {
        assertThrows(IllegalArgumentException.class, () -> new EmbeddedObject(new byte[0], EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(1), Length.fromPoints(1)));
        assertThrows(NullPointerException.class, () -> new EmbeddedObject(OLE, null, Length.fromPoints(1), Length.fromPoints(1))); // C#: an undefined enum value
        assertThrows(IllegalArgumentException.class, () -> new EmbeddedObject(OLE, EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(0), Length.fromPoints(1)));
        assertThrows(IllegalArgumentException.class, () -> new EmbeddedObject(OLE, EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(1), Length.fromPoints(1))
                .withPreview(new ImageBlock("<svg/>".getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG)));
        assertThrows(IllegalArgumentException.class, () -> new EmbeddedObject(OLE, EmbeddedObjectKind.PACKAGE, Length.fromPoints(1), Length.fromPoints(1)).withFileExtension("x.y"));
        byte[] copy = OLE.clone();
        EmbeddedObject object = new EmbeddedObject(copy, EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(1), Length.fromPoints(1));
        copy[0] = 0;
        assertEquals((byte) 0xD0, object.data()[0], "the data is copied");
        assertEquals("xlsx", sheet().fileExtension(), "the extension is normalised");
    }

    @Test
    void writesAndReadsDocx() throws IOException {
        Written written = write(doc(ole(true), sheet()), DocumentFormat.DOCX);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        List<String> names = Packages.names(written.bytes());
        assertTrue(names.containsAll(List.of("word/embeddings/oleObject1.bin", "word/embeddings/Package2.xlsx", "word/media/object1.png", "word/media/object2.png")), names.toString());
        String types = part(written.bytes(), "[Content_Types].xml");
        assertTrue(types.contains("application/vnd.openxmlformats-officedocument.oleObject") && types.contains("spreadsheetml.sheet"));
        String rels = part(written.bytes(), "word/_rels/document.xml.rels");
        assertTrue(rels.contains("relationships/oleObject") && rels.contains("relationships/package"));
        String body = part(written.bytes(), "word/document.xml");
        assertTrue(body.split("<w:object ", -1).length == 3 && body.contains("ProgID=\"Package\"") && body.contains("ProgID=\"Excel.Sheet.12\""));
        assertTrue(body.contains("width:150.00pt;height:75.00pt") && body.contains("w:dxaOrig=\"3000\""));
        ReadResult read = read(written.bytes(), DocumentFormat.DOCX);
        assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        List<EmbeddedObject> objects = objects(read.document());
        assertEquals(2, objects.size());
        assertTrue(objects.get(0).kind() == EmbeddedObjectKind.OLE_STORAGE && "Package".equals(objects.get(0).progId()));
        assertArrayEquals(OLE, objects.get(0).data());
        assertTrue(objects.get(0).width().points() == 150 && objects.get(0).height().points() == 75 && objects.get(0).preview().mediaType() == ImageMediaType.PNG);
        assertTrue(objects.get(1).kind() == EmbeddedObjectKind.PACKAGE && "xlsx".equals(objects.get(1).fileExtension()) && objects.get(1).preview().mediaType() == ImageMediaType.PNG);
        assertArrayEquals(PACKAGE, objects.get(1).data());
        byte[] again = write(read.document(), DocumentFormat.DOCX).bytes();
        assertTrue(objects(read(again, DocumentFormat.DOCX).document()).size() == 2
                && Packages.names(again).stream().filter(name -> name.startsWith("word/embeddings/")).count() == 2, "a second round trip is stable");
        byte[] named = write(doc(new EmbeddedObject(PACKAGE, EmbeddedObjectKind.PACKAGE, Length.fromPoints(100), Length.fromPoints(50)).withProgId("Excel.Sheet.12")), DocumentFormat.DOCX).bytes();
        assertTrue(part(named, "[Content_Types].xml").contains("/word/embeddings/Package1.xlsx\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
                "an Excel package without extension is written as .xlsx");
    }

    @Test
    void keepsObjectsWhenTheBodyChanges() throws IOException {
        PortableDocument read = read(write(doc(ole(true), sheet()), DocumentFormat.DOCX).bytes(), DocumentFormat.DOCX).document();
        List<Block> blocks = new ArrayList<>(read.sections().get(0).blocks());
        blocks.set(0, new Paragraph(new TextRun("Changed")));
        Written written = write(new PortableDocument(read.metadata(), new Section(blocks)), DocumentFormat.DOCX);
        assertFalse(written.result().hasWarnings(), written.result().warnings().toString());
        assertEquals(2, objects(read(written.bytes(), DocumentFormat.DOCX).document()).size());
        assertEquals(2, Packages.names(written.bytes()).stream().filter(name -> name.startsWith("word/embeddings/")).count(), "no stale embedding part");
    }

    @Test
    void dropsUnreadablePreviewsAndLinks() throws IOException {
        byte[] source = write(doc(ole(true)), DocumentFormat.DOCX).bytes();
        String rels = Packages.readText(source, "word/_rels/document.xml.rels");
        ReadResult emf = read(Packages.replacePart(source, "word/_rels/document.xml.rels", rels.replace("media/object1.png", "media/object1.emf")), DocumentFormat.DOCX);
        List<EmbeddedObject> objects = objects(emf.document());
        assertTrue(objects.size() == 1 && objects.get(0).preview() == null, "the object stays without its preview");
        assertTrue(emf.warnings().stream().anyMatch(warning -> warning.message().contains("not a PNG or JPEG")));
        byte[] rewritten = write(emf.document(), DocumentFormat.DOCX).bytes();
        assertTrue(Packages.names(rewritten).contains("word/media/object1.png") && objects(read(rewritten, DocumentFormat.DOCX).document()).size() == 1, "a placeholder is written");
        ReadResult linked = read(Packages.replacePart(source, "word/_rels/document.xml.rels", rels.replace("embeddings/oleObject1.bin", "embeddings/missing.bin")), DocumentFormat.DOCX);
        assertTrue(objects(linked.document()).isEmpty() && linked.warnings().stream().anyMatch(warning -> warning.message().contains("no data part")));
    }

    @Test
    void reportsObjectsOutsideTheBody() throws IOException {
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new TextRun("x"))).withFooter(new HeaderFooter(List.<Block>of(ole(true)))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            assertTrue(write(document, format).result().warnings().stream().anyMatch(warning -> warning.message().contains("embedded object")), format.toString());
        }
    }

    @Test
    void writesAndReadsOdt() throws IOException {
        Written written = write(doc(ole(true), sheet()), DocumentFormat.ODT);
        assertTrue(written.result().warnings().size() == 1 && written.result().warnings().get(0).message().contains("Open XML package"), written.result().warnings().toString());
        assertTrue(Packages.names(written.bytes()).containsAll(List.of("Object 1", "ObjectReplacements/Object 1")));
        String manifest = part(written.bytes(), "META-INF/manifest.xml");
        assertTrue(manifest.contains("application/vnd.sun.star.oleobject") && manifest.contains("ObjectReplacements/Object 1"));
        assertTrue(part(written.bytes(), "content.xml").contains("<draw:object-ole"));
        ReadResult read = read(written.bytes(), DocumentFormat.ODT);
        assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        List<EmbeddedObject> objects = objects(read.document());
        assertTrue(objects.size() == 1 && objects.get(0).kind() == EmbeddedObjectKind.OLE_STORAGE);
        assertArrayEquals(OLE, objects.get(0).data());
        assertTrue(Math.abs(objects.get(0).width().points() - 150) < 0.1 && Math.abs(objects.get(0).height().points() - 75) < 0.1 && objects.get(0).preview().mediaType() == ImageMediaType.PNG);
        PortableDocument viaDocx = read(write(doc(ole(true)), DocumentFormat.DOCX).bytes(), DocumentFormat.DOCX).document();
        assertEquals(1, objects(read(write(viaDocx, DocumentFormat.ODT).bytes(), DocumentFormat.ODT).document()).size(), "DOCX to ODT keeps the object");
    }

    @Test
    void drawsThePreviewInPdf() throws IOException {
        Written with = write(doc(ole(true)), DocumentFormat.PDF);
        assertTrue(!with.result().hasWarnings() && new String(with.bytes(), StandardCharsets.ISO_8859_1).contains("/Subtype /Image"));
        Written without = write(doc(ole(false)), DocumentFormat.PDF);
        assertTrue(!new String(without.bytes(), StandardCharsets.ISO_8859_1).contains("/Subtype /Image")
                && without.result().warnings().stream().anyMatch(warning -> warning.message().contains("without a preview")));
        TableBlock cell = new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(ole(true))))));
        assertTrue(new String(write(new PortableDocument(new DocumentMetadata(), new Section(cell)), DocumentFormat.PDF).bytes(), StandardCharsets.ISO_8859_1).contains("/Subtype /Image"));
    }
}
