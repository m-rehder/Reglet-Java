package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.EmbeddedObjectKind;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageConversion;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Port of ImageConversionChecks and MetafileChecks as far as readers and writers are concerned; the decoders and the
 * translation are compared with .NET in {@code ImageReadingTest} of reglet-core.
 */
class ImageImportTest {
    private static final Path FIXTURES = Path.of("..", "reglet-core", "src", "test", "resources", "parity", "images");

    private static byte[] fixture(String name) throws IOException {
        return Files.readAllBytes(FIXTURES.resolve(name));
    }

    private static ReadResult html(String type, byte[] picture) throws IOException {
        String source = "<img src=\"data:" + type + ";base64," + Base64.getEncoder().encodeToString(picture) + "\">";
        return DocumentReader.read(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), DocumentFormat.HTML);
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private static List<ImageBlock> images(PortableDocument document) {
        return document.sections().get(0).blocks().stream().flatMap(block -> block instanceof ImageBlock image ? Stream.of(image)
                : block instanceof Paragraph paragraph ? paragraph.inlines().stream().filter(InlineImage.class::isInstance).map(inline -> ((InlineImage) inline).image()) : Stream.of()).toList();
    }

    private static ImageBlock png() {
        return new ImageBlock(TestImages.rgbPng(4, 4, 255, 0, 0), ImageMediaType.PNG).withWidth(Length.fromPoints(100)).withHeight(Length.fromPoints(75));
    }

    /** The package with its PNG picture under the folder replaced by other bytes, renamed and typed. */
    private static byte[] replace(byte[] bytes, String folder, byte[] picture, String extension, String type) {
        List<Packages.Entry> entries = new ArrayList<>();
        for (Packages.Entry entry : Packages.entries(bytes)) {
            String name = entry.name();
            byte[] data = entry.data();
            if (name.startsWith(folder) && name.endsWith(".png")) {
                name = name.substring(0, name.length() - 3) + extension;
                data = picture;
            } else if (name.endsWith(".xml") || name.endsWith(".rels")) {
                String text = new String(data, StandardCharsets.UTF_8).replace(".png\"", "." + extension + "\"");
                text = name.endsWith("manifest.xml") ? text.replace("image/png", type) : text;
                data = text.replace("<Default Extension=\"xml\"", "<Default Extension=\"" + extension + "\" ContentType=\"" + type + "\"/><Default Extension=\"xml\"").getBytes(StandardCharsets.UTF_8);
            }
            entries.add(new Packages.Entry(name, data));
        }
        return Packages.zip(entries);
    }

    private static ReadResult reread(Block block, DocumentFormat format, byte[] picture, String extension) throws IOException {
        byte[] changed = replace(Packages.write(document(block), format), format == DocumentFormat.ODT ? "Pictures/" : "word/media/", picture, extension, "image/" + extension);
        return DocumentReader.read(new ByteArrayInputStream(changed), format);
    }

    @Test
    void readersConvertPictures() throws IOException {
        byte[] gif = fixture("gif-transparent.gif");
        for (ReadResult read : List.of(html("image/gif", gif), html("image/bmp", fixture("bmp-24bit.bmp")))) {
            assertEquals(ImageMediaType.PNG, images(read.document()).get(0).mediaType());
            assertTrue(read.warnings().isEmpty(), read.warnings().toString());
        }
        assertTrue(html("image/gif", fixture("gif-animated.gif")).warnings().stream().anyMatch(warning -> warning.message().contains("first frame")));

        assertArrayEquals(ImageConversion.toPng(gif), images(reread(png(), DocumentFormat.ODT, gif, "gif").document()).get(0).data());
        for (String[] part : new String[][] {{"gif-transparent.gif", "gif"}, {"bmp-24bit.bmp", "bmp"}, {"tiff-rgb-lzw.tif", "tiff"}}) {
            byte[] picture = fixture(part[0]);
            assertArrayEquals(ImageConversion.toPng(picture), images(reread(png(), DocumentFormat.DOCX, picture, part[1]).document()).get(0).data(), part[1]);
        }

        // An SVG's raster fallback named .gif is converted, not typed PNG over GIF bytes.
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>".getBytes(StandardCharsets.UTF_8);
        ImageBlock fallback = images(reread(new ImageBlock(svg, ImageMediaType.SVG).withRasterFallback(png()), DocumentFormat.DOCX, gif, "gif").document()).get(0).rasterFallback();
        assertArrayEquals(ImageConversion.toPng(gif), fallback.data());
    }

