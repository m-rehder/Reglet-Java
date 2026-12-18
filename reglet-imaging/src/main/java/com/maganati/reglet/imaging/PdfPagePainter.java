package com.maganati.reglet.imaging;

import com.maganati.reglet.pdf.internal.JpegDecoder;
import com.maganati.reglet.pdf.internal.JpegImage;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.PngEncoder;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfBoolean;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfLexer;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfObjectParser;
import com.maganati.reglet.pdf.internal.PdfReal;
import com.maganati.reglet.pdf.internal.PdfStreamFilters;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTokenKind;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Runs a page's content stream onto RGB pixels: paths, clipping, forms, colours, text, images, shadings and patterns,
 * blend modes, soft masks and transparency groups. What it does, and how it rounds, follows poppler's Splash, so that
 * pages match what {@code pdftoppm} draws.
 */
final class PdfPagePainter {
    private static final int MAX_FORM_DEPTH = 16;
    private static final int MAX_PATTERN_DEPTH = 3;
    private static final int MAX_SAVED_STATES = 1024;
    private static final int MAX_OPERANDS = 4096;

    /** The clips one XPS element may sit in, as nested canvases. */
    private static final int MAX_VECTOR_CLIPS = 64;

    /** The characters of XPS markup one page may write. */
    private static final long MAX_MARKUP = 64_000_000;

    /** The points one painting operation may flatten and outline into (dashes and joins included). */
    private static final int MAX_SHAPE_POINTS = 4_000_000;

    /** The bytes of clip masks one page may allocate; further clips stand in by their bounding box. */
    private static final long MAX_MASK_BYTES = 256L * 1024 * 1024;

    /** How far a curve's chords may stray from it, in pixels. */
    private static final double TOLERANCE = 0.2;

    /** The pixels one image may have (a page scanned at 600 dpi has 35 million). */
    private static final long MAX_IMAGE_SAMPLES = 50_000_000;

    /** The samples (pixels times components) a JPEG may have: its coefficients take two bytes each. */
    private static final long MAX_JPEG_SAMPLES = 128_000_000;

    /** The samples a JPEG 2000 image may have: it takes some 12 bytes each while it is decoded. */
    private static final long MAX_JPX_SAMPLES = 64_000_000;

    /** The longest side of the box a rotated image is scaled to before it is sampled straight from its source. */
    private static final int MAX_SCALED_SIDE = 65_536;

    /** The bytes of decoded images one page keeps for images it shows again. */
    private static final long MAX_IMAGE_CACHE_BYTES = 256L * 1024 * 1024;

    /** Above this a rotated image is not scaled first but sampled straight from the source. */
    private static final long MAX_SCALED_SAMPLES = 64L * 1024 * 1024;

    /** The bytes of pattern tiles and shading buffers one page keeps for reuse. */
    private static final long MAX_PATTERN_CACHE_BYTES = 64L * 1024 * 1024;

    /** The most vertices in a row of a lattice mesh: two rows are kept, and no page has that many pixels a side. */
    private static final int MAX_LATTICE_ROW = 65_536;

    /** poppler's largest tile bitmap (0x800000 pixels). */
    private static final long MAX_TILE_SURFACE = 0x800000;

    /** The largest image of repeated tiles, in pixels (four bytes each); larger ones are drawn cell by cell. */
    private static final long MAX_TILE_IMAGE = 16_000_000;

    /** Splash's anti-aliasing shapes: a share of the 16 samples of a pixel to the power 1.5, as a byte. */
    private static final int[] AA_GAMMA = new int[17];

    static {
        Arrays.setAll(AA_GAMMA, count -> (int) Math.floor(Math.pow(count / 16.0, 1.5) * 255 + 0.5));
    }

    /** The work one page may cost (pixels and edge crossings visited); a hostile file could ask for more. Tests lower it. */
    static long maxWork = 1_000_000_000;

    private final PdfFile file;
    private final int width;
    private final int height;
    private final ScanlineRasterizer raster;
    private final Consumer<String> warn;
    private final FontCache fontCache;
    private final FontCollection fonts;

    /** The page's painter: pattern tiles are drawn by painters of their own that share its work and memory limits. */
    private final PdfPagePainter root;

    /**
     * The XPS page in vector mode: what XPS can draw goes there as elements; the rest is drawn as pixels, which go there
     * as an image before the next element, so that the order stays. Only the page's root painter has it.
     */
    private final XpsPage vector;

    private byte[] pixels;

    /** How opaque each pixel is: the page starts transparent and is laid on white paper at the end, as pdftoppm does. */
    private byte[] alpha;

    // What was read on this page, by its object.
    private final Map<PdfArray, ColorSpace> spaces = new IdentityHashMap<>();
    private final Map<Object, PdfFunction> functions = new IdentityHashMap<>();
    private final Map<PdfDictionary, RasterFont> loadedFonts = new IdentityHashMap<>();
    private final Map<PdfDictionary, ImageSource> images = new IdentityHashMap<>();
    private final Map<PdfArray, Integer> blendArrays = new IdentityHashMap<>();
    private final Map<PdfDictionary, CachedPattern> patternCache = new IdentityHashMap<>();
    private final Map<PdfDictionary, List<CachedMask>> softMasks = new IdentityHashMap<>();
    private final Map<TileKey, Tile> tiles = new HashMap<>();
    private long imageBytes;
    private long patternCacheBytes;

    private int depth;
    private int patternDepth;
    private Affine textMatrix = Affine.IDENTITY;
    private Affine lineMatrix = Affine.IDENTITY;
    private RasterPath textClip;
    private GraphicsState state = new GraphicsState();
    private RasterPath path = new RasterPath();

    /** The clip the next painting operator sets: even-odd, non-zero, or null for none. */
    private Boolean pendingClip;

    private long work;
    private long markup;
    private long operations;
    private long maskBytes;
    private boolean stopped;

    /** The page's device pixels a point (poppler's resolution over 72), on the root painter. */
    private double deviceScale = 1;

    /** The device pixels drawn since the last element went to the XPS page (empty while x0 &gt; x1). */
    private int dirtyX0 = Integer.MAX_VALUE;
    private int dirtyY0 = Integer.MAX_VALUE;
    private int dirtyX1 = Integer.MIN_VALUE;
    private int dirtyY1 = Integer.MIN_VALUE;

    /** Transparency groups (and soft masks being drawn) open on their own surfaces: what they hold is drawn as pixels. */
    private int surfaces;

    /** The pixels the buffer being drawn into covers: the page, or a group's box. */
    private int left;
    private int top;
    private int stride;
    private int rows;

    /**
     * Whether hairlines are set on pixel centres (stroke adjustment): poppler does so on the page only; groups, soft
     * masks and pattern tiles are drawn by a Splash of their own without it.
     */
    private boolean strokeAdjust = true;

    /** Within a non-isolated group, the alpha of what lies under it (Splash's alpha0). */
    private byte[] alpha0;

    /**
     * Within a knockout group, the buffer the group is drawn over: each element replaces what the group drew before it by
     * its shape, and blends with this backdrop (Splash's {@code groupBackBitmap}).
     */
    private Backdrop knockout;

    /** The pattern a stencil mask being drawn paints with, if its fill is one. */
    private PixelSource stencilPattern;

    private record CachedPattern(Affine matrix, Rgb color, PixelSource source) {}

    /** A soft mask made on this page, with the state its group inherited. */
    private record CachedMask(GraphicsState state, PdfDictionary resources, StateMask mask) {}

    private record TileKey(PdfDictionary pattern, double scaleX, double scaleY, int width, int height) {}

    private record Tile(byte[] pixels, byte[] alpha) {}

    /** A buffer's colours by page coordinates. */
    private record Backdrop(byte[] pixels, int left, int top, int stride) {}

    /** The buffer being drawn into, to put back after a group. */
    private record Surface(byte[] pixels, byte[] alpha, byte[] alpha0, Backdrop knockout, int left, int top, int stride, int rows) {}

    PdfPagePainter(PdfFile file, int width, int height, FontCollection fonts, Consumer<String> warn, XpsPage vector) {
        this(file, width, height, fonts, warn, vector, null);
    }

    /** A painter for a pattern's tile, sharing the page's limits. */
    private PdfPagePainter(PdfPagePainter parent, int width, int height) {
        this(parent.file, width, height, parent.fonts, parent.warn, null, parent.root);
        patternDepth = parent.patternDepth + 1;
        strokeAdjust = false;
    }

    private PdfPagePainter(PdfFile file, int width, int height, FontCollection fonts, Consumer<String> warn, XpsPage vector, PdfPagePainter root) {
        this.file = file;
        this.width = width;
        this.height = height;
        this.fonts = fonts;
        this.warn = warn;
        this.vector = vector;
        this.root = root == null ? this : root;
        fontCache = new FontCache(fonts, this::decoded);
        stride = width;
        rows = height;
        alpha = new byte[Math.multiplyExact(width, height)];
        pixels = new byte[Math.multiplyExact(alpha.length, 3)];
        Arrays.fill(pixels, (byte) 255);
        raster = new ScanlineRasterizer(width, height);
    }

    void run(byte[] content, PdfDictionary resources, Affine device) {
        state = new GraphicsState();
        state.ctm = device;
        state.patternBase = device;
        deviceScale = Math.sqrt(Math.abs(device.a() * device.d() - device.b() * device.c()));
        execute(content, resources, 0);
    }

    boolean stopped() {
        return stopped;
    }

    void warn(String message) {
        warn.accept(message);
    }

    byte[] toPng() {
        // Splash's compositeBackground: what is not opaque is laid on white, rounded.
        var paper = new byte[pixels.length];
        for (var pixel = 0; pixel < alpha.length; pixel++) {
            var opaque = alpha[pixel] & 0xFF;
            for (var at = pixel * 3; at < pixel * 3 + 3; at++) {
                paper[at] = opaque == 0 ? (byte) 255 : opaque == 255 ? pixels[at] : (byte) div255((255 - opaque) * 255 + opaque * (pixels[at] & 0xFF));
            }
        }

        return PngEncoder.encode(width, height, 3, paper, null);
    }

    private static int div255(int value) {
        return (value + (value >> 8) + 0x80) >> 8;
    }

    /**
     * Splash's pipe for one pixel: the source's alpha over the destination's, the colour weighted by them and divided
     * (truncated) by the resulting alpha. Blend modes, soft masks and groups take the general way. {@code shape} is the
     * pixel's coverage without opacity or soft mask, which a knockout group knocks out by.
     */
    private void put(int x, int y, int source, int color, int shape) {
        if (x < left || y < top || x >= left + stride || y >= top + rows) {
            return;
        }

        if (vector != null) {
            mark(x, y);
        }

        var pixel = (y - top) * stride + (x - left);
        var red = color >> 16 & 0xFF;
        var green = color >> 8 & 0xFF;
        var blue = color & 0xFF;
        if (state.blend != 0 || state.softMask != null || alpha0 != null || knockout != null) {
            var masked = state.softMask != null ? div255(source * state.softMask.at(x, y)) : source;
            if (masked > 0 || (knockout != null && shape > 0)) {
                putGeneral(pixel, masked, red, green, blue, shape, x, y);
            }

            return;
        }

        var at = pixel * 3;
        if (source >= 255) {
            pixels[at] = (byte) red;
            pixels[at + 1] = (byte) green;
            pixels[at + 2] = (byte) blue;
            alpha[pixel] = (byte) 255;
            return;
        }

        var under = alpha[pixel] & 0xFF;
        var result = source + under - div255(source * under);
        if (result == 0) {
            return;
        }

        pixels[at] = (byte) (((result - source) * (pixels[at] & 0xFF) + source * red) / result);
        pixels[at + 1] = (byte) (((result - source) * (pixels[at + 1] & 0xFF) + source * green) / result);
        pixels[at + 2] = (byte) (((result - source) * (pixels[at + 2] & 0xFF) + source * blue) / result);
        alpha[pixel] = (byte) result;
    }

    /** Draws the normal appearance of each visible annotation (form fields, stamps, comments' icons). */
    void drawAnnotations(PdfDictionary page, Affine device) {
        var annotations = file.array(page.get("Annots"));
        if (annotations == null) {
            return;
        }

        for (var item : annotations.items()) {
            spend(1);
            var annotation = stopped ? null : file.dictionary(item);
            if (annotation == null || "Popup".equals(file.name(annotation.get("Subtype")))) {
                continue;
            }

            // Hidden (2) and NoView (32) annotations are not shown.
            var appearances = file.dictionary(annotation.get("AP"));
            var rect = numbers(annotation.get("Rect"), 4);
            if ((integer(annotation.get("F"), 0) & (2 | 32)) != 0 || appearances == null || rect == null) {
                continue;
            }

            var normal = appearances.get("N");
            var form = file.stream(normal);
            if (form == null) {
                var name = file.name(annotation.get("AS"));
                var states = file.dictionary(normal);
                form = name == null || states == null ? null : file.stream(states.get(name));
            }

            // ISO 32000-1, 12.5.5: the form's box, through its matrix, is fitted into the annotation's rectangle.
            var box = form == null ? null : numbers(form.dictionary().get("BBox"), 4);
            if (box == null) {
                continue;
            }

            var bounds = bounds(corners(matrix(form.dictionary().get("Matrix")), box));
            if (bounds.x1() - bounds.x0() <= 0 || bounds.y1() - bounds.y0() <= 0) {
                continue;
            }

            var scaleX = Math.abs(rect[2] - rect[0]) / (bounds.x1() - bounds.x0());
            var scaleY = Math.abs(rect[3] - rect[1]) / (bounds.y1() - bounds.y0());
            var fit = new Affine(scaleX, 0, 0, scaleY, Math.min(rect[0], rect[2]) - bounds.x0() * scaleX, Math.min(rect[1], rect[3]) - bounds.y0() * scaleY);
            state = new GraphicsState();
            state.ctm = device.after(fit);
            drawForm(form, null, 0, true);
        }
    }

    private static Point[] corners(Affine map, double[] box) {
        return new Point[] {Point.map(map, box[0], box[1]), Point.map(map, box[2], box[1]), Point.map(map, box[0], box[3]), Point.map(map, box[2], box[3])};
    }

    private static Box bounds(Point... points) {
        var x0 = points[0].x();
        var y0 = points[0].y();
        var x1 = x0;
        var y1 = y0;
        for (var point : points) {
            x0 = Math.min(x0, point.x());
            y0 = Math.min(y0, point.y());
            x1 = Math.max(x1, point.x());
            y1 = Math.max(y1, point.y());
        }

        return new Box(x0, y0, x1, y1);
    }

    private void execute(byte[] content, PdfDictionary resources, int depth) {
        // The nesting the content runs at: a pattern's tile drawn from here goes on counting from it.
        var outerDepth = this.depth;
        this.depth = depth;
        try {
            executeAt(content, resources, depth);
        } finally {
            this.depth = outerDepth;
        }
    }

    private void executeAt(byte[] content, PdfDictionary resources, int depth) {
        var parser = new PdfObjectParser(new PdfLexer(content));
        var operands = new ArrayList<PdfValue>();
        var saved = new ArrayDeque<GraphicsState>();
        while (!stopped) {
            var kind = parser.peek(0).kind();
            if (kind == PdfTokenKind.END_OF_FILE) {
                break;
            }

            if (kind != PdfTokenKind.KEYWORD) {
                if (operands.size() > MAX_OPERANDS) {
                    operands.clear();
                }

                // Damage keeps what was drawn, as viewers do: a stray "]" or ">>" is skipped, operands cut short end the stream.
                if (kind == PdfTokenKind.ARRAY_CLOSE || kind == PdfTokenKind.DICTIONARY_CLOSE) {
                    parser.advance();
                    spend(16);
                    warn("PDF raster: damaged content is skipped.");
                    continue;
                }

                try {
                    operands.add(parser.parseValue());
                } catch (DocumentValidationException exception) {
                    warn("PDF raster: damaged content is left out from where it cannot be read.");
                    break;
                }

                continue;
            }

            var operation = parser.advance().text();
            if (++operations % 256 == 0) {
                Cancellation.check();
            }

            // Every operator costs (as much as a few pixels take), so that forms drawing forms cannot run on without painting.
            spend(16);
            if ("BI".equals(operation)) {
                drawInlineImage(content, parser, resources);
            } else {
                operate(operation, operands, resources, saved, depth);
            }

            operands.clear();
        }
    }

    /** An operand counted from the end (0 the last) as a number, NaN if it is none. */
    private static double number(List<PdfValue> operands, int fromEnd) {
        if (fromEnd >= operands.size()) {
            return Double.NaN;
        }

        var value = operands.get(operands.size() - 1 - fromEnd);
        return value instanceof PdfInteger integer ? integer.value() : value instanceof PdfReal real ? real.value() : Double.NaN;
    }

    /**
     * The last operands as numbers, or null when they are not that many finite ones. Operands are taken from the end, as
     * viewers do when a stream has stray values before them.
     */
    private static double[] last(List<PdfValue> operands, int count) {
        var values = new double[count];
        for (var index = 0; index < count; index++) {
            values[index] = number(operands, count - 1 - index);
            if (!Double.isFinite(values[index])) {
                return null;
            }
        }

        return values;
    }

    private static <T extends PdfValue> T last(List<PdfValue> operands, Class<T> type, int fromEnd) {
        var value = fromEnd < operands.size() ? operands.get(operands.size() - 1 - fromEnd) : null;
        return type.isInstance(value) ? type.cast(value) : null;
    }

