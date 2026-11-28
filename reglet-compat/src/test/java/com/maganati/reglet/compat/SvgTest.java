package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentTemplate;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.docx.DocxDocumentWriter;
import com.maganati.reglet.docx.DocxWriteOptions;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentReader;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.xml.XDocument;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import com.maganati.reglet.pdf.PdfAConformance;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Port of SvgChecks (phase AA, AA03): ODT embeds SVG natively, DOCX as a media part with the SVG extension of the
 * picture, PDF converts a documented subset into vector graphics. SvgConverter is package-private in reglet-pdf and is
 * called through {@link Internals} with the optional registrars left null, as the C# defaults do.
 */
class SvgTest {
    private static final String CONVERTER = "com.maganati.reglet.pdf.SvgConverter";

    /** An SVG with the given content and size attributes. */
    private static byte[] svg(String body, String size) {
        return ("<svg xmlns=\"http://www.w3.org/2000/svg\" " + size + ">" + body + "</svg>").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] svg(String body) {
        return svg(body, "width=\"100\" height=\"50\"");
    }

    private static PortableDocument document(byte[] svg) {
        return document(new ImageBlock(svg, ImageMediaType.SVG));
    }

    private static PortableDocument document(Block block) {
        return new PortableDocument(new DocumentMetadata(), List.of(new Section(block)));
    }

    private record Pdf(byte[] bytes, WriteResult result) {
        String content() {
            return PdfStreams.decompress(bytes);
        }

        String latin() {
            return new String(bytes, StandardCharsets.ISO_8859_1);
        }

        boolean warned(Predicate<String> message) {
            return result.warnings().stream().map(WriteWarning::message).anyMatch(message);
        }

        boolean warned(String part) {
            return warned(message -> message.contains(part));
        }

        boolean warnedIgnoringCase(String part) {
            return warned(message -> message.toLowerCase().contains(part.toLowerCase()));
        }

        String warnings() {
            return result.warnings().stream().map(WriteWarning::message).collect(Collectors.joining("; "));
        }
    }

    private static Pdf pdf(PortableDocument document, PdfWriteOptions options) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            WriteResult result = new PdfDocumentWriter().write(document, buffer, options);
            return new Pdf(buffer.toByteArray(), result);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static Pdf pdf(byte[] svg) {
        return pdf(document(svg), PdfWriteOptions.DEFAULT);
    }