    @Test
    void readersReportWhatIsNoPicture() throws IOException {
        // A JPEG under a GIF type is taken as the JPEG it is, and every writer takes it.
        byte[] jpeg = Base64.getDecoder().decode("/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAAMCAgICAgMCAgIDAwMDBAYEBAQEBAgGBgUGCQgKCgkICQkKDA8MCgsOCwkJDRENDg8QEBEQCgwSExIQEw8QEBD/yQALCAABAAEBAREA/8wABgAQEAX/2gAIAQEAAD8A0s8g/9k=");
        PortableDocument mislabelled = html("image/gif", jpeg).document();
        assertEquals(ImageMediaType.JPEG, images(mislabelled).get(0).mediaType());
        assertTrue(Packages.write(mislabelled, DocumentFormat.PDF).length > 0);

        ReadResult junk = html("image/gif", "not a picture".getBytes(StandardCharsets.UTF_8));
        assertTrue(images(junk.document()).isEmpty());
        assertEquals(1, junk.warnings().size(), junk.warnings().toString());

        // A zlib stream that asks for a preset dictionary is an image error, which a reader reports.
        byte[] deflate = tiff(new byte[] {0x78, (byte) 0xBB, 0, 0, 0, 1}, "256:3:1", "257:3:1", "258:3:8", "259:3:8", "262:3:1", "273:4:@", "277:3:1", "279:4:6");
        assertThrows(ImageException.class, () -> ImageConversion.toPng(deflate));
        assertTrue(html("image/tiff", deflate).warnings().stream().anyMatch(warning -> warning.message().contains("cannot be read")));

        // A file that only claims to be a metafile is reported, not taken as SVG.
        ReadResult broken = reread(png(), DocumentFormat.DOCX, "not a metafile".getBytes(StandardCharsets.UTF_8), "emf");
        assertTrue(images(broken.document()).isEmpty() && !broken.warnings().isEmpty());
    }

    /** A TIFF of one directory; an entry is {@code tag:type:value[*count]} in the order of the tags, {@code @} the place of the data. */
    private static byte[] tiff(byte[] data, String... entries) {
        int start = 8 + 2 + entries.length * 12 + 4;
        ByteBuffer head = ByteBuffer.allocate(start).order(ByteOrder.LITTLE_ENDIAN);
        head.put("II*\0".getBytes(StandardCharsets.US_ASCII)).putInt(8).putShort((short) entries.length);
        ByteArrayOutputStream arrays = new ByteArrayOutputStream();
        for (String entry : entries) {
            String[] parts = entry.split("[:*]");
            int size = parts[1].equals("3") ? 2 : parts[1].equals("1") ? 1 : 4;
            int count = parts.length > 3 ? Integer.parseInt(parts[3]) : 1;
            int value = parts[2].equals("@") ? start : Integer.parseInt(parts[2]);
            ByteBuffer values = ByteBuffer.allocate(Math.max(4, count * size)).order(ByteOrder.LITTLE_ENDIAN);
            for (int index = 0; index < count; index++) {
                if (size == 1) {
                    values.put((byte) value);
                } else if (size == 2) {
                    values.putShort((short) value);
                } else {
                    values.putInt(value);
                }
            }
            head.putShort(Short.parseShort(parts[0])).putShort(Short.parseShort(parts[1])).putInt(count);
            if (count * size <= 4) {
                head.put(values.array());
            } else {
                head.putInt(start + data.length + arrays.size());
                arrays.writeBytes(values.array());
            }
        }
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        file.writeBytes(head.array());
        file.writeBytes(data);
        file.writeBytes(arrays.toByteArray());
        return file.toByteArray();
    }

    private static void ends(byte[] picture, int seconds, String what) {
        assertTimeout(Duration.ofSeconds(seconds), () -> {
            try {
                ImageConversion.toPng(picture);
            } catch (ImageException refused) {
                // Refused is as good as decoded, as long as it ends soon.
            }
        }, what);
    }