    private void operate(String operation, List<PdfValue> operands, PdfDictionary resources, Deque<GraphicsState> saved, int depth) {
        // The operators that take numbers, by how many; without them they do nothing.
        var count = switch (operation) {
            case "w", "J", "j", "M", "g", "G", "Tc", "Tw", "Tz", "TL", "Ts", "Tr" -> 1;
            case "m", "l", "Td", "TD" -> 2;
            case "rg", "RG" -> 3;
            case "v", "y", "re", "k", "K" -> 4;
            case "cm", "c", "Tm" -> 6;
            default -> 0;
        };
        var a = last(operands, count);
        if (a == null) {
            return;
        }

        var name = last(operands, PdfName.class, 0);
        switch (operation) {
            case "q" -> {
                if (saved.size() < MAX_SAVED_STATES) {
                    saved.push(state.clone());
                } else {
                    warn("PDF raster: graphics states nested too deep are not saved.");
                }
            }
            case "Q" -> {
                if (!saved.isEmpty()) {
                    state = saved.pop();
                }
            }
            case "cm" -> state.ctm = state.ctm.after(new Affine(a[0], a[1], a[2], a[3], a[4], a[5]));
            case "w" -> state.lineWidth = Math.abs(a[0]);
            case "J" -> state.cap = (int) Math.clamp(a[0], 0.0, 2);
            case "j" -> state.join = (int) Math.clamp(a[0], 0.0, 2);
            case "M" -> state.miterLimit = Math.max(1, a[0]);
            case "d" -> {
                var dashes = last(operands, PdfArray.class, 1);
                if (dashes != null) {
                    setDash(dashes, number(operands, 0));
                }
            }
            case "gs" -> {
                if (name != null) {
                    applyExtGState(resource(resources, "ExtGState", name.name()), resources, depth);
                }
            }

            // Path construction.
            case "m" -> path.moveTo(a[0], a[1]);
            case "l" -> path.lineTo(a[0], a[1]);
            case "c" -> path.curveTo(a[0], a[1], a[2], a[3], a[4], a[5]);
            case "v" -> {
                var current = path.current();
                if (current != null) {
                    path.curveTo(current.x(), current.y(), a[0], a[1], a[2], a[3]);
                }
            }
            case "y" -> path.curveTo(a[0], a[1], a[2], a[3], a[2], a[3]);
            case "h" -> path.close();
            case "re" -> path.rectangle(a[0], a[1], a[2], a[3]);

            // Painting.
            case "f", "F" -> paintPath(false, Boolean.FALSE, false);
            case "f*" -> paintPath(false, Boolean.TRUE, false);
            case "S" -> paintPath(false, null, true);
            case "s" -> paintPath(true, null, true);
            case "B" -> paintPath(false, Boolean.FALSE, true);
            case "B*" -> paintPath(false, Boolean.TRUE, true);
            case "b" -> paintPath(true, Boolean.FALSE, true);
            case "b*" -> paintPath(true, Boolean.TRUE, true);
            case "n" -> endPath();
            case "W" -> pendingClip = false;
            case "W*" -> pendingClip = true;

            // Colour.
            case "g" -> setColor(true, ColorSpace.GRAY, a);
            case "G" -> setColor(false, ColorSpace.GRAY, a);
            case "rg" -> setColor(true, ColorSpace.RGB, a);
            case "RG" -> setColor(false, ColorSpace.RGB, a);
            case "k" -> setColor(true, ColorSpace.CMYK, a);
            case "K" -> setColor(false, ColorSpace.CMYK, a);
            case "cs", "CS" -> {
                if (name != null) {
                    var space = space(name.name(), resources, 0);
                    setColor("cs".equals(operation), space, space.initial());
                }
            }
            case "sc", "scn", "SC", "SCN" -> setComponents(operation.charAt(0) == 's', operands, name, resources);

            // XObjects and shadings.
            case "Do" -> {
                if (name != null) {
                    drawXObject(resource(resources, "XObject", name.name()), resources, depth);
                }
            }
            case "sh" -> {
                if (name != null) {
                    drawShading(resource(resources, "Shading", name.name()));
                }
            }

            // Text (ISO 32000-1, 9.4).
            case "BT" -> {
                textMatrix = Affine.IDENTITY;
                lineMatrix = Affine.IDENTITY;
                textClip = null;
            }
            case "ET" -> endText();
            case "Tc" -> state.charSpacing = a[0];
            case "Tw" -> state.wordSpacing = a[0];
            case "Tz" -> state.horizontalScale = a[0] / 100;
            case "TL" -> state.leading = a[0];
            case "Ts" -> state.rise = a[0];
            case "Tr" -> state.render = (int) Math.clamp(a[0], 0.0, 7);
            case "Tf" -> {
                var font = last(operands, PdfName.class, 1);
                var size = number(operands, 0);
                if (font != null && Double.isFinite(size)) {
                    state.font = loadFont(resource(resources, "Font", font.name()));
                    state.fontSize = size;
                }
            }
            case "Td" -> moveLine(a[0], a[1]);
            case "TD" -> {
                state.leading = -a[1];
                moveLine(a[0], a[1]);
            }
            case "Tm" -> {
                lineMatrix = new Affine(a[0], a[1], a[2], a[3], a[4], a[5]);
                textMatrix = lineMatrix;
            }
            case "T*" -> moveLine(0, -state.leading);
            case "Tj", "'", "\"" -> {
                var text = last(operands, PdfString.class, 0);
                if (text == null) {
                    return;
                }

                if ("\"".equals(operation)) {
                    var word = number(operands, 2);
                    var character = number(operands, 1);
                    if (!Double.isFinite(word) || !Double.isFinite(character)) {
                        return;
                    }

                    state.wordSpacing = word;
                    state.charSpacing = character;
                }

                if (!"Tj".equals(operation)) {
                    moveLine(0, -state.leading);
                }

                showText(List.of(text), resources, depth);
            }
            case "TJ" -> {
                var parts = last(operands, PdfArray.class, 0);
                if (parts != null) {
                    showText(parts.items(), resources, depth);
                }
            }
            default -> { }
        }
    }

    /** A painting operator: closes the path, fills it by a rule (null for not) and strokes it. */
    private void paintPath(boolean close, Boolean evenOdd, boolean stroke) {
        if (close) {
            path.close();
        }

        if (evenOdd != null) {
            fill(evenOdd);
        }

        if (stroke) {
            stroke();
        }

        endPath();
    }

    private void setComponents(boolean fill, List<PdfValue> operands, PdfName name, PdfDictionary resources) {
        var target = fill ? state.fillSpace : state.strokeSpace;
        if (target.is("Pattern") && name != null) {
            // An uncoloured pattern's colour comes first, in the underlying space.
            var numbers = operands.subList(0, operands.size() - 1).stream().mapToDouble(operand -> number(List.of(operand), 0)).filter(Double::isFinite).toArray();
            var wanted = target.base() == null ? 0 : target.base().components();
            setPattern(fill, target, resource(resources, "Pattern", name.name()), Arrays.copyOfRange(numbers, Math.max(numbers.length - wanted, 0), numbers.length));
        } else if (target.is("Pattern") || name != null) {
            setColor(fill, target, null);
        } else {
            var values = target.components() > 0 ? last(operands, target.components()) : null;
            if (values != null) {
                setColor(fill, target, values);
            }
        }
    }

    // ---- Text ----

    private void moveLine(double x, double y) {
        lineMatrix = lineMatrix.after(new Affine(1, 0, 0, 1, x, y));
        textMatrix = lineMatrix;
    }

    private RasterFont loadFont(PdfValue value) {
        var font = file.dictionary(value);
        if (font == null) {
            return null;
        }

        var loaded = loadedFonts.get(font);
        if (loaded == null) {
            // A font costs what reading its program takes: ten thousand pixels' worth and its bytes.
            spend(10_000);
            try {
                loaded = RasterFont.load(file, font, fontCache);
            } catch (CancellationException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                loaded = RasterFont.broken("PDF raster: text in a damaged font is left out.");
            }

            loadedFonts.put(font, loaded);
        }

        return loaded;
    }

    /**
     * Shows strings and the position adjustments between them (TJ): the glyphs of one call are filled, stroked or added to
     * the text clip together, as the rendering mode says.
     */
    private void showText(List<PdfValue> parts, PdfDictionary resources, int depth) {
        var font = state.font;
        if (font == null) {
            warn("PDF raster: text in a font missing from the resources is left out.");
            return;
        }

        if (font.problem != null) {
            warn(font.problem);
        }

        if (font.note != null) {
            warn(font.note);
        }

        var size = state.fontSize;
        var scale = state.horizontalScale;
        var shapes = new RasterPath();

        // In vector mode text in a TrueType font becomes XPS glyphs, placed along the baseline from where the call starts;
        // invisible text (OCR layers) stays as transparent glyphs, so that it can still be found.
        var embeddable = drawsVectors() ? font.embeddable() : null;
        var em = size * scale;
        var run = embeddable != null && font.charProcs == null && !font.vertical && (state.render == 0 || state.render == 3)
            && state.fillColor != null && !state.fillSpace.nonMarking() && Double.isFinite(em) && Math.abs(em) > 1e-9 && Double.isFinite(state.rise)
            ? new ArrayList<XpsGlyph>() : null;
        var runStart = textMatrix;
        var along = 0.0;
        for (var part : parts) {
            if (!(part instanceof PdfString text)) {
                var adjust = number(List.of(part), 0) / 1000 * size;
                if (Double.isFinite(adjust)) {
                    textMatrix = textMatrix.after(font.vertical ? new Affine(1, 0, 0, 1, 0, -adjust) : new Affine(1, 0, 0, 1, -adjust * scale, 0));
                    along -= adjust * scale;
                }

                continue;
            }

            for (var code : font.codes(text.bytes())) {
                spend(16);
                if (stopped) {
                    return;
                }

                var advance = font.width(code.code(), code.cid());
                var textSpace = new Affine(size * scale, 0, 0, size, 0, state.rise);
                if (font.vertical) {
                    // The glyph hangs from its vertical origin (ISO 32000-1, 9.7.4.3).
                    textSpace = textSpace.after(new Affine(1, 0, 0, 1, -advance / 2, -font.verticalOrigin / 1000));
                }

                if (run != null) {
                    var glyph = font.glyphIndex(code.code(), code.cid());
                    if (glyph != null) {
                        run.add(new XpsGlyph(glyph, along / em, font.stretch(code.code(), code.cid(), glyph), font.text(code.code())));
                    }
                } else if (font.charProcs != null) {
                    if (state.render != 3 && state.render != 7) {
                        drawType3Glyph(font, code.code(), textSpace, resources, depth);
                    }
                } else {
                    // Reading a glyph's program counts as work, so that a font of costly glyphs cannot run on.
                    var effort = font.effort();
                    var glyph = font.glyph(code.code(), code.cid());
                    spend(font.effort() - effort);
                    if (glyph != null) {
                        // Placing a glyph copies its points: four units each (measured), also for a cached glyph and invisible text.
                        spend(4L * glyph.outline().pointCount());
                        shapes.append(glyph.outline(), textMatrix.after(textSpace).after(glyph.matrix()));
                    }
                }

                var spacing = state.charSpacing + (code.space() ? state.wordSpacing : 0);
                textMatrix = textMatrix.after(font.vertical
                    ? new Affine(1, 0, 0, 1, 0, font.verticalAdvance / 1000 * size + spacing)
                    : new Affine(1, 0, 0, 1, (advance * size + spacing) * scale, 0));
                along += (advance * size + spacing) * scale;
            }
        }

        if (font.missing) {
            warn("PDF raster: characters the installed stand-in font lacks are left out.");
        }

        if (run == null) {
            paintText(shapes);
        } else if (!run.isEmpty() && invertible(state.ctm)) {
            flush();
            var placement = state.ctm.after(runStart).after(new Affine(em, 0, 0, size, 0, state.rise));
            vector.glyphs(embeddable, placement, run, state.fillColor, state.render == 3 ? 0 : state.fillAlpha, state.vectorClip);
        }
    }

    private void paintText(RasterPath shapes) {
        if (shapes.overflowed) {
            warn("PDF raster: paths with more than a million points are cut short.");
        }

        var render = state.render;
        if (render >= 4) {
            spend(4L * shapes.pointCount());
            if (textClip == null) {
                textClip = new RasterPath();
            }

            textClip.append(shapes, Affine.IDENTITY);
        }

        if (shapes.isEmpty() || render == 3 || render == 7) {
            return;
        }

        var outerPath = path;
        var outerClip = pendingClip;
        path = shapes;
        pendingClip = null;
        if (render == 0 || render == 2 || render == 4 || render == 6) {
            fill(false);
        }

        if (render == 1 || render == 2 || render == 5 || render == 6) {
            stroke();
        }

        path = outerPath;
        pendingClip = outerClip;
    }

    /** ET: text shown with a clipping mode clips what follows, all of it together (nothing shown clips all). */
    private void endText() {
        if (textClip == null) {
            return;
        }

        var outerPath = path;
        var outerClip = pendingClip;
        path = textClip;
        textClip = null;
        clip(false);
        path = outerPath;
        pendingClip = outerClip;
    }

    /** A Type 3 glyph: its procedure runs like a form, in glyph space through the font matrix. */
    private void drawType3Glyph(RasterFont font, int code, Affine textSpace, PdfDictionary resources, int depth) {
        var name = font.name(code);
        var procedure = name == null ? null : file.stream(font.charProcs.get(name));
        if (procedure == null) {
            return;
        }

        if (depth >= MAX_FORM_DEPTH) {
            warn("PDF raster: forms nested more than 16 deep are left out.");
            return;
        }

        var saved = state;
        var outerPath = path;
        var outerClip = pendingClip;
        var outerText = textMatrix;
        var outerLine = lineMatrix;
        var outerTextClip = textClip;
        state = saved.clone();
        state.ctm = state.ctm.after(textMatrix.after(textSpace).after(font.fontMatrix));
        path = new RasterPath();
        pendingClip = null;
        textClip = null;
        var content = file.decodeStream(procedure);
        spend(10_000 + content.length);
        execute(content, font.resources != null ? font.resources : resources, depth + 1);
        state = saved;
        path = outerPath;
        pendingClip = outerClip;
        textMatrix = outerText;
        lineMatrix = outerLine;
        textClip = outerTextClip;
    }

    // ---- Paths ----

    private void endPath() {
        if (path.overflowed) {
            warn("PDF raster: paths with more than a million points are cut short.");
        }

        if (pendingClip != null) {
            clip(pendingClip);
        }

        pendingClip = null;
        path = new RasterPath();
    }

    private void fill(boolean evenOdd) {
        if (path.isEmpty() || !invertible(state.ctm) || state.fillSpace.nonMarking()) {
            return;
        }

        PixelSource source = null;
        var color = state.fillColor;
        if (color == null) {
            var bounds = pathBounds(state.ctm, 0);
            source = bounds == null ? null : patternSource(true, bounds, bounds);
            if (source == null) {
                return;
            }

            color = Rgb.BLACK;
        } else if (drawsVectors()) {
            spend(path.pointCount());
            flush();
            vector.fill(path, state.ctm, evenOdd, color, state.fillAlpha, state.vectorClip);
            return;
        }

        var lines = flatten(state.ctm, TOLERANCE);
        if (lines == null) {
            return;
        }

        raster.clear();
        var box = strokeAdjust && source == null && lines.size() == 1 ? rectangle(lines.get(0).points()) : null;
        if (box != null) {
            // Splash's stroke adjustment of a filled rectangle: each edge rounded to the pixel grid (at least a pixel wide);
            // a pattern's fill clips instead, and clips are not adjusted.
            var x0 = Math.floor(box.x0() + 0.5);
            var x1 = Math.floor(box.x1() + 0.5);
            var y0 = Math.floor(box.y0() + 0.5);
            var y1 = Math.floor(box.y1() + 0.5);
            addRectangle(x0, y0, x1 == x0 ? x1 + 1 : x1, y1 == y0 ? y1 + 1 : y1);
        } else {
            addPolygons(lines);
        }

        paint(evenOdd, color, state.fillAlpha, source);
    }

    private void addRectangle(double x0, double y0, double x1, double y1) {
        raster.addPolygon(List.of(new Point(x0, y0), new Point(x1, y0), new Point(x1, y1), new Point(x0, y1)));
    }

    private void addPolygons(List<Polyline> lines) {
        for (var line : lines) {
            if (line.points().size() > 2) {
                raster.addPolygon(line.points());
            }
        }
    }

    private void stroke() {
        var ctm = state.ctm;
        if (path.isEmpty() || !invertible(ctm) || state.strokeSpace.nonMarking()) {
            return;
        }

        var a = ctm.a();
        var b = ctm.b();
        var c = ctm.c();
        var d = ctm.d();
        var scale = Math.sqrt(Math.abs(a * d - b * c));
        PixelSource source = null;
        var color = state.strokeColor;
        if (color == null) {
            // The cells reach the clip's box poppler takes (half the width out); the layer reaches as far as miters may.
            var bounds = pathBounds(ctm, state.lineWidth);
            var reach = bounds == null ? null : pathBounds(ctm, Math.max(state.lineWidth, 1 / scale) * Math.max(state.miterLimit, 1) + 2);
            source = bounds == null ? null : patternSource(false, bounds, reach != null ? reach : bounds);
            if (source == null) {
                return;
            }

            color = Rgb.BLACK;
        } else if (drawsVectors()) {
            spend(path.pointCount());
            flush();
            vector.stroke(path, ctm, state.lineWidth, state.cap, state.join, state.miterLimit, state.dashes, state.dashPhase, color, state.strokeAlpha, state.vectorClip);
            return;
        }

        // The stroke is outlined in user space, so that a stretched mapping widens it as it should.
        var sum = (a * a + b * b + c * c + d * d) / 2;
        var maxScale = Math.sqrt(sum + Math.sqrt(Math.pow((a * a + b * b - c * c - d * d) / 2, 2) + Math.pow(a * c + b * d, 2)));
        var tolerance = TOLERANCE / maxScale;

        // No line is thinner than one pixel (a width of 0 included), as Acrobat and poppler draw them; thinner ones would fade.
        // The widest a line can show is across the axis the mapping stretches most, the thinnest across the other.
        // Without stroke adjustment (tiles, groups: Splash draws them without it) a line keeps its width, but for width 0.
        var minScale = Math.abs(a * d - b * c) / maxScale;
        var lineWidth = strokeAdjust || state.lineWidth <= 0 ? Math.max(state.lineWidth, 1 / minScale) : state.lineWidth;
        var budget = new int[] {MAX_SHAPE_POINTS};
        var hairline = lineWidth * maxScale <= 1.5 && strokeAdjust;
        var lines = hairline ? flatten(ctm, TOLERANCE) : flatten(Affine.IDENTITY, tolerance);
        if (lines == null) {
            return;
        }

        List<List<Point>> outlines;
        if (hairline) {
            // A hairline is one pixel wide through pixel centres (stroke adjustment, as viewers do), else it smears over two rows.
            for (var line : lines) {
                line.points().replaceAll(point -> new Point(Math.floor(point.x()) + 0.5, Math.floor(point.y()) + 0.5));
            }

            var dashes = Arrays.stream(state.dashes).map(dash -> dash * scale).toArray();
            outlines = Stroker.outline(lines, 1, state.cap, state.join, state.miterLimit, dashes, state.dashPhase * scale, TOLERANCE, budget);
        } else {
            outlines = Stroker.outline(lines, lineWidth, state.cap, state.join, state.miterLimit, state.dashes, state.dashPhase, tolerance, budget);
            for (var polygon : outlines) {
                polygon.replaceAll(point -> Point.map(ctm, point.x(), point.y()));
            }
        }

        if (budget[0] < 0) {
            warn("PDF raster: strokes of more than four million outline points are cut short.");
        }

        spend(MAX_SHAPE_POINTS - Math.max(budget[0], 0));
        raster.clear();
        for (var polygon : outlines) {
            raster.addPolygon(polygon);
        }

        paint(false, color, state.strokeAlpha, source);
    }

