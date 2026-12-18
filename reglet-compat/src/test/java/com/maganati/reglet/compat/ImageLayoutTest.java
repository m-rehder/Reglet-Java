package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageCrop;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.Section;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.odt.OdtDocumentWriter;
import com.maganati.reglet.odt.OdtWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Port of ImageLayoutChecks (phase AA): cropping and floating images with text wrap in DOCX and ODT; the PDF crops via a
 * clipping path and wraps text around floating images line by line.
 */
class ImageLayoutTest {
    private static final XNamespace STYLE = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:style:1.0");
    private static final XNamespace DRAW = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:drawing:1.0");
    private static final XNamespace SVG = XNamespace.get("urn:oasis:names:tc:opendocument:xmlns:svg-compatible:1.0");
    private static final byte[] RED = TestImages.rgbPng(8, 4, 255, 0, 0);
    private static final byte[] SVG_SQUARE = "<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"><rect width=\"10\" height=\"10\"/></svg>"
            .getBytes(StandardCharsets.UTF_8);

    private static PortableDocument document(Section section) {
        return new PortableDocument(new DocumentMetadata(), List.of(section));
    }

    private static ImageBlock image() {
        return new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(40)).withCrop(new ImageCrop(0.1, 0.1, 0.1, 0.1))
                .withWrap(ImageWrap.SQUARE).withOffsetX(Length.fromPoints(6)).withOffsetY(Length.fromPoints(4));
    }

    private static PortableDocument imageDocument() {
        return document(new Section(image()));
    }

    /** A 220 pt wide page with 10 pt margins. */
    private static Section page(double height, Block... blocks) {
        return new Section(List.of(blocks)).withPageSize(new PageSize(Length.fromPoints(220), Length.fromPoints(height))).withMargins(new PageMargins(Length.fromPoints(10)));
    }

    private static WriteResult write(PortableDocument document, DocumentFormat format, ByteArrayOutputStream buffer) {
        try {
            return DocumentWriter.write(document, buffer, format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static ReadResult read(byte[] bytes, DocumentFormat format) {
        try {
            return DocumentReader.read(new ByteArrayInputStream(bytes), format);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static ImageBlock onlyImage(PortableDocument document) {
        List<ImageBlock> images = images(document);
        assertEquals(1, images.size());
        return images.get(0);
    }

    private static List<ImageBlock> images(PortableDocument document) {
        return document.sections().stream().flatMap(section -> section.blocks().stream()).filter(ImageBlock.class::isInstance).map(ImageBlock.class::cast).toList();
    }

    private static List<String> pdfPages(byte[] pdf) {
        try {
            return DocumentReader.readPdfPages(new ByteArrayInputStream(pdf));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static String pdfContent(PortableDocument document) {
        return PdfStreams.decompress(Packages.write(document, DocumentFormat.PDF));
    }

    private static Matcher find(String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        assertTrue(matcher.find(), regex);
        return matcher;
    }

    private static int matches(String text, String regex) {
        return (int) Pattern.compile(regex).matcher(text).results().count();
    }

    @Test
    void readsInheritedOdtImageStyle() {
        byte[] odt = Packages.write(imageDocument(), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(odt, "content.xml"), true);
        XElement child = content.root().descendants(STYLE.name("style")).stream().filter(element -> "graphic".equals(element.attributeValue(STYLE.name("family")))).findFirst().orElseThrow();
        XElement properties = child.element(STYLE.name("graphic-properties"));
        XElement parent = new XElement(STYLE.name("style"), new XAttribute(STYLE.name("name"), "ImportedParent"), new XAttribute(STYLE.name("family"), "graphic"),
                new XElement(properties));
        child.addBeforeSelf(parent);
        child.setAttributeValue(STYLE.name("parent-style-name"), "ImportedParent");
        properties.remove();
        ImageBlock image = onlyImage(read(Packages.replacePart(odt, "content.xml", content.toString()), DocumentFormat.ODT).document());
        assertTrue(image.wrap() == ImageWrap.SQUARE && Math.abs(image.crop().left() - 0.1) < 0.01, "ODT: image wrap and crop are inherited from the parent graphic style.");
    }

    @Test
    void writesDocxImage() {
        byte[] docx = Packages.write(imageDocument(), DocumentFormat.DOCX);
        String body = Packages.readText(docx, "word/document.xml");
        for (String part : List.of("<a:srcRect", "l=\"10000\"", "<wp:anchor", "<wp:wrapSquare", "<wp:positionH")) {
            assertTrue(body.contains(part), part);
        }
        ImageBlock image = onlyImage(read(docx, DocumentFormat.DOCX).document());
        assertTrue(image.wrap() == ImageWrap.SQUARE && Math.abs(image.offsetX().points() - 6) < 0.01 && Math.abs(image.offsetY().points() - 4) < 0.01
                && Math.abs(image.crop().left() - 0.1) < 0.01, "DOCX: image wrap, offsets and crop survive a read/write cycle.");
        XNamespace a = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/main");
        XNamespace wp = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing");
        XDocument xml = XDocument.parse(body, true);
        xml.root().descendants(a.name("srcRect")).get(0).setAttributeValue(XName.of("l"), "10%");
        xml.root().descendants(wp.name("positionH")).get(0).setAttributeValue(XName.of("relativeFrom"), "leftMargin");
        ReadResult changed = read(Packages.replacePart(docx, "word/document.xml", xml.toString()), DocumentFormat.DOCX);
        ImageBlock changedImage = onlyImage(changed.document());
        assertTrue(Math.abs(changedImage.crop().left() - 0.1) < 0.01 && changedImage.horizontalRelativeTo() == HorizontalAnchor.COLUMN
                && changed.warnings().stream().anyMatch(warning -> warning.message().contains("image position")),
                "DOCX: percent crops are read and unsupported anchor positions are reported.");
    }

    @Test
    void roundTripsFloatingImagesAcrossFormats() {
        for (ImageWrap wrap : List.of(ImageWrap.SQUARE, ImageWrap.TOP_AND_BOTTOM)) {
            ImageBlock image = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(40)).withWrap(wrap)
                    .withOffsetX(Length.fromPoints(-6)).withOffsetY(Length.fromPoints(-4)).withCrop(new ImageCrop(0.1, 0.2, 0.3, 0.1));
            PortableDocument document = document(new Section(image));
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.DOCX)) {
                document = Packages.read(Packages.write(document, format), format);
                ImageBlock read = onlyImage(document);
                assertTrue(read.wrap() == wrap && Math.abs(read.offsetX().points() + 6) < 0.01 && Math.abs(read.offsetY().points() + 4) < 0.01
                        && Math.abs(read.crop().right() - 0.3) < 0.01, format + ": " + wrap + " and negative offsets survive format conversion.");
            }
        }
    }

    /** The y coordinate of a drawn text line. */
    private static double baselineOf(String content, String text) {
        return Double.parseDouble(find(content, "[0-9.]+ ([0-9.]+) Td\n\\(" + Pattern.quote(text) + "\\) Tj").group(1));
    }

    /** OF-B06: through, behind and in front keep their meaning in DOCX, ODT and the PDF, where they reserve no space. */
    @Test
    void keepsTheWrapKind() {
        for (ImageWrap wrap : List.of(ImageWrap.THROUGH, ImageWrap.BEHIND, ImageWrap.IN_FRONT)) {
            ImageBlock image = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(40)).withHeight(Length.fromPoints(20)).withWrap(wrap);
            PortableDocument document = document(new Section(image));
            String body = Packages.readText(Packages.write(document, DocumentFormat.DOCX), "word/document.xml");
            assertTrue(body.contains(wrap == ImageWrap.THROUGH ? "<wp:wrapThrough" : "<wp:wrapNone"), "DOCX: " + wrap);
            assertTrue(body.contains(wrap == ImageWrap.BEHIND ? "behindDoc=\"1\"" : "behindDoc=\"0\""), "DOCX: " + wrap + " writes its layer.");
            assertFalse(body.contains("<wp:wrapTopAndBottom"));
            // The closing point of the wrap polygon was written as a second wp:start (invalid; .NET 6164c66).
            assertTrue(body.split("<wp:start ", -1).length - 1 == (wrap == ImageWrap.THROUGH ? 1 : 0), "DOCX: " + wrap + " has one polygon start.");

            byte[] odt = Packages.write(document, DocumentFormat.ODT);
            String styles = Packages.readText(odt, "styles.xml") + Packages.readText(odt, "content.xml");
            assertTrue(styles.contains("style:wrap=\"run-through\""), "ODT: " + wrap + " runs through the text.");
            assertTrue(styles.contains(wrap == ImageWrap.IN_FRONT ? "style:run-through=\"foreground\"" : "style:run-through=\"background\""), "ODT: " + wrap + " writes its layer.");

            // The PDF draws the image without moving the text.
            Section section = page(120, image, new Paragraph(new TextRun("AFTERIMAGE")));
            String content = pdfContent(document(section));
            int imageAt = content.indexOf("40 0 0 20");
            int textAt = content.indexOf("(AFTERIMAGE) Tj");
            assertTrue(imageAt >= 0 && textAt >= 0, "PDF: the " + wrap + " image and the text are drawn.");
            assertTrue(wrap == ImageWrap.IN_FRONT ? imageAt > textAt : imageAt < textAt, "PDF: drawing order of " + wrap);
            // Like Word and LibreOffice, the PDF gives only the image's own (empty) anchor paragraph a line.
            String plain = pdfContent(document(section.withBlocks(List.of(new Paragraph(List.<Inline>of()), new Paragraph(new TextRun("AFTERIMAGE"))))));
            assertEquals(baselineOf(plain, "AFTERIMAGE"), baselineOf(content, "AFTERIMAGE"), 0.01, "PDF: " + wrap + " moves the following text by the anchor paragraph only.");

            // ODF has one representation for "text in front of the image", so a through wrap reads back as behind there.
            for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
                ImageWrap expected = format == DocumentFormat.ODT && wrap == ImageWrap.THROUGH ? ImageWrap.BEHIND : wrap;
                assertEquals(expected, onlyImage(Packages.read(Packages.write(document, format), format)).wrap(), format + ": " + wrap);
            }
        }
    }

    @Test
    void writesOdtImage() {
        byte[] odt = Packages.write(imageDocument(), DocumentFormat.ODT);
        String content = Packages.readText(odt, "content.xml");
        for (String part : List.of("text:anchor-type=\"paragraph\"", "style:wrap=\"parallel\"", "fo:clip=\"rect(", "svg:x=\"")) {
            assertTrue(content.contains(part), part);
        }
        XDocument xml = XDocument.parse(content, true);
        XElement frame = xml.root().descendants(DRAW.name("frame")).get(0);
        String name = frame.attributeValue(DRAW.name("style-name"));
        XElement graphic = xml.root().descendants(STYLE.name("style")).stream().filter(element -> name.equals(element.attributeValue(STYLE.name("name")))).findFirst().orElseThrow()
                .element(STYLE.name("graphic-properties"));
        assertTrue("parallel".equals(graphic.attributeValue(STYLE.name("wrap"))) && frame.attribute(STYLE.name("wrap")) == null, "ODT: wrap is written in the frame's graphic style.");
        ImageBlock image = onlyImage(read(odt, DocumentFormat.ODT).document());
        assertTrue(image.wrap() == ImageWrap.SQUARE && Math.abs(image.offsetX().points() - 6) < 0.01 && Math.abs(image.offsetY().points() - 4) < 0.01
                && Math.abs(image.crop().left() - 0.1) < 0.01, "ODT: image wrap, offsets and crop survive a read/write cycle.");
        frame.setAttributeValue(SVG.name("width"), "-1pt");
        frame.setAttributeValue(SVG.name("x"), "NaNpt");
        ReadResult recovered = read(Packages.replacePart(odt, "content.xml", xml.toString()), DocumentFormat.ODT);
        ImageBlock recoveredImage = onlyImage(recovered.document());
        assertTrue(recovered.warnings().stream().anyMatch(warning -> warning.message().contains("image length")) && recoveredImage.width() == null
                && recoveredImage.offsetX() == null, "ODT: invalid image dimensions and offsets are reported without rejecting the image.");
    }

    @Test
    void writesTemplateImageStyles() throws IOException {
        byte[] input = Packages.write(document(new Section(List.<Block>of(image(), new Paragraph(new TextRun("{{Images}}"))))), DocumentFormat.ODT);
        XDocument content = XDocument.parse(Packages.readText(input, "content.xml"), true);
        XElement oldStyle = content.root().descendants(STYLE.name("style")).stream().filter(node -> "graphic".equals(node.attributeValue(STYLE.name("family")))).findFirst().orElseThrow();
        oldStyle.setAttributeValue(STYLE.name("name"), "PDImage_image2_png");
        content.root().descendants(DRAW.name("frame")).get(0).setAttributeValue(DRAW.name("style-name"), "PDImage_image2_png");
        byte[] pkg = Packages.replacePart(input, "content.xml", content.toString());
        ImageBlock png = new ImageBlock(TestImages.rgbPng(2, 2, 0, 0, 255), ImageMediaType.PNG).withWrap(ImageWrap.SQUARE);
        ImageBlock svg = new ImageBlock("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"10\" height=\"10\"/>".getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG)
                .withWrap(ImageWrap.TOP_AND_BOTTOM);
        DocumentTemplate template = DocumentTemplate.fromBytes(pkg).bindBlocks("Images", List.<Block>of(png, svg));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        new OdtDocumentWriter().write(PortableDocument.create().build(), output, new OdtWriteOptions().withTemplate(template));
        XDocument result = XDocument.parse(Packages.readText(output.toByteArray(), "content.xml"), true);
        List<String> names = result.root().descendants(STYLE.name("style")).stream().filter(node -> "graphic".equals(node.attributeValue(STYLE.name("family"))))
                .map(node -> node.attributeValue(STYLE.name("name"))).toList();
        List<String> references = result.root().descendants(DRAW.name("frame")).stream().map(node -> node.attributeValue(DRAW.name("style-name"))).toList();
        assertTrue(names.size() == 3 && names.stream().distinct().count() == 3 && names.containsAll(references), "ODT: template image styles stay unique: " + names + " " + references);
        List<ImageBlock> images = images(read(output.toByteArray(), DocumentFormat.ODT).document());
        assertTrue(images.size() == 3 && images.get(1).wrap() == ImageWrap.SQUARE && images.get(2).wrap() == ImageWrap.TOP_AND_BOTTOM,
                "ODT: PNG and SVG image wrapping survives template insertion.");
    }

    @Test
    void writesHeaderImageStyles() {
        byte[] odt = Packages.write(document(new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(image()))), DocumentFormat.ODT);
        assertTrue(Packages.readText(odt, "styles.xml").contains("style:wrap=\"parallel\""), "ODT: header images have graphic styles in styles.xml.");
        HeaderFooter header = read(odt, DocumentFormat.ODT).document().sections().get(0).header();
        assertNotNull(header);
        ImageBlock readImage = header.blocks().stream().filter(ImageBlock.class::isInstance).map(ImageBlock.class::cast).findFirst().orElseThrow();
        assertTrue(readImage.wrap() == ImageWrap.SQUARE && Math.abs(readImage.offsetX().points() - 6) < 0.01, "ODT: header image styling survives reading.");
    }

    @Test
    void rendersPdfImage() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = write(imageDocument(), DocumentFormat.PDF, buffer);
        assertTrue(PdfStreams.decompress(buffer.toByteArray()).contains("W n"), "PDF: clipping path.");
        assertFalse(result.warnings().stream().anyMatch(warning -> warning.message().contains("floating images")), "PDF: floating image is placed, not reported.");
    }

    @Test
    void positionsFloatingPdfImages() {
        for (boolean vector : new boolean[] {false, true}) {
            for (ImageWrap wrap : List.of(ImageWrap.SQUARE, ImageWrap.TOP_AND_BOTTOM)) {
                ImageBlock image = new ImageBlock(vector ? SVG_SQUARE : RED, vector ? ImageMediaType.SVG : ImageMediaType.PNG).withWidth(Length.fromPoints(80))
                        .withHeight(Length.fromPoints(40)).withWrap(wrap).withOffsetX(Length.fromPoints(6)).withOffsetY(Length.fromPoints(4));
                String content = pdfContent(document(page(120, image, new Paragraph(new TextRun("AFTERIMAGE")))));
                assertTrue(content.contains(vector ? "8 0 0 -4 16 106 cm" : "80 0 0 40 16 66 cm"), "PDF: " + (vector ? "SVG" : "raster") + " float uses both offsets and the size.");
                assertTrue(content.contains("(AFTERIMAGE)"));
                if (wrap == ImageWrap.TOP_AND_BOTTOM) {
                    assertTrue(baselineOf(content, "AFTERIMAGE") < 66, "PDF: top-and-bottom wrap places the next line below the image.");
                }
            }
        }

        ImageBlock wide = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(200)).withHeight(Length.fromPoints(40)).withWrap(ImageWrap.SQUARE);
        List<String> widePages = pdfPages(Packages.write(document(page(120, wide, new Paragraph(new TextRun("WIDEFOLLOWING")))), DocumentFormat.PDF));
        assertTrue(widePages.size() <= 2 && widePages.stream().anyMatch(page -> page.contains("WIDEFOLLOWING")), "PDF: a full-width floating image moves following text below it.");

        DoubleFunction<ImageBlock> floating = offset -> new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(40)).withHeight(Length.fromPoints(40))
                .withWrap(ImageWrap.SQUARE).withOffsetX(Length.fromPoints(offset));
        String multiple = pdfContent(document(page(120, floating.apply(0), floating.apply(160), new Paragraph(new TextRun("BETWEEN")))));
        assertTrue(Pattern.compile("56 [0-9.]+ Td\n\\(BETWEEN\\) Tj").matcher(multiple).find(), "PDF: text avoids floating pictures on both sides.");
    }

    /** A PNG whose right half is transparent. */
    private static byte[] halfTransparentPng(int width, int height) {
        return TestImages.png(width, height, 6, 8, (x, y) -> new int[] {255, 0, 0, x < width / 2 ? 255 : 0});
    }

    private static double firstLineX(PortableDocument document, String text) {
        return Double.parseDouble(find(pdfContent(document), "([0-9.]+) [0-9.]+ Td\n\\(" + text + "\\) Tj").group(1));
    }

    /** OF-B06: a through wrap reserves only the visible shape, so the text comes closer than with a square wrap. */
    @Test
    void wrapsThroughTheVisibleShape() {
        byte[] png = halfTransparentPng(80, 40);
        Function<ImageWrap, Double> firstLine = wrap -> firstLineX(document(page(160, new ImageBlock(png, ImageMediaType.PNG).withWidth(Length.fromPoints(80))
                .withHeight(Length.fromPoints(40)).withWrap(wrap), new Paragraph(new TextRun("WRAPPEDTEXT")))), "WRAPPEDTEXT");
        assertNotNull(Internals.call("com.maganati.reglet.pdf.ImageContour", "from", png, ImageMediaType.PNG), "the test image has a contour");
        double square = firstLine.apply(ImageWrap.SQUARE);
        double through = firstLine.apply(ImageWrap.THROUGH);
        assertTrue(square > 80, "PDF: a square wrap uses the whole width of the image: " + square);
        assertTrue(through < square && through > 40, "PDF: a through wrap uses only the opaque half (" + through + " vs " + square + ").");
        // An opaque image has no contour: through and square wrap alike.
        ImageBlock opaque = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(40)).withWrap(ImageWrap.THROUGH);
        assertEquals(square, firstLineX(document(page(160, opaque, new Paragraph(new TextRun("OPAQUETEXT")))), "OPAQUETEXT"), 0.01, "PDF: an opaque image wraps like a square one.");
    }

    @Test
    void wrapsPdfTextLineByLine() {
        for (double offsetY : new double[] {0, 50}) {
            for (boolean background : new boolean[] {false, true}) {
                ImageBlock image = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(30)).withWrap(ImageWrap.SQUARE)
                        .withOffsetY(Length.fromPoints(offsetY));
                List<String> words = IntStream.range(0, 45).mapToObj(index -> String.format("word%02d", index)).toList();
                Paragraph paragraph = new Paragraph(new TextRun(String.join(" ", words))).withStyle(ParagraphStyle.DEFAULT.withBackground(background ? Color.fromHex("FFFF00") : null));
                byte[] pdf = Packages.write(document(page(180, image, paragraph)), DocumentFormat.PDF);
                String content = PdfStreams.decompress(pdf);
                // The smallest x of each line, in the order of the lines.
                Map<Double, Double> lines = new LinkedHashMap<>();
                Matcher matcher = Pattern.compile("([0-9.]+) ([0-9.]+) Td\n\\(word[0-9]{2}\\) Tj").matcher(content);
                while (matcher.find()) {
                    lines.merge(Double.parseDouble(matcher.group(2)), Double.parseDouble(matcher.group(1)), Math::min);
                }
                List<Double> positions = new ArrayList<>(lines.values());
                assertTrue(positions.contains(96.0) && positions.contains(10.0) && positions.get(0) == (offsetY == 0 ? 96.0 : 10.0),
                        "PDF: each line wraps only while it intersects the floating image: " + positions);
                String text = String.join(" ", pdfPages(pdf));
                assertTrue(words.stream().allMatch(word -> matches(text, "\\b" + word + "\\b") == 1), "PDF: line-by-line float wrapping preserves all words.");
                if (background) {
                    assertTrue(content.contains("1 1 0 rg"), "PDF: wrapping keeps paragraph shading.");
                }
            }
        }

        ImageBlock floatImage = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(20)).withWrap(ImageWrap.SQUARE);
        Paragraph next = new Paragraph(new TextRun("AFTERPAGE")).withStyle(ParagraphStyle.DEFAULT.withSpaceBefore(Length.fromPoints(30)));
        List<Block> blocks = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            blocks.add(new Paragraph(new TextRun("Filler")));
        }
        blocks.add(floatImage);
        blocks.add(next);
        byte[] pdf = Packages.write(document(page(120, blocks.toArray(Block[]::new))), DocumentFormat.PDF);
        assertTrue(pdfPages(pdf).size() > 1 && Pattern.compile("10 [0-9.]+ Td\n\\(AFTERPAGE\\) Tj").matcher(PdfStreams.decompress(pdf)).find(),
                "PDF: a paragraph moved to the next page no longer reserves space for the previous page's float.");
    }

    private record Case(String name, PortableDocument document, double plainStart, double narrowStart) {}

    /**
     * AA01: a list entry with its marker, a bordered paragraph, a keep-together paragraph and a paragraph with a note
     * take the width their own line leaves beside a floating image; a paragraph that breaks in the middle flows over the
     * full width again on the following page.
     */
    @Test
    void wrapsComplexPdfParagraphs() {
        List<String> words = IntStream.range(0, 40).mapToObj(index -> String.format("w%02d", index)).toList();
        String text = String.join(" ", words);
        java.util.function.Supplier<ImageBlock> floating = () -> new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(30))
                .withWrap(ImageWrap.SQUARE);
        List<Case> cases = List.of(
                new Case("list entry", Lists.document(new DocumentMetadata(), page(180, floating.get(), Lists.list(ListKind.BULLET, List.of(new ListItem(new Paragraph(new TextRun(text))))))),
                        46, 132),
                new Case("bordered paragraph", document(page(180, floating.get(), new Paragraph(new TextRun(text))
                        .withStyle(ParagraphStyle.DEFAULT.withBorders(ParagraphBorders.all(new ParagraphBorder()))))), 10, 96),
                new Case("keep-together paragraph", document(page(180, floating.get(), new Paragraph(new TextRun(text)).withStyle(ParagraphStyle.DEFAULT.withKeepTogether(true)))), 10, 96),
                new Case("paragraph with a note", document(page(180, floating.get(), new Paragraph(List.<Inline>of(new TextRun("REF "),
                        new Footnote(new Paragraph(new TextRun("FNTEXT"))), new TextRun(text))))), 10, 96));
        for (Case test : cases) {
            byte[] pdf = Packages.write(test.document(), DocumentFormat.PDF);
            List<String> pages = PdfStreams.decompressPages(pdf);
            assertEquals(1, pages.size(), "PDF: the " + test.name() + " beside a floating image stays on one page.");
            List<double[]> positions = Pattern.compile("([0-9.]+) ([0-9.]+) Td").matcher(pages.get(0)).results()
                    .map(match -> new double[] {Double.parseDouble(match.group(1)), Double.parseDouble(match.group(2))}).toList();
            // The image covers x 10..90 at the top of the page (y 140..170): no text piece and no list marker may start inside it.
            assertTrue(positions.stream().allMatch(position -> position[1] < 140 || position[1] > 170 || position[0] >= 96),
                    "PDF: the " + test.name() + " wraps line by line around the floating image.");
            List<Double> starts = positions.stream().map(position -> position[0]).distinct().toList();
            assertTrue(starts.contains(test.narrowStart()) && starts.contains(test.plainStart()),
                    "PDF: the " + test.name() + " narrows single lines and uses the full width below the image: " + starts);
            assertEquals(words.size(), matches(String.join(" ", pdfPages(pdf)), "w[0-9]{2}"), "PDF: the " + test.name() + " keeps every word while wrapping.");
        }

        // A paragraph that breaks while the image still reaches into it: the lines on the next page lose its margins.
        ImageBlock floatImage = new ImageBlock(RED, ImageMediaType.PNG).withWidth(Length.fromPoints(80)).withHeight(Length.fromPoints(20)).withWrap(ImageWrap.SQUARE);
        String longText = IntStream.range(0, 60).mapToObj(index -> String.format("x%02d", index)).collect(Collectors.joining(" "));
        byte[] broke = Packages.write(document(page(120, new Paragraph(new TextRun("FILLER")), floatImage, new Paragraph(new TextRun(longText)))), DocumentFormat.PDF);
        List<String> brokePages = PdfStreams.decompressPages(broke);
        assertTrue(brokePages.size() > 1, "PDF: the paragraph breaks across the floating image.");
        assertTrue(Pattern.compile("\n10 [0-9.]+ Td\n").matcher(brokePages.get(1)).find() && !Pattern.compile("\n96 [0-9.]+ Td\n").matcher(brokePages.get(1)).find(),
                "PDF: the lines after a mid-paragraph page break flow over the full width again.");
        assertEquals(60, matches(String.join(" ", pdfPages(broke)), "x[0-9]{2}"), "PDF: a paragraph breaking around a floating image keeps every word.");
    }

    private static PortableDocument svgDocument() {
        return document(new Section(new ImageBlock(SVG_SQUARE, ImageMediaType.SVG).withWidth(Length.fromPoints(20)).withHeight(Length.fromPoints(20))));
    }

    @Test
    void handlesSvg() {
        // ODT supports SVG natively.
        byte[] odt = Packages.write(svgDocument(), DocumentFormat.ODT);
        assertTrue(Packages.readText(odt, "META-INF/manifest.xml").contains("image/svg+xml") && Packages.readText(odt, "content.xml").contains("draw:image"));
        // DOCX and PDF embed or draw the SVG; the details are checked in SvgChecks.
        assertTrue(write(svgDocument(), DocumentFormat.DOCX, new ByteArrayOutputStream()).warnings().stream().anyMatch(warning -> warning.message().contains("SVG")),
                "DOCX: the missing raster fallback is reported.");
        assertFalse(write(svgDocument(), DocumentFormat.PDF, new ByteArrayOutputStream()).warnings().stream().anyMatch(warning -> warning.message().contains("SVG")),
                "PDF: the SVG is drawn.");
    }

    /** C# throws ArgumentOutOfRangeException; the Java port throws IllegalArgumentException. */
    @Test
    void rejectsInvalidValues() {
        ImageBlock image = new ImageBlock(TestImages.rgbPng(4, 2, 0, 0, 255), ImageMediaType.PNG);
        assertThrows(IllegalArgumentException.class, () -> image.withCrop(new ImageCrop(0.6, 0, 0, 0)));
        assertThrows(IllegalArgumentException.class, () -> image.withCrop(new ImageCrop(0.5, 0, 0.5, 0)));
        assertNull(image.crop());
    }
}