    @Test
    void boundsHostileTiffs() {
        // Strips that all start at one offset and run to the end of the file (no byte counts): no copy per strip.
        String[] column = {"256:3:1", "257:4:500000", "258:3:8", "259:3:1", "262:3:1", "273:4:@*500000", "277:3:1", "278:3:1"};
        ends(tiff(new byte[2_000_000], column), 5, "shared strips");

        // Packed strips that overlap (every offset in a run of no-op bytes) are refused, not read whole each.
        byte[] noOps = new byte[40_000];
        Arrays.fill(noOps, (byte) 0x80);
        byte[] overlapping = tiff(noOps, "256:3:1", "257:4:20000", "258:3:8", "259:3:32773".replace("32773", "-32763"), "262:3:1", "273:3:8000*20000", "277:3:1", "278:3:1");
        assertTimeout(Duration.ofSeconds(2), () -> assertThrows(ImageException.class, () -> ImageConversion.toPng(overlapping)));

        // Thousands of unused tags over the whole file cost nothing; tiles far larger than the image are refused.
        List<String> tags = new ArrayList<>(List.of("256:3:1", "257:3:1", "258:3:8", "262:3:1", "273:4:@", "277:3:1", "279:4:1"));
        tags.addAll(Collections.nCopies(4000, "30000:1:0*50000"));
        ends(tiff(new byte[1], tags.toArray(String[]::new)), 2, "unused tags");
        byte[] tiles = tiff(new byte[1], "256:3:1", "257:3:1", "258:3:8", "262:3:1", "277:3:1", "322:3:10000", "323:3:10000", "324:4:8", "325:4:1");
        assertThrows(ImageException.class, () -> ImageConversion.toPng(tiles));
    }

    @Test
    void readersTranslateMetafiles() throws IOException {
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            for (String kind : List.of("emf", "wmf")) {
                ReadResult read = reread(png(), format, fixture("shapes." + kind), kind);
                ImageBlock picture = images(read.document()).get(0);
                assertTrue(picture.mediaType() == ImageMediaType.SVG && read.warnings().isEmpty(), format + " " + kind + read.warnings());
                assertEquals(100, picture.width().points(), 0.01);
            }
        }

        // RTF: both kinds, sized by the goal width and height.
        String rtf = "{\\rtf1\\ansi{\\pict\\emfblip\\picwgoal2000\\pichgoal1500 " + HexFormat.of().formatHex(fixture("shapes.emf")) + "}\\par{\\pict\\wmetafile8\\picwgoal1440\\pichgoal720 "
                + HexFormat.of().formatHex(fixture("shapes.wmf")) + "}\\par}";
        ReadResult pictures = DocumentReader.read(new ByteArrayInputStream(rtf.getBytes(StandardCharsets.US_ASCII)), DocumentFormat.RTF);
        assertEquals(List.of(), pictures.warnings());
        List<ImageBlock> sized = pictures.document().sections().get(0).blocks().stream().map(block -> ((InlineImage) ((Paragraph) block).inlines().get(0)).image()).toList();
        assertTrue(sized.stream().allMatch(image -> image.mediaType() == ImageMediaType.SVG));
        assertEquals("100.0 36.0", sized.get(0).width().points() + " " + sized.get(1).height().points());

        // The preview of an embedded object: read as SVG, a placeholder in DOCX, kept in ODT.
        EmbeddedObject ole = new EmbeddedObject(new byte[] {1, 2, 3}, EmbeddedObjectKind.OLE_STORAGE, Length.fromPoints(100), Length.fromPoints(75)).withProgId("Excel.Sheet.12").withPreview(png());
        EmbeddedObject embedded = embedded(reread(ole, DocumentFormat.DOCX, fixture("shapes.wmf"), "wmf").document());
        assertEquals(ImageMediaType.SVG, embedded.preview().mediaType());
        WriteResult written = DocumentWriter.write(document(embedded), new ByteArrayOutputStream(), DocumentFormat.DOCX);
        assertTrue(written.warnings().stream().anyMatch(warning -> warning.message().contains("placeholder")), written.warnings().toString());
        assertEquals(ImageMediaType.SVG, embedded(Packages.read(Packages.write(document(embedded), DocumentFormat.ODT), DocumentFormat.ODT)).preview().mediaType());
    }

    private static EmbeddedObject embedded(PortableDocument document) {
        return (EmbeddedObject) document.sections().get(0).blocks().stream().filter(EmbeddedObject.class::isInstance).findFirst().orElseThrow();
    }

    @Test
    void pdfDrawsMetafilesAsVectors() throws IOException {
        ImageBlock svg = new ImageBlock(ImageConversion.toSvg(fixture("shapes.emf")), ImageMediaType.SVG);
        PortableDocument document = document(svg, new Paragraph(List.of(new TextRun("Inline "), new InlineImage(svg.withWidth(Length.fromPoints(60)).withHeight(Length.fromPoints(45))), new TextRun(" picture."))));
        ByteArrayOutputStream pdf = new ByteArrayOutputStream();
        assertEquals(List.of(), DocumentWriter.write(document, pdf, DocumentFormat.PDF).warnings());
        String content = PdfStreams.decompress(pdf.toByteArray());
        assertFalse(content.contains("/Subtype /Image") || content.contains("/Subtype/Image"), "vectors, not images");
        assertTrue(content.split(" c\n").length > 20, "the curves are drawn");
    }
}