    /**
     * The clip's box once the path clips, as poppler's GfxState keeps it: the path's points through the mapping (widened by
     * half the line width for a stroke, by the mapping's x and y scales as poppler takes them), cut by the clip's box.
     */
    private Box pathBounds(Affine map, double lineWidth) {
        var box = new double[] {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (var figure : path.figures()) {
            include(box, map, figure.start);
            for (var segment : figure.segments) {
                if (segment.curve()) {
                    include(box, map, segment.c1());
                    include(box, map, segment.c2());
                }

                include(box, map, segment.to());
            }
        }

        var across = lineWidth > 0 ? 0.5 * lineWidth * Math.max(Math.abs(map.a()), Math.abs(map.c())) : 0;
        var down = lineWidth > 0 ? 0.5 * lineWidth * Math.max(Math.abs(map.a()), Math.abs(map.d())) : 0;
        return clipBounds(new Box(box[0] - across, box[1] - down, box[2] + across, box[3] + down));
    }

    private static void include(double[] box, Affine map, Point point) {
        var x = map.x(point.x(), point.y());
        var y = map.y(point.x(), point.y());
        box[0] = Math.min(box[0], x);
        box[1] = Math.min(box[1], y);
        box[2] = Math.max(box[2], x);
        box[3] = Math.max(box[3], y);
    }

    /** The clip's box, the page without one. */
    private Box clipBox() {
        return state.clipBox != null ? state.clipBox : new Box(0, 0, width, height);
    }

    /** A device box cut by the clip's box (the page, each clip's box), or null where nothing is left. */
    private Box clipBounds(Box box) {
        var clip = clipBox();
        var x0 = Math.max(Math.max(clip.x0(), 0), box.x0());
        var y0 = Math.max(Math.max(clip.y0(), 0), box.y0());
        var x1 = Math.min(Math.min(clip.x1(), width), box.x1());
        var y1 = Math.min(Math.min(clip.y1(), height), box.y1());
        var mask = state.clipMask;
        if (mask != null) {
            x0 = Math.max(x0, mask.x());
            y0 = Math.max(y0, mask.y());
            x1 = Math.min(x1, mask.x() + mask.width());
            y1 = Math.min(y1, mask.y() + mask.height());
        }

        return x0 <= x1 && y0 <= y1 ? new Box(x0, y0, x1, y1) : null;
    }

    /** Paints the rasterized shape in the colour, or in the source's colours where it has them. */
    private void paint(boolean evenOdd, Rgb color, double alpha, PixelSource pattern) {
        var box = state.clipBox;
        var mask = state.clipMask;
        var opacity = (float) Math.clamp(alpha, 0.0, 1.0);
        // In a knockout group even a transparent shape clears what the group drew under it.
        var knocks = knockout != null;
        if (opacity <= 0 && !knocks) {
            return;
        }

        var packed = color.packed();
        rasterize(evenOdd, (y, x0, x1, cover) -> {
            // Past the work limit the rest of the shape is left out (a pattern's colours may cost much a pixel).
            if (stopped) {
                return;
            }

            // The clip box limits the row and its columns; only its edge pixels are partly covered.
            var rowCover = 1f;
            var first = x0;
            var last = x1;
            var boxLeft = 0.0;
            var boxRight = (double) width;
            if (box != null) {
                rowCover = (float) overlap(y, box.y0(), box.y1());
                if (rowCover <= 0) {
                    return;
                }

                boxLeft = box.x0();
                boxRight = box.x1();
                first = Math.max(first, (int) Math.floor(Math.max(boxLeft, 0)));
                last = Math.min(last, (int) Math.ceil(Math.min(boxRight, width)) - 1);
            }

            var rowOpacity = opacity * rowCover;

            // A pattern's colour costs more than a fixed one: a few units a pixel.
            if (pattern != null && last >= first) {
                spend(4L * (last - first + 1));
            }

            for (var x = first; x <= last; x++) {
                var coverage = cover[x] * rowOpacity;
                var edge = x < boxLeft + 1 || x + 1 > boxRight ? (float) overlap(x, boxLeft, boxRight) : 1f;
                coverage *= edge;
                if (mask != null) {
                    coverage *= mask.at(x, y) / 255f;
                }

                // The shape a knockout group knocks out by: the coverage without opacity.
                var shape = 255;
                if (knocks) {
                    var area = cover[x] * rowCover * edge * (mask == null ? 1f : mask.at(x, y) / 255f);
                    shape = area >= 1 ? 255 : (int) (area * 255 + 0.5f);
                }

                if (coverage <= 0 && (!knocks || shape <= 0)) {
                    continue;
                }

                var source = coverage >= 1 ? 255 : (int) (coverage * 255 + 0.5f);
                if (pattern != null && (source > 0 || knocks)) {
                    if (stopped) {
                        return;
                    }

                    var tile = pattern.get(x, y);
                    var tileAlpha = tile >>> 24;
                    if (tileAlpha < 255) {
                        source = div255(source * tileAlpha);
                        shape = div255(shape * tileAlpha);
                    }

                    if (source > 0 || (knocks && shape > 0)) {
                        put(x, y, source, tile, shape);
                    }
                } else if (source > 0 || knocks) {
                    put(x, y, source, packed, shape);
                }
            }
        });
    }

    private void clip(boolean evenOdd) {
        rasterClip(evenOdd);
        if (vector == null) {
            return;
        }

        var nesting = (state.vectorClip == null ? 0 : state.vectorClip.depth()) + 1;
        if (nesting <= MAX_VECTOR_CLIPS) {
            var geometry = invertible(state.ctm) ? XpsPage.geometry(path, state.ctm, evenOdd) : "F 1 M 0,0 Z";
            state.vectorClip = new XpsClip(state.vectorClip, geometry, nesting);
            return;
        }

        // Nested deeper than an XPS reader may follow, the deepest clip becomes the box of all of them, as the painter keeps it.
        warn("PDF raster: clips nested more than 64 deep clip by their bounding box.");
        var bounds = clipBounds(new Box(0, 0, width, height));
        if (bounds == null) {
            bounds = Box.EMPTY;
        }

        var box = new RasterPath();
        box.rectangle(bounds.x0(), bounds.y0(), bounds.x1() - bounds.x0(), bounds.y1() - bounds.y0());
        state.vectorClip = new XpsClip(state.vectorClip.parent(), XpsPage.geometry(box, Affine.IDENTITY, false), MAX_VECTOR_CLIPS);
    }

    private void rasterClip(boolean evenOdd) {
        var lines = invertible(state.ctm) ? flatten(state.ctm, TOLERANCE) : null;
        if (lines == null) {
            state.clipBox = Box.EMPTY;
            state.clipMask = null;
            return;
        }

        // An axis-aligned rectangle (the common case: tables, pages, forms) needs no mask.
        var rectangle = lines.size() == 1 ? rectangle(lines.get(0).points()) : null;
        if (rectangle != null) {
            intersectBox(rectangle);
            return;
        }

        // The mask covers the shape's box within the current clip only.
        var all = lines.stream().flatMap(line -> line.points().stream()).toArray(Point[]::new);
        var bounds = all.length == 0 ? Box.EMPTY : bounds(all);
        var current = clipBox();
        var left = (int) Math.clamp(Math.floor(Math.max(bounds.x0(), current.x0())), 0.0, width);
        var top = (int) Math.clamp(Math.floor(Math.max(bounds.y0(), current.y0())), 0.0, height);
        var right = (int) Math.clamp(Math.ceil(Math.min(bounds.x1(), current.x1())), 0.0, width);
        var bottom = (int) Math.clamp(Math.ceil(Math.min(bounds.y1(), current.y1())), 0.0, height);
        var outer = state.clipMask;
        if (outer != null) {
            left = Math.max(left, outer.x());
            top = Math.max(top, outer.y());
            right = Math.min(right, outer.x() + outer.width());
            bottom = Math.min(bottom, outer.y() + outer.height());
        }

        if (right <= left || bottom <= top) {
            state.clipBox = Box.EMPTY;
            state.clipMask = null;
            return;
        }

        var size = (long) (right - left) * (bottom - top);
        if (root.maskBytes + size > MAX_MASK_BYTES) {
            warn("PDF raster: clips beyond the memory limit for masks clip by their bounding box.");
            intersectBox(new Box(left, top, right, bottom));
            return;
        }

        root.maskBytes += size;
        spend(size);
        var mask = new ClipMask(left, top, right - left, bottom - top, new byte[(int) size]);
        raster.clear();
        addPolygons(lines);
        rasterize(evenOdd, (y, x0, x1, cover) -> {
            if (y < mask.y() || y >= mask.y() + mask.height()) {
                return;
            }

            var row = (y - mask.y()) * mask.width() - mask.x();
            for (var x = Math.max(x0, mask.x()); x <= Math.min(x1, mask.x() + mask.width() - 1); x++) {
                mask.data()[row + x] = (byte) (int) (cover[x] * 255 + 0.5f);
            }
        });

        if (outer != null) {
            for (var y = top; y < bottom; y++) {
                for (var x = left; x < right; x++) {
                    var at = (y - top) * mask.width() + x - left;
                    mask.data()[at] = (byte) (((mask.data()[at] & 0xFF) * outer.at(x, y) + 127) / 255);
                }
            }
        }

        state.clipMask = mask;
    }

    private void intersectBox(Box box) {
        var current = clipBox();
        state.clipBox = new Box(Math.max(current.x0(), box.x0()), Math.max(current.y0(), box.y0()), Math.min(current.x1(), box.x1()), Math.min(current.y1(), box.y1()));
    }

    /** The current path flattened, or null (with a warning) when it would exceed the point limit. */
    private List<Polyline> flatten(Affine map, double tolerance) {
        var lines = path.flatten(map, tolerance, MAX_SHAPE_POINTS);
        if (lines == null) {
            warn("PDF raster: paths of more than four million points once curves are flattened are left out.");
            return null;
        }

        spend(lines.stream().mapToLong(line -> line.points().size()).sum());
        return lines;
    }

    /** Whether the current state draws as an XPS element: no blend mode, soft mask or group surface in the way. */
    private boolean drawsVectors() {
        return vector != null && surfaces == 0 && state.blend == 0 && state.softMask == null;
    }

    private void mark(int x, int y) {
        dirtyX0 = Math.min(dirtyX0, x);
        dirtyY0 = Math.min(dirtyY0, y);
        dirtyX1 = Math.max(dirtyX1, x);
        dirtyY1 = Math.max(dirtyY1, y);
    }

    /** Hands the pixels drawn since the last element (in vector mode) to the XPS page as an image, and clears them. */
    void flush() {
        var x0 = Math.max(dirtyX0, 0);
        var y0 = Math.max(dirtyY0, 0);
        var x1 = Math.min(dirtyX1, width - 1);
        var y1 = Math.min(dirtyY1, height - 1);
        dirtyX0 = Integer.MAX_VALUE;
        dirtyY0 = Integer.MAX_VALUE;
        dirtyX1 = Integer.MIN_VALUE;
        dirtyY1 = Integer.MIN_VALUE;
        if (vector == null || x0 > x1 || y0 > y1) {
            return;
        }

        // Only the pixels something covers: a shape's box often reaches past what it drew.
        var left = Integer.MAX_VALUE;
        var top = Integer.MAX_VALUE;
        var right = -1;
        var bottom = -1;
        for (var y = y0; y <= y1; y++) {
            for (var x = x0; x <= x1; x++) {
                if (alpha[y * width + x] != 0) {
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x);
                    bottom = Math.max(bottom, y);
                }
            }
        }

        spend((long) (x1 - x0 + 1) * (y1 - y0 + 1));
        if (right >= 0) {
            var wide = right - left + 1;
            var high = bottom - top + 1;
            var rgba = new byte[Math.multiplyExact(wide * high, 4)];
            for (var y = 0; y < high; y++) {
                for (var x = 0; x < wide; x++) {
                    var pixel = (top + y) * width + left + x;
                    var at = (y * wide + x) * 4;
                    System.arraycopy(pixels, pixel * 3, rgba, at, 3);
                    rgba[at + 3] = alpha[pixel];
                }
            }

            vector.pixels(left, top, wide, high, rgba);
        }

        for (var y = y0; y <= y1; y++) {
            var row = y * width;
            Arrays.fill(pixels, (row + x0) * 3, (row + x1 + 1) * 3, (byte) 255);
            Arrays.fill(alpha, row + x0, row + x1 + 1, (byte) 0);
        }
    }

    void spend(long units) {
        // The XPS markup a page writes counts as work too, a unit a character, and is bounded.
        var length = root.vector == null ? 0 : root.vector.length();
        if (length > root.markup) {
            units += length - root.markup;
            root.markup = length;
            if (length > MAX_MARKUP && !root.stopped) {
                root.stopped = true;
                warn("PDF raster: the page's XPS markup exceeds 64 million characters; the rest is left out.");
            }
        }

        root.work += units;
        if (root.work > maxWork && !root.stopped) {
            root.stopped = true;
            warn("PDF raster: the page draws more than the work limit allows; the rest is left out.");
        }

        stopped = root.stopped;
    }

    private void rasterize(boolean evenOdd, ScanlineRasterizer.Row row) {
        if (!stopped) {
            spend(raster.fill(evenOdd, row, maxWork - root.work));
        }
    }

    // ---- XObjects and the graphics state ----

    private void drawXObject(PdfValue value, PdfDictionary resources, int depth) {
        var stream = file.stream(value);
        var subtype = stream == null ? null : file.name(stream.dictionary().get("Subtype"));
        if ("Form".equals(subtype)) {
            var saved = state;
            state = saved.clone();
            if (!drawGroup(stream, resources, depth)) {
                drawForm(stream, resources, depth, true);
            }

            state = saved;
        } else if ("Image".equals(subtype)) {
            drawImage(stream.dictionary(), stream.raw(), resources, stream.dictionary());
        }
    }

    /**
     * A form XObject: its matrix, clipped to its box, with its own resources (or the caller's). A group's form is not
     * clipped to its box: its buffer is the box's pixels (poppler clips the page, not the group).
     */
    private void drawForm(PdfStreamValue form, PdfDictionary resources, int depth, boolean clipToBox) {
        if (depth >= MAX_FORM_DEPTH) {
            warn("PDF raster: forms nested more than 16 deep are left out.");
            return;
        }

        state.ctm = state.ctm.after(matrix(form.dictionary().get("Matrix")));
        state.patternBase = state.ctm;
        var outerPath = path;
        var outerClip = pendingClip;
        path = new RasterPath();
        pendingClip = null;
        var box = clipToBox ? numbers(form.dictionary().get("BBox"), 4) : null;
        if (box != null) {
            path.rectangle(box[0], box[1], box[2] - box[0], box[3] - box[1]);
            pendingClip = false;
            endPath();
        }

        // A form costs what decoding and setting it up takes, about ten thousand pixels' worth.
        var content = file.decodeStream(form);
        spend(10_000 + content.length);
        var own = file.dictionary(form.dictionary().get("Resources"));
        execute(content, own != null ? own : resources, depth + 1);
        path = outerPath;
        pendingClip = outerClip;
    }

    private void setDash(PdfArray array, double phase) {
        // A pattern that cannot be drawn (negative, all zero, too long) draws a solid line, as viewers do.
        var dashes = array.items().stream().map(file::number).mapToDouble(value -> value == null ? -1 : value).toArray();
        if (dashes.length > 64 || Arrays.stream(dashes).anyMatch(value -> !Double.isFinite(value) || value < 0) || Arrays.stream(dashes).allMatch(value -> value == 0)) {
            state.dashes = new double[0];
            return;
        }

        if (dashes.length % 2 == 1) {
            var once = dashes;
            dashes = Arrays.copyOf(once, once.length * 2);
            System.arraycopy(once, 0, dashes, once.length, once.length);
        }

        state.dashes = dashes;
        state.dashPhase = Double.isFinite(phase) ? phase : 0;
    }

    private void applyExtGState(PdfValue value, PdfDictionary resources, int depth) {
        var entries = file.dictionary(value);
        if (entries == null) {
            return;
        }

        var lineWidth = finite(entries.get("LW"));
        if (lineWidth != null) {
            state.lineWidth = Math.abs(lineWidth);
        }

        state.cap = Math.clamp(integer(entries.get("LC"), state.cap), 0, 2);
        state.join = Math.clamp(integer(entries.get("LJ"), state.join), 0, 2);
        var miter = finite(entries.get("ML"));
        if (miter != null) {
            state.miterLimit = Math.max(1, miter);
        }

        var dash = file.array(entries.get("D"));
        var pattern = dash == null || dash.items().size() != 2 ? null : file.array(dash.items().get(0));
        if (pattern != null) {
            var phase = file.number(dash.items().get(1));
            setDash(pattern, phase == null ? 0 : phase);
        }

        var strokeAlpha = finite(entries.get("CA"));
        if (strokeAlpha != null) {
            state.strokeAlpha = Math.clamp(strokeAlpha, 0.0, 1.0);
        }

        var fillAlpha = finite(entries.get("ca"));
        if (fillAlpha != null) {
            state.fillAlpha = Math.clamp(fillAlpha, 0.0, 1.0);
        }

        var blend = blendMode(entries.get("BM"));
        if (blend != null) {
            state.blend = blend;
            if (blend != 0 && vector != null) {
                warn("PDF raster: what a blend mode paints is drawn as an image that does not blend with what lies under it.");
            }
        }

        var softMask = entries.get("SMask");
        if (softMask != null) {
            setSoftMask(softMask, resources, depth);
        }
    }