    private static List<String> pages(byte[] pdf) {
        try {
            return DocumentReader.readPdfPages(new ByteArrayInputStream(pdf));
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private record Drawing(String content, double userWidth, double userHeight) {}

    private record Converted(Drawing drawing, List<String> warnings) {
        String content() {
            assertNotNull(drawing, "SVG not converted.");
            return drawing.content();
        }

        boolean warned(String part) {
            return warnings.stream().anyMatch(warning -> warning.contains(part));
        }

        boolean warnedIgnoringCase(String part) {
            return warnings.stream().anyMatch(warning -> warning.toLowerCase().contains(part.toLowerCase()));
        }
    }

    /** SvgConverter.TryConvert(data, alphaState, out warnings). */
    private static Converted convert(byte[] svg, Function<String, String> alphaState) {
        List<String> warnings = new ArrayList<>();
        Object drawing = Internals.call(CONVERTER, "tryConvert", svg, alphaState, warnings, null, null, null, null, null, null, null);
        return new Converted(drawing == null ? null : new Drawing((String) Internals.get(drawing, "content"), (double) Internals.get(drawing, "userWidth"),
                (double) Internals.get(drawing, "userHeight")), warnings);
    }

    private static Converted convert(byte[] svg) {
        return convert(svg, key -> "GS1");
    }

    private static int count(String text, String regex) {
        return (int) Pattern.compile(regex).matcher(text).results().count();
    }

    private static boolean matches(String text, String regex) {
        return Pattern.compile(regex).matcher(text).find();
    }

    // --- PDF ------------------------------------------------------------------------------------------------------

    @Test
    void convertsSvgToPdf() {
        Pdf pdf = pdf(svg("<rect x=\"10\" y=\"10\" width=\"80\" height=\"30\" fill=\"#ff0000\" stroke=\"#0000ff\" stroke-width=\"2\"/>"));
        assertFalse(pdf.warned("SVG"), "PDF: a supported SVG is drawn without a warning.");
        String content = pdf.content();
        assertTrue(content.contains(" re") && content.contains("1 0 0 rg") && content.contains("0 0 1 RG") && content.contains(" cm"), content);
    }

    @Test
    void reportsUnsupportedSvgParts() {
        Pdf pdf = pdf(svg("<text x=\"10\" y=\"20\"><tspan rotate=\"10\">Hello</tspan></text><circle cx=\"20\" cy=\"20\" r=\"10\"/>"));
        assertTrue(pdf.warned("texts"), "PDF: a text in an SVG is reported.");
        assertFalse(pdf.warned("circle"), "PDF: a supported element is not reported.");
        assertTrue(pdf.content().contains(" c"), "PDF: the circle of the SVG is drawn.");
    }

    @Test
    void drawsSimpleSvgText() {
        Pdf pdf = pdf(svg("<g fill=\"#ff0000\" font-size=\"12\" font-weight=\"bold\"><text x=\"40\" y=\"20\" text-anchor=\"middle\">SVGText</text></g>"));
        String content = pdf.content();
        assertTrue(!pdf.warned("texts") && content.contains("(SVGText) Tj") && pages(pdf.bytes()).stream().anyMatch(page -> page.contains("SVGText")),
                "PDF: simple SVG text is drawn with a registered font and remains extractable.");
        assertTrue(content.contains("1 0 0 rg") && content.contains("0 0 -1"), "PDF: SVG text uses its fill and remains upright.");

        Pdf spans = pdf(svg("<text x=\"10\" y=\"20\">Hello <tspan font-weight=\"bold\" fill=\"red\">world</tspan> again</text>"));
        String spanContent = spans.content();
        assertTrue(!spans.warned("texts") && spanContent.contains("(Hello) Tj") && spanContent.contains("( world) Tj") && spanContent.contains("( again) Tj")
                && spanContent.contains("1 0 0 rg"), "PDF: SVG text spans keep their formatting and whitespace between runs.");

        assertTrue(pdf(svg("<text x=\"10\" y=\"20\">A&#160;B</text>")).content().contains("(A\\240B) Tj"), "PDF: SVG whitespace normalization preserves non-breaking spaces.");

        String sizes = pdf(svg("<g font-size=\"12pt\"><text y=\"20\">A<tspan font-size=\"50%\">B</tspan></text></g>")).content();
        assertTrue(sizes.contains(" 16 Tf") && sizes.contains(" 8 Tf"), "PDF: SVG text resolves point and inherited percentage font sizes in user units.");

        assertTrue(pdf(svg("<text y=\"20\" fill=\"none\" stroke=\"red\">Hidden</text>")).warned("text strokes"), "PDF: unsupported stroke-only SVG text is reported.");

        Pdf embedded = pdf(document(svg("<text x=\"2\" y=\"20\" font-weight=\"bold\" fill=\"red\">Hello</text>")),
                PdfWriteOptions.DEFAULT.withPdfA(PdfAConformance.PDF_A2B).withFonts(Map.of("", SyntheticFont.pdfA())));
        List<String> embeddedPages = pages(embedded.bytes());
        assertTrue(embeddedPages.stream().anyMatch(page -> page.contains("Hello")),
                "PDF/A: SVG text uses the embedded font and remains extractable after subsetting: " + embeddedPages + "; " + embedded.warnings());
        assertTrue(embedded.content().contains("1 0 0 RG"), "PDF: synthesized bold SVG text uses the fill color for its stroke.");
    }

    @Test
    void reportsBrokenSvg() {
        assertTrue(pdf("<svg><rect></svg>".getBytes(StandardCharsets.UTF_8)).warned("SVG"), "PDF: a broken SVG is reported.");
    }

    @Test
    void usesIntrinsicSvgSize() {
        // Without width and height the size comes from the view box.
        Pdf pdf = pdf(svg("<rect x=\"0\" y=\"0\" width=\"10\" height=\"10\"/>", "viewBox=\"0 0 200 100\""));
        assertFalse(pdf.warned("SVG"), "PDF: the size of an SVG without width and height is taken from the view box.");
        assertTrue(pdf.content().contains(" cm"), "PDF: the SVG is placed.");
    }

    @Test
    void rendersSvgOpacity() {
        Pdf pdf = pdf(svg("<rect x=\"0\" y=\"0\" width=\"10\" height=\"10\" fill=\"#000000\" fill-opacity=\"0.5\"/>"));
        assertTrue(pdf.latin().contains("/ExtGState"), "PDF: the transparency of the SVG is a graphics state.");
        assertTrue(pdf.content().contains(" gs"), "PDF: the graphics state is applied.");
    }

    @Test
    void positionsNonzeroViewBox() {
        Pdf pdf = pdf(svg("<rect x=\"10\" y=\"-20\" width=\"100\" height=\"50\"/>", "width=\"100\" height=\"50\" viewBox=\"10 -20 100 50\""));
        String content = pdf.content();
        assertTrue(content.contains("1 0 0 1 -10 20 cm"), "PDF: the viewBox origin is translated to the image origin.");
        assertTrue(content.contains("10 -20 100 50 re"), "PDF: the original SVG coordinates are retained.");
        assertFalse(pdf.warned("SVG"), "PDF: a valid viewBox produces no warning.");
        assertFalse(convert(svg("<rect width=\"10\" height=\"10\"/>", "viewBox=\"0 0 100 50\"")).content().contains("1 0 0 1"), "PDF: a zero viewBox origin needs no translation.");
    }

    @Test
    void usesCorrectSvgCoordinateAndPhysicalUnits() {
        ImageLayout.Size size = ImageLayout.resolve(new ImageBlock(svg("<rect width=\"200\" height=\"100\"/>", "viewBox=\"0 0 200 100\""), ImageMediaType.SVG));
        assertTrue(Math.abs(size.width().points() - 150) < 0.001 && Math.abs(size.height().points() - 75) < 0.001, "SVG: viewBox units use 96 pixels per inch.");
        ImageLayout.Size oneSize = ImageLayout.resolve(new ImageBlock(svg("<rect width=\"200\" height=\"100\"/>", "width=\"400px\" viewBox=\"0 0 200 100\""), ImageMediaType.SVG));
        assertTrue(Math.abs(oneSize.width().points() - 300) < 0.001 && Math.abs(oneSize.height().points() - 150) < 0.001,
                "SVG: one specified dimension is retained and the other follows the viewBox ratio.");
        Drawing drawing = convert(svg("<rect width=\"100\" height=\"50\"/>", "width=\"100px\" height=\"50px\"")).drawing();
        assertTrue(drawing != null && Math.abs(drawing.userWidth() - 100) < 0.001 && Math.abs(drawing.userHeight() - 50) < 0.001,
                "PDF: SVG user units remain pixels when no viewBox is present.");
    }

    private static Converted aspect(String extra) {
        return convert(svg("<rect width=\"100\" height=\"100\"/>", "width=\"200\" height=\"100\" viewBox=\"0 0 100 100\" " + extra));
    }

    @Test
    void appliesViewBoxAspectRatio() {
        Converted centered = aspect("");
        assertTrue(centered.content().contains("0.5 0 0 1 25 0 cm"), "SVG: default meet centers without stretching.");
        assertTrue(centered.warnings().isEmpty(), "SVG: default aspect ratio has no warning.");
        assertFalse(aspect("preserveAspectRatio=\"none\"").content().contains(" cm"), "SVG: none permits non-uniform stretching.");
        Converted cropped = aspect("preserveAspectRatio=\"xMaxYMax slice\"");
        assertTrue(cropped.content().contains("0 0 100 100 re W n"), "SVG: slice clips to the viewport.");
        assertTrue(cropped.content().contains("1 0 0 2 0 -100 cm"), "SVG: slice aligns the bottom edge.");
        assertTrue(convert(svg("<rect x=\"10\" y=\"-20\" width=\"100\" height=\"100\"/>", "width=\"200\" height=\"100\" viewBox=\"10 -20 100 100\"")).content()
                .contains("0.5 0 0 1 20 20 cm"), "SVG: centering accounts for a shifted viewBox origin.");
        assertTrue(aspect("preserveAspectRatio=\"invalid\"").warned("preserveAspectRatio"), "SVG: invalid alignment is reported.");
    }

    @Test
    void appliesSimpleClippingPaths() {
        Pdf pdf = pdf(svg("<defs><clipPath id=\"cut\"><rect x=\"2\" y=\"3\" width=\"20\" height=\"10\"/></clipPath></defs>"
                + "<g transform=\"translate(5 7)\" clip-path=\"url(#cut)\"><rect width=\"50\" height=\"30\"/></g>"));
        String content = pdf.content();
        assertTrue(content.contains("2 3 20 10 re\nQ\nW n"), "PDF: clipping rectangle is applied.");
        assertTrue(content.contains("1 0 0 1 5 7 cm"), "PDF: clipping uses the element transform.");
        assertFalse(pdf.warnedIgnoringCase("clipping"), "PDF: supported clipping has no warning.");

        Converted multiple = convert(svg("<defs><clipPath id=\"c\"><rect x=\"0\" y=\"0\" width=\"10\" height=\"10\"/><rect x=\"20\" y=\"0\" width=\"10\" height=\"10\"/></clipPath></defs>"
                + "<rect width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>"));
        assertTrue(multiple.content().contains("0 0 10 10 re") && multiple.content().contains("20 0 10 10 re") && !multiple.warnedIgnoringCase("clipping"),
                "SVG: multiple clip shapes are united.");

        Converted transformed = convert(svg("<defs><clipPath id=\"c\"><rect width=\"10\" height=\"10\" transform=\"translate(2 3)\"/>"
                + "<rect x=\"20\" width=\"10\" height=\"10\" transform=\"scale(2 1)\"/></clipPath></defs><rect width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>"));
        assertTrue(transformed.content().contains("q\n1 0 0 1 2 3 cm\n0 0 10 10 re\nQ\n") && transformed.content().contains("q\n2 0 0 1 0 0 cm\n20 0 10 10 re\nQ\n")
                && !transformed.warnedIgnoringCase("per-shape"), "SVG: per-shape transforms in a multi-shape clip are applied.");

        assertTrue(convert(svg("<defs><clipPath id=\"c\"><rect width=\"10\" height=\"10\" transform=\"translate(2 3)\"/></clipPath></defs>"
                + "<rect width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>")).content().contains("q\n1 0 0 1 2 3 cm\n0 0 10 10 re\nQ\n"), "SVG: a single clip shape keeps its transform.");

        Converted rounded = convert(svg("<defs><clipPath id=\"c\"><rect x=\"2\" y=\"3\" width=\"20\" height=\"10\" rx=\"4\" ry=\"6\"/></clipPath></defs>"
                + "<rect width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>"));
        assertTrue(rounded.content().contains("6 3 m") && rounded.content().contains(" c\n") && !rounded.warnedIgnoringCase("clipping shape"), "SVG: a rounded-rectangle clip is applied.");

        Converted evenOdd = convert(svg("<defs><clipPath id=\"c\"><path style=\"clip-rule:evenodd\" d=\"M0 0 H20 V20 H0 Z\"/></clipPath></defs>"
                + "<rect width=\"50\" height=\"30\" style=\"clip-path:url(#c)\"/>"));
        assertTrue(evenOdd.content().contains("W* n") && evenOdd.warnings().isEmpty(), "SVG: style clipping and the even-odd rule are applied.");

        Converted bounded = convert(svg("<defs><clipPath id=\"c\" clipPathUnits=\"objectBoundingBox\"><rect width=\"0.5\" height=\"1\"/></clipPath></defs>"
                + "<rect x=\"10\" y=\"20\" width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>"));
        assertTrue(bounded.content().contains("50 0 0 30 10 20 cm") && !bounded.warnedIgnoringCase("clipping"), "SVG: object-bounding-box clipping maps to the target rectangle.");
        Converted ellipse = convert(svg("<defs><clipPath id=\"c\" clipPathUnits=\"objectBoundingBox\"><circle cx=\".5\" cy=\".5\" r=\".5\"/></clipPath></defs>"
                + "<ellipse cx=\"40\" cy=\"30\" rx=\"20\" ry=\"10\" clip-path=\"url(#c)\"/>"));
        assertTrue(ellipse.content().contains("40 0 0 20 20 20 cm") && !ellipse.warnedIgnoringCase("clipping"), "SVG: object-bounding-box clipping maps to the target ellipse.");
        Converted pathClip = convert(svg("<defs><clipPath id=\"c\" clipPathUnits=\"objectBoundingBox\"><rect width=\"1\" height=\"1\"/></clipPath></defs>"
                + "<path d=\"M0 0 H50 V30 Z\" clip-path=\"url(#c)\"/>"));
        assertTrue(pathClip.content().contains("50 0 0 30 0 0 cm") && !pathClip.warnedIgnoringCase("clipping"), "SVG: object-bounding-box clipping maps to the target path.");
        assertTrue(convert(svg("<defs><clipPath id=\"c\" clipPathUnits=\"objectBoundingBox\"><rect width=\"1\" height=\"1\"/></clipPath></defs>"
                + "<text x=\"0\" y=\"10\" clip-path=\"url(#c)\">X</text>")).warnedIgnoringCase("clipping path"), "SVG: unsupported clip bounds are reported.");
        assertTrue(convert(svg("<defs><clipPath id=\"c\"><rect width=\"50%\" height=\"10\"/></clipPath></defs><rect width=\"50\" height=\"30\" clip-path=\"url(#c)\"/>"))
                .warnedIgnoringCase("clipping length"), "SVG: unsupported relative clip lengths are reported.");

        Converted nested = convert(svg("<defs><clipPath id=\"inner\"><rect x=\"2\" y=\"2\" width=\"10\" height=\"10\"/></clipPath>"
                + "<clipPath id=\"outer\"><rect width=\"20\" height=\"20\" clip-path=\"url(#inner)\"/></clipPath></defs><rect width=\"50\" height=\"30\" clip-path=\"url(#outer)\"/>"));
        assertTrue(nested.content().contains("2 2 10 10 re") && nested.content().contains("0 0 20 20 re") && count(nested.content(), "W n") == 2
                && !nested.warnedIgnoringCase("nested"), "SVG: a nested clip on a single shape intersects with the outer clip.");

        Converted nestedMultiple = convert(svg("<defs><clipPath id=\"inner\"><rect x=\"2\" y=\"2\" width=\"10\" height=\"10\"/></clipPath>"
                + "<clipPath id=\"outer\"><rect width=\"10\" height=\"10\" clip-path=\"url(#inner)\"/><rect x=\"20\" width=\"10\" height=\"10\"/></clipPath>"
                + "</defs><rect width=\"50\" height=\"30\" clip-path=\"url(#outer)\"/>"));
        assertTrue(nestedMultiple.content().contains("2 2 10 10 re") && count(nestedMultiple.content(), "W n") == 2 && !nestedMultiple.warnedIgnoringCase("clipping"),
                "SVG: a nested clip in a multi-shape union is applied: " + nestedMultiple.warnings());

        Converted sharedNested = convert(svg("<defs><clipPath id=\"inner\"><rect x=\"2\" y=\"2\" width=\"10\" height=\"10\"/></clipPath>"
                + "<clipPath id=\"outer\"><rect width=\"10\" height=\"10\" clip-path=\"url(#inner)\"/><rect x=\"20\" width=\"10\" height=\"10\" clip-path=\"url(#inner)\"/></clipPath>"
                + "</defs><rect width=\"50\" height=\"30\" clip-path=\"url(#outer)\"/>"));
        assertTrue(sharedNested.drawing() != null && !sharedNested.warnedIgnoringCase("clipping"), "SVG: a shared nested clip in a multi-shape union is applied: " + sharedNested.warnings());

        Converted distinctNested = convert(svg("<defs><clipPath id=\"inner\"><rect x=\"2\" y=\"2\" width=\"10\" height=\"10\"/></clipPath>"
                + "<clipPath id=\"other\"><rect x=\"4\" y=\"4\" width=\"6\" height=\"6\"/></clipPath>"
                + "<clipPath id=\"outer\"><rect width=\"10\" height=\"10\" clip-path=\"url(#inner)\"/><rect x=\"20\" width=\"10\" height=\"10\" clip-path=\"url(#other)\"/></clipPath>"
                + "</defs><rect width=\"50\" height=\"30\" clip-path=\"url(#outer)\"/>"));
        assertTrue(count(distinctNested.content(), "W n") == 4 && !distinctNested.warnedIgnoringCase("clipping"),
                "SVG: different nested clips in a multi-shape clipping path are applied: " + distinctNested.warnings());
    }

    @Test
    void drawsSimpleGradients() {
        Pdf linear = pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0%\" stop-color=\"red\"/><stop offset=\"100%\" stop-color=\"blue\"/></linearGradient></defs>"
                + "<rect x=\"10\" y=\"5\" width=\"60\" height=\"20\" fill=\"url(#g)\" stroke=\"black\"/><rect x=\"20\" y=\"30\" width=\"20\" height=\"10\" fill=\"url(#g)\"/>"));
        String content = linear.content();
        assertTrue(!linear.warnedIgnoringCase("gradient") && linear.latin().contains("/ShadingType 2") && content.contains("60 0 0 20 10 5 cm") && count(content, "/Sh1 sh") == 2,
                "PDF: linear SVG gradient maps to each rectangle and reuses its shading.");
        assertTrue(content.contains(" S\n") || content.contains("\nS\n"), "PDF: a gradient-filled SVG shape retains its stroke.");

        Pdf radial = pdf(svg("<defs><radialGradient id=\"g\"><stop offset=\"0\" stop-color=\"white\"/><stop offset=\"1\" stop-color=\"black\"/></radialGradient></defs>"
                + "<ellipse cx=\"30\" cy=\"20\" rx=\"20\" ry=\"10\" fill=\"url(#g)\"/>"));
        assertTrue(!radial.warnedIgnoringCase("gradient") && radial.latin().contains("/ShadingType 3") && radial.content().contains("40 0 0 20 10 10 cm"),
                "PDF: radial SVG gradients follow an ellipse's bounding box.");

        Pdf multistop = pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"red\"/><stop offset=\".5\" stop-color=\"green\"/>"
                + "<stop offset=\"1\" stop-color=\"blue\"/></linearGradient></defs><rect width=\"20\" height=\"20\" fill=\"url(#g)\"/>"));
        assertTrue(!multistop.warnedIgnoringCase("gradient") && multistop.latin().contains("/FunctionType 3") && multistop.latin().contains("/Bounds [0.5 "),
                "PDF: SVG gradients preserve an intermediate color stop.");
        assertTrue(pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\"/><stop offset=\"0\"/><stop offset=\"1\"/></linearGradient></defs>"
                + "<rect width=\"20\" height=\"20\" fill=\"url(#g)\"/>")).warned("repeated or unordered"), "PDF: unsupported coincident gradient stops are reported.");

        Pdf translucent = pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"red\" stop-opacity=\".5\"/>"
                + "<stop offset=\"1\" stop-color=\"blue\" stop-opacity=\".5\"/></linearGradient></defs><rect width=\"20\" height=\"20\" fill=\"url(#g)\"/>"));
        assertTrue(!translucent.warnedIgnoringCase("opacity") && translucent.content().contains("/GS1 gs") && translucent.latin().contains("/ca 0.5"),
                "PDF: equal gradient stop opacity is applied to the whole shading.");
        assertTrue(pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-opacity=\"0\"/><stop offset=\"1\" stop-opacity=\"1\"/></linearGradient></defs>"
                + "<rect width=\"20\" height=\"20\" fill=\"url(#g)\"/>")).warned("varying gradient stop opacity"), "PDF: unsupported varying gradient opacity is reported.");
    }

    /** Regression checks from the .NET/Swift comparison run (transform-aware patterns, one alpha state, one mask transform). */
    @Test
    void keepsPatternMatrixOpacityPairAndMaskTransform() {
        // 1. The pattern matrix includes the view box scale, the group and the element transform.
        Pdf scaled = pdf(svg("<defs><pattern id=\"p\" patternUnits=\"userSpaceOnUse\" width=\"2\" height=\"2\"><rect width=\"1\" height=\"1\"/></pattern></defs>"
                + "<g transform=\"translate(1 0)\"><rect transform=\"scale(2)\" width=\"4\" height=\"4\" fill=\"url(#p)\"/></g>"));
        assertTrue(scaled.latin().contains("/Matrix [2 0 0 2 1 0]"), "PDF: an SVG pattern matrix includes the enclosing group and element transforms.");

        // 2. Fill and stroke opacity share one graphics state, so the second does not reset the first.
        Pdf both = pdf(svg("<circle cx=\"10\" cy=\"10\" r=\"5\" fill=\"blue\" fill-opacity=\"0.5\" stroke=\"black\" stroke-opacity=\"0.2\" stroke-width=\"2\"/>"));
        assertTrue(both.latin().contains("/ca 0.5 /CA 0.2") && count(both.content(), " gs") == 1, "PDF: SVG fill and stroke opacity are one graphics state.");

        // 3. A stroke painted with a gradient applies the element transform once in its mask.
        Pdf stroked = pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"red\"/><stop offset=\"1\" stop-color=\"blue\"/></linearGradient></defs>"
                + "<rect transform=\"translate(5 5)\" x=\"10\" y=\"10\" width=\"70\" height=\"60\" fill=\"none\" stroke=\"url(#g)\" stroke-width=\"8\"/>"));
        Matcher maskForm = Pattern.compile("/S /Transparency /CS /DeviceGray >>[^>]*>>\\s*stream\\r?\\n(.*?)endstream", Pattern.DOTALL).matcher(stroked.latin());
        assertTrue(maskForm.find() && count(maskForm.group(1), "1 0 0 1 5 5 cm") == 1, "PDF: the stroke-paint mask applies the element transform once.");
    }

    @Test
    void drawsSimplePatterns() {
        Pdf pdf = pdf(svg("<defs><pattern id=\"p\" patternUnits=\"userSpaceOnUse\" width=\"10\" height=\"10\"><rect width=\"5\" height=\"10\" fill=\"red\"/></pattern></defs>"
                + "<rect width=\"40\" height=\"20\" fill=\"url(#p)\"/><circle cx=\"60\" cy=\"20\" r=\"10\" fill=\"url(#p)\"/>"));
        String latin = pdf.latin();
        // The drawing is a form XObject, so the pattern uses are counted in the content and the file.
        assertTrue(!pdf.warnedIgnoringCase("pattern") && latin.contains("/PatternType 1") && latin.contains("/XStep 10 /YStep 10") && count(pdf.content() + latin, "/P1 scn") == 2,
                "PDF: a user-space SVG pattern becomes a reusable tiling pattern.");
        assertTrue(latin.contains("1 0 0 rg") && latin.contains("0 0 5 10 re"), "PDF: the SVG pattern contains the tile's original drawing.");

        Pdf relative = pdf(svg("<defs><pattern id=\"p\" width=\"25%\" height=\"50%\" patternContentUnits=\"objectBoundingBox\"><rect width=\".1\" height=\".2\" fill=\"red\"/>"
                + "</pattern></defs><rect x=\"10\" y=\"5\" width=\"40\" height=\"20\" fill=\"url(#p)\"/>"));
        assertTrue(!relative.warnedIgnoringCase("pattern") && relative.latin().contains("/BBox [10 5 20 15]") && relative.latin().contains("40 0 0 20 10 5 cm"),
                "PDF: object-bounding-box pattern tiles and their contents use the target bounds.");

        // A path has a bounding box too, so its pattern tiles scale with it.
        Pdf onPath = pdf(svg("<defs><pattern id=\"p\" width=\".1\" height=\".1\"><rect width=\"1\" height=\"1\"/></pattern></defs><path d=\"M0 0 H20 V20 Z\" fill=\"url(#p)\"/>"));
        assertFalse(onPath.warned("pattern object bounding-box"), "PDF: a pattern on a path uses its bounding box: " + onPath.warnings());
        // A text has no bounding box here, so the pattern stays reported.
        assertTrue(pdf(svg("<defs><pattern id=\"p\" width=\".1\" height=\".1\"><rect width=\"1\" height=\"1\"/></pattern></defs><text x=\"0\" y=\"10\" fill=\"url(#p)\">X</text>"))
                .warned("pattern object bounding-box"), "PDF: unsupported object-bounding-box pattern geometry is reported.");
    }

    private static String path(String data) {
        return convert(svg("<path d=\"" + data + "\"/>")).content();
    }

    /** Path data as editors and minifiers write it; none of it may be dropped or break the PDF. */
    @Test
    void parsesRealWorldPathData() {
        String curves = path("M0 0 C1 1 2 2 3 3 4 4 5 5 6 6 L9 9");
        assertTrue(curves.contains("4 4 5 5 6 6 c") && curves.contains("9 9 l"), "SVG: a repeated curve coordinate set and the command after it are drawn.");
        String lines = path("M0 0 H10 20 V5 6");
        assertTrue(lines.contains("20 0 l") && lines.contains("20 6 l"), "SVG: repeated H and V coordinates are drawn.");
        String minified = path("M.5.5L10.5.5");
        assertTrue(minified.contains("0.5 0.5 m") && minified.contains("10.5 0.5 l"), "SVG: a second dot starts the next number.");
        assertTrue(path("M0 0 L1 0 S2 2 3 0 4 2 5 0").contains("4 -2 4 2 5 0 c"), "SVG: a repeated S reflects the preceding S.");
        String overflow = path("M1e400 0 L1 1");
        assertTrue(!overflow.contains("Infinity") && !overflow.contains("NaN"), "SVG: a non-finite number never reaches the PDF.");
        // Linear scan: the scanner used to copy the rest of the path for every number.
        StringBuilder large = new StringBuilder("M0 0");
        for (int index = 0; index < 200_000; index++) {
            large.append(" L").append(index % 100).append(' ').append(index % 97);
        }
        long start = System.nanoTime();
        path(large.toString());
        assertTrue(System.nanoTime() - start < 5_000_000_000L, "SVG: a 1.3 MB path converts quickly.");
    }

    /** Styles as editors write them: hidden layers, zero strokes and colors with alpha. */
    @Test
    void appliesVisibilityAndColorStyles() {
        assertFalse(convert(svg("<g style=\"display:none\"><rect width=\"10\" height=\"10\" fill=\"red\"/></g><rect display=\"none\" width=\"5\" height=\"5\"/>")).content()
                .contains(" re"), "SVG: display:none skips the element and its children.");
        String invisible = convert(svg("<g visibility=\"hidden\"><rect width=\"10\" height=\"10\"/><rect visibility=\"visible\" width=\"5\" height=\"5\"/></g>")).content();
        assertTrue(invisible.contains("10 10 re\nn\n"), "SVG: a hidden shape ends its path without painting.");
        assertTrue(invisible.contains("5 5 re\n0 0 0 rg\nf\n"), "SVG: a child may be visible again.");
        String zeroStroke = convert(svg("<rect width=\"10\" height=\"10\" fill=\"none\" stroke=\"black\" stroke-width=\"0\"/>")).content();
        assertTrue(!zeroStroke.contains(" RG") && zeroStroke.contains("re\nn\n"), "SVG: stroke-width 0 draws no stroke.");

        List<String> keys = new ArrayList<>();
        String rgba = convert(svg("<rect width=\"10\" height=\"10\" fill=\"rgba(255,0,0,0.5)\" fill-opacity=\"0.5\"/><rect width=\"5\" height=\"5\" fill=\"rgb(0%,100%,0%)\"/>"
                + "<rect width=\"2\" height=\"2\" fill=\"#0000FF80\"/>"), key -> {
                    keys.add(key);
                    return "GS" + keys.size();
                }).content();
        assertTrue(rgba.contains("1 0 0 rg") && keys.contains("pair:0.25:1"), "SVG: rgba sets the color and multiplies its alpha with fill-opacity: " + keys);
        assertTrue(rgba.contains("0 1 0 rg"), "SVG: rgb() accepts percentages.");
        assertTrue(rgba.contains("0 0 1 rg") && keys.contains("pair:0.502:1"), "SVG: #RRGGBBAA carries an alpha: " + keys);
    }

    @Test
    void enforcesSvgSizeLimitInPdf() {
        ImageBlock image = new ImageBlock(svg("<rect width=\"10\" height=\"10\"/>"), ImageMediaType.SVG);
        for (Block block : List.<Block>of(image, new TableBlock(List.of(new TableRow(new TableCell(image)))))) {
            assertThrows(ImageException.class, () -> pdf(document(block), PdfWriteOptions.DEFAULT.withLimits(new ResourceLimits().withMaxImageBytes(10))),
                    "PDF: oversized SVG was not rejected.");
        }
    }

    @Test
    void rejectsOverflowingSvgTransforms() {
        Converted converted = convert(svg("<rect width=\"10\" height=\"10\" transform=\"scale(1e308) scale(1e308)\"/>"));
        assertTrue(converted.warned("numeric range") && !converted.content().contains("Infinity") && !converted.content().contains("NaN"),
                "SVG: overflowing transformations are reported instead of emitting invalid PDF numbers.");
    }

    /** OF-B07: the dash pattern, the line caps and the miter limit of a stroke. */
    @Test
    void appliesStrokeSettings() {
        Converted styled = convert(svg("<line x1=\"0\" y1=\"5\" x2=\"100\" y2=\"5\" stroke=\"black\" stroke-dasharray=\"5 3\" stroke-dashoffset=\"2\" stroke-linecap=\"round\""
                + " stroke-linejoin=\"bevel\" stroke-miterlimit=\"6\"/>"));
        assertTrue(styled.warnings().isEmpty() && styled.content().contains("[5 3] 2 d\n") && styled.content().contains("1 J\n") && styled.content().contains("2 j\n")
                && styled.content().contains("6 M\n"), "SVG: the dash pattern, the line cap, the line join and the miter limit are applied.");
        Converted repeated = convert(svg("<rect width=\"10\" height=\"10\" stroke=\"black\" stroke-dasharray=\"4\"/>"
                + "<rect x=\"20\" width=\"10\" height=\"10\" stroke=\"black\" stroke-dasharray=\"2,2\"/><rect x=\"40\" width=\"10\" height=\"10\" stroke=\"black\" stroke-dasharray=\"none\"/>"));
        assertTrue(repeated.warnings().isEmpty() && repeated.content().contains("[4 4] 0 d\n") && repeated.content().contains("[2 2] 0 d\n") && count(repeated.content(), " d\n") == 2,
                "SVG: one dash length repeats and none draws a solid line without a dash operator.");
        Converted invalid = convert(svg("<rect width=\"10\" height=\"10\" stroke=\"black\" stroke-dasharray=\"-4\" stroke-dashoffset=\"x\" stroke-linecap=\"triangle\""
                + " stroke-linejoin=\"spike\" stroke-miterlimit=\"0\"/>"));
        assertTrue(invalid.content().contains("0 0 10 10 re") && invalid.warned("dash pattern") && invalid.warned("dash offset") && invalid.warned("line cap")
                && invalid.warned("line join") && invalid.warned("miter limit"), "SVG: invalid stroke settings are reported and the shape is still drawn.");
    }

    /** OF-B07: a use element draws an element defined elsewhere, also in a group. */
    @Test
    void drawsUseReferences() {
        String withXLink = "width=\"100\" height=\"50\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"";
        Converted reused = convert(svg("<defs><circle id=\"dot\" cx=\"5\" cy=\"5\" r=\"4\"/></defs><use href=\"#dot\" x=\"20\" y=\"10\" fill=\"#ff0000\"/>"
                + "<use xlink:href=\"#dot\" transform=\"translate(40 0)\"/>", withXLink));
        assertTrue(reused.warnings().isEmpty() && reused.content().contains("1 0 0 1 20 10 cm") && reused.content().contains("1 0 0 1 40 0 cm")
                && reused.content().contains("1 0 0 rg") && count(reused.content(), " m\n") == 2, "SVG: a use element draws the referenced shape again, shifted and with its own style.");
        Converted inherited = convert(svg("<defs><path id=\"p\" d=\"M0 0 H10 V10 Z\"/></defs><g stroke=\"blue\" stroke-width=\"2\" fill=\"none\"><use href=\"#p\" x=\"5\"/></g>"));
        assertTrue(inherited.warnings().isEmpty() && inherited.content().contains("0 0 1 RG\n") && inherited.content().contains("2 w\n") && inherited.content().contains("1 0 0 1 5 0 cm"),
                "SVG: the style of the ancestors of a use element reaches the referenced shape.");
        Pdf tiled = pdf(svg("<defs><path id=\"p\" d=\"M0 0 H5 V5 Z\"/><pattern id=\"t\" patternUnits=\"userSpaceOnUse\" width=\"8\" height=\"8\"><use href=\"#p\" fill=\"red\"/>"
                + "</pattern></defs><rect width=\"20\" height=\"20\" fill=\"url(#t)\"/>"));
        assertTrue(!tiled.warnedIgnoringCase("pattern") && tiled.latin().contains("/PatternType 1") && tiled.latin().contains("1 0 0 rg"),
                "PDF: a use element inside a pattern tile is drawn with the tile and keeps its own style.");
        Converted missing = convert(svg("<use href=\"#missing\"/><use/>"));
        assertTrue(missing.warned("reference '#missing'") && missing.warned("without a reference"), "SVG: a use element without a target is reported.");
        assertTrue(convert(svg("<use id=\"self\" href=\"#self\"/>")).warned("reference '#self'"), "SVG: a use element that refers to itself is reported.");
        assertTrue(convert(svg("<g id=\"loop\"><use href=\"#loop\"/></g>")).warned("nesting"), "SVG: a cyclic use reference ends in a report instead of a stack overflow.");
    }

    /** OF-B07: a nested svg is a viewport of its own and a symbol is placed and sized by its use reference. */
    @Test
    void drawsNestedViewports() {
        byte[] svg = svg("<symbol id=\"dot\" viewBox=\"0 0 10 10\"><rect width=\"10\" height=\"10\" fill=\"#ff0000\"/></symbol>"
                + "<svg x=\"10\" y=\"5\" width=\"20\" height=\"20\" viewBox=\"0 0 10 10\"><circle cx=\"5\" cy=\"5\" r=\"5\" fill=\"#00ff00\"/></svg>"
                + "<use href=\"#dot\" x=\"50\" y=\"10\" width=\"20\" height=\"20\"/>");
        Pdf pdf = pdf(svg);
        String content = pdf.content();
        assertFalse(pdf.warned("symbol"), "PDF: a symbol is drawn through its use reference: " + pdf.warnings());
        for (String part : List.of("1 0 0 1 10 5 cm", "0 0 20 20 re W n", "2 0 0 2 0 0 cm", "1 0 0 1 50 10 cm", "0 0 10 10 re")) {
            assertTrue(content.contains(part), "PDF: nested viewport and symbol: " + part);
        }
        // A nested svg without a size keeps the parent's units and only shifts its content.
        assertTrue(pdf(svg("<svg x=\"5\" y=\"5\"><rect width=\"10\" height=\"10\"/></svg>")).content().contains("1 0 0 1 5 5 cm"), "PDF: a nested svg without a size is only shifted.");
        // The ODT and DOCX writers embed the SVG unchanged.
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT)) {
            assertTrue(Packages.write(document(svg), format).length > 0, format + ": the SVG document is written.");
        }
    }

    /** OF-B07: a tspan may shift (dx/dy) or place (x/y) the cursor, the multi-line text pattern. */
    @Test
    void drawsTspanShifts() {
        Pdf pdf = pdf(svg("<text x=\"10\" y=\"20\">A<tspan dx=\"5\">B</tspan><tspan x=\"10\" dy=\"12\">C</tspan></text>"));
        String content = pdf.content();
        assertFalse(pdf.warned("texts"), "PDF: a tspan with dx/dy is supported: " + pdf.warnings());
        assertTrue(content.contains("(A) Tj") && content.contains("(B) Tj") && content.contains("(C) Tj"), "PDF: all segments of the shifted text are drawn.");
        // B follows A shifted by 5 on the same baseline, C starts a new line at x 10 and y 32.
        assertTrue(matches(content, "1 0 0 -1 10 20 cm\nBT[\\s\\S]*?\\(A\\) Tj"), "PDF: the first segment keeps the text position.");
        assertTrue(matches(content, "1 0 0 -1 (1[0-9.]+) 20 cm\nBT[\\s\\S]*?\\(B\\) Tj"), "PDF: dx moves the next segment on the same baseline.");
        assertTrue(matches(content, "1 0 0 -1 10 32 cm\nBT[\\s\\S]*?\\(C\\) Tj"), "PDF: x and dy place the segment absolutely.");
    }

    /** OF-B07: a raster image embedded in an SVG as a base64 data URI is drawn; an external reference stays reported. */
    @Test
    void drawsEmbeddedImages() {
        String png = Base64.getEncoder().encodeToString(TestImages.rgbPng(4, 2, 255, 0, 0));
        Pdf pdf = pdf(svg("<image x=\"10\" y=\"5\" width=\"40\" height=\"20\" href=\"data:image/png;base64," + png + "\"/>"));
        String content = pdf.content();
        assertFalse(pdf.warnedIgnoringCase("image"), "PDF: an embedded raster image is drawn: " + pdf.warnings());
        assertTrue(content.contains("40 0 0 -20 10 25 cm"), "PDF: the embedded image is placed in its box.");
        assertTrue(matches(content, "/Im[0-9]+ Do"), "PDF: the embedded image is painted from an XObject.");
        assertTrue(pdf.latin().contains("/Subtype /Image"), "PDF: the embedded image is embedded as an image XObject.");
        // An external reference needs a file that is not part of the SVG.
        Pdf external = pdf(svg("<image width=\"10\" height=\"10\" href=\"logo.png\"/>"));
        assertTrue(external.warned("external reference"), "PDF: an embedded image with an external reference is reported.");
        assertFalse(external.content().contains(" Do"), "PDF: an external image reference is not drawn.");
    }

    /** OF-B07: a group with its own opacity is drawn as a transparency group, so overlapping children composite as a unit. */
    @Test
    void compositesGroupsAsAUnit() {
        Pdf pdf = pdf(svg("<g opacity=\"0.5\"><rect width=\"20\" height=\"20\" fill=\"#ff0000\"/><rect x=\"10\" y=\"10\" width=\"20\" height=\"20\" fill=\"#ff0000\"/></g>"));
        String latin = pdf.latin();
        assertFalse(pdf.warnedIgnoringCase("opacity"), "PDF: a group opacity is supported: " + pdf.warnings());
        assertTrue(latin.contains("/S /Transparency") && latin.contains("/Subtype /Form"), "PDF: the group becomes a form XObject with a transparency group.");
        assertTrue(latin.contains("/ca 0.5") && latin.contains("/CA 0.5"), "PDF: the transparency of the group applies to fill and stroke.");
        assertTrue(matches(pdf.content(), "/Fm[0-9]+ Do"), "PDF: the group is painted as one object.");
        assertTrue(latin.contains("/BBox [0 0 100 50]"), "PDF: the group uses the user space of the image as its box.");
        // An element's own opacity keeps multiplying (there is no group around a single shape).
        assertFalse(pdf(svg("<rect width=\"10\" height=\"10\" opacity=\"0.4\" fill=\"#00ff00\"/>")).content().contains(" Do"), "PDF: an element opacity is no transparency group.");
    }

    /** OF-B07: a text may rotate as a whole and be stretched to textLength. */
    @Test
    void drawsRotatedAndStretchedText() {
        Pdf pdf = pdf(svg("<text x=\"20\" y=\"30\" rotate=\"90\">Rot</text><text x=\"10\" y=\"45\" textLength=\"60\">Wide</text>"));
        String content = pdf.content();
        assertFalse(pdf.warned("texts"), "PDF: a rotated and stretched text is supported: " + pdf.warnings());
        assertTrue(content.contains("0 1 -1 0 20 30 cm"), "PDF: rotate=\"90\" turns the text clockwise around its anchor.");
        Matcher stretch = Pattern.compile("1 0 0 -1 10 45 cm\n(?<scale>[0-9.]+) 0 0 1 0 0 cm").matcher(content);
        assertTrue(stretch.find(), "PDF: textLength stretches the text horizontally.");
        assertTrue(Double.parseDouble(stretch.group("scale")) > 1, "PDF: the text is stretched to reach its target length.");
        // A rotation list is applied per glyph; the last value repeats.
        Pdf list = pdf(svg("<text x=\"5\" y=\"10\" rotate=\"0 45 0\">Rot</text>"));
        assertFalse(list.warned("rotation per glyph"), "PDF: a rotation per glyph is drawn: " + list.warnings());
        assertTrue(list.content().contains("0.7071"), "PDF: the middle glyph is rotated by 45 degrees.");
    }

    /** OF-B07: a mask becomes a luminance soft mask over the element's content. */
    @Test
    void appliesMasks() {
        Pdf pdf = pdf(svg("<defs><mask id=\"m\"><rect width=\"50\" height=\"50\" fill=\"#ffffff\"/></mask></defs><rect width=\"40\" height=\"40\" fill=\"#ff0000\" mask=\"url(#m)\"/>"));
        String latin = pdf.latin();
        assertFalse(pdf.warnedIgnoringCase("mask"), "PDF: a mask is applied: " + pdf.warnings());
        assertTrue(latin.contains("/Subtype /Form") && latin.contains("/Group << /S /Luminosity /CS /DeviceGray >>"), "PDF: the mask is a luminance group in the grey colour space.");
        assertTrue(latin.contains("/Type /Mask /S /Luminosity") && latin.contains("/SMask"), "PDF: the mask is attached as a soft mask to a graphics state.");
        assertTrue(matches(pdf.content(), "/GS[0-9]+ gs"), "PDF: the element is painted with the mask state.");
        assertTrue(pdf(svg("<rect width=\"10\" height=\"10\" mask=\"url(#absent)\"/>")).warned("mask 'url(#absent)' is not found"), "PDF: a mask without a target is reported.");
    }

    /** OF-B07: arrowheads, the marker of a path is placed and oriented at its ends. */
    @Test
    void drawsMarkers() {
        Pdf pdf = pdf(svg("<defs><marker id=\"arrow\" markerWidth=\"4\" markerHeight=\"4\" refX=\"4\" refY=\"2\" orient=\"auto\">"
                + "<path d=\"M0,0 L4,2 L0,4 z\" fill=\"#ff0000\"/></marker></defs><path d=\"M10,25 L60,25\" stroke=\"#000000\" stroke-width=\"2\" marker-end=\"url(#arrow)\"/>"
                + "<line x1=\"10\" y1=\"10\" x2=\"40\" y2=\"10\" stroke=\"#000000\" marker-start=\"url(#arrow)\"/>"));
        String content = pdf.content();
        assertFalse(pdf.warnedIgnoringCase("marker"), "PDF: the markers are drawn: " + pdf.warnings());
        // The end marker sits at (60,25) along +x; markerUnits="strokeWidth" (the default) scales it with the stroke width of 2.
        assertTrue(content.contains("2 0 0 2 60 25 cm"), "PDF: the end marker is placed at the end of the path and scaled.");
        assertTrue(content.contains("1 0 0 1 -4 -2 cm"), "PDF: refX and refY move the marker onto the vertex.");
        assertTrue(content.contains("0 0 4 4 re W n"), "PDF: the marker is clipped to its size.");
        assertTrue(content.contains("1 0 0 1 10 10 cm"), "PDF: the start marker is placed at the start of the line.");
        assertTrue(pdf(svg("<path d=\"M0,0 L10,10\" marker-end=\"url(#absent)\"/>")).warned("marker 'url(#absent)' is not found"), "PDF: a marker without a target is reported.");
        assertTrue(pdf(svg("<path d=\"M0,0 L10,10 L20,0\" marker-mid=\"url(#absent)\"/>")).warned("marker 'url(#absent)' is not found"), "PDF: a missing inner-vertex marker is reported.");
        assertTrue(pdf(svg("<rect width=\"10\" height=\"10\" marker-start=\"url(#absent)\"/>")).warned("on a <rect> is not drawn"), "PDF: a marker on a rectangle is reported.");
    }

    /** OF-B07: inner-vertex markers and the marker shorthand are drawn. */
    @Test
    void drawsInnerMarkers() {
        Pdf pdf = pdf(svg("<defs><marker id=\"arrow\" markerWidth=\"4\" markerHeight=\"4\" refX=\"4\" refY=\"2\" orient=\"auto\">"
                + "<path d=\"M0,0 L4,2 L0,4 z\" fill=\"#ff0000\"/></marker></defs>"
                + "<polyline points=\"0,0 10,0 10,10\" fill=\"none\" stroke=\"#000000\" marker-mid=\"url(#arrow)\"/>"
                + "<path d=\"M20,0 L30,0 L30,10 L40,10\" fill=\"none\" stroke=\"#000000\" marker-mid=\"url(#arrow)\"/>"
                + "<polyline points=\"50,0 60,0 60,10\" fill=\"none\" stroke=\"#000000\" marker=\"url(#arrow)\"/>"));
        assertFalse(pdf.warnedIgnoringCase("marker"), "PDF: start, mid and end markers are drawn: " + pdf.warnings());
        assertEquals(6, count(pdf.content(), "0 0 4 4 re W n"), "PDF: one inner marker on the polyline, two on the path and three from the shorthand.");
    }

    /** OF-B07: a gradient or pattern that references another one inherits its attributes and stops. */
    @Test
    void inheritsPaintServers() {
        Pdf pdf = pdf(svg("<defs><linearGradient id=\"base\"><stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/></linearGradient>"
                + "<linearGradient id=\"derived\" href=\"#base\" x1=\"0\" y1=\"0\" x2=\"1\" y2=\"0\"/>"
                + "<pattern id=\"baseTile\" width=\"10\" height=\"10\" patternUnits=\"userSpaceOnUse\"><rect width=\"5\" height=\"5\" fill=\"#00ff00\"/></pattern>"
                + "<pattern id=\"tile\" href=\"#baseTile\"/></defs><rect width=\"40\" height=\"20\" fill=\"url(#derived)\"/><rect y=\"20\" width=\"40\" height=\"20\" fill=\"url(#tile)\"/>"));
        assertTrue(!pdf.warnedIgnoringCase("gradient") && !pdf.warnedIgnoringCase("pattern"), "PDF: inherited gradients and patterns are converted: " + pdf.warnings());
        assertTrue(pdf.latin().contains("/ShadingType"), "PDF: the inherited gradient becomes a shading.");
        assertTrue(pdf.latin().contains("/PatternType 1"), "PDF: the inherited pattern becomes a tiling pattern.");
        assertFalse(pdf.latin().contains("/Resources <<>>"), "PDF: a pattern tile uses the page resources, so it may hold an image.");
    }

    private static byte[] gradient(String spread) {
        return svg("<defs><linearGradient id=\"g\" spreadMethod=\"" + spread + "\"><stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/>"
                + "</linearGradient></defs><rect width=\"40\" height=\"20\" fill=\"url(#g)\"/>");
    }

    /** OF-B07: spreadMethod reflect/repeat tiles the gradient in a pattern cell. */
    @Test
    void repeatsGradients() {
        Pdf reflect = pdf(gradient("reflect"));
        assertFalse(reflect.warnedIgnoringCase("gradient"), "PDF: a reflecting gradient is converted: " + reflect.warnings());
        assertTrue(reflect.latin().contains("/PatternType 1"), "PDF: the repeating gradient is a tiling pattern.");
        assertTrue(reflect.latin().contains("/BBox [0 0 2 1]"), "PDF: the reflecting cell holds two gradient lengths.");
        assertTrue(reflect.latin().contains("/Extend [false false"), "PDF: the shading of a repeating cell does not extend itself.");
        assertTrue(reflect.latin().split("/Sh", -1).length - 1 >= 2, "PDF: the reflecting cell paints the gradient forwards and backwards.");
        Pdf repeat = pdf(gradient("repeat"));
        assertFalse(repeat.warnedIgnoringCase("gradient"), "PDF: a repeating gradient is converted: " + repeat.warnings());
        assertTrue(repeat.latin().contains("/BBox [0 0 1 1]"), "PDF: the repeating cell holds one gradient length.");
        // A repeating radial gradient becomes one shading with a sampled colour function.
        Pdf radial = pdf(svg("<defs><radialGradient id=\"r\" spreadMethod=\"reflect\"><stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/>"
                + "</radialGradient></defs><rect width=\"20\" height=\"20\" fill=\"url(#r)\"/>"));
        assertFalse(radial.warnedIgnoringCase("gradient"), "PDF: a repeating radial gradient is converted: " + radial.warnings());
        assertTrue(radial.latin().contains("/ShadingType 3") && radial.latin().contains("/FunctionType 0") && radial.latin().contains("/Size [512]"),
                "PDF: a repeating radial gradient uses a sampled colour function.");
    }

    /** OF-B07: a stroke painted with a gradient becomes an alpha soft mask, and the gradient is laid over the shape through it. */
    @Test
    void paintsStrokesWithPaintServers() {
        Pdf pdf = pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/></linearGradient></defs>"
                + "<path d=\"M10,10 L60,20 L30,40 Z\" fill=\"none\" stroke=\"url(#g)\" stroke-width=\"6\"/>"));
        assertTrue(!pdf.warnedIgnoringCase("stroke") && !pdf.warnedIgnoringCase("gradient"), "PDF: a stroke with a gradient is converted: " + pdf.warnings());
        assertTrue(pdf.latin().contains("/S /Alpha"), "PDF: the stroked shape becomes an alpha soft mask.");
        assertTrue(pdf.latin().contains("/SMask"), "PDF: the mask is attached to a graphics state.");
        assertTrue(pdf.latin().contains("/ShadingType"), "PDF: the gradient of the stroke is a shading.");
        assertTrue(matches(pdf.content(), "/GS[0-9]+ gs[\\s\\S]*?/Sh[0-9]+ sh"), "PDF: the shading is painted through the mask.");
        assertTrue(pdf.content().contains("W n"), "PDF: the shading is limited to the shape of the stroke.");
        // A gradient on a path with a zero height has no bounding box; SVG does not render it.
        assertTrue(pdf(svg("<defs><linearGradient id=\"g\"><stop offset=\"0\" stop-color=\"#ff0000\"/><stop offset=\"1\" stop-color=\"#0000ff\"/></linearGradient></defs>"
                + "<path d=\"M10,25 L60,25\" fill=\"url(#g)\"/>")).warned("bounding-box"), "PDF: a gradient on a path without an area is reported.");
    }

    @Test
    void multipliesElementOpacity() {
        List<String> keys = new ArrayList<>();
        Converted drawing = convert(svg("<g opacity=\".6\"><rect width=\"10\" height=\"10\" fill=\"#000000\" fill-opacity=\".5\" stroke=\"#ff0000\" stroke-opacity=\".5\"/></g>"), key -> {
            keys.add(key);
            return "GS1";
        });
        assertTrue(drawing.drawing() != null && drawing.warnings().isEmpty() && keys.contains("pair:0.3:0.3"), "SVG: opacity multiplies with the fill and stroke opacity: " + keys);
        Pdf pdf = pdf(svg("<g opacity=\".25\"><rect width=\"10\" height=\"10\"/></g>"));
        assertTrue(!pdf.warnedIgnoringCase("opacity") && pdf.latin().contains("/ca 0.25") && pdf.content().contains("/GS1 gs"),
                "PDF: the opacity of an SVG group writes one transparency value and is not reported.");
        assertTrue(convert(svg("<rect width=\"10\" height=\"10\" opacity=\"huge\"/>")).warned("opacity 'huge'"), "SVG: an invalid opacity value is reported.");
    }

    /** OF-B07: the rules of an SVG style element style the shapes they select. */
    @Test
    void appliesStyleSheetRules() {
        Converted classed = convert(svg("<style>.red{fill:#ff0000}</style><rect class=\"red\" width=\"10\" height=\"10\"/>"));
        assertTrue(classed.warnings().isEmpty() && classed.content().contains("1 0 0 rg"), "SVG: a class rule of a style element fills the shape it selects.");
        Converted specific = convert(svg("<defs><style>rect{fill:#00ff00}.red{fill:#ff0000}#c{fill:#0000ff}</style></defs>"
                + "<rect id=\"c\" class=\"red\" width=\"10\" height=\"10\"/><rect width=\"5\" height=\"5\"/>"));
        assertTrue(specific.warnings().isEmpty() && specific.content().contains("0 0 1 rg") && specific.content().contains("0 1 0 rg"),
                "SVG: an id rule wins over a class rule and a class rule over an element rule.");
        Converted attribute = convert(svg("<style>.red{fill:#ff0000}</style><rect class=\"red\" fill=\"#00ff00\" width=\"10\" height=\"10\"/>"
                + "<rect class=\"red\" style=\"fill:#00ff00\" width=\"5\" height=\"5\"/>"));
        assertTrue(attribute.warnings().isEmpty() && attribute.content().contains("0 1 0 rg") && !attribute.content().contains("1 0 0 rg"),
                "SVG: a presentation attribute and an inline style win over a rule of the style sheet.");
        Converted strokes = convert(svg("<style>/* a comment */ .l{stroke:black;stroke-width:2;stroke-dasharray:4 2;stroke-linecap:round}</style>"
                + "<line class=\"l\" x1=\"0\" y1=\"5\" x2=\"100\" y2=\"5\"/>"));
        assertTrue(strokes.warnings().isEmpty() && strokes.content().contains("2 w\n") && strokes.content().contains("[4 2] 0 d") && strokes.content().contains("1 J\n"),
                "SVG: a style sheet rule sets the stroke and its settings, and comments are ignored.");
        Converted sheet = convert(svg("<style>@media screen{rect{fill:red}}.a .b{fill:red}circle,a{fill:red}</style><rect width=\"10\" height=\"10\"/><circle r=\"4\"/>"));
        assertTrue(sheet.warned("@media") && sheet.warned("selector '.a .b'") && !sheet.warned("circle"),
                "SVG: a conditional group and a combined selector are reported, a list of simple selectors is not.");
        assertTrue(convert(svg("<style type=\"text/scss\">.a{fill:red}</style><rect class=\"a\" width=\"10\" height=\"10\"/>")).warned("style sheet type 'text/scss'"),
                "SVG: the style sheet of another type is reported.");
        Converted untouched = convert(svg("<rect width=\"10\" height=\"10\" fill=\"none\" stroke=\"url(#g)\" filter=\"url(#f)\" mask=\"url(#m)\" marker-end=\"url(#a)\"/>"));
        assertTrue(untouched.content().contains("0 0 10 10 re") && untouched.warned("filter 'url(#f)'") && untouched.warned("mask 'url(#m)'") && untouched.warned("marker 'url(#a)'")
                && untouched.warned("stroke paint 'url(#g)'"), "SVG: a filter, a mask, a marker and an unavailable stroke paint server are reported and the shape is drawn.");
        assertTrue(convert(svg("<rect width=\"10\" height=\"10\" fill=\"none\" stroke=\"black\" filter=\"none\" marker-end=\"none\"/>")).warnings().isEmpty(),
                "SVG: a filter or a marker set to none is not reported.");
        Pdf pdf = pdf(svg("<style>.red{fill:#ff0000}</style><rect class=\"red\" width=\"10\" height=\"10\"/>"));
        assertTrue(pdf.result().warnings().isEmpty() && pdf.content().contains("1 0 0 rg"), "PDF: an SVG styled by a class rule writes the fill of that rule and reports nothing.");
    }

    // --- DOCX -----------------------------------------------------------------------------------------------------

    @Test
    void embedsSvgIntoDocx() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new DocxDocumentWriter().write(document(svg("<circle cx=\"20\" cy=\"20\" r=\"10\" fill=\"green\"/>")), buffer);
        byte[] docx = buffer.toByteArray();
        assertTrue(Packages.readText(docx, "[Content_Types].xml").contains("image/svg+xml"), "DOCX: SVG media type.");
        String body = Packages.readText(docx, "word/document.xml");
        assertTrue(body.contains("svgBlip") && body.contains("drawing/2016/SVG/main"), "DOCX: the SVG extension of the picture and its namespace.");
        assertTrue(Packages.names(docx).stream().anyMatch(name -> name.startsWith("word/media/image") && name.endsWith(".svg")), "DOCX: the SVG is stored as a media part.");
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("SVG")), "DOCX: the missing raster fallback is reported.");
    }

    @Test
    void embedsSvgWithRasterFallback() throws IOException {
        byte[] svgBytes = svg("<circle cx=\"20\" cy=\"20\" r=\"10\"/>");
        byte[] rasterBytes = TestImages.rgbPng(4, 2, 0, 0, 255);
        ImageBlock image = new ImageBlock(svgBytes, ImageMediaType.SVG).withRasterFallback(new ImageBlock(rasterBytes, ImageMediaType.PNG));
        XNamespace a = XNamespace.get("http://schemas.openxmlformats.org/drawingml/2006/main");
        XNamespace asvg = XNamespace.get("http://schemas.microsoft.com/office/drawing/2016/SVG/main");
        XNamespace r = XNamespace.get("http://schemas.openxmlformats.org/officeDocument/2006/relationships");
        for (String mode : List.of("body", "header", "template")) {
            PortableDocument source = mode.equals("header")
                    ? new PortableDocument(new DocumentMetadata(), List.of(new Section(new Paragraph(new TextRun("Body"))).withHeader(new HeaderFooter(image))))
                    : document(mode.equals("body") ? image : new Paragraph(new TextRun("{{Image}}")));
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            WriteResult result;
            if (mode.equals("template")) {
                DocumentTemplate template = DocumentTemplate.fromBytes(Packages.write(source, DocumentFormat.DOCX)).bind("Image", image);
                result = new DocxDocumentWriter().write(PortableDocument.create().build(), output, new DocxWriteOptions().withTemplate(template));
            } else {
                result = new DocxDocumentWriter().write(source, output);
            }
            byte[] pkg = output.toByteArray();
            String part = mode.equals("header") ? "word/header1.xml" : "word/document.xml";
            XDocument xml = XDocument.parse(Packages.readText(pkg, part), true);
            String rasterId = xml.root().descendants(a.name("blip")).get(0).attributeValue(r.name("embed"));
            String svgId = xml.root().descendants(asvg.name("svgBlip")).get(0).attributeValue(r.name("embed"));
            XDocument rels = XDocument.parse(Packages.readText(pkg, mode.equals("header") ? "word/_rels/header1.xml.rels" : "word/_rels/document.xml.rels"));
            Function<String, String> target = id -> rels.root().descendants().stream().filter(node -> id.equals(node.attributeValue(XName.of("Id")))).findFirst()
                    .map(node -> node.attributeValue(XName.of("Target"))).orElse("");
            assertTrue(!rasterId.equals(svgId) && target.apply(rasterId).endsWith(".png") && target.apply(svgId).endsWith(".svg")
                    && result.warnings().stream().noneMatch(warning -> warning.message().contains("raster fallback")),
                    "DOCX: " + mode + " has distinct SVG and PNG relationships and no missing-fallback warning.");
            PortableDocument read = Packages.read(pkg, DocumentFormat.DOCX);
            List<Block> blocks = mode.equals("header") ? read.sections().get(0).header().blocks() : read.sections().stream().flatMap(section -> section.blocks().stream()).toList();
            ImageBlock readImage = blocks.stream().filter(ImageBlock.class::isInstance).map(ImageBlock.class::cast).findFirst().orElseThrow();
            assertEquals(ImageMediaType.SVG, readImage.mediaType());
            assertArrayEquals(svgBytes, readImage.data(), "DOCX: " + mode + " reads the SVG.");
            assertNotNull(readImage.rasterFallback(), "DOCX: " + mode + " reads the raster fallback.");
            assertArrayEquals(rasterBytes, readImage.rasterFallback().data());
            if (mode.equals("body")) {
                xml.root().descendants(asvg.name("svgBlip")).get(0).setAttributeValue(r.name("embed"), "missing-svg");
                ReadResult recovered = DocumentReader.read(new ByteArrayInputStream(Packages.replacePart(pkg, part, xml.toString())), DocumentFormat.DOCX);
                ImageBlock recoveredImage = recovered.document().sections().stream().flatMap(section -> section.blocks().stream()).filter(ImageBlock.class::isInstance)
                        .map(ImageBlock.class::cast).findFirst().orElseThrow();
                assertTrue(recoveredImage.mediaType() == ImageMediaType.PNG && java.util.Arrays.equals(rasterBytes, recoveredImage.data())
                        && recovered.warnings().stream().anyMatch(warning -> warning.message().contains("SVG image is missing")),
                        "DOCX: a missing SVG is reported and its raster fallback is recovered.");
            }
        }
        // C# throws ArgumentException; Java throws IllegalArgumentException.
        assertThrows(IllegalArgumentException.class, () -> new ImageBlock(rasterBytes, ImageMediaType.PNG).withRasterFallback(new ImageBlock(rasterBytes, ImageMediaType.PNG)),
                "A raster image must not accept a fallback.");
        ImageBlock limited = new ImageBlock("<svg width=\"1\" height=\"1\"/>".getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG)
                .withRasterFallback(new ImageBlock(rasterBytes, ImageMediaType.PNG));
        assertThrows(ImageException.class, () -> new DocxDocumentWriter().write(document(limited), new ByteArrayOutputStream(),
                new DocxWriteOptions().withLimits(new ResourceLimits().withMaxImageBytes(40))), "An oversized raster fallback must be rejected.");
    }
}