    // ---- Colours ----

    private void setColor(boolean fill, ColorSpace space, double[] values) {
        // A pattern space set anew (or a colour without a pattern) paints nothing until a pattern is named.
        paintWith(fill, space, values == null || space.is("Pattern") ? null : space.toRgb(values, warn), null, null);
    }

    /** scn with a pattern name: the pattern and, for an uncoloured one, the colour in the underlying space. */
    private void setPattern(boolean fill, ColorSpace space, PdfValue pattern, double[] components) {
        var underlying = space.base();
        paintWith(fill, space, null, pattern, underlying != null && components.length >= underlying.components() ? underlying.toRgb(components, warn) : null);
    }

    private void paintWith(boolean fill, ColorSpace space, Rgb color, PdfValue pattern, Rgb patternColor) {
        if (fill) {
            state.fillSpace = space;
            state.fillColor = color;
            state.fillPattern = pattern;
            state.fillPatternColor = patternColor;
        } else {
            state.strokeSpace = space;
            state.strokeColor = color;
            state.strokePattern = pattern;
            state.strokePatternColor = patternColor;
        }
    }

    private ColorSpace space(String name, PdfDictionary resources, int depth) {
        return switch (name) {
            case "DeviceGray", "G", "CalGray" -> ColorSpace.GRAY;
            case "DeviceRGB", "RGB", "CalRGB" -> ColorSpace.RGB;
            case "DeviceCMYK", "CMYK" -> ColorSpace.CMYK;
            case "Pattern" -> ColorSpace.PATTERN;
            default -> {
                var value = resource(resources, "ColorSpace", name);
                yield value != null ? space(value, resources, depth) : ColorSpace.GRAY;
            }
        };
    }

    private ColorSpace space(PdfValue value, PdfDictionary resources, int depth) {
        if (depth > 4) {
            return ColorSpace.GRAY;
        }

        if (file.resolve(value) instanceof PdfName name) {
            return space(name.name(), null, depth + 1);
        }

        var array = file.array(value);
        var items = array == null ? List.<PdfValue>of() : array.items();
        var family = items.isEmpty() ? null : file.name(items.get(0));
        if (family == null) {
            return ColorSpace.GRAY;
        }

        switch (family) {
            case "ICCBased" -> {
                var profile = items.size() > 1 ? file.stream(items.get(1)) : null;
                if (profile == null) {
                    break;
                }

                var count = integer(profile.dictionary().get("N"), 3);
                return count == 1 ? ColorSpace.GRAY : count == 4 ? ColorSpace.CMYK : ColorSpace.RGB;
            }
            case "CalRGB", "CalGray", "Lab" -> {
                // CIE-based spaces: the parameters poppler reads, its defaults where they are missing.
                var parameters = items.size() > 1 ? file.dictionary(items.get(1)) : null;
                var white = parameters(parameters, "WhitePoint", 1, 1, 1);
                if ("CalGray".equals(family)) {
                    var gamma = parameters == null ? null : finite(parameters.get("Gamma"));
                    return ColorSpace.calibrated("CalGray", 1, white[0], white[1], white[2], gamma == null ? 1 : gamma);
                }

                var rest = "Lab".equals(family) ? parameters(parameters, "Range", -100, 100, -100, 100) : parameters(parameters, "Gamma", 1, 1, 1);
                var matrix = "Lab".equals(family) ? new double[0] : parameters(parameters, "Matrix", 1, 0, 0, 0, 1, 0, 0, 0, 1);
                var all = Arrays.copyOf(white, 3 + rest.length + matrix.length);
                System.arraycopy(rest, 0, all, 3, rest.length);
                System.arraycopy(matrix, 0, all, 3 + rest.length, matrix.length);
                return ColorSpace.calibrated(family, 3, all);
            }
            case "Pattern" -> {
                return items.size() > 1
                    ? new ColorSpace("Pattern", 0, space(items.get(1), resources, depth + 1), 0, null, null, false, null) : ColorSpace.PATTERN;
            }
            case "Indexed", "I" -> {
                if (items.size() < 4) {
                    break;
                }

                var base = space(items.get(1), resources, depth + 1);
                var table = file.resolve(items.get(3));
                var lookup = table instanceof PdfString text ? text.bytes() : table instanceof PdfStreamValue stream ? decoded(stream) : new byte[0];
                return new ColorSpace("Indexed", 1, base, Math.clamp(integer(items.get(2), 0), 0, 255), lookup, null, false, null);
            }
            case "Separation", "DeviceN" -> {
                var separation = "Separation".equals(family);
                var listed = separation || items.size() < 2 ? null : file.array(items.get(1));
                if (items.size() < 4) {
                    if (!separation && items.size() < 2) {
                        break;
                    }

                    return new ColorSpace("Spot", listed == null ? 1 : Math.clamp(listed.items().size(), 1, 32));
                }

                // Read once a page: a tint transform may be a large sampled function.
                var known = spaces.get(array);
                if (known != null) {
                    return known;
                }

                var names = separation ? List.of(items.get(1)) : listed == null ? List.<PdfValue>of() : listed.items();
                var count = Math.clamp(names.size(), 1, 32);
                var alternate = space(items.get(2), resources, depth + 1);
                var tint = PdfFunction.read(file, items.get(3), this::spend, root.functions);
                var spot = new ColorSpace("Spot", count, alternate, 0, null, tint != null && tint.inputs() == count ? tint : null,
                    !names.isEmpty() && names.stream().allMatch(name -> "None".equals(file.name(name))), null);
                // Only a space read in full is kept (deeper ones may have been cut short by the nesting limit).
                if (depth == 0) {
                    spaces.put(array, spot);
                }

                return spot;
            }
            default -> { }
        }

        return space(family, null, depth + 1);
    }

    /** Numbers of a CIE-based space; each that is missing or damaged is the fallback's, as are all of a wrong count. */
    private double[] parameters(PdfDictionary parameters, String key, double... fallback) {
        var list = parameters == null ? null : file.array(parameters.get(key));
        if (list != null && list.items().size() == fallback.length) {
            for (var index = 0; index < fallback.length; index++) {
                var number = finite(list.items().get(index));
                if (number != null) {
                    fallback[index] = number;
                }
            }
        }

        return fallback;
    }

    private byte[] decoded(PdfStreamValue stream) {
        var data = file.decodeStream(stream);
        spend(data.length);
        return data;
    }

    private PdfValue resource(PdfDictionary resources, String category, String name) {
        var entries = resources == null ? null : file.dictionary(resources.get(category));
        return entries == null ? null : entries.get(name);
    }

    private long integer(PdfValue value, long fallback) {
        var number = file.integer(value);
        return number == null ? fallback : number;
    }

    private Double finite(PdfValue value) {
        var number = file.number(value);
        return number != null && Double.isFinite(number) ? number : null;
    }

    private boolean flag(PdfValue value) {
        return file.resolve(value) instanceof PdfBoolean flag && flag.value();
    }

    private double[] numbers(PdfValue value, int count) {
        var array = file.array(value);
        if (array == null || array.items().size() != count) {
            return null;
        }

        var numbers = new double[count];
        for (var index = 0; index < count; index++) {
            var number = finite(array.items().get(index));
            if (number == null) {
                return null;
            }

            numbers[index] = number;
        }

        return numbers;
    }

    private Affine matrix(PdfValue value) {
        var m = numbers(value, 6);
        return m == null ? Affine.IDENTITY : new Affine(m[0], m[1], m[2], m[3], m[4], m[5]);
    }

    private static boolean invertible(Affine m) {
        var determinant = m.determinant();
        return Double.isFinite(determinant) && Math.abs(determinant) > 1e-12 && Double.isFinite(m.e()) && Double.isFinite(m.f());
    }

    private static Affine inverse(Affine m) {
        var determinant = m.determinant();
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1e-12) {
            return null;
        }

        var a = m.d() / determinant;
        var b = -m.b() / determinant;
        var c = -m.c() / determinant;
        var d = m.a() / determinant;
        return new Affine(a, b, c, d, -(a * m.e() + c * m.f()), -(b * m.e() + d * m.f()));
    }

    /** The rectangle a closed polygon of four corners with axis-aligned sides covers, or null. */
    private static Box rectangle(List<Point> points) {
        if (points.size() < 4 || points.size() > 5 || (points.size() == 5 && !points.get(4).same(points.get(0)))) {
            return null;
        }

        // The sides run across and down in turn (a shape like 0 0, 10 0, 0 0, 0 10 encloses nothing).
        var startsAcross = Math.abs(points.get(0).y() - points.get(1).y()) <= 1e-6;
        for (var index = 0; index < 4; index++) {
            var a = points.get(index);
            var b = points.get((index + 1) % 4);
            var level = Math.abs(a.y() - b.y()) <= 1e-6;
            var upright = Math.abs(a.x() - b.x()) <= 1e-6;
            if ((index % 2 == 0) == startsAcross ? !level || upright : !upright || level) {
                return null;
            }
        }

        return bounds(points.subList(0, 4).toArray(Point[]::new));
    }

    /** How much of the pixel {@code at} (0 to 1) lies between {@code from} and {@code to}. */
    private static double overlap(int at, double from, double to) {
        return Math.clamp(Math.min(at + 1, to) - Math.max(at, from), 0.0, 1.0);
    }

    // ---- Images ----

    /** BI … ID … EI: the dictionary with its abbreviations spelled out, the data up to EI. */
    private void drawInlineImage(byte[] content, PdfObjectParser parser, PdfDictionary resources) {
        var dictionaryStart = parser.position();
        var id = findOperator(content, 'I', 'D', dictionaryStart);
        if (id < 0) {
            parser.resetTo(content.length);
            return;
        }

        var entries = new HashMap<String, PdfValue>();
        var reader = new PdfObjectParser(new PdfLexer(Arrays.copyOfRange(content, dictionaryStart, id)));
        while (entries.size() < 64 && reader.peek(0).kind() == PdfTokenKind.NAME) {
            var key = ((PdfName) reader.parseValue()).name();
            var next = reader.peek(0).kind();
            if (next == PdfTokenKind.END_OF_FILE || next == PdfTokenKind.KEYWORD) {
                break;
            }

            entries.put(abbreviated(key), reader.parseValue());
        }

        var image = new PdfDictionary(entries);

        // One white-space byte follows ID. Unfiltered data has a known length; filtered data runs to EI.
        var start = Math.min(id + 3, content.length);
        var length = image.get("Filter") == null ? unfilteredLength(image, resources) : 0;
        var end = findOperator(content, 'E', 'I', length <= content.length - start ? start + (int) length : start);
        var dataEnd = end < 0 ? content.length : end;
        parser.resetTo(end < 0 ? content.length : end + 2);
        drawImage(image, Arrays.copyOfRange(content, start, Math.max(dataEnd, start)), resources, null);
    }

    private static String abbreviated(String key) {
        return switch (key) {
            case "BPC" -> "BitsPerComponent";
            case "CS" -> "ColorSpace";
            case "D" -> "Decode";
            case "DP" -> "DecodeParms";
            case "F" -> "Filter";
            case "H" -> "Height";
            case "IM" -> "ImageMask";
            case "I" -> "Interpolate";
            case "W" -> "Width";
            case "L" -> "Length";
            default -> key;
        };
    }

    /** The bytes an inline image without filters takes, 0 when that is not known. */
    private long unfilteredLength(PdfDictionary image, PdfDictionary resources) {
        var wide = integer(image.get("Width"), 0);
        var high = integer(image.get("Height"), 0);
        if (wide < 1 || high < 1 || wide > MAX_IMAGE_SAMPLES || high > MAX_IMAGE_SAMPLES) {
            return 0;
        }

        var stencil = flag(image.get("ImageMask"));
        var bits = stencil ? 1 : Math.clamp(integer(image.get("BitsPerComponent"), 8), 1, 16);
        var space = stencil ? null : imageSpace(image.get("ColorSpace"), resources);
        return high * ((wide * (space == null ? 1 : space.inputs()) * bits + 7) / 8);
    }

    /** A two-letter operator delimited by white space (or the content's end). */
    private static int findOperator(byte[] content, int first, int second, int start) {
        for (var index = Math.max(start, 0); index + 1 < content.length; index++) {
            if (content[index] == first && content[index + 1] == second
                && (index == 0 || PdfLexer.isWhitespace(content[index - 1] & 0xFF))
                && (index + 2 >= content.length || PdfLexer.isWhitespace(content[index + 2] & 0xFF))) {
                return index;
            }
        }

        return -1;
    }

    private void drawImage(PdfDictionary image, byte[] raw, PdfDictionary resources, PdfDictionary cacheKey) {
        if (!invertible(state.ctm)) {
            return;
        }

        ImageSource source;
        if (cacheKey != null && images.containsKey(cacheKey)) {
            source = images.get(cacheKey);
        } else {
            source = readImage(image, raw, resources, true);
            var bytes = source == null ? 0 : source.bytes();
            if (cacheKey != null && imageBytes + bytes <= MAX_IMAGE_CACHE_BYTES) {
                images.put(cacheKey, source);
                imageBytes += bytes;
            }
        }

        if (source == null || stopped) {
            return;
        }

        // A stencil mask paints the fill colour, or the fill's pattern.
        Rgb color = null;
        PixelSource pattern = null;
        if (source.rgb() == null) {
            if (state.fillSpace.nonMarking()) {
                return;
            }

            color = state.fillColor;
            if (color == null) {
                // The image's unit square on the device, cut by the clip's box (poppler clips a stencil's pattern to it).
                var square = clipBounds(bounds(corners(state.ctm, new double[] {0, 0, 1, 1})));
                pattern = square == null ? null : patternSource(true, square, square);
                if (pattern == null) {
                    return;
                }

                color = Rgb.BLACK;
            }
        }

        if (pattern == null && drawsVectors()) {
            spend(source.width() + source.height());
            flush();
            vector.image(source.width(), source.height(), source.rgb(), source.alpha(), color, state.ctm, state.fillAlpha, state.vectorClip);
            return;
        }

        stencilPattern = pattern;
        try {
            // Splash's image matrix: the unit square, its first row at the top, in device pixels.
            var ctm = state.ctm;
            place(source, color, flag(image.get("Interpolate")), new Affine(ctm.a(), ctm.b(), -ctm.c(), -ctm.d(), ctm.c() + ctm.e(), ctm.d() + ctm.f()), false);
        } finally {
            stencilPattern = null;
        }
    }

    private ColorSpace imageSpace(PdfValue value, PdfDictionary resources) {
        return value == null ? null : file.resolve(value) instanceof PdfName name ? space(name.name(), resources, 0) : space(value, resources, 0);
    }

    /** An image's samples as RGB and alpha, or null (with a warning) when it cannot be drawn. */
    private ImageSource readImage(PdfDictionary image, byte[] raw, PdfDictionary resources, boolean masks) {
        var wide = integer(image.get("Width"), 0);
        var high = integer(image.get("Height"), 0);
        if (wide < 1 || high < 1) {
            return null;
        }

        // Each side on its own first: their product could overflow.
        if (wide > MAX_IMAGE_SAMPLES || high > MAX_IMAGE_SAMPLES || wide * high > MAX_IMAGE_SAMPLES) {
            warn("PDF raster: images of more than 50 million pixels are left out.");
            return null;
        }

        var w = (int) wide;
        var h = (int) high;
        spend((long) w * h);
        var stencil = flag(image.get("ImageMask"));
        var space = stencil ? null : imageSpace(image.get("ColorSpace"), resources);
        if (space != null && space.is("Pattern")) {
            space = ColorSpace.GRAY;
        }

        // The filters up to the image filter; JPEG, JPEG 2000, JBIG2 and fax images are decoded here.
        byte[] data;
        byte[] jpxAlpha = null;
        var bits = stencil ? 1 : (int) integer(image.get("BitsPerComponent"), 8);
        try {
            var filters = PdfFile.buildFilters(image);
            var at = 0;
            while (at < filters.size() && !switch (filters.get(at).name()) {
                case "DCTDecode", "DCT", "JPXDecode", "JBIG2Decode", "CCITTFaxDecode", "CCF" -> true;
                default -> false;
            }) {
                at++;
            }

            data = PdfStreamFilters.decode(raw, filters.subList(0, at));
            spend(data.length);
            var parameters = at < filters.size() ? filters.get(at).params() : null;
            switch (at < filters.size() ? filters.get(at).name() : "") {
                case "JPXDecode" -> {
                    // Decoded as OpenJPEG does it for poppler: the palette applied unless the colour space is Indexed.
                    var indexed = space != null && space.is("Indexed");
                    var spent = new long[1];
                    var exceeded = new boolean[1];
                    var picture = JpxDecoder.decode(data, !indexed, MAX_JPX_SAMPLES, Math.max(0, maxWork - root.work), spent, exceeded);
                    spend(spent[0]);
                    if (picture == null) {
                        throw new ImageException(exceeded[0] ? "JPEG 2000: the image exceeds a limit." : "JPEG 2000: the image is damaged.");
                    }

                    if ((long) picture.components()[0].width() * picture.components()[0].height() > MAX_IMAGE_SAMPLES) {
                        warn("PDF raster: images of more than 50 million pixels are left out.");
                        return null;
                    }

                    var samples = JpxSamples.of(picture, indexed, integer(image.get("SMaskInData"), 0) != 0);
                    data = samples.data();
                    w = samples.width();
                    h = samples.height();
                    jpxAlpha = samples.alpha();
                    spend(2L * data.length);
                    bits = 8;
                    if (!stencil && (space == null || (!indexed && space.components() != samples.components()))) {
                        space = ColorSpace.device(samples.components());
                    }
                }
                case "JBIG2Decode" -> {
                    // Global segments shared by the images of a document come in their own stream.
                    var globals = parameters == null ? null : file.stream(parameters.get("JBIG2Globals"));
                    var spent = new long[1];
                    data = Jbig2Decoder.decode(data, globals == null ? null : decoded(globals), w, h, MAX_IMAGE_SAMPLES, Math.max(0, maxWork - root.work), spent);
                    spend(spent[0]);
                    if (data == null) {
                        throw new ImageException("JBIG2: the image exceeds a limit.");
                    }

                    bits = 1;
                }
                case "CCITTFaxDecode", "CCF" -> {
                    // Decoded at its own width (the rows run on from there) and cut or widened to the image's; rows the
                    // data does not reach stay white. Each pixel may take a few codes.
                    var entries = parameters == null ? new PdfDictionary(Map.of()) : parameters;
                    var columns = small(entries.get("Columns"), 1728);
                    if (columns < 1 || (long) columns * h > 2 * MAX_IMAGE_SAMPLES) {
                        throw new ImageException("CCITT: the row width is out of range.");
                    }

                    var blackIs1 = flag(entries.get("BlackIs1"));
                    var fax = CcittDecoder.decode(data, small(entries.get("K"), 0), columns, h, flag(entries.get("EndOfLine")), flag(entries.get("EncodedByteAlign")), blackIs1);
                    spend(fax.length * 32L);
                    data = columns == w ? fax : repacked(fax, columns, h, w, blackIs1);
                    bits = 1;
                }
                case "DCTDecode", "DCT" -> {
                    var transform = parameters == null ? null : file.integer(parameters.get("ColorTransform"));
                    var jpeg = JpegDecoder.decode(data, transform == null ? null : transform.intValue(), MAX_JPEG_SAMPLES, MAX_IMAGE_SAMPLES);
                    spend(2L * jpeg.samples().length);
                    data = jpeg.samples();
                    bits = 8;
                    if (!stencil && (space == null || (!space.is("Indexed") && space.components() != jpeg.components()))) {
                        space = ColorSpace.device(jpeg.components());
                    }

                    // The JPEG's own size counts (the dictionary's may be wrong); the decoder kept it within the limit.
                    w = jpeg.width();
                    h = jpeg.height();
                }
                default -> { }
            }
        } catch (DocumentValidationException | UnsupportedFeatureException | ImageException exception) {
            warn("PDF raster: an image that cannot be decoded is left out.");
            return null;
        }

        if (space == null) {
            space = ColorSpace.GRAY;
        }

        if (bits != 1 && bits != 2 && bits != 4 && bits != 8 && bits != 16) {
            warn("PDF raster: an image that cannot be decoded is left out.");
            return null;
        }

        var components = stencil ? 1 : space.inputs();
        var samples = new ImageSamples(data, w, components, bits);
        var decode = numbers(image.get("Decode"), 2 * components);
        if (stencil) {
            // Samples of 0 paint the fill colour, of 1 not (the other way round with Decode [1 0]).
            var inverted = decode != null && decode[0] > decode[1];
            var stencilAlpha = new byte[w * h];
            for (var y = 0; y < h; y++) {
                for (var x = 0; x < w; x++) {
                    stencilAlpha[y * w + x] = (samples.get(x, y, 0) == 0) != inverted ? (byte) 255 : 0;
                }
            }

            return new ImageSource(w, h, null, stencilAlpha, false);
        }

        var rgb = toRgbSamples(samples, h, space, decode);
        byte[] alpha = null;
        if (masks) {
            alpha = softMask(image, w, h, rgb, space, resources);
            alpha = alpha != null ? alpha : jpxAlpha != null ? jpxAlpha : explicitMask(image, samples, w, h, components, resources);
        }

        return new ImageSource(w, h, rgb, alpha, true);
    }

    /** A parameter far from overflowing. */
    private int small(PdfValue value, int fallback) {
        return Math.clamp(integer(value, fallback), Integer.MIN_VALUE / 2, Integer.MAX_VALUE / 2);
    }

    private static double decoded(int raw, int component, ColorSpace space, double[] decode, int max) {
        if (decode != null) {
            return decode[2 * component] + raw * (decode[2 * component + 1] - decode[2 * component]) / max;
        }

        return space.is("Indexed") ? raw
            : space.is("Lab") ? space.defaultLow(component) + raw * space.defaultRange(component) / max
            : raw / (double) max;
    }

    private static void set(byte[] rgb, int at, int color) {
        rgb[at] = (byte) (color >> 16);
        rgb[at + 1] = (byte) (color >> 8);
        rgb[at + 2] = (byte) color;
    }

    private byte[] toRgbSamples(ImageSamples samples, int height, ColorSpace space, double[] decode) {
        var components = space.inputs();
        var w = samples.width;
        var rgb = new byte[Math.multiplyExact(w * height, 3)];
        var max = samples.max;

        // One component: a table of every sample value (Indexed, grey, spot colours), unless the image has fewer pixels.
        if (components == 1 && (long) w * height > max) {
            var table = new int[max + 1];
            for (var raw = 0; raw <= max; raw++) {
                table[raw] = space.toRgb(new double[] {decoded(raw, 0, space, decode, max)}, raw == 0 ? warn : null).packed();
            }

            for (var y = 0; y < height; y++) {
                for (var x = 0; x < w; x++) {
                    set(rgb, (y * w + x) * 3, table[samples.get(x, y, 0)]);
                }
            }

            return rgb;
        }

        if (space.is("RGB") || space.is("CMYK")) {
            // Poppler's lookup of each component as a byte, then RGB copied or CMYK through the matrix and truncated.
            var lookup = new int[components][max + 1];
            for (var component = 0; component < components; component++) {
                for (var raw = 0; raw <= max; raw++) {
                    var fixedPoint = (int) (decoded(raw, component, space, decode, max) * 65536);
                    lookup[component][raw] = Math.clamp(((fixedPoint << 8) - fixedPoint + 0x8000) >> 16, 0, 255);
                }
            }

            for (var y = 0; y < height; y++) {
                for (var x = 0; x < w; x++) {
                    var at = (y * w + x) * 3;
                    var c = lookup[0][samples.get(x, y, 0)];
                    var m = lookup[1][samples.get(x, y, 1)];
                    var ye = lookup[2][samples.get(x, y, 2)];
                    if (components == 3) {
                        rgb[at] = (byte) c;
                        rgb[at + 1] = (byte) m;
                        rgb[at + 2] = (byte) ye;
                        continue;
                    }

                    var color = ColorSpace.cmykToRgb(c / 255.0, m / 255.0, ye / 255.0, lookup[3][samples.get(x, y, 3)] / 255.0);
                    rgb[at] = (byte) (int) Math.clamp(color.r() * 255, 0.0, 255);
                    rgb[at + 1] = (byte) (int) Math.clamp(color.g() * 255, 0.0, 255);
                    rgb[at + 2] = (byte) (int) Math.clamp(color.b() * 255, 0.0, 255);
                }
            }

            return rgb;
        }

        // Each pixel converted on its own (Lab, spot colours of many components): a few units a component.
        spend(8L * w * height * components);
        var values = new double[components];
        for (var y = 0; y < height; y++) {
            for (var x = 0; x < w; x++) {
                for (var component = 0; component < components; component++) {
                    values[component] = decoded(samples.get(x, y, component), component, space, decode, max);
                }

                set(rgb, (y * w + x) * 3, space.toRgb(values, x == 0 && y == 0 ? warn : null).packed());
            }
        }

        return rgb;
    }

    /** Rows of fax bits of another width laid into the image's rows: cut, or widened with white. */
    private static byte[] repacked(byte[] fax, int columns, int rows, int width, boolean blackIs1) {
        var from = (columns + 7) / 8;
        var to = (width + 7) / 8;
        var output = new byte[Math.multiplyExact(to, rows)];
        Arrays.fill(output, blackIs1 ? 0 : (byte) 0xFF);
        for (var row = 0; row < rows; row++) {
            System.arraycopy(fax, row * from, output, row * to, Math.min(from, to));
        }

        return output;
    }

    /** The soft mask (/SMask): a grey image whose samples are the alpha, brought to the image's size. */
    private byte[] softMask(PdfDictionary image, int width, int height, byte[] rgb, ColorSpace space, PdfDictionary resources) {
        var stream = file.stream(image.get("SMask"));
        var mask = stream == null ? null : readImage(stream.dictionary(), stream.raw(), resources, false);
        if (mask == null || mask.rgb() == null) {
            return null;
        }

        var alpha = resampled(mask.rgb(), 3, mask.width(), mask.height(), width, height);

        // /Matte: the colours were premultiplied with the matte colour; take it out again.
        var matte = numbers(stream.dictionary().get("Matte"), space.inputs());
        if (matte != null) {
            var color = space.toRgb(matte, null).packed();
            for (var pixel = 0; pixel < alpha.length; pixel++) {
                var a = alpha[pixel] & 0xFF;
                if (a == 0 || a == 255) {
                    continue;
                }

                for (var channel = 0; channel < 3; channel++) {
                    var at = pixel * 3 + channel;
                    var under = color >> (16 - 8 * channel) & 0xFF;
                    var value = ((rgb[at] & 0xFF) - under) * 255f / a + under;
                    rgb[at] = (byte) (int) Math.clamp(value + 0.5f, 0f, 255f);
                }
            }
        }

        return alpha;
    }

    /** A stencil mask (/Mask as a stream) or a colour-key range (/Mask as an array) as alpha. */
    private byte[] explicitMask(PdfDictionary image, ImageSamples samples, int width, int height, int components, PdfDictionary resources) {
        var value = image.get("Mask");
        var stream = file.stream(value);
        if (stream != null) {
            var entries = new HashMap<>(stream.dictionary().entries());
            entries.put("ImageMask", new PdfBoolean(true));
            var mask = readImage(new PdfDictionary(entries), stream.raw(), resources, false);
            return mask == null || mask.alpha() == null ? null : resampled(mask.alpha(), 1, mask.width(), mask.height(), width, height);
        }

        var ranges = file.array(value);
        if (ranges == null || ranges.items().size() != 2 * components) {
            return null;
        }

        var shift = samples.bits == 16 ? 8 : 0;
        var bounds = ranges.items().stream().mapToInt(item -> Math.clamp(integer(item, 0) >> shift, 0, samples.max)).toArray();
        var alpha = new byte[width * height];
        for (var y = 0; y < height; y++) {
            for (var x = 0; x < width; x++) {
                var inside = true;
                for (var component = 0; component < components && inside; component++) {
                    var sample = samples.get(x, y, component);
                    inside = sample >= bounds[2 * component] && sample <= bounds[2 * component + 1];
                }

                alpha[y * width + x] = inside ? 0 : (byte) 255;
            }
        }

        return alpha;
    }

    /** One channel of a plane brought to another size by the nearest sample. */
    private static byte[] resampled(byte[] plane, int stride, int width, int height, int toWidth, int toHeight) {
        var output = new byte[Math.multiplyExact(toWidth, toHeight)];
        for (var y = 0; y < toHeight; y++) {
            var row = (int) ((long) y * height / toHeight) * width;
            for (var x = 0; x < toWidth; x++) {
                output[y * toWidth + x] = plane[(row + (int) ((long) x * width / toWidth)) * stride];
            }
        }

        return output;
    }

    /** Where a device pixel takes its colour from: the scaled image's column and row, negative for nowhere. */
    private interface Locator {
        int column(int x, int y);

        int row(int x, int y);
    }

    /**
     * Places the image through Splash's image matrix as Splash::drawImage does: hard pixel edges from the floor of each
     * corner to one past the floor of the other, box averages where an image shrinks, repeated samples where it grows four
     * times or more, bilinear between, and a rotated image scaled to its bounding box and then sampled at each pixel
     * centre. For a tiling pattern's image upright placements are not interpolated and others are scaled to Splash's size
     * for tiles.
     */
    private void place(ImageSource source, Rgb color, boolean interpolate, Affine mat, boolean tiling) {
        var clip = clipBox();
        var vx0 = (int) Math.floor(Math.clamp(clip.x0(), 0.0, width));
        var vy0 = (int) Math.floor(Math.clamp(clip.y0(), 0.0, height));
        var vx1 = (int) Math.ceil(Math.clamp(clip.x1(), 0.0, width));
        var vy1 = (int) Math.ceil(Math.clamp(clip.y1(), 0.0, height));
        if (vx0 >= vx1 || vy0 >= vy1) {
            return;
        }

        if (mat.a() > 0 && mat.b() == 0 && mat.c() == 0 && mat.d() != 0) {
            // Scaling only, perhaps flipped upside down: a box of whole pixels.
            var x0 = Math.floor(mat.e());
            var x1 = Math.floor(mat.a() + mat.e()) + 1;
            var flip = mat.d() < 0;
            var y0 = Math.floor(flip ? mat.d() + mat.f() : mat.f());
            var y1 = Math.floor(flip ? mat.f() : mat.d() + mat.f()) + 1;
            if (x1 - x0 <= Integer.MAX_VALUE / 2 && y1 - y0 <= Integer.MAX_VALUE / 2) {
                var pixelsWide = (long) (x1 - x0);
                var pixelsHigh = (long) (y1 - y0);
                var left = (int) Math.max(x0, vx0);
                var top = (int) Math.max(y0, vy0);
                var right = (int) Math.min(x1, vx1);
                var bottom = (int) Math.min(y1, vy1);
                if (left >= right || top >= bottom) {
                    return;
                }

                // The maps hold the visible pixels only: an image may be zoomed far beyond the page.
                var bilinear = !tiling && bilinear(source, pixelsWide, pixelsHigh, interpolate);
                var firstColumn = (long) (left - x0);
                var firstRow = flip ? (long) (y1 - bottom) : (long) (top - y0);
                var columns = AxisMap.create(source.width(), pixelsWide, firstColumn, right - left, bilinear);
                var rowMap = AxisMap.create(source.height(), pixelsHigh, firstRow, bottom - top, bilinear);
                // A bilinear map steps from the image's edge to the first visible pixel (up to 2^20 steps an axis).
                spend((right - left) + (bottom - top) + (bilinear ? Math.min(firstColumn, 1 << 20) + Math.min(firstRow, 1 << 20) : 0));
                composite(source, color, left, top, right, bottom, columns, rowMap, new Locator() {
                    @Override
                    public int column(int x, int y) {
                        return x - left;
                    }

                    @Override
                    public int row(int x, int y) {
                        return (int) ((flip ? (long) (y1 - 1 - y) : (long) (y - y0)) - firstRow);
                    }
                });
                return;
            }
        }

        // Any other placement: the bounding box, the image scaled to it, each pixel centre mapped back.
        var corners = corners(mat, new double[] {0, 0, 1, 1});
        var box = bounds(corners);
        var xMin = Math.floor(box.x0());
        var xMax = Math.floor(box.x1()) + 1;
        var yMin = Math.floor(box.y0());
        var yMax = Math.floor(box.y1()) + 1;
        var boxLeft = (int) Math.max(xMin, vx0);
        var boxTop = (int) Math.max(yMin, vy0);
        var boxRight = (int) Math.min(xMax, vx1);
        var boxBottom = (int) Math.min(yMax, vy1);
        if (boxLeft >= boxRight || boxTop >= boxBottom) {
            return;
        }

        var lies = Math.abs(mat.a()) >= Math.abs(mat.b());
        var wide = lies ? xMax - xMin : yMax - yMin;
        var high = lies ? yMax - yMin : xMax - xMin;
        if (wide <= 1 || high <= 1 || tiling) {
            wide = Math.max(1, tileScale(mat.a(), mat.b(), mat.c(), mat.d(), mat.e(), mat.f(), false));
            high = Math.max(1, tileScale(mat.c(), mat.d(), mat.a(), mat.b(), mat.e(), mat.f(), true));
        }

        var direct = wide * high > MAX_SCALED_SAMPLES || wide > MAX_SCALED_SIDE || high > MAX_SCALED_SIDE;
        if (direct) {
            wide = source.width();
            high = source.height();
        }

        var r00 = mat.a() / wide;
        var r01 = mat.b() / wide;
        var r10 = mat.c() / high;
        var r11 = mat.d() / high;
        var determinant = r00 * r11 - r01 * r10;
        var i00 = r11 / determinant;
        var i01 = -r01 / determinant;
        var i10 = -r10 / determinant;
        var i11 = r00 / determinant;
        var scaledWidth = (long) wide;
        var scaledHeight = (long) high;
        var smooth = !direct && bilinear(source, scaledWidth, scaledHeight, interpolate);
        var columnMap = AxisMap.create(source.width(), scaledWidth, 0, (int) scaledWidth, smooth);
        var rowMap = AxisMap.create(source.height(), scaledHeight, 0, (int) scaledHeight, smooth);
        spend(scaledWidth + scaledHeight + (boxBottom - boxTop));

        // Each row from the floor of the quadrilateral's left edge to one past the floor of its right edge, along the
        // row's middle (clamped to the corners, as Splash's sections paint a pixel where an edge only touches the row).
        var outline = new Point[] {corners[0], corners[1], corners[3], corners[2]};
        var from = new int[boxBottom - boxTop];
        var to = new int[boxBottom - boxTop];
        for (var y = boxTop; y < boxBottom; y++) {
            var middle = Math.clamp(y + 0.5, box.y0(), box.y1());
            var least = Double.POSITIVE_INFINITY;
            var greatest = Double.NEGATIVE_INFINITY;
            for (var edge = 0; edge < 4; edge++) {
                var a = outline[edge];
                var b = outline[(edge + 1) % 4];
                if (middle < Math.min(a.y(), b.y()) || middle > Math.max(a.y(), b.y())) {
                    continue;
                }

                var level = a.y() == b.y();
                var x = level ? Math.min(a.x(), b.x()) : a.x() + (middle - a.y()) * (b.x() - a.x()) / (b.y() - a.y());
                least = Math.min(least, x);
                greatest = Math.max(greatest, level ? Math.max(a.x(), b.x()) : x);
            }

            from[y - boxTop] = (int) Math.clamp(Double.isFinite(least) ? Math.floor(least) : 0, (double) boxLeft, boxRight);
            to[y - boxTop] = (int) Math.clamp(Double.isFinite(greatest) ? Math.floor(greatest) + 1 : 0, (double) boxLeft, boxRight);
        }

        composite(source, color, boxLeft, boxTop, boxRight, boxBottom, columnMap, rowMap, new Locator() {
            // Mapped back to the scaled image and kept inside it, as Splash does against rounding.
            @Override
            public int column(int x, int y) {
                if (x < from[y - boxTop] || x >= to[y - boxTop]) {
                    return -1;
                }

                return (int) Math.clamp(Math.floor((x + 0.5 - mat.e()) * i00 + (y + 0.5 - mat.f()) * i10), 0.0, scaledWidth - 1);
            }

            @Override
            public int row(int x, int y) {
                return (int) Math.clamp(Math.floor((x + 0.5 - mat.e()) * i01 + (y + 0.5 - mat.f()) * i11), 0.0, scaledHeight - 1);
            }
        });
    }

    /** How many pixels Splash counts from one value to another: from the floor to one past the floor. */
    private static double across(double from, double to) {
        return Math.floor(to) + 1 - Math.floor(from);
    }

    /**
     * Splash's scaled width (or, with {@code height}, height) of an image too thin to measure by its box, and of a tiling
     * pattern's: the larger extent of its side along x and y, for the height at least the shear's.
     */
    private static double tileScale(double a, double b, double c, double d, double e, double f, boolean height) {
        var t0 = a >= 0 ? across(e, a + e) : across(a + e, e);
        var t1 = b >= 0 ? across(f, b + f) : across(b + f, f);
        if (height) {
            // Here (a, b) is the image's second column and (c, d) its first: Splash's th terms use mat[0..3] in order.
            if (Math.abs(d) >= 1) {
                var shear = c * b / d;
                t0 = Math.max(t0, a >= 0 ? across(shear, a) : across(a, shear));
            }

            if (Math.abs(c) >= 1) {
                var shear = d * a / c;
                t1 = Math.max(t1, b >= 0 ? across(shear, b) : across(b, shear));
            }
        }

        return Math.max(t0, t1);
    }

    /** Whether Splash interpolates: both axes grow, by less than four times (integer quotients), or /Interpolate. */
    private static boolean bilinear(ImageSource source, long scaledWidth, long scaledHeight, boolean interpolate) {
        return source.smooth() && scaledWidth >= source.width() && scaledHeight >= source.height()
            && (interpolate || (scaledWidth / source.width() < 4 && scaledHeight / source.height() < 4));
    }

    /**
     * Paints the box's pixels with the image's values where {@code locate} finds a scaled pixel: the average of the source
     * samples it covers (Splash: the sum times ⌊2²³/n⌋, shifted back), or the bilinear value (truncated across, then down),
     * over the page through the clip and the fill opacity.
     */
    private void composite(ImageSource source, Rgb color, int left, int top, int right, int bottom, AxisMap columns, AxisMap rowMap, Locator locate) {
        // Splash's pipe: the fill opacity as a rounded byte, the sample's alpha and the clip as its shape.
        var opacity = (int) Math.floor(Math.clamp(state.fillAlpha, 0.0, 1.0) * 255 + 0.5);
        if (opacity <= 0) {
            return;
        }

        // A clip box clips an image by whole rows, and across by quarter-pixel samples with Splash's gamma of 1.5.
        var clipBox = state.clipBox;
        int[] columnShape = null;
        if (clipBox != null) {
            var first = Math.floor(clipBox.x0() * 4);
            var last = Math.floor(clipBox.x1() * 4);
            columnShape = new int[right - left];
            for (var x = left; x < right; x++) {
                var kept = Math.clamp(Math.min(last, 4.0 * x + 3) - Math.max(first, 4.0 * x) + 1, 0.0, 4);
                columnShape[x - left] = AA_GAMMA[(int) kept * 4];
            }
        }

        var mask = state.clipMask;
        var packed = color == null ? 0 : color.packed();
        var rgb = source.rgb();
        var alpha = source.alpha();
        var width = source.width();
        var value = new int[4];
        var work = 0L;
        for (var y = top; y < bottom && !stopped; y++) {
            for (var x = left; x < right; x++) {
                var column = locate.column(x, y);
                var row = column < 0 ? -1 : locate.row(x, y);
                if (row < 0) {
                    continue;
                }

                var clipShape = columnShape == null ? 255 : columnShape[x - left];
                if (mask != null) {
                    clipShape = div255(clipShape * mask.at(x, y));
                }

                if (clipShape <= 0) {
                    continue;
                }

                if (columns.bilinear) {
                    work += 4;
                    interpolate(source, columns, column, rowMap, row, value);
                } else {
                    var c0 = columns.start[column];
                    var c1 = columns.end[column];
                    var r0 = rowMap.start[row];
                    var r1 = rowMap.end[row];
                    var count = (c1 - c0) * (r1 - r0);
                    work += count;
                    long sumR = 0;
                    long sumG = 0;
                    long sumB = 0;
                    long sumA = 0;
                    for (var sy = r0; sy < r1; sy++) {
                        for (var sx = c0; sx < c1; sx++) {
                            var at = sy * width + sx;
                            if (rgb != null) {
                                sumR += rgb[at * 3] & 0xFF;
                                sumG += rgb[at * 3 + 1] & 0xFF;
                                sumB += rgb[at * 3 + 2] & 0xFF;
                            }

                            sumA += alpha == null ? 255 : alpha[at] & 0xFF;
                        }
                    }

                    var d = (1L << 23) / Math.max(count, 1);
                    // Without an alpha channel there is nothing to average (the sum's truncation would make it 254). A
                    // stencil mask averages its 0s and 1s as Splash's scaleMask does, which keeps full coverage at 255.
                    value[0] = (int) ((sumR * d) >> 23);
                    value[1] = (int) ((sumG * d) >> 23);
                    value[2] = (int) ((sumB * d) >> 23);
                    value[3] = alpha == null ? 255 : (int) (rgb == null ? (sumA / 255 * ((255L << 23) / Math.max(count, 1))) >> 23 : (sumA * d) >> 23);
                }

                // The shape a knockout group knocks out by (there even a transparent pixel clears what is under it).
                var pixelShape = div255(value[3] * clipShape);
                var a = div255(opacity * pixelShape);
                var knocks = knockout != null && pixelShape > 0;
                if (a <= 0 && !knocks) {
                    continue;
                }

                var paint = rgb == null ? packed : value[0] << 16 | value[1] << 8 | value[2];
                if (rgb == null && stencilPattern != null) {
                    work += 4;
                    paint = stencilPattern.get(x, y);
                    var tile = paint >>> 24;
                    if (tile < 255) {
                        a = div255(a * tile);
                        pixelShape = div255(pixelShape * tile);
                    }

                    if (a <= 0 && (knockout == null || pixelShape <= 0)) {
                        continue;
                    }
                }

                put(x, y, a, paint, pixelShape);
            }

            spend(right - left + work);
            work = 0;
        }
    }

    /** Splash's bilinear value: each of the two source rows expanded across (truncated), then blended down (truncated). */
    private static void interpolate(ImageSource source, AxisMap columns, int column, AxisMap rows, int row, int[] value) {
        var fx = columns.fraction[column];
        var fy = rows.fraction[row];
        var upper = rows.start[row] * source.width();
        var lower = rows.end[row] * source.width();
        for (var channel = 0; channel < 4; channel++) {
            var above = (int) (sample(source, upper + columns.start[column], channel) * (1.0 - fx) + sample(source, upper + columns.end[column], channel) * fx);
            var below = (int) (sample(source, lower + columns.start[column], channel) * (1.0 - fx) + sample(source, lower + columns.end[column], channel) * fx);
            value[channel] = (int) (above * (1.0 - fy) + below * fy);
        }
    }

    private static int sample(ImageSource source, int at, int channel) {
        return channel < 3 ? source.rgb() == null ? 0 : source.rgb()[at * 3 + channel] & 0xFF : source.alpha() == null ? 255 : source.alpha()[at] & 0xFF;
    }

    // ---- Shadings and patterns ----

    /** Whether a cached source still covers the visible pixels (a mesh's buffer is cut to the clip it was made under). */
    private boolean covers(PixelSource source) {
        if (!(source instanceof Shading.Mesh mesh)) {
            return true;
        }

        var area = visible();
        return mesh.covers(area.x(), area.y(), area.x() + area.width(), area.y() + area.height());
    }

    /** The whole pixels the clip's box touches on the page. */
    private Area visible() {
        var clip = clipBox();
        var x = (int) Math.clamp(Math.floor(clip.x0()), 0.0, width);
        var y = (int) Math.clamp(Math.floor(clip.y0()), 0.0, height);
        return new Area(x, y, (int) Math.clamp(Math.ceil(clip.x1()), 0.0, width) - x, (int) Math.clamp(Math.ceil(clip.y1()), 0.0, height) - y);
    }

    /** The source kept for a pattern or shading drawn through the same matrix in the same colour, or null. */
    private PixelSource kept(PdfDictionary key, Affine matrix, Rgb color) {
        var cached = patternCache.get(key);
        return cached != null && cached.matrix.equals(matrix) && Objects.equals(cached.color, color) && covers(cached.source) ? cached.source : null;
    }

    private void keep(PdfDictionary key, Affine matrix, Rgb color, PixelSource source) {
        if (root.patternCacheBytes + source.bytes <= MAX_PATTERN_CACHE_BYTES) {
            root.patternCacheBytes += source.bytes;
            patternCache.put(key, new CachedPattern(matrix, color, source));
        }
    }

    /** A stream's dictionary, or the dictionary itself. */
    private PdfDictionary dictionaryOf(PdfValue value) {
        var stream = file.stream(value);
        return stream != null ? stream.dictionary() : file.dictionary(value);
    }

    /** sh: the shading over the whole clip (and its box, if it has one). */
    private void drawShading(PdfValue value) {
        if (!invertible(state.ctm) || state.fillAlpha <= 0) {
            return;
        }

        // A shading drawn again through the same matrix reuses its colours.
        var key = dictionaryOf(value);
        var source = key == null ? null : kept(key, state.ctm, null);
        if (source == null) {
            source = shadingSource(value, state.ctm);
            if (source == null) {
                return;
            }

            keep(key, state.ctm, null, source);
        }

        var clip = clipBox();
        var x0 = Math.max(clip.x0(), 0);
        var y0 = Math.max(clip.y0(), 0);
        var x1 = Math.min(clip.x1(), width);
        var y1 = Math.min(clip.y1(), height);
        if (x0 >= x1 || y0 >= y1) {
            return;
        }

        raster.clear();
        addRectangle(x0, y0, x1, y1);
        paint(false, Rgb.BLACK, state.fillAlpha, source);
    }

    /**
     * The fill's or stroke's pattern as a colour source over the device box {@code area} (the clip's box with the shape's)
     * and the pixels of {@code reach}, or null (with a warning) when it cannot be drawn.
     */
    private PixelSource patternSource(boolean fill, Box area, Box reach) {
        var value = fill ? state.fillPattern : state.strokePattern;
        var color = fill ? state.fillPatternColor : state.strokePatternColor;
        var dictionary = dictionaryOf(value);
        if (dictionary == null) {
            warn("PDF raster: a pattern that cannot be read is left out.");
            return null;
        }

        var own = matrix(dictionary.get("Matrix"));
        var matrix = state.patternBase.after(own);
        if (!invertible(matrix)) {
            return null;
        }

        // An uncoloured pattern in a None separation paints nothing.
        var base = (fill ? state.fillSpace : state.strokeSpace).base();
        if (base != null && base.nonMarking()) {
            return null;
        }

        // A tiling pattern is drawn for the area each time (poppler lays its tiles out from the clip's box).
        var type = integer(dictionary.get("PatternType"), 0);
        if (type == 1) {
            var stream = file.stream(value);
            var device = stream == null ? null : popplerPattern(own, state.patternBase, state.ctm);
            return device == null ? null : tileSource(stream, device[0], device[1], color, area, reach, cellState(fill));
        }

        var source = kept(dictionary, matrix, color);
        if (source == null && type == 2) {
            source = withBackground(dictionary.get("Shading"), shadingSource(dictionary.get("Shading"), matrix));
            if (source != null) {
                keep(dictionary, matrix, color, source);
            }
        }

        return source;
    }

    /**
     * The state a tiling pattern's cell starts in when drawn as a form: poppler's Gfx draws it in the filling state, its
     * colours black, the line width 0 for a fill.
     */
    private Supplier<GraphicsState> cellState(boolean fill) {
        var outer = state;
        return () -> {
            var cell = new GraphicsState();
            cell.lineWidth = fill ? 0 : outer.lineWidth;
            cell.cap = outer.cap;
            cell.join = outer.join;
            cell.miterLimit = outer.miterLimit;
            cell.dashes = outer.dashes;
            cell.dashPhase = outer.dashPhase;
            return cell;
        };
    }

    /** A shading pattern's shading with its /Background where the shading paints nothing, as poppler fills it. */
    private PixelSource withBackground(PdfValue value, PixelSource source) {
        var shading = source == null ? null : dictionaryOf(value);
        var space = shading == null ? null : imageSpace(shading.get("ColorSpace"), null);
        var values = space == null || space.nonMarking() ? null : numbers(shading.get("Background"), space.inputs());
        return values == null ? source : new Shading.Backed(source, space.toRgb(values, warn));
    }

    /** A shading through {@code matrix} (shading space to device), or null with a warning. */
    private PixelSource shadingSource(PdfValue value, Affine matrix) {
        var stream = file.stream(value);
        var shading = dictionaryOf(value);
        var type = shading == null ? 0 : Math.clamp(integer(shading.get("ShadingType"), 0), 0, 8);
        var inverse = inverse(matrix);
        if (type < 1 || type > 7 || (type >= 4 && stream == null) || inverse == null) {
            warn("PDF raster: a shading that cannot be read is left out.");
            return null;
        }

        var space = imageSpace(shading.get("ColorSpace"), null);
        var functionValue = shading.get("Function");
        var function = functionValue == null ? null : PdfFunction.readAny(file, functionValue, this::spend, root.functions);
        if (space == null || space.is("Pattern") || (space.is("Indexed") && function != null) || (functionValue != null && function == null)
            || (function != null && function.inputs() != (type == 1 ? 2 : 1))) {
            warn("PDF raster: a shading that cannot be read is left out.");
            return null;
        }

        // A shading in a None separation paints nothing.
        if (space.nonMarking()) {
            return null;
        }

        var colors = new Shading.Colors(this, space, function);
        var source = switch (type) {
            case 1 -> functionShading(shading, colors);
            case 2, 3 -> univariate(shading, type, colors);
            default -> meshShading(stream, type, space, function, matrix, colors);
        };
        if (source == null) {
            warn("PDF raster: a shading that cannot be read is left out.");
            return null;
        }

        var box = numbers(shading.get("BBox"), 4);
        source.inverse = inverse;
        source.box = box == null ? null : new Box(Math.min(box[0], box[2]), Math.min(box[1], box[3]), Math.max(box[0], box[2]), Math.max(box[1], box[3]));
        return source;
    }

    /** Type 1: a function of the point over its domain. */
    private Shading functionShading(PdfDictionary shading, Shading.Colors colors) {
        var domain = numbers(shading.get("Domain"), 4);
        var toDomain = inverse(matrix(shading.get("Matrix")));
        return colors.inputs() != 2 || toDomain == null ? null : new Shading.Function(colors, toDomain, domain != null ? domain : new double[] {0, 1, 0, 1});
    }

    /** Types 2 and 3: colours along an axis or between two circles. */
    private Shading univariate(PdfDictionary shading, int type, Shading.Colors colors) {
        var coords = numbers(shading.get("Coords"), type == 2 ? 4 : 6);
        if (coords == null || colors.inputs() != 1 || (type == 3 && (coords[2] < 0 || coords[5] < 0))) {
            return null;
        }

        var domain = numbers(shading.get("Domain"), 2);
        var flags = file.array(shading.get("Extend"));
        var extend = flags != null && flags.items().size() == 2;
        var before = extend && flag(flags.items().get(0));
        var after = extend && flag(flags.items().get(1));
        var samples = domain == null ? colors.along(0, 1) : colors.along(domain[0], domain[1]);
        spend(Shading.SAMPLES);
        return type == 2 ? new Shading.Axial(coords, before, after, samples) : new Shading.Radial(coords, before, after, samples);
    }

    /** Types 4 to 7: triangles (patches cut into them), each colour interpolated across it. */
    private Shading meshShading(PdfStreamValue stream, int type, ColorSpace space, PdfFunction function, Affine matrix, Shading.Colors colors) {
        var dictionary = stream.dictionary();
        var coordinateBits = (int) integer(dictionary.get("BitsPerCoordinate"), 0);
        var componentBits = (int) integer(dictionary.get("BitsPerComponent"), 0);
        var flagBits = (int) integer(dictionary.get("BitsPerFlag"), 8);
        var values = function == null ? space.components() : 1;
        var decode = numbers(dictionary.get("Decode"), 4 + 2 * values);
        var perRow = (int) integer(dictionary.get("VerticesPerRow"), 0);
        if (!List.of(1, 2, 4, 8, 12, 16, 24, 32).contains(coordinateBits) || !List.of(1, 2, 4, 8, 12, 16).contains(componentBits)
            || (type != 5 && flagBits != 2 && flagBits != 4 && flagBits != 8) || decode == null || values < 1
            || (type == 5 && (perRow < 2 || perRow > MAX_LATTICE_ROW))) {
            return null;
        }

        // The visible pixels (the clip's box on the page): the mesh is drawn into them once.
        var area = visible();
        if (area.width() <= 0 || area.height() <= 0) {
            return new Shading.Mesh(this, new Area(0, 0, 0, 0), colors, null);
        }

        spend((long) area.width() * area.height());
        var data = decoded(stream);
        var mesh = new Shading.Mesh(this, area, colors, function != null ? new double[] {decode[4], decode[5]} : null);

        // Each vertex starts on a byte: a lattice row longer than the data has no complete row to draw.
        if (type != 5 || perRow <= data.length) {
            Shading.fill(type, new Shading.MeshReader(data, coordinateBits, componentBits, flagBits, decode, values, matrix), mesh, perRow);
        }

        return mesh;
    }

    /**
     * A tiling pattern over a device box, as poppler draws it (Gfx::doTilingPatternFill, SplashOutputDev::tilingPatternFill).
     * The tiles that cover the clip's box in pattern space are drawn into a layer over the shape's pixels, which the shape's
     * coverage then paints (poppler clips to the shape and draws the tiles). Where the step equals the pattern's box and more
     * than four tiles are needed, one tile is drawn into a bitmap of poppler's size, repeated into an image and placed
     * through Splash's image matrix (copied pixel for pixel where that is upright and unscaled); otherwise each cell is
     * drawn as a form clipped to its box.
     */
    private PixelSource tileSource(PdfStreamValue stream, Affine pattern, Affine inverse, Rgb color, Box area, Box reach, Supplier<GraphicsState> cell) {
        var dictionary = stream.dictionary();
        var box = numbers(dictionary.get("BBox"), 4);
        var stepX = finite(dictionary.get("XStep"));
        var stepY = finite(dictionary.get("YStep"));
        var uncoloured = integer(dictionary.get("PaintType"), 1) == 2;
        if (box == null || stepX == null || stepY == null || Math.abs(stepX) < 1e-6 || Math.abs(stepY) < 1e-6 || (uncoloured && color == null)) {
            warn("PDF raster: a pattern that cannot be read is left out.");
            return null;
        }

        if (patternDepth >= MAX_PATTERN_DEPTH) {
            warn("PDF raster: patterns nested more than three deep are left out.");
            return null;
        }

        // The layer: the box's pixels on the page, at least one (a line of no width has an area of none).
        var left = (int) Math.clamp(Math.floor(reach.x0()), 0.0, width);
        var top = (int) Math.clamp(Math.floor(reach.y0()), 0.0, height);
        var right = (int) Math.clamp(Math.max(Math.ceil(reach.x1()), left + 1), 0.0, width);
        var bottom = (int) Math.clamp(Math.max(Math.ceil(reach.y1()), top + 1), 0.0, height);
        if (right <= left || bottom <= top) {
            return null;
        }

        // The cells that reach into the area, in pattern space (Gfx: the clip box's corners, then the box's extent).
        var covered = new double[] {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        include(covered, inverse, new Point(area.x0(), area.y0()));
        include(covered, inverse, new Point(area.x0(), area.y1()));
        include(covered, inverse, new Point(area.x1(), area.y0()));
        include(covered, inverse, new Point(area.x1(), area.y1()));
        var xStep = Math.abs(stepX);
        var yStep = Math.abs(stepY);
        var xi0 = index(Math.ceil((covered[0] - Math.max(box[0], box[2])) / xStep));
        var xi1 = index(Math.floor((covered[2] - Math.min(box[0], box[2])) / xStep)) + 1;
        var yi0 = index(Math.ceil((covered[1] - Math.max(box[1], box[3])) / yStep));
        var yi1 = index(Math.floor((covered[3] - Math.min(box[1], box[3])) / yStep)) + 1;
        if (xi1 <= xi0 || yi1 <= yi0) {
            return null;
        }

        // The layer counts against the page's memory for masks while it is made (patterns within patterns hold several).
        var place = new Area(left, top, right - left, bottom - top);
        var bytes = (long) place.width() * place.height() * 4;
        if (root.maskBytes + bytes > MAX_MASK_BYTES) {
            warn("PDF raster: patterns beyond the memory limit for masks are left out.");
            return null;
        }

        root.maskBytes += bytes;
        try {
            return lay(stream, pattern, uncoloured ? color : null, new Area(xi0, yi0, xi1 - xi0, yi1 - yi0), box, xStep, yStep, place, cell);
        } finally {
            root.maskBytes -= bytes;
        }
    }

    /** A cell index as a whole number, 0 for NaN. */
    private static int index(double value) {
        return Double.isNaN(value) ? 0 : (int) Math.clamp(value, -1e9, 1e9);
    }

    /** Draws the cells into a layer of the given pixels; {@code fixed} is an uncoloured pattern's colour. */
    private Layer lay(PdfStreamValue stream, Affine pattern, Rgb fixed, Area cells, double[] box, double xStep, double yStep, Area place, Supplier<GraphicsState> cell) {
        var dictionary = stream.dictionary();
        spend((long) place.width() * place.height());
        var layer = new PdfPagePainter(this, place.width(), place.height());
        var shift = new Affine(1, 0, 0, 1, -place.x(), -place.y());
        var content = file.decodeStream(stream);
        var resources = file.dictionary(dictionary.get("Resources"));
        if (!tileImage(dictionary, layer, shift, content, resources, pattern, box, xStep, yStep, cells, fixed)) {
            // Each cell as a form, clipped to its box, drawn as on the page (poppler draws them there).
            layer.strokeAdjust = strokeAdjust;
            var clip = new Box(Math.min(box[0], box[2]), Math.min(box[1], box[3]), Math.max(box[0], box[2]), Math.max(box[1], box[3]));
            for (var row = 0; row < cells.height() && !stopped; row++) {
                for (var column = 0; column < cells.width() && !stopped; column++) {
                    spend(10_000 + content.length);
                    var at = new Affine(1, 0, 0, 1, ((double) cells.x() + column) * xStep, ((double) cells.y() + row) * yStep);
                    layer.runTile(content, resources, shift.after(pattern.after(at)), clip, depth + 1, cell.get());
                }
            }

            if (fixed != null) {
                var ink = fixed.packed();
                for (var pixel = 0; pixel < layer.alpha.length; pixel++) {
                    set(layer.pixels, pixel * 3, ink);
                }
            }
        }

        return stopped ? null : new Layer(layer.pixels, layer.alpha, place);
    }

    /**
     * The pattern's matrices multiplied out as poppler's Gfx and tilingPatternFill do: pattern to device through the current
     * user space (PTM·BTM·CTM⁻¹, then the CTM), and its inverse from PTM·BTM. The rounding matters: a turned page leaves the
     * pattern's upright matrix with entries a hair from zero, and Splash then places the tiles as a turned image. Each
     * a·b + c·d is fused as clang contracts it (fma(a, b, c·d)), as the arm64 build of poppler the checks compare with
     * computes it. Null where poppler finds a matrix singular.
     */
    private static Affine[] popplerPattern(Affine ptm, Affine btm, Affine ctm) {
        var det = sum(ctm.a(), ctm.d(), -ctm.b(), ctm.c());
        if (!(Math.abs(det) >= 0.000001)) {
            return null;
        }

        det = 1 / det;
        var back = new Affine(ctm.d() * det, -ctm.b() * det, -ctm.c() * det, ctm.a() * det,
            sum(ctm.c(), ctm.f(), -ctm.d(), ctm.e()) * det, sum(ctm.b(), ctm.e(), -ctm.a(), ctm.f()) * det);
        var m = concat(ptm, btm);
        var pattern = concat(concat(m, back), ctm);
        var inverseDet = 1 / sum(m.a(), m.d(), -m.b(), m.c());
        if (!Double.isFinite(inverseDet)) {
            return null;
        }

        var inverse = new Affine(m.d() * inverseDet, -m.b() * inverseDet, -m.c() * inverseDet, m.a() * inverseDet,
            sum(m.c(), m.f(), -m.d(), m.e()) * inverseDet, sum(m.b(), m.e(), -m.a(), m.f()) * inverseDet);
        return new Affine[] {pattern, inverse};
    }

    /** a·b + c·d as clang fuses it: fma(a, b, c·d). */
    private static double sum(double a, double b, double c, double d) {
        return Math.fma(a, b, c * d);
    }

    /** poppler's matrix product m·n (m first), fused as {@link #sum}. */
    private static Affine concat(Affine m, Affine n) {
        return new Affine(sum(m.a(), n.a(), m.b(), n.c()), sum(m.a(), n.b(), m.b(), n.d()), sum(m.c(), n.a(), m.d(), n.c()), sum(m.c(), n.b(), m.d(), n.d()),
            sum(m.e(), n.a(), m.f(), n.c()) + n.e(), sum(m.e(), n.b(), m.f(), n.d()) + n.f());
    }

    /**
     * poppler's tilingPatternFill: one tile drawn into a bitmap and repeated as an image; false where poppler draws the
     * cells one by one instead (a step other than the box, four tiles or fewer, a tile beyond its size limit).
     */
    private boolean tileImage(PdfDictionary dictionary, PdfPagePainter layer, Affine shift, byte[] content, PdfDictionary resources, Affine pattern, double[] box,
        double xStep, double yStep, Area cells, Rgb fixed) {
        var wide = box[2] - box[0];
        var high = box[3] - box[1];
        if (xStep != wide || yStep != high) {
            return false;
        }

        // The pattern's matrix to the device with the box's corner as its origin.
        var a = pattern.a();
        var b = pattern.b();
        var c = pattern.c();
        var d = pattern.d();
        var e = sum(box[0], a, box[1], c) + pattern.e();
        var f = sum(box[0], b, box[1], d) + pattern.f();
        if (!Double.isFinite(a) || !Double.isFinite(b) || !Double.isFinite(c) || !Double.isFinite(d) || !Double.isFinite(e) || !Double.isFinite(f)) {
            return false;
        }

        var matE = sum(cells.x() * xStep, a, cells.y() * yStep, c) + e;
        var matF = sum(cells.x() * xStep, b, cells.y() * yStep, d) + f;
        double kx;
        double ky;
        if (Math.abs(b) > Math.abs(a)) {
            kx = -b;
            ky = c - a * d / b;
        } else {
            kx = a;
            ky = d - b * c / a;
        }

        var resultWidthValue = Math.ceil(Math.abs(kx * wide * cells.width()));
        var resultHeightValue = Math.ceil(Math.abs(ky * high * cells.height()));
        if (!(resultWidthValue <= Integer.MAX_VALUE) || !(resultHeightValue <= Integer.MAX_VALUE)) {
            return false;
        }

        var resultWidth = (int) resultWidthValue;
        var resultHeight = (int) resultHeightValue;

        // The tile's scale: the pattern matrix's larger entry along each axis at the output's resolution.
        var own = matrix(dictionary.get("Matrix"));
        var m0 = Math.max(Math.abs(own.a()), Math.abs(own.c())) * root.deviceScale;
        var m3 = Math.max(Math.abs(own.b()), Math.abs(own.d())) * root.deviceScale;
        kx = wide * m0;
        ky = high * m3;
        if (!(Math.abs(kx) <= Integer.MAX_VALUE) || !(Math.abs(ky) <= Integer.MAX_VALUE)) {
            return false;
        }

        var surfaceWidth = (int) Math.ceil(Math.abs(kx));
        var surfaceHeight = (int) Math.ceil(Math.abs(ky));
        if (surfaceWidth == 0 || surfaceHeight == 0) {
            return false;
        }

        m0 = m0 * (resultWidth / (surfaceWidth * (double) cells.width()));
        m3 = m3 * (resultHeight / (surfaceHeight * (double) cells.height()));
        kx = wide * m0;
        ky = high * m3;
        int repeatX;
        int repeatY;
        if (Math.abs(kx) < 1 && Math.abs(ky) < 1) {
            // A tile of less than a pixel: drawn at two pixels and repeated once a cell.
            kx = Math.min(kx, ky);
            ky = 2 / kx;
            m0 = m0 * ky;
            m3 = m3 * ky;
            kx = wide * m0;
            ky = high * m3;
            if (!(Math.abs(kx) <= 16384) || !(Math.abs(ky) <= 16384)) {
                return false;
            }

            surfaceWidth = (int) Math.ceil(Math.abs(kx));
            surfaceHeight = (int) Math.ceil(Math.abs(ky));
            repeatX = cells.width();
            repeatY = cells.height();
            while ((long) repeatX * repeatY > MAX_TILE_SURFACE) {
                repeatX = repeatX > 1 ? repeatX / 2 : repeatX;
                repeatY = repeatY > 1 ? repeatY / 2 : repeatY;
            }
        } else {
            if ((long) surfaceWidth * surfaceHeight > MAX_TILE_SURFACE) {
                return false;
            }

            while (Math.abs(kx) > 16384 || Math.abs(ky) > 16384) {
                m0 = m0 / 2;
                m3 = m3 / 2;
                kx = wide * m0;
                ky = high * m3;
            }

            // The limit again: the size now follows the area filled (a form's matrix included), not the pattern's alone.
            surfaceWidth = (int) Math.ceil(Math.abs(kx));
            surfaceHeight = (int) Math.ceil(Math.abs(ky));
            if (surfaceWidth == 0 || surfaceHeight == 0 || (long) surfaceWidth * surfaceHeight > MAX_TILE_SURFACE) {
                return false;
            }

            repeatX = Math.max(resultWidth / surfaceWidth + (resultWidth % surfaceWidth != 0 ? 1 : 0), cells.width());
            repeatY = Math.max(resultHeight / surfaceHeight + (resultHeight % surfaceHeight != 0 ? 1 : 0), cells.height());
        }

        // The image of repeated tiles, through the pattern's matrix scaled to all of them.
        var matA = wide * repeatX * a;
        var matB = wide * repeatX * b;
        var matC = high * repeatY * c;
        var matD = high * repeatY * d;
        if (surfaceWidth == 0 || surfaceHeight == 0 || (long) repeatX * repeatY <= 4
            || (long) surfaceWidth * repeatX > Integer.MAX_VALUE || (long) surfaceHeight * repeatY > Integer.MAX_VALUE) {
            return false;
        }

        resultWidth = surfaceWidth * repeatX;
        resultHeight = surfaceHeight * repeatY;
        if (Math.abs(matB) > Math.abs(matA)) {
            kx = -matB;
            ky = matC - matA * matD / matB;
        } else {
            kx = matA;
            ky = matD - matB * matC / matA;
        }

        kx = resultWidth / (Math.abs(kx) + 1);
        ky = resultHeight / (Math.abs(ky) + 1);
        matA = matA * kx;
        matB = matB * kx;
        matC = matC * ky;
        matD = matD * ky;
        var fastBlit = matA > 0 && matB == 0 && matC == 0 && matD > 0;
        if (!fastBlit && (long) resultWidth * resultHeight > MAX_TILE_IMAGE) {
            return false;
        }

        // The tile: pattern space scaled to the bitmap (its rows downwards, as Splash's), the box's corner at its origin;
        // not clipped to the box, as poppler draws it. Kept for the page by its pattern and scale.
        var tile = tile(new TileKey(dictionary, m0, m3, surfaceWidth, surfaceHeight), content, resources, box);
        if (tile == null) {
            return true;
        }

        if (fastBlit) {
            // Copied pixel for pixel, tile after tile, from the floor of the image's corner. An image whose corner is beyond
            // any page puts nothing on this one.
            if (Math.abs(matE) < 1e9 && Math.abs(matF) < 1e9) {
                spend((long) repeatX * repeatY + (long) layer.width * layer.height);
                blit(layer, tile, surfaceWidth, surfaceHeight, repeatX, repeatY, (int) Math.floor(matE) + (int) shift.e(), (int) Math.floor(matF) + (int) shift.f(), fixed);
            }

            return true;
        }

        var bytes = (long) resultWidth * resultHeight * 4;
        if (root.maskBytes + bytes > MAX_MASK_BYTES) {
            return false;
        }

        root.maskBytes += bytes;
        try {
            spend(2L * resultWidth * resultHeight);
            layer.place(repeated(tile, surfaceWidth, surfaceHeight, resultWidth, resultHeight, fixed), null, false,
                new Affine(matA, matB, matC, matD, matE + shift.e(), matF + shift.f()), true);
        } finally {
            root.maskBytes -= bytes;
        }

        return true;
    }

    private static void blit(PdfPagePainter layer, Tile tile, int wide, int high, int repeatX, int repeatY, int originX, int originY, Rgb fixed) {
        for (var y = Math.max(0, originY); y < layer.height && (y - originY) / high < repeatY; y++) {
            for (var x = Math.max(0, originX); x < layer.width && (x - originX) / wide < repeatX; x++) {
                var from = (y - originY) % high * wide + (x - originX) % wide;
                var to = y * layer.width + x;
                layer.alpha[to] = tile.alpha[from];
                if (fixed != null) {
                    set(layer.pixels, to * 3, fixed.packed());
                } else {
                    System.arraycopy(tile.pixels, from * 3, layer.pixels, to * 3, 3);
                }
            }
        }
    }

    /** A tile drawn (or kept from an earlier fill of the page): its pixels and alpha. */
    private Tile tile(TileKey key, byte[] content, PdfDictionary resources, double[] box) {
        var kept = root.tiles.get(key);
        if (kept != null) {
            return kept;
        }

        spend((long) key.width * key.height + 10_000 + content.length);
        var painter = new PdfPagePainter(this, key.width, key.height);
        painter.runTile(content, resources, new Affine(key.scaleX, 0, 0, key.scaleY, -box[0] * key.scaleX, -box[1] * key.scaleY), null, depth + 1, new GraphicsState());
        if (stopped) {
            return null;
        }

        var tile = new Tile(painter.pixels, painter.alpha);
        var bytes = (long) key.width * key.height * 4;
        if (root.patternCacheBytes + bytes <= MAX_PATTERN_CACHE_BYTES) {
            root.patternCacheBytes += bytes;
            root.tiles.put(key, tile);
        }

        return tile;
    }

    /**
     * The tile repeated into an image as poppler's tilingBitmapSrc reads it: each row the tile's row repeated across. A
     * coloured tile's last alpha column takes the one before it; an uncoloured tile is drawn grey (in its own state, black
     * unless it sets a colour) and each channel is 255 − (255 − colour)(255 − grey)/255, its last row (past 50) the alpha of
     * the one above.
     */
    private static ImageSource repeated(Tile tile, int wide, int high, int resultWidth, int resultHeight, Rgb fixed) {
        var rgb = new byte[resultWidth * resultHeight * 3];
        var alpha = new byte[resultWidth * resultHeight];
        var ink = fixed == null ? 0 : fixed.packed();
        for (var y = 0; y < resultHeight; y++) {
            var ty = y % high;
            var alphaRow = fixed != null && ty == high - 1 && ty > 50 ? ty - 1 : ty;
            for (var x = 0; x < resultWidth; x++) {
                var tx = x % wide;
                var alphaColumn = fixed == null && tx == wide - 1 && wide > 1 ? tx - 1 : tx;
                var to = y * resultWidth + x;
                alpha[to] = tile.alpha[alphaRow * wide + alphaColumn];
                var from = (ty * wide + tx) * 3;
                if (fixed == null) {
                    System.arraycopy(tile.pixels, from, rgb, to * 3, 3);
                    continue;
                }

                var dark = 255 - (int) ((0.3 * (tile.pixels[from] & 0xFF) + 0.59 * (tile.pixels[from + 1] & 0xFF) + 0.11 * (tile.pixels[from + 2] & 0xFF)) + 0.5);
                rgb[to * 3] = (byte) (255 - div255((255 - (ink >> 16)) * dark));
                rgb[to * 3 + 1] = (byte) (255 - div255((255 - (ink >> 8 & 0xFF)) * dark));
                rgb[to * 3 + 2] = (byte) (255 - div255((255 - (ink & 0xFF)) * dark));
            }
        }

        return new ImageSource(resultWidth, resultHeight, rgb, alpha, true);
    }

    /** A tile's cell: a fresh state in pattern space, clipped to the pattern's box if one is given. */
    private void runTile(byte[] content, PdfDictionary resources, Affine device, Box box, int depth, GraphicsState start) {
        if (depth >= MAX_FORM_DEPTH) {
            warn("PDF raster: forms nested more than 16 deep are left out.");
            return;
        }

        state = start;
        state.ctm = device;
        state.patternBase = device;
        path = new RasterPath();
        if (box != null) {
            path.rectangle(box.x0(), box.y0(), box.x1() - box.x0(), box.y1() - box.y0());
            pendingClip = false;
            endPath();
        }

        execute(content, resources, depth);
    }

    // ---- Transparency ----

    /** A blend mode as poppler reads it: a known name, or the first known name of an array (else Normal). */
    private Integer blendMode(PdfValue value) {
        var resolved = file.resolve(value);
        if (resolved instanceof PdfName name) {
            var mode = Blending.mode(name.name());
            return mode < 0 ? null : mode;
        }

        if (!(resolved instanceof PdfArray array)) {
            return null;
        }

        // An array is read once a page (it may hold many names).
        if (!blendArrays.containsKey(array)) {
            spend(array.items().size());
            Integer known = 0;
            for (var item : array.items()) {
                var mode = file.name(item) == null ? -2 : Blending.mode(file.name(item));
                if (mode != -1) {
                    known = mode == -2 ? null : mode;
                    break;
                }
            }

            blendArrays.put(array, known);
        }

        return blendArrays.get(array);
    }

    /**
     * Splash's general pipe for one pixel, the source alpha final (soft mask applied): the blend mode against what is there,
     * and within a non-isolated group the alpha of what lies under the group (alphaI and alphaIm1).
     */
    private void putGeneral(int pixel, int aSrc, int red, int green, int blue, int shape, int x, int y) {
        if (vector != null) {
            mark(x, y);
        }

        var at = pixel * 3;
        var dr = pixels[at] & 0xFF;
        var dg = pixels[at + 1] & 0xFF;
        var db = pixels[at + 2] & 0xFF;
        var kr = dr;
        var kg = dg;
        var kb = db;
        var aDest = alpha[pixel] & 0xFF;
        var under = alpha0 == null ? 0 : alpha0[pixel] & 0xFF;
        int aResult;
        int alphaIm1;
        if (knockout != null) {
            // Knockout: what the group drew here gives way by the element's shape; blending is against the backdrop.
            aResult = Math.min(255, aSrc + div255(aDest * (255 - shape)));
            var from = ((y - knockout.top) * knockout.stride + (x - knockout.left)) * 3;
            kr = knockout.pixels[from] & 0xFF;
            kg = knockout.pixels[from + 1] & 0xFF;
            kb = knockout.pixels[from + 2] & 0xFF;
            alphaIm1 = under;
        } else {
            aResult = aSrc + aDest - div255(aSrc * aDest);
            alphaIm1 = under + aDest - div255(under * aDest);
        }

        var alphaI = aResult + under - div255(aResult * under);
        if (alphaI == 0) {
            set(pixels, at, 0);
        } else {
            // What the source adds; with a blend mode divided only after the weighting, as Splash rounds it.
            var blended = state.blend == 0 ? -1 : Blending.blend(state.blend, red, green, blue, kr, kg, kb);
            red *= aSrc;
            green *= aSrc;
            blue *= aSrc;
            if (blended >= 0) {
                red = ((255 - alphaIm1) * red + aSrc * alphaIm1 * (blended >> 16)) / 255;
                green = ((255 - alphaIm1) * green + aSrc * alphaIm1 * (blended >> 8 & 0xFF)) / 255;
                blue = ((255 - alphaIm1) * blue + aSrc * alphaIm1 * (blended & 0xFF)) / 255;
            }

            pixels[at] = (byte) (((alphaI - aSrc) * dr + red) / alphaI);
            pixels[at + 1] = (byte) (((alphaI - aSrc) * dg + green) / alphaI);
            pixels[at + 2] = (byte) (((alphaI - aSrc) * db + blue) / alphaI);
        }

        alpha[pixel] = (byte) aResult;
    }

    /** Whether a form's transparency group needs a buffer of its own, as poppler decides ({@code checkTransparencyGroup}). */
    private boolean needsGroup(PdfDictionary group, PdfDictionary resources) {
        if (flag(group.get("I")) || flag(group.get("K")) || state.fillAlpha != 1 || state.strokeAlpha != 1 || state.blend != 0 || state.softMask != null) {
            return true;
        }

        var states = resources == null ? null : file.dictionary(resources.get("ExtGState"));
        if (states == null) {
            return false;
        }

        for (var value : states.entries().values()) {
            spend(1);
            var entries = file.dictionary(value);
            if (entries == null) {
                continue;
            }

            var blend = blendMode(entries.get("BM"));
            var mask = entries.get("SMask");
            if (blend != null && blend > 0 || translucent(entries.get("ca")) || translucent(entries.get("CA")) || flag(entries.get("AIS"))
                || mask != null && !"None".equals(file.name(mask))) {
                return true;
            }
        }

        return false;
    }

    private boolean translucent(PdfValue value) {
        var number = file.number(value);
        return number != null && Math.clamp(number, 0.0, 1.0) != 1;
    }

    /**
     * The pixels a group's box covers within the buffer being drawn into (the page, or an enclosing group's box), as
     * poppler's {@code beginTransparencyGroup} rounds and clamps them.
     */
    private Area groupBox(Affine ctm, double[] box) {
        var bounds = bounds(corners(ctm, box));
        var x = (int) Math.clamp(Math.floor(bounded(bounds.x0())), (double) left, left + stride - 1);
        var y = (int) Math.clamp(Math.floor(bounded(bounds.y0())), (double) top, top + rows - 1);
        var wide = (int) Math.clamp(Math.ceil(bounded(bounds.x1())) - (x - 1), 1.0, left + stride - x);
        var high = (int) Math.clamp(Math.ceil(bounded(bounds.y1())) - (y - 1), 1.0, top + rows - y);
        return new Area(x, y, wide, high);
    }

    private static double bounded(double value) {
        return Double.isNaN(value) ? 0 : Math.clamp(value, -1e9, 1e9);
    }

    /**
     * Starts a group's buffer over {@code area}: transparent for an isolated group, else the colours under it with no alpha
     * of its own (and what lies under kept as alpha0). Null when the page's memory limit is reached.
     */
    private Surface beginGroup(Area area, boolean isolated, boolean knocksOut) {
        var count = (long) area.width() * area.height();
        var bytes = count * (isolated ? 4 : 5);
        if (root.maskBytes + bytes > MAX_MASK_BYTES) {
            warn("PDF raster: transparency past the page's memory limit is drawn without its group.");
            return null;
        }

        root.maskBytes += bytes;
        // Everything drawn in a knockout group takes the general pipe; its buffer's pixels once more stand for that (roughly:
        // the cost falls on each pixel drawn, as for non-isolated groups).
        spend(knocksOut ? 2 * count : count);
        var outer = surface();
        var groupPixels = new byte[(int) count * 3];
        byte[] groupAlpha0 = null;
        if (!isolated) {
            // Splash's blitTransparent: the colours under the group; within another non-isolated group, its alpha
            // corrected by what lies under that one (blitCorrectedAlpha).
            groupAlpha0 = new byte[(int) count];
            for (var row = 0; row < area.height(); row++) {
                var from = (area.y() + row - top) * stride + (area.x() - left);
                System.arraycopy(pixels, from * 3, groupPixels, row * area.width() * 3, area.width() * 3);
                for (var column = 0; column < area.width(); column++) {
                    var over = alpha[from + column] & 0xFF;
                    var under = alpha0 == null ? 0 : alpha0[from + column] & 0xFF;
                    groupAlpha0[row * area.width() + column] = (byte) (under + over - div255(under * over));
                }
            }
        }

        // The buffer under the group stays as it is while the group is drawn, so it serves as the knockout backdrop.
        use(new Surface(groupPixels, new byte[(int) count], groupAlpha0, knocksOut ? new Backdrop(pixels, left, top, stride) : null,
            area.x(), area.y(), area.width(), area.height()));
        surfaces++;
        return outer;
    }

    private Surface surface() {
        return new Surface(pixels, alpha, alpha0, knockout, left, top, stride, rows);
    }

    private void use(Surface surface) {
        pixels = surface.pixels;
        alpha = surface.alpha;
        alpha0 = surface.alpha0;
        knockout = surface.knockout;
        left = surface.left;
        top = surface.top;
        stride = surface.stride;
        rows = surface.rows;
    }

    /**
     * Draws a group's form into a buffer of its own and returns that, or null past the memory limit. The content starts with
     * the caller's colours and text state, but Normal, opaque, without soft mask, unclipped within the box, and with the line
     * settings a new Splash starts with (poppler copies only the colours).
     */
    private Surface drawn(PdfStreamValue form, PdfDictionary resources, int depth, Area area, boolean isolated, boolean knocksOut) {
        var outer = beginGroup(area, isolated, knocksOut);
        if (outer == null) {
            return null;
        }

        var outerState = state;
        state = outerState.clone();
        state.lineWidth = 1;
        state.cap = 0;
        state.join = 0;
        state.miterLimit = 10;
        state.dashes = new double[0];
        state.dashPhase = 0;
        state.blend = 0;
        state.fillAlpha = 1;
        state.strokeAlpha = 1;
        state.softMask = null;
        state.clipBox = new Box(area.x(), area.y(), area.x() + area.width(), area.y() + area.height());
        state.clipMask = null;
        var adjust = strokeAdjust;
        strokeAdjust = false;
        drawForm(form, resources, depth, false);
        strokeAdjust = adjust;
        var group = surface();
        use(outer);
        root.maskBytes -= (long) area.width() * area.height() * (isolated ? 4 : 5);
        surfaces--;
        state = outerState;
        return group;
    }

    /** A form that is a transparency group needing its own buffer: drawn there, then laid onto the page. */
    private boolean drawGroup(PdfStreamValue form, PdfDictionary resources, int depth) {
        var group = file.dictionary(form.dictionary().get("Group"));
        var box = numbers(form.dictionary().get("BBox"), 4);
        if (group == null || !"Transparency".equals(file.name(group.get("S"))) || box == null || depth >= MAX_FORM_DEPTH
            || !needsGroup(group, file.dictionary(form.dictionary().get("Resources")))) {
            return false;
        }

        var isolated = flag(group.get("I"));
        var area = groupBox(state.ctm.after(matrix(form.dictionary().get("Matrix"))), box);
        var drawn = drawn(form, resources, depth, area, isolated, flag(group.get("K")));
        if (drawn == null) {
            return false;
        }

        composite(drawn, area, !isolated);
        return true;
    }

    /**
     * Splash's {@code composite}: each pixel of the group the clip lets through, its alpha as shape, with the state's
     * opacity, soft mask and blend mode; for a non-isolated group the colour under it taken back out first.
     */
    private void composite(Surface group, Area area, boolean nonIsolated) {
        var aInput = (int) NetMath.roundAwayFromZero(state.fillAlpha * 255);
        var box = state.clipBox;
        var mask = state.clipMask;
        var softMask = state.softMask;
        spend(2L * area.width() * area.height());
        for (var y = area.y(); y < area.y() + area.height() && !stopped; y++) {
            if (box != null && (y + 1 <= box.y0() || y >= box.y1())) {
                continue;
            }

            for (var x = area.x(); x < area.x() + area.width(); x++) {
                if ((box != null && (x + 1 <= box.x0() || x >= box.x1())) || (mask != null && mask.at(x, y) == 0)) {
                    continue;
                }

                var source = (y - area.y()) * area.width() + (x - area.x());
                var shape = group.alpha[source] & 0xFF;
                if (shape == 0 || x < left || y < top || x >= left + stride || y >= top + rows) {
                    continue;
                }

                var pixel = (y - top) * stride + (x - left);
                var r = group.pixels[source * 3] & 0xFF;
                var g = group.pixels[source * 3 + 1] & 0xFF;
                var b = group.pixels[source * 3 + 2] & 0xFF;
                if (nonIsolated) {
                    var aDest = alpha[pixel] & 0xFF;
                    var t = aDest * 255 / shape - aDest;
                    r = corrected(r, pixels[pixel * 3] & 0xFF, t);
                    g = corrected(g, pixels[pixel * 3 + 1] & 0xFF, t);
                    b = corrected(b, pixels[pixel * 3 + 2] & 0xFF, t);
                }

                var aSrc = div255((softMask == null ? aInput : div255(aInput * softMask.at(x, y))) * shape);
                putGeneral(pixel, aSrc, r, g, b, shape, x, y);
            }
        }
    }

    private static int corrected(int color, int under, int t) {
        return Math.clamp(color + (color - under) * t / 255, 0, 255);
    }

    /**
     * An ExtGState's /SMask: its group drawn as poppler's {@code setSoftMask} does (the luminosity over the backdrop colour
     * when the group names its colour space, or the alpha), through the transfer function.
     */
    private void setSoftMask(PdfValue value, PdfDictionary resources, int depth) {
        if ("None".equals(file.name(value))) {
            state.softMask = null;
            return;
        }

        var dictionary = file.dictionary(value);
        var form = dictionary == null ? null : file.stream(dictionary.get("G"));
        var group = form == null ? null : file.dictionary(form.dictionary().get("Group"));
        var box = group == null ? null : numbers(form.dictionary().get("BBox"), 4);
        if (box == null) {
            return;
        }

        if (depth >= MAX_FORM_DEPTH) {
            warn("PDF raster: forms nested more than 16 deep are left out.");
            return;
        }

        var byAlpha = "Alpha".equals(file.name(dictionary.get("S")));
        var transferValue = dictionary.get("TR");
        var transferName = file.name(transferValue);
        var transfer = transferValue == null || "Identity".equals(transferName) || "Default".equals(transferName)
            ? null : PdfFunction.readAny(file, transferValue, this::spend, root.functions);
        if (transfer != null && (transfer.inputs() != 1 || transfer.outputs() != 1)) {
            transfer = null;
        }

        var isolated = flag(group.get("I"));
        var space = imageSpace(group.get("CS"), resources);

        // A mask drawn again under the same inherited state is the same (a non-isolated group's depends on the page under it).
        var known = isolated ? softMasks.get(dictionary) : null;
        if (known != null) {
            spend(known.size());
            for (var entry : known) {
                if (entry.resources == resources && entry.state.inheritsAs(state)) {
                    state.softMask = entry.mask;
                    return;
                }
            }
        }

        // The backdrop colour: /BC in the group's space, else that space's initial colour (black).
        var backdrop = space == null ? new double[0] : space.initial();
        var colour = file.array(dictionary.get("BC"));
        if (colour != null && space != null) {
            backdrop = new double[Math.max(space.components(), 1)];
            for (var index = 0; index < Math.min(colour.items().size(), backdrop.length); index++) {
                var number = file.number(colour.items().get(index));
                backdrop[index] = number == null ? 0 : Math.clamp(number, 0.0, 1.0);
            }
        }

        var area = groupBox(state.ctm.after(matrix(form.dictionary().get("Matrix"))), box);
        var drawn = drawn(form, resources, depth, area, isolated, flag(group.get("K")));
        if (drawn == null) {
            // Past the memory limit (warned) the mask is not applied, nor kept from before.
            state.softMask = null;
            return;
        }

        var inherited = state.clone();

        // Splash's compositeBackground with the backdrop colour, then each pixel's luminosity or alpha.
        var back = space == null ? 0 : space.toRgb(backdrop, null).packed();
        var data = new byte[area.width() * area.height()];
        spend(2L * data.length);
        var output = new double[1];
        for (var pixel = 0; pixel < data.length; pixel++) {
            var a = drawn.alpha[pixel] & 0xFF;
            double level;
            if (byAlpha) {
                if (transfer == null) {
                    data[pixel] = (byte) a;
                    continue;
                }

                level = a / 255.0;
            } else {
                var r = drawn.pixels[pixel * 3] & 0xFF;
                var g = drawn.pixels[pixel * 3 + 1] & 0xFF;
                var b = drawn.pixels[pixel * 3 + 2] & 0xFF;
                if (space != null && a != 255) {
                    r = a == 0 ? back >> 16 : div255((255 - a) * (back >> 16) + a * r);
                    g = a == 0 ? back >> 8 & 0xFF : div255((255 - a) * (back >> 8 & 0xFF) + a * g);
                    b = a == 0 ? back & 0xFF : div255((255 - a) * (back & 0xFF) + a * b);
                }

                level = 0.3 / 255.0 * r + 0.59 / 255.0 * g + 0.11 / 255.0 * b;
            }

            if (transfer != null) {
                transfer.evaluate(new double[] {level}, output);
                level = output[0];
            }

            data[pixel] = (byte) (int) Math.clamp(level * 255.0 + 0.5, 0.0, 255);
        }

        // Outside the group's box, the backdrop's grey where the group names its space (else none).
        // A mask's memory is not held against the page's mask limit: each of its pixels costs work, which bounds them.
        var outside = space == null ? 0 : (int) (Math.clamp(space.grey(backdrop), 0.0, 1.0) * 255 + 0.5);
        state.softMask = new StateMask(area, data, outside);
        if (isolated) {
            var list = softMasks.computeIfAbsent(dictionary, key -> new ArrayList<>());
            if (list.size() < 16) {
                list.add(new CachedMask(inherited, resources, state.softMask));
            }
        }
    }
}
