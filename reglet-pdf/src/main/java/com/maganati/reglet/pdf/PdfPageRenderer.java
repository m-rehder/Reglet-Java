package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfTag;
import com.maganati.reglet.AlignmentTab;
import com.maganati.reglet.Block;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.Color;
import com.maganati.reglet.Comment;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocPropertyField;
import com.maganati.reglet.DocVariableField;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Heading;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.IndexEntry;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineNumberRestart;
import com.maganati.reglet.LineNumbering;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListNumberFormat;
import com.maganati.reglet.PageBorders;
import com.maganati.reglet.PageFrame;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.SectionStartType;
import com.maganati.reglet.ShapeArrow;
import com.maganati.reglet.ShapeArrowSize;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.ShapePathCommand;
import com.maganati.reglet.ShapePathStep;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.Typography;
import com.maganati.reglet.Watermark;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.MathLayout;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import java.nio.charset.StandardCharsets;
import java.text.BreakIterator;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;

/**
 * Manages the pages of the PDF: section geometry, columns, page breaks, headers/footers, footnotes, line numbers, page
 * decoration, annotations and form widgets, and the drawing primitives the block renderer uses.
 */
final class PdfPageRenderer {
    private static final double FOOTNOTE_FONT_SIZE = 8;
    private static final double MAX_BAND_SHARE = 1.0 / 3.0;
    private static final double SYNTHETIC_ITALIC_SLANT = 0.1763;
    private static final double SYNTHETIC_BOLD_STROKE_FACTOR = 0.04;

    private record LinkAnnotation(String target, double x1, double y1, double x2, double y2, Integer structParent) {}

    private record Widget(FormField field, double x, double y, double width, double height, PdfStructureTree.Annotation tag, boolean inBand) {}

    private record PageFootnote(int number, List<String> lines, boolean continuation, List<String> bookmarks) {}

    private record PendingFootnote(int number, List<String> lines, int offset, List<String> bookmarks) {}

    private record BandKey(double top, double maxHeight, boolean measureOnly, double left, double width, double pageHeight) {}

    private record BandCacheEntry(BandKey key, byte[] bytes, double height, List<LinkAnnotation> links, List<Widget> widgets) {}

    /** The page box: size and the content margins measured from the lower left corner. */
    record PageBox(double width, double height, double marginLeft, double marginRight, double marginTop, double marginBottom) {}

    /** A registered image: resource name and natural size in points. */
    record RegisteredImage(String resourceName, double width, double height) {}

    /** Text drawn as content operators, and its width. */
    record SvgText(String content, double width) {}

    /** Registers a form or mask: content, bounding box; returns the resource name. */
    @FunctionalInterface
    interface ContentRegistrar {
        String register(String content, double minX, double minY, double maxX, double maxY);
    }

    private final PdfFileWriter file;
    private final PdfResourceManager resources;
    private final PdfFontCatalog fonts;
    private final PdfStructureTree structure;
    private final int pagesObject;
    private final int resourcesObject;
    private final PdfPageDecoration decoration;
    private final List<Integer> pageObjects = new ArrayList<>();
    private final List<LinkAnnotation> annotations = new ArrayList<>();
    private final Deque<Boolean> tags = new ArrayDeque<>();

    /** The artifacts open: inside one nothing is tagged. */
    private int artifacts;

    /** The offset of the translations in force, which links follow as well. */
    private double shiftX;
    private double shiftY;
    private final Deque<double[]> shifts = new ArrayDeque<>();
    private final List<Widget> widgets = new ArrayList<>();
    private final List<PdfAnnotation> pageComments = new ArrayList<>();
    private final Map<String, String> alphaStates = new HashMap<>();
    private final Map<String, String> svgShadings = new HashMap<>();
    private final Map<String, String> svgPatterns = new HashMap<>();
    private final Map<String, String> svgForms = new HashMap<>();
    private final Map<String, String> svgMasks = new HashMap<>();
    private final Map<HeaderFooter, List<BandCacheEntry>> bandCache = new IdentityHashMap<>();
    private final List<PageFootnote> pageFootnotes = new ArrayList<>();
    private final List<Runnable> deferredDraws = new ArrayList<>();
    private final Deque<PendingFootnote> pendingFootnotes = new ArrayDeque<>();

    private Section section;
    private PageBorders pageBorders;
    private HeaderFooter header;
    private HeaderFooter footer;
    private HeaderFooter firstHeader;
    private HeaderFooter firstFooter;
    private HeaderFooter evenHeader;
    private HeaderFooter evenFooter;
    private Integer pageNumberStart;
    private ListNumberFormat pageNumberFormat;

    /** Called with the number of a page as it starts (for the progress of a write). */
    IntConsumer pageListener = page -> {};
    private int sectionStartPage;
    private PdfContentWriter content = new PdfContentWriter();
    private int pageObject;
    private int structParents;
    private double pageWidth;
    private double pageHeight;
    private double contentLeft;
    private double contentWidth;
    private double fullContentLeft;
    private double fullContentWidth;
    private double columnWidth;
    private double columnGap;
    private int columnCount = 1;
    private int columnIndex;
    private double contentTop;
    private double bandLowest = Double.MAX_VALUE;
    private double contentBottom;
    private double contentBottomBase;
    private double footnoteHeight;
    private double cursorY;
    private int pageNumber;
    private LineNumbering lineNumbering;
    private int lineCounter;
    private boolean pageStarted;
    private boolean pageStartedByBreak;
    private boolean pageStartedByHardBreak;
    private boolean inBand;
    private boolean suppressAnnotations;
    private double bandMaxHeight;
    private int sectionCount;

    // C# init properties.
    int maxPages = ResourceLimits.DEFAULT.maxPages();
    Integer signatureWidget;
    List<PdfAnnotation> pdfAnnotations = List.of();
    PdfFormWriter forms;
    boolean writeAnnotationAppearances;
    Integer totalPages;
    boolean writeComments;

    // C# settable delegates.
    Function<List<Block>, Double> bandRenderer;
    BiConsumer<List<String>, Double> noteBookmark;
    BiFunction<byte[], ImageMediaType, RegisteredImage> registerImage;
    ContentRegistrar registerForm;
    ContentRegistrar registerMask;
    ContentRegistrar registerAlphaMask;

    PdfPageRenderer(PdfFileWriter file, PdfResourceManager resources, PdfFontCatalog fonts, PdfStructureTree structure, int pagesObject, int resourcesObject,
            PdfPageDecoration decoration) {
        this.file = Objects.requireNonNull(file, "file");
        this.resources = Objects.requireNonNull(resources, "resources");
        this.fonts = Objects.requireNonNull(fonts, "fonts");
        this.structure = Objects.requireNonNull(structure, "structure");
        this.pagesObject = pagesObject;
        this.resourcesObject = resourcesObject;
        this.decoration = decoration;
    }

    double bandMaxHeight() {
        return bandMaxHeight;
    }

    /** Where a header or footer being drawn is clipped (negative infinity outside a band). */
    double bandBottom() {
        return inBand ? contentTop - bandMaxHeight : Double.NEGATIVE_INFINITY;
    }

    /** Whether a header or footer being drawn has reached the height it is clipped to. */
    boolean isBelowBand() {
        return cursorY < bandBottom();
    }

    List<Integer> pageObjects() {
        return pageObjects;
    }

    PdfFontCatalog fonts() {
        return fonts;
    }

    double contentLeft() {
        return contentLeft;
    }

    PageBox pageBox() {
        return new PageBox(pageWidth, pageHeight, fullContentLeft, fullContentLeft + fullContentWidth, pageHeight - section.margins().top().points(),
                section.margins().bottom().points());
    }

    double contentWidth() {
        return contentWidth;
    }

    double contentHeight() {
        return inBand ? bandMaxHeight : contentTop - contentBottom;
    }

    double cursorY() {
        return cursorY;
    }

    double contentBottom() {
        return contentBottom;
    }

    boolean isAtPageTop() {
        return cursorY == contentTop;
    }

    int pageNumber() {
        return pageNumber;
    }

    Integer totalPages() {
        return totalPages;
    }

    int displayPageNumber() {
        return (pageNumberStart != null ? pageNumberStart : sectionStartPage) + (pageNumber - sectionStartPage);
    }

    /** The displayed page number as the section shows it (iii, C …). */
    String displayPageNumberText() {
        return ListNumbers.format(displayPageNumber(), pageNumberFormat != null ? pageNumberFormat : ListNumberFormat.DECIMAL);
    }

    int currentPageObject() {
        return pageObject;
    }

    void beginClip(double x, double y, double width, double height) {
        content.saveState();
        content.rectangle(x, y, width, height);
        content.clip();
    }

    void endClip() {
        content.restoreState();
    }

    /** Moves everything drawn until {@link #endTranslation}, links included (a relatively positioned box). */
    void beginTranslation(double dx, double dy) {
        content.saveState();
        content.concatMatrix(1, 0, 0, 1, dx, dy);
        shifts.push(new double[] {shiftX, shiftY});
        shiftX += dx;
        shiftY += dy;
    }

    void endTranslation() {
        content.restoreState();
        double[] outer = shifts.pop();
        shiftX = outer[0];
        shiftY = outer[1];
    }

    /** At the top of a page that a hard break or a new section started. */
    boolean isAtTopAfterBreak() {
        return !inBand && cursorY == contentTop && (pageStartedByHardBreak || (!pageStartedByBreak && sectionCount > 1));
    }

    /** At the top of a page that the flow continued onto. */
    boolean isAtTopOfContinuedPage() {
        return !inBand && pageStartedByBreak && !pageStartedByHardBreak && cursorY == contentTop;
    }

    void beginSection(Section section) {
        Objects.requireNonNull(section, "section");
        boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
        double newPageWidth = landscape ? section.pageSize().height().points() : section.pageSize().width().points();
        double newPageHeight = landscape ? section.pageSize().width().points() : section.pageSize().height().points();
        if (newPageWidth <= section.margins().left().points() + section.margins().right().points()
                || newPageHeight <= section.margins().top().points() + section.margins().bottom().points()) {
            throw new DocumentValidationException("Page margins leave no content area.", "section");
        }

        // A continuous section continues on the same page; only possible when the page layout does not change.
        boolean continuous = pageStarted && section.startType() == SectionStartType.CONTINUOUS && sameLayout(section);
        if (pageStarted && !continuous) {
            finishPage();
            finishPendingFootnotes();
            // Odd or even page: a blank page is inserted when the parity does not match.
            if (section.startType() == SectionStartType.ODD_PAGE || section.startType() == SectionStartType.EVEN_PAGE) {
                int nextIndex = pageObjects.size() + 1;
                int wanted = section.startType() == SectionStartType.ODD_PAGE ? 1 : 0;
                if (nextIndex % 2 != wanted) {
                    startPage();
                    finishPage();
                }
            }
        }

        header = section.header() != null ? section.header() : decoration != null && decoration.template() != null ? decoration.template().header() : null;
        footer = section.footer() != null ? section.footer() : decoration != null && decoration.template() != null ? decoration.template().footer() : null;
        firstHeader = section.firstHeader();
        firstFooter = section.firstFooter();
        evenHeader = section.evenHeader();
        evenFooter = section.evenFooter();
        pageNumberStart = section.pageNumberStart();
        pageNumberFormat = section.pageNumberFormat();
        sectionStartPage = pageNumber + 1;
        lineNumbering = section.lineNumbering();
        if (section.lineNumbering() != null && section.lineNumbering().restart() == LineNumberRestart.NEW_SECTION) {
            lineCounter = 0;
        }
        sectionCount++;
        this.section = section;
        pageBorders = section.pageBorders();
        pageWidth = newPageWidth;
        pageHeight = newPageHeight;
        contentLeft = section.margins().left().points();
        contentWidth = pageWidth - section.margins().left().points() - section.margins().right().points();
        fullContentLeft = section.margins().left().points();
        fullContentWidth = contentWidth;
        int previousColumns = columnCount;
        columnCount = Math.clamp(section.textColumns() != null ? section.textColumns() : 1, 1, 12);
        columnGap = columnCount > 1 ? 18.0 : 0.0;
        columnWidth = columnCount > 1 ? (fullContentWidth - (columnCount - 1) * columnGap) / columnCount : fullContentWidth;
        if (continuous && previousColumns != columnCount) {
            // A new column layout on the same page starts below everything written so far, in its first column.
            double top = Math.min(cursorY, bandLowest);
            contentTop = top;
            cursorY = top;
            columnIndex = 0;
            bandLowest = top;
        }
        if (continuous) {
            columnIndex = Math.min(columnIndex, columnCount - 1);
            contentLeft = fullContentLeft + columnIndex * (columnWidth + columnGap);
            contentWidth = columnWidth;
        }
        if (!continuous || !pageStarted) {
            contentTop = pageHeight - section.margins().top().points();
            contentBottomBase = section.margins().bottom().points();
            contentBottom = contentBottomBase;
            startPage();
            pageStartedByBreak = false;
            pageStartedByHardBreak = false;
        }
    }

    /** Whether the next section starts a new page. */
    boolean startsNewPage(Section next) {
        return next.startType() != SectionStartType.CONTINUOUS || !sameLayout(next);
    }

    private boolean sameLayout(Section other) {
        boolean landscape = other.orientation() == PageOrientation.LANDSCAPE;
        double width = landscape ? other.pageSize().height().points() : other.pageSize().width().points();
        double height = landscape ? other.pageSize().width().points() : other.pageSize().height().points();
        return Math.abs(width - pageWidth) < 0.001 && Math.abs(height - pageHeight) < 0.001 && Math.abs(other.margins().left().points() - fullContentLeft) < 0.001
                && Math.abs(other.margins().right().points() - (pageWidth - fullContentLeft - fullContentWidth)) < 0.001
                && Math.abs(other.margins().top().points() - section.margins().top().points()) < 0.001
                && Math.abs(other.margins().bottom().points() - section.margins().bottom().points()) < 0.001;
    }

    boolean hasSpaceFor(double height) {
        return inBand || cursorY - height >= contentBottom;
    }

    void ensureSpace(double height) {
        if (cursorY - height < contentBottom) {
            nextColumn();
        }
    }

    void nextColumn() {
        if (inBand) {
            return;
        }
        if (columnIndex + 1 < columnCount) {
            bandLowest = Math.min(bandLowest, cursorY);
            columnIndex++;
            contentLeft = fullContentLeft + columnIndex * (columnWidth + columnGap);
            cursorY = contentTop;
            pageStartedByBreak = true;
            pageStartedByHardBreak = false;
        } else {
            newPage();
        }
    }

    void advance(double height) {
        cursorY -= height;
    }

    void newPage() {
        if (inBand) {
            return;
        }
        finishPage();
        startPage();
        pageStartedByBreak = true;
        pageStartedByHardBreak = false;
    }

    void newPageByBreak() {
        if (inBand) {
            return;
        }
        newPage();
        pageStartedByHardBreak = true;
    }

    void nextColumnByBreak() {
        if (inBand) {
            return;
        }
        nextColumn();
        pageStartedByHardBreak = true;
    }

    void writeLine(PdfFontHandle font, String text, double fontSize, Color color, double x) {
        writeLine(font, text, fontSize, color, x, cursorY);
    }

    void writeLineNumber(double baseline, double defaultFontSize) {
        if (lineNumbering == null || inBand) {
            return;
        }
        LineNumbering numbering = lineNumbering;
        lineCounter++;
        int number = numbering.start() + lineCounter - 1;
        if (numbering.countBy() > 1 && number % numbering.countBy() != 0) {
            return;
        }
        String text = Integer.toString(number);
        PdfFontHandle font = fonts.font(null, false, false);
        double fontSize = Math.min(10, defaultFontSize);
        double width = font.measure(text, fontSize);
        double x = contentLeft - numbering.distance().points() - width;
        if (x < 0) {
            return;
        }
        content.beginArtifact();
        writeLine(font, text, fontSize, new Color(128, 128, 128), x, baseline);
        content.endMarkedContent();
    }

    void beginRotation(double centerX, double centerY, double degrees) {
        double radians = -degrees * Math.PI / 180.0;
        double sin = Math.sin(radians);
        double cos = Math.cos(radians);
        content.saveState();
        content.concatMatrix(1, 0, 0, 1, centerX, centerY);
        content.concatMatrix(cos, sin, -sin, cos, 0, 0);
        content.concatMatrix(1, 0, 0, 1, -centerX, -centerY);
    }

    void endRotation() {
        content.restoreState();
    }

    void drawChart(Chart chart, double width, double height, double x, double y, Consumer<String> report) {
        PdfChartPainter.paint(content, chart, fonts.font(null, false, false), fonts.font(null, true, false), report, width, height, x, y);
    }

    void drawShape(DrawingShape shape, double width, double height, double x, double y) {
        final double kappa = 0.5522847498;
        double top = y + height;
        content.saveState();
        if (shape.fill() != null) {
            content.setFillColor(shape.fill());
        }
        if (shape.outline() != null) {
            // A shape that was scaled down keeps its proportions, so the outline scales with it.
            double scale = shape.width().points() > 0 ? width / shape.width().points() : 1;
            double lineWidth = shape.outlineWidth().points() * (scale > 0 ? scale : 1);
            content.setStrokeColor(shape.outline()).setLineWidth(lineWidth);
            if (shape.dash() != ShapeDash.SOLID) {
                content.setDash(shape.dash() == ShapeDash.DASH ? List.of(4 * lineWidth, 3 * lineWidth) : List.of(lineWidth, 2 * lineWidth));
            }
        }
        switch (shape.kind()) {
            case LINE -> {
                double[][] ends = shortened(shape, new double[] {x, top}, new double[] {x + width, y}, new double[] {x + width, y}, new double[] {x, top}, width);
                content.moveTo(ends[0][0], ends[0][1]).lineTo(ends[1][0], ends[1][1]);
            }
            case ELLIPSE -> {
                double rx = width / 2;
                double ry = height / 2;
                double cx = x + rx;
                double cy = y + ry;
                content.moveTo(cx + rx, cy).curveTo(cx + rx, cy + kappa * ry, cx + kappa * rx, cy + ry, cx, cy + ry)
                        .curveTo(cx - kappa * rx, cy + ry, cx - rx, cy + kappa * ry, cx - rx, cy).curveTo(cx - rx, cy - kappa * ry, cx - kappa * rx, cy - ry, cx, cy - ry)
                        .curveTo(cx + kappa * rx, cy - ry, cx + rx, cy - kappa * ry, cx + rx, cy).closePath();
            }
            case ROUND_RECTANGLE -> content.roundedRectangle(x, y, width, height, Math.min(width, height) / 6);
            case FREEFORM -> {
                double scaleX = shape.width().points() > 0 ? width / shape.width().points() : 1;
                double scaleY = shape.height().points() > 0 ? height / shape.height().points() : 1;
                List<ShapePathStep> path = shape.path();
                // A straight first and last segment end under a filled head; a curve keeps its ends.
                // shortcut: a curve that ends in a filled head is not shortened; cut it when thick curved arrows show the line.
                double[] firstPoint = {x + path.get(0).x().points() * scaleX, top - path.get(0).y().points() * scaleY};
                ShapePathStep lastStep = path.get(path.size() - 1);
                double[] lastPoint = {x + lastStep.x().points() * scaleX, top - lastStep.y().points() * scaleY};
                if (path.size() > 1 && path.get(1).command() == ShapePathCommand.LINE_TO && lastStep.command() == ShapePathCommand.LINE_TO
                        && path.stream().noneMatch(step -> step.command() == ShapePathCommand.CLOSE)) {
                    ShapePathStep second = path.get(1);
                    ShapePathStep beforeLast = path.get(path.size() - 2);
                    double[][] ends = shortened(shape, firstPoint, lastPoint,
                            new double[] {x + second.x().points() * scaleX, top - second.y().points() * scaleY},
                            new double[] {x + beforeLast.x().points() * scaleX, top - beforeLast.y().points() * scaleY}, width);
                    firstPoint = ends[0];
                    lastPoint = ends[1];
                }
                for (int index = 0; index < path.size(); index++) {
                    ShapePathStep step = path.get(index);
                    switch (step.command()) {
                        case MOVE_TO -> {
                            if (index == 0) {
                                content.moveTo(firstPoint[0], firstPoint[1]);
                            } else {
                                content.moveTo(x + step.x().points() * scaleX, top - step.y().points() * scaleY);
                            }
                        }
                        case LINE_TO -> {
                            if (index == path.size() - 1) {
                                content.lineTo(lastPoint[0], lastPoint[1]);
                            } else {
                                content.lineTo(x + step.x().points() * scaleX, top - step.y().points() * scaleY);
                            }
                        }
                        case CUBIC_TO -> content.curveTo(x + step.x1().points() * scaleX, top - step.y1().points() * scaleY, x + step.x2().points() * scaleX,
                                top - step.y2().points() * scaleY, x + step.x().points() * scaleX, top - step.y().points() * scaleY);
                        default -> content.closePath();
                    }
                }
            }
            default -> content.rectangle(x, y, width, height);
        }
        // A line has no inside: only its outline is painted.
        boolean fills = shape.fill() != null && shape.kind() != ShapeKind.LINE;
        if (fills && shape.outline() != null) {
            content.fillAndStroke();
        } else if (fills) {
            content.fill();
        } else if (shape.outline() != null) {
            content.stroke();
        } else {
            content.endPath();
        }
        if (shape.startArrow() != ShapeArrow.NONE || shape.endArrow() != ShapeArrow.NONE) {
            drawArrows(shape, width, height, x, y);
        }
        content.restoreState();
    }

    /**
     * How long and wide an arrowhead is: two, three or five times the line as Word draws a small, medium or large one, and at
     * least 0.2 cm for a medium one (in proportion for the others).
     */
    private static double arrowSize(ShapeArrowSize size, double lineWidth) {
        double factor = size == ShapeArrowSize.SMALL ? 2.0 : size == ShapeArrowSize.LARGE ? 5.0 : 3.0;
        return Math.max(factor * lineWidth, 0.2 * 72 / 2.54 * factor / 3);
    }

    /** The line width an arrowhead of the shape scales with, drawn at this width. */
    private static double arrowLineWidth(DrawingShape shape, double width) {
        double scale = shape.width().points() > 0 ? width / shape.width().points() : 1;
        return shape.outlineWidth().points() * (scale > 0 ? scale : 1);
    }

    /**
     * The ends of a line moved back under a filled head that ends at the tip (triangle, stealth), so that a thick line does
     * not show past the head's point: the head covers the line there, being wider than it.
     */
    private static double[][] shortened(DrawingShape shape, double[] start, double[] end, double[] afterStart, double[] beforeEnd, double width) {
        if (shape.outline() == null) {
            return new double[][] {start, end};
        }
        double lineWidth = arrowLineWidth(shape, width);
        double startBack = back(shape.startArrow(), shape.startArrowLength(), lineWidth);
        double endBack = back(shape.endArrow(), shape.endArrowLength(), lineWidth);
        // A single segment too short for both cuts stays as it is, so that its ends do not cross.
        double span = Math.sqrt((end[0] - start[0]) * (end[0] - start[0]) + (end[1] - start[1]) * (end[1] - start[1]));
        if (afterStart[0] == end[0] && afterStart[1] == end[1] && span <= startBack + endBack) {
            return new double[][] {start, end};
        }
        return new double[][] {startBack > 0 ? toward(start, afterStart, startBack) : start, endBack > 0 ? toward(end, beforeEnd, endBack) : end};
    }

    private static double back(ShapeArrow arrow, ShapeArrowSize length, double lineWidth) {
        return switch (arrow) {
            case TRIANGLE -> 0.8 * arrowSize(length, lineWidth);
            case STEALTH -> 0.5 * arrowSize(length, lineWidth);
            default -> 0;
        };
    }

    private static double[] toward(double[] from, double[] to, double by) {
        double length = Math.sqrt((to[0] - from[0]) * (to[0] - from[0]) + (to[1] - from[1]) * (to[1] - from[1]));
        return length <= by || length == 0 ? from : new double[] {from[0] + (to[0] - from[0]) * by / length, from[1] + (to[1] - from[1]) * by / length};
    }

    /**
     * The arrowheads of a line or an open path, in the outline colour, sized as Word sizes them ({@link #arrowSize}); a
     * diamond and a circle sit centred on the end, the others end at it.
     */
    private void drawArrows(DrawingShape shape, double width, double height, double x, double y) {
        Color color = shape.outline();
        if (color == null || (shape.kind() != ShapeKind.LINE && shape.kind() != ShapeKind.FREEFORM)) {
            return;
        }
        double top = y + height;
        double lineWidth = arrowLineWidth(shape, width);
        List<double[]> points = new ArrayList<>();
        if (shape.kind() == ShapeKind.LINE) {
            points.add(new double[] {x, top});
            points.add(new double[] {x + width, y});
        } else {
            if (shape.path().stream().anyMatch(step -> step.command() == ShapePathCommand.CLOSE)) {
                return;
            }
            double scaleX = shape.width().points() > 0 ? width / shape.width().points() : 1;
            double scaleY = shape.height().points() > 0 ? height / shape.height().points() : 1;
            for (ShapePathStep step : shape.path()) {
                // A curve leaves and reaches its ends along its control points.
                if (step.command() == ShapePathCommand.CUBIC_TO) {
                    points.add(new double[] {x + step.x1().points() * scaleX, top - step.y1().points() * scaleY});
                    points.add(new double[] {x + step.x2().points() * scaleX, top - step.y2().points() * scaleY});
                }
                points.add(new double[] {x + step.x().points() * scaleX, top - step.y().points() * scaleY});
            }
        }
        content.setDash(List.of()).setFillColor(color).setStrokeColor(color).setLineWidth(lineWidth);
        if (points.size() < 2) {
            return;
        }
        double[] first = points.get(0);
        double[] last = points.get(points.size() - 1);
        double[] afterStart = toward(points.subList(1, points.size()), first);
        if (afterStart != null) {
            drawArrow(shape.startArrow(), first, afterStart, arrowSize(shape.startArrowLength(), lineWidth), arrowSize(shape.startArrowWidth(), lineWidth));
        }
        List<double[]> reversed = new ArrayList<>(points.subList(0, points.size() - 1));
        java.util.Collections.reverse(reversed);
        double[] beforeEnd = toward(reversed, last);
        if (beforeEnd != null) {
            drawArrow(shape.endArrow(), last, beforeEnd, arrowSize(shape.endArrowLength(), lineWidth), arrowSize(shape.endArrowWidth(), lineWidth));
        }
    }

    private static double[] toward(List<double[]> rest, double[] tip) {
        for (double[] point : rest) {
            if (Math.abs(point[0] - tip[0]) > 1e-6 || Math.abs(point[1] - tip[1]) > 1e-6) {
                return point;
            }
        }
        return null;
    }

    private void drawArrow(ShapeArrow arrow, double[] tip, double[] from, double size, double breadth) {
        if (arrow == ShapeArrow.NONE) {
            return;
        }
        double length = Math.sqrt((tip[0] - from[0]) * (tip[0] - from[0]) + (tip[1] - from[1]) * (tip[1] - from[1]));
        double ux = (tip[0] - from[0]) / length;
        double uy = (tip[1] - from[1]) / length;
        double nx = -uy;
        double ny = ux;
        java.util.function.BiFunction<Double, Double, double[]> p = (along, across) ->
                new double[] {tip[0] + ux * along + nx * across, tip[1] + uy * along + ny * across};
        // size runs along the line, across it the head is as wide as its own width.
        double half = breadth / 2;
        switch (arrow) {
            case TRIANGLE -> polygon(tip, p.apply(-size, half), p.apply(-size, -half));
            case STEALTH -> polygon(tip, p.apply(-size, half), p.apply(-size * 0.6, 0.0), p.apply(-size, -half));
            case DIAMOND -> polygon(p.apply(half, 0.0), p.apply(0.0, half), p.apply(-half, 0.0), p.apply(0.0, -half));
            case OVAL -> {
                final double kappa = 0.5522847498;
                double cx = tip[0];
                double cy = tip[1];
                double r = half;
                content.moveTo(cx + r, cy)
                        .curveTo(cx + r, cy + kappa * r, cx + kappa * r, cy + r, cx, cy + r)
                        .curveTo(cx - kappa * r, cy + r, cx - r, cy + kappa * r, cx - r, cy)
                        .curveTo(cx - r, cy - kappa * r, cx - kappa * r, cy - r, cx, cy - r)
                        .curveTo(cx + kappa * r, cy - r, cx + r, cy - kappa * r, cx + r, cy)
                        .closePath().fill();
            }
            default -> {
                double[] left = p.apply(-size, half);
                double[] right = p.apply(-size, -half);
                content.moveTo(left[0], left[1]).lineTo(tip[0], tip[1]).lineTo(right[0], right[1]).stroke();
            }
        }
    }

    private void polygon(double[]... corners) {
        content.moveTo(corners[0][0], corners[0][1]);
        for (int i = 1; i < corners.length; i++) {
            content.lineTo(corners[i][0], corners[i][1]);
        }
        content.closePath().fill();
    }

    MathLayout mathLayout() {
        return new MathLayout((text, italic, size) -> fonts.font(null, false, italic).measure(text, size));
    }

    void drawMath(MathLayout.Box box, double x, double y, double scale) {
        for (MathLayout.Item item : box.items) {
            switch (item) {
                case MathLayout.Glyphs glyphs -> writeLineTo(content, fonts.font(null, false, glyphs.italic()), glyphs.text(), glyphs.size() * scale, Color.BLACK,
                        x + glyphs.x() * scale, y + glyphs.y() * scale, 0, 100, null);
                case MathLayout.Rule rule -> content.saveState().setFillColor(Color.BLACK)
                        .rectangle(x + rule.x() * scale, y + rule.y() * scale, rule.width() * scale, rule.thickness() * scale).fill().restoreState();
                case MathLayout.Path path -> {
                    content.saveState().setStrokeColor(Color.BLACK).setLineWidth(path.thickness() * scale);
                    for (int i = 0; i < path.points().size(); i++) {
                        MathLayout.Point point = path.points().get(i);
                        if (i == 0) {
                            content.moveTo(x + point.x() * scale, y + point.y() * scale);
                        } else {
                            content.lineTo(x + point.x() * scale, y + point.y() * scale);
                        }
                    }
                    content.stroke().restoreState();
                }
            }
        }
    }

    void strokeRectangle(double x, double y, double width, double height, double lineWidth, Color color) {
        content.saveState().setStrokeColor(color).setLineWidth(lineWidth).rectangle(x, y, width, height).stroke().restoreState();
    }

    void strokeRoundedRectangle(double x, double y, double width, double height, double radius, double lineWidth, Color color) {
        double r = Math.min(radius, Math.min(width, height) / 2);
        if (r <= 0) {
            strokeRectangle(x, y, width, height, lineWidth, color);
            return;
        }
        content.saveState().setStrokeColor(color).setLineWidth(lineWidth).roundedRectangle(x, y, width, height, r).stroke().restoreState();
    }

    void fillRoundedRectangle(double x, double y, double width, double height, double radius, Color color) {
        fillRoundedRectangle(x, y, width, height, radius, radius, radius, radius, color);
    }

    void fillRoundedRectangle(double x, double y, double width, double height, double topLeft, double topRight, double bottomRight, double bottomLeft,
            Color color) {
        if (topLeft <= 0 && topRight <= 0 && bottomRight <= 0 && bottomLeft <= 0) {
            fillRectangle(x, y, width, height, color);
            return;
        }
        content.saveState().setFillColor(color).roundedRectangle(x, y, width, height, topLeft, topRight, bottomRight, bottomLeft).fill().restoreState();
    }

    void strokeCurve(double x1, double y1, double control1X, double control1Y, double control2X, double control2Y, double x2, double y2, double lineWidth,
            Color color) {
        content.saveState().setStrokeColor(color).setLineWidth(lineWidth).moveTo(x1, y1).curveTo(control1X, control1Y, control2X, control2Y, x2, y2).stroke()
                .restoreState();
    }

    void drawImage(String resourceName, double width, double height, double x, double y) {
        content.drawImage(resourceName, width, height, x, y);
    }

    void drawVector(SvgDrawing drawing, double width, double height, double x, double y) {
        Objects.requireNonNull(drawing, "drawing");
        if (drawing.userWidth() <= 0 || drawing.userHeight() <= 0 || width <= 0 || height <= 0) {
            return;
        }
        double scaleX = width / drawing.userWidth();
        double scaleY = height / drawing.userHeight();
        content.saveState();
        content.concatMatrix(scaleX, 0, 0, -scaleY, x, y + height);
        if (drawing.usesPatterns()) {
            // A pattern's matrix is relative to the enclosing content stream, so a drawing with patterns is a form XObject.
            content.appendOperators("/" + registerSvgForm(drawing.content(), 0, 0, drawing.userWidth(), drawing.userHeight()) + " Do\n");
        } else {
            content.appendOperators(drawing.content());
        }
        content.restoreState();
    }

    /** A graphics state with transparency: "0.5" (fill), "stroke:0.5", "both:0.5" or "pair:fill:stroke". */
    String alphaState(String key) {
        Objects.requireNonNull(key, "key");
        if (key.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string.");
        }
        String existing = alphaStates.get(key);
        if (existing != null) {
            return existing;
        }
        String[] parts = key.split(":", -1);
        boolean pair = parts.length == 3 && parts[0].equals("pair");
        double alpha = Double.parseDouble(parts[pair ? 1 : parts.length - 1]);
        double strokeAlpha = pair ? Double.parseDouble(parts[2]) : alpha;
        boolean both = parts.length >= 2 && parts[0].equals("both");
        boolean isFill = parts.length < 2 || parts[0].equals("fill");
        int objectNumber = file.reserveObject();
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(state -> {
            state.writeName("Type");
            state.writeName("ExtGState");
            state.writeName("ca");
            state.writeNumber(both || isFill || pair ? alpha : 1);
            state.writeName("CA");
            state.writeNumber(pair ? strokeAlpha : both ? alpha : isFill ? 1 : alpha);
        }));
        String name = resources.addExtGState(key, objectNumber);
        alphaStates.put(key, name);
        return name;
    }

    void drawRule(Color color, double x1, double x2, double y, double thickness, TextUnderlineStyle style) {
        content.rule(color, x1, x2, y, thickness, style);
    }

    void fillRectangle(double x, double y, double width, double height, Color color) {
        content.fillRectangle(x, y, width, height, color);
    }

    void drawLine(double x1, double y1, double x2, double y2, Color color, double width, TextUnderlineStyle style) {
        content.strokeLine(x1, y1, x2, y2, color, width, style);
    }

    void beginMarkedContentWithAlt(String alt) {
        content.beginMarkedContentWithAlt("Span", alt);
    }

    void beginActualText(String actualText) {
        content.beginMarkedContentWithActualText(actualText);
    }

    void beginAlt(String alt) {
        content.beginMarkedContentWithAlt(alt);
    }

    void endMarkedContent() {
        content.endMarkedContent();
    }

    void beginStructure(String role) {
        beginStructure(role, null);
    }

    void beginStructure(String role, String alt) {
        if (inBand) {
            return;
        }
        int mcid = structure.beginContent(role, alt, pageObject, structParents);
        content.beginStructure(role, mcid);
    }

    void endStructure() {
        if (inBand) {
            return;
        }
        content.endMarkedContent();
        structure.end();
    }

    void beginContainer(String role) {
        if (!inBand) {
            structure.beginContainer(role, pageObject);
        }
    }

    void endContainer() {
        if (!inBand) {
            structure.end();
        }
    }

    void beginArtifact() {
        artifacts++;
        content.beginArtifact();
    }

    void endArtifact() {
        artifacts = Math.max(0, artifacts - 1);
        content.endMarkedContent();
    }

    /**
     * Starts marked content of a tag's element (the CSS layout's tagged PDF); {@code key} places it among the element's kids.
     * Inside an artifact or a band nothing is tagged.
     */
    void beginTagged(PdfTag tag, long key) {
        boolean tagged = artifacts == 0 && !inBand;
        tags.push(tagged);
        if (tagged) {
            content.beginStructure(tag.role(), structure.beginTagged(tag, key, pageObject, structParents));
        }
    }

    void endTagged() {
        if (!tags.isEmpty() && tags.pop()) {
            content.endMarkedContent();
        }
    }

    void writeLine(PdfFontHandle font, String text, double fontSize, Color color, double x, double y) {
        writeLine(font, text, fontSize, color, x, y, 0, 100, null);
    }

    void writeLine(PdfFontHandle font, String text, double fontSize, Color color, double x, double y, double characterSpacing, double horizontalScaling,
            byte[] bidiLevels) {
        writeLineTo(content, font, text, fontSize, color, x, y, characterSpacing, horizontalScaling, bidiLevels);
    }

    static void writeLineTo(PdfContentWriter content, PdfFontHandle font, String text, double fontSize, Color color, double x, double y,
            double characterSpacing, double horizontalScaling, byte[] bidiLevels) {
        Objects.requireNonNull(font, "font");
        if (text.isEmpty()) {
            return;
        }
        if (font.syntheticBold() || font.syntheticItalic()) {
            // Synthetic variants (N11): bold via render mode 2 (fill + stroke), italic via slanting around the baseline.
            content.saveState();
            if (font.syntheticItalic()) {
                content.concatMatrix(1, 0, 0, 1, x, y);
                content.concatMatrix(1, SYNTHETIC_ITALIC_SLANT, 0, 1, 0, 0);
                writeTextAt(content, font, text, fontSize, color, 0, 0, characterSpacing, horizontalScaling, bidiLevels);
            } else {
                writeTextAt(content, font, text, fontSize, color, x, y, characterSpacing, horizontalScaling, bidiLevels);
            }
            content.restoreState();
            return;
        }
        writeTextAt(content, font, text, fontSize, color, x, y, characterSpacing, horizontalScaling, bidiLevels);
    }

    /** A text of an SVG as content operators at the origin, or null when the font cannot encode it. */
    SvgText renderSvgText(String text, String family, boolean bold, boolean italic, double size, Color color) {
        PdfFontHandle font = fonts.font(family, bold, italic);
        if (!font.canEncode(text)) {
            return null;
        }
        PdfContentWriter writer = new PdfContentWriter();
        writeLineTo(writer, font, text, size, color, 0, 0, 0, 100, null);
        return new SvgText(new String(writer.toArray(), StandardCharsets.ISO_8859_1), font.measure(text, size));
    }

    RegisteredImage registerSvgImage(byte[] bytes, ImageMediaType mediaType) {
        return registerImage != null ? registerImage.apply(bytes, mediaType) : null;
    }

    String registerSvgForm(String formContent, double minX, double minY, double maxX, double maxY) {
        Objects.requireNonNull(formContent, "content");
        String existing = svgForms.get(formContent);
        if (existing != null) {
            return existing;
        }
        int objectNumber = file.reserveObject();
        file.writeStreamObject(objectNumber, formContent.getBytes(StandardCharsets.ISO_8859_1), "/Type /XObject /Subtype /Form /FormType 1 /BBox ["
                + number5(minX) + " " + number5(minY) + " " + number5(maxX) + " " + number5(maxY) + "] "
                + "/Group << /S /Transparency /CS /DeviceRGB /I false /K false >> /Resources " + resourcesObject + " 0 R");
        String name = resources.addForm("svgform:" + (svgForms.size() + 1), objectNumber);
        svgForms.put(formContent, name);
        return name;
    }

    String registerSvgMask(String maskContent, double minX, double minY, double maxX, double maxY) {
        return registerSvgSoftMask(maskContent, minX, minY, maxX, maxY, false);
    }

    String registerSvgAlphaMask(String maskContent, double minX, double minY, double maxX, double maxY) {
        return registerSvgSoftMask(maskContent, minX, minY, maxX, maxY, true);
    }

    private String registerSvgSoftMask(String maskContent, double minX, double minY, double maxX, double maxY, boolean alpha) {
        Objects.requireNonNull(maskContent, "content");
        String key = (alpha ? "alpha:" : "luminosity:") + maskContent;
        String existing = svgMasks.get(key);
        if (existing != null) {
            return existing;
        }
        int groupObject = file.reserveObject();
        file.writeStreamObject(groupObject, maskContent.getBytes(StandardCharsets.ISO_8859_1), "/Type /XObject /Subtype /Form /FormType 1 /BBox ["
                + number5(minX) + " " + number5(minY) + " " + number5(maxX) + " " + number5(maxY) + "] "
                + (alpha ? "/Group << /S /Transparency /CS /DeviceGray >> " : "/Group << /S /Luminosity /CS /DeviceGray >> ") + "/Resources " + resourcesObject
                + " 0 R");
        int softMaskObject = file.reserveObject();
        file.writeObject(softMaskObject, tokens -> tokens.writeDictionary(mask -> {
            mask.writeName("Type");
            mask.writeName("Mask");
            mask.writeName("S");
            mask.writeName(alpha ? "Alpha" : "Luminosity");
            mask.writeName("G");
            mask.writeReference(groupObject);
        }));
        int stateObject = file.reserveObject();
        file.writeObject(stateObject, tokens -> tokens.writeDictionary(state -> {
            state.writeName("Type");
            state.writeName("ExtGState");
            state.writeName("SMask");
            state.writeReference(softMaskObject);
        }));
        String name = resources.addExtGState(key + ":" + (svgMasks.size() + 1), stateObject);
        svgMasks.put(key, name);
        return name;
    }

    String registerSvgGradient(SvgGradient gradient) {
        StringBuilder keyBuilder = new StringBuilder(gradient.radial() ? "radial:" : "linear:");
        keyBuilder.append(String.join(",", gradient.coordinates().stream().map(NetFormat::roundTrip).toList()));
        keyBuilder.append(':').append(String.join(",", gradient.stops().stream().map(stop -> NetFormat.roundTrip(stop.offset()) + ":" + stop.color()).toList()));
        keyBuilder.append(gradient.extend() ? "" : ":clip");
        if (gradient.samples() != null) {
            keyBuilder.append(":s").append(samplesHash(gradient.samples()));
        }
        String key = keyBuilder.toString();
        String existing = svgShadings.get(key);
        if (existing != null) {
            return existing;
        }
        int objectNumber = file.reserveObject();
        Integer functionObject = null;
        if (gradient.samples() != null) {
            List<Color> samples = gradient.samples();
            functionObject = file.reserveObject();
            byte[] bytes = new byte[samples.size() * 3];
            for (int index = 0; index < samples.size(); index++) {
                bytes[index * 3] = (byte) samples.get(index).red();
                bytes[index * 3 + 1] = (byte) samples.get(index).green();
                bytes[index * 3 + 2] = (byte) samples.get(index).blue();
            }
            file.writeStreamObject(functionObject, PdfStreamCompressor.compress(bytes), "/FunctionType 0 /Domain [0 1] /Range [0 1 0 1 0 1] /Size ["
                    + samples.size() + "] /BitsPerSample 8 /Order 1 /Encode [0 " + (samples.size() - 1) + "] /Decode [0 1 0 1 0 1] /Filter /FlateDecode");
        }
        Integer function = functionObject;
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(shading -> {
            shading.writeName("ShadingType");
            shading.writeInteger(gradient.radial() ? 3 : 2);
            shading.writeName("ColorSpace");
            shading.writeName("DeviceRGB");
            shading.writeName("Coords");
            shading.writeArray(array -> gradient.coordinates().forEach(array::writeNumber));
            shading.writeName("Function");
            if (function != null) {
                shading.writeReference(function);
            } else {
                List<SvgGradient.Stop> stops = gradient.stops();
                shading.writeDictionary(stitched -> {
                    stitched.writeName("FunctionType");
                    stitched.writeInteger(3);
                    stitched.writeName("Domain");
                    stitched.writeArray(array -> {
                        array.writeInteger(0);
                        array.writeInteger(1);
                    });
                    stitched.writeName("Functions");
                    stitched.writeArray(array -> {
                        for (int index = 0; index < stops.size() - 1; index++) {
                            Color start = stops.get(index).color();
                            Color end = stops.get(index + 1).color();
                            array.writeDictionary(segment -> {
                                segment.writeName("FunctionType");
                                segment.writeInteger(2);
                                segment.writeName("Domain");
                                segment.writeArray(domain -> {
                                    domain.writeInteger(0);
                                    domain.writeInteger(1);
                                });
                                segment.writeName("C0");
                                segment.writeArray(color -> writeGradientColor(color, start));
                                segment.writeName("C1");
                                segment.writeArray(color -> writeGradientColor(color, end));
                                segment.writeName("N");
                                segment.writeInteger(1);
                            });
                        }
                    });
                    stitched.writeName("Bounds");
                    stitched.writeArray(array -> {
                        for (int index = 1; index < stops.size() - 1; index++) {
                            array.writeNumber(stops.get(index).offset());
                        }
                    });
                    stitched.writeName("Encode");
                    stitched.writeArray(array -> {
                        for (int index = 0; index < stops.size() - 1; index++) {
                            array.writeInteger(0);
                            array.writeInteger(1);
                        }
                    });
                });
            }
            shading.writeName("Extend");
            shading.writeArray(array -> {
                array.writeBoolean(gradient.extend());
                array.writeBoolean(gradient.extend());
            });
        }));
        String name = resources.addShading(key, objectNumber);
        svgShadings.put(key, name);
        return name;
    }

    private static void writeGradientColor(PdfTokenWriter writer, Color color) {
        writer.writeNumber(color.red() / 255.0);
        writer.writeNumber(color.green() / 255.0);
        writer.writeNumber(color.blue() / 255.0);
    }

    /** FNV-1a over the samples. */
    private static String samplesHash(List<Color> samples) {
        long hash = 0xcbf29ce484222325L;
        for (Color sample : samples) {
            hash = (hash ^ sample.red()) * 1099511628211L;
            hash = (hash ^ sample.green()) * 1099511628211L;
            hash = (hash ^ sample.blue()) * 1099511628211L;
        }
        return String.format("%016x", hash);
    }

    String registerSvgPattern(SvgPattern pattern) {
        List<String> numbers = new ArrayList<>();
        for (double value : List.of(pattern.x(), pattern.y(), pattern.width(), pattern.height())) {
            numbers.add(NetFormat.roundTrip(value));
        }
        pattern.matrix().forEach(value -> numbers.add(NetFormat.roundTrip(value)));
        String key = String.join(",", numbers) + ":" + pattern.content();
        String existing = svgPatterns.get(key);
        if (existing != null) {
            return existing;
        }
        String bbox = number5(pattern.x()) + " " + number5(pattern.y()) + " " + number5(pattern.x() + pattern.width()) + " " + number5(pattern.y() + pattern.height());
        String matrix = String.join(" ", pattern.matrix().stream().map(PdfPageRenderer::number5).toList());
        int objectNumber = file.reserveObject();
        file.writeStreamObject(objectNumber, pattern.content().getBytes(StandardCharsets.ISO_8859_1), "/Type /Pattern /PatternType 1 /PaintType 1 /TilingType 1 /BBox ["
                + bbox + "] /XStep " + number5(pattern.width()) + " /YStep " + number5(pattern.height()) + " /Matrix [" + matrix + "] /Resources " + resourcesObject
                + " 0 R");
        String name = resources.addPattern(key, objectNumber);
        svgPatterns.put(key, name);
        return name;
    }

    /** {@code value.ToString("0.#####")} (without the "-0" fix). */
    private static String number5(double value) {
        return NetFormat.fixed(value, 5);
    }

    private static void writeTextAt(PdfContentWriter content, PdfFontHandle font, String text, double fontSize, Color color, double x, double y,
            double characterSpacing, double horizontalScaling, byte[] bidiLevels) {
        List<ShapedGlyph> shaped = font.shape(text, bidiLevels);
        content.beginText();
        content.setFillColor(color);
        content.setFont(font.resourceName(), fontSize);
        if (Math.abs(characterSpacing) > 1e-9) {
            content.setCharacterSpacing(characterSpacing);
        }
        if (Math.abs(horizontalScaling - 100) > 1e-9) {
            content.setHorizontalScaling(horizontalScaling);
        }
        if (font.syntheticBold()) {
            content.setTextRenderMode(2);
            content.setStrokeColor(color);
            content.setLineWidth(fontSize * SYNTHETIC_BOLD_STROKE_FACTOR);
        }
        content.moveText(x, y);
        if (shaped != null) {
            font.recordShaped(text, shaped);
            content.showShapedGlyphs(shaped);
        } else if (font.isEmbedded()) {
            content.showHexText(font.encode(text));
        } else {
            content.showText(font.encode(text));
        }
        content.endText();

        // Character spacing, scaling and the render mode are text state, kept past ET: back to their defaults, or every
        // later piece of text would be spaced, scaled or only stroked.
        if (Math.abs(characterSpacing) > 1e-9) {
            content.setCharacterSpacing(0);
        }
        if (Math.abs(horizontalScaling - 100) > 1e-9) {
            content.setHorizontalScaling(100);
        }
        if (font.syntheticBold()) {
            content.setTextRenderMode(0);
        }
    }

    /** Draws after the page's body (images in front of the text, OF-B06). */
    void drawDeferred(Runnable draw) {
        deferredDraws.add(Objects.requireNonNull(draw, "draw"));
    }

    void addFormWidget(FormField field, double x, double y, double width, double height) {
        if (!suppressAnnotations) {
            // PDF/UA: a Form element in the reading order where the field stands, its widget referenced once written.
            // A field of a header or footer is tagged too (PDF/UA wants every visible annotation in the tree), where the page's
            // reading order stands when the band is drawn.
            widgets.add(new Widget(field, x, y, width, height,
                    structure.addAnnotation("Form", field.toolTip() != null ? field.toolTip() : field.name(), pageObject), inBand));
        }
    }

    boolean writeComments() {
        return writeComments;
    }

    void addComment(Comment comment, double top) {
        final double size = 18;
        long sameLine = pageComments.stream().filter(note -> Math.abs(note.y() - (top - size)) < size).count();
        double x = pageWidth - size - 4 - (sameLine * size);
        List<String> lines = new ArrayList<>(comment.paragraphs());
        for (Comment reply : comment.replies()) {
            for (int index = 0; index < reply.paragraphs().size(); index++) {
                lines.add(index == 0 ? reply.author() + ": " + reply.paragraphs().get(index) : reply.paragraphs().get(index));
            }
        }
        pageComments.add(new PdfAnnotation().withKind(PdfAnnotationKind.TEXT).withX(netClamp(x, 0, Math.max(0, pageWidth - size)))
                .withY(netClamp(top - size, 0, Math.max(0, pageHeight - size))).withWidth(size).withHeight(size).withAuthor(comment.author())
                .withContent(String.join("\n", lines)).withIcon("Comment"));
    }

    private static double netClamp(double value, double min, double max) {
        return Math.min(Math.max(value, min), max);
    }

    void addLinkAnnotation(String target, double x1, double x2, double baseline, double fontSize) {
        addLinkAnnotation(target, x1, x2, baseline, fontSize, null);
    }

    /** A link; {@code tag} is its structure element (the CSS layout's tagged PDF) or null. */
    void addLinkAnnotation(String target, double x1, double x2, double baseline, double fontSize, PdfTag tag) {
        if (suppressAnnotations) {
            return;
        }
        double ascent = fontSize * 0.8;
        double descent = fontSize * 0.25;
        // An annotation cannot be an artifact: a link in a repeated header or a margin box is another object reference of its element.
        Integer key = tag != null && !inBand ? structure.addTaggedAnnotation(tag, pageObject) : null;
        annotations.add(new LinkAnnotation(target, x1 + shiftX, baseline - descent + shiftY, x2 + shiftX, baseline + ascent + shiftY, key));
    }

    List<Integer> finish() {
        if (pageStarted) {
            finishPage();
            finishPendingFootnotes();
        }
        return pageObjects;
    }

    void addFootnote(int number, String text) {
        addFootnote(number, text, 1, null);
    }

    void addFootnote(int number, String text, int notesOnLine, List<String> bookmarks) {
        PdfFontHandle font = fonts.font(null, false, false);
        List<String> lines = wrapFootnote(number, text, font, contentWidth);
        int count = Math.min(footnoteLinesPerNote(notesOnLine), lines.size());
        List<String> names = bookmarks != null ? bookmarks : List.of();
        addFootnoteLines(number, List.copyOf(lines.subList(0, count)), false, names);
        if (count < lines.size()) {
            pendingFootnotes.addLast(new PendingFootnote(number, lines, count, names));
        }
    }

    boolean hasPendingFootnotes() {
        return !pendingFootnotes.isEmpty();
    }

    double footnoteHeight(int number, String text, int notesOnLine) {
        return Math.min(footnoteLinesPerNote(notesOnLine), wrapFootnote(number, text, fonts.font(null, false, false), contentWidth).size()) * footnoteLineHeight();
    }

    // shortcut: footnotes reserve at most half a page per batch; use joint pagination for tighter packing.
    private int maxFootnoteLines() {
        return Math.max(1, (int) ((contentTop - contentBottomBase) / (2 * footnoteLineHeight())));
    }

    private int footnoteLinesPerNote(int count) {
        return Math.max(1, maxFootnoteLines() / count);
    }

    private void reservePendingFootnotes() {
        // Without pending notes the footnote font is not needed (PDF/A and PDF/UA may have no default font).
        if (pendingFootnotes.isEmpty()) {
            return;
        }

        int remaining = Math.max(0, maxFootnoteLines() - (int) Math.rint(footnoteHeight / footnoteLineHeight()));
        while (remaining > 0 && !pendingFootnotes.isEmpty()) {
            PendingFootnote note = pendingFootnotes.removeFirst();
            int count = Math.min(remaining, note.lines().size() - note.offset());
            addFootnoteLines(note.number(), List.copyOf(note.lines().subList(note.offset(), note.offset() + count)), note.offset() > 0, note.bookmarks());
            remaining -= count;
            if (note.offset() + count < note.lines().size()) {
                pendingFootnotes.addFirst(new PendingFootnote(note.number(), note.lines(), note.offset() + count, note.bookmarks()));
            }
        }
    }

    private void addFootnoteLines(int number, List<String> lines, boolean continuation, List<String> bookmarks) {
        pageFootnotes.add(new PageFootnote(number, lines, continuation, bookmarks));
        double height = lines.size() * footnoteLineHeight();
        footnoteHeight += height;
        contentBottom += height;
    }

    private void finishPendingFootnotes() {
        while (!pendingFootnotes.isEmpty()) {
            startPage();
            finishPage();
        }
    }

    private static List<String> wrapFootnote(int number, String text, PdfFontHandle font, double available) {
        String indent = number + ". ";
        double indentWidth = font.measure(indent, FOOTNOTE_FONT_SIZE);
        double limit = Math.max(1, available - indentWidth);
        double spaceWidth = font.measure(" ", FOOTNOTE_FONT_SIZE);
        List<String> lines = new ArrayList<>();
        String[] paragraphs = text.split("\n", -1);
        for (int paragraphIndex = 0; paragraphIndex < paragraphs.length; paragraphIndex++) {
            List<String> paragraphLines = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            double currentWidth = 0.0;
            for (String word : paragraphs[paragraphIndex].split(" ")) {
                if (word.isEmpty()) {
                    continue;
                }
                double wordWidth = font.measure(word, FOOTNOTE_FONT_SIZE);
                if (current.length() > 0 && currentWidth + spaceWidth + wordWidth > limit) {
                    paragraphLines.add(current.toString());
                    current.setLength(0);
                    currentWidth = 0;
                }
                if (wordWidth > limit) {
                    for (String element : textElements(word)) {
                        double elementWidth = font.measure(element, FOOTNOTE_FONT_SIZE);
                        if (current.length() > 0 && currentWidth + elementWidth > limit) {
                            paragraphLines.add(current.toString());
                            current.setLength(0);
                            currentWidth = 0;
                        }
                        current.append(element);
                        currentWidth += elementWidth;
                    }
                    continue;
                }
                if (current.length() > 0) {
                    current.append(' ');
                    currentWidth += spaceWidth;
                }
                current.append(word);
                currentWidth += wordWidth;
            }
            paragraphLines.add(current.toString());
            if (paragraphIndex == 0) {
                paragraphLines.set(0, indent + paragraphLines.get(0));
            }
            lines.addAll(paragraphLines);
        }
        return lines;
    }

    /** The grapheme clusters of a text (C# {@code StringInfo.GetTextElementEnumerator}). */
    static List<String> textElements(String text) {
        List<String> elements = new ArrayList<>();
        BreakIterator iterator = BreakIterator.getCharacterInstance(Locale.ROOT);
        iterator.setText(text);
        int start = iterator.first();
        for (int end = iterator.next(); end != BreakIterator.DONE; start = end, end = iterator.next()) {
            elements.add(text.substring(start, end));
        }
        return elements;
    }

    /** C# {@code TrimEnd('\r')}. */
    static String trimEndCarriageReturns(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '\r') {
            end--;
        }
        return text.substring(0, end);
    }

    private double footnoteLineHeight() {
        return fonts.font(null, false, false).metrics().lineHeightEm() * FOOTNOTE_FONT_SIZE;
    }

    private void drawFootnotes() {
        if (pageFootnotes.isEmpty()) {
            return;
        }
        PdfFontHandle font = fonts.font(null, false, false);
        double lineHeight = footnoteLineHeight();
        double top = contentBottom;
        content.beginArtifact();
        drawLine(contentLeft, top + 4, contentLeft + contentWidth / 3, top + 4, Color.BLACK, 0.5, TextUnderlineStyle.SINGLE);
        double baseline = top - font.metrics().ascentEm() * FOOTNOTE_FONT_SIZE;
        for (PageFootnote note : pageFootnotes) {
            if (!note.continuation() && !note.bookmarks().isEmpty() && noteBookmark != null) {
                noteBookmark.accept(note.bookmarks(), baseline);
            }
            double continuationIndent = font.measure(note.number() + ". ", FOOTNOTE_FONT_SIZE);
            for (int index = 0; index < note.lines().size(); index++) {
                writeLine(font, note.lines().get(index), FOOTNOTE_FONT_SIZE, Color.BLACK, contentLeft + (index == 0 && !note.continuation() ? 0 : continuationIndent),
                        baseline);
                baseline -= lineHeight;
            }
        }
        content.endMarkedContent();
    }

    private void startPage() {
        content = new PdfContentWriter();
        columnIndex = 0;
        contentLeft = fullContentLeft;
        contentWidth = columnWidth;
        footnoteHeight = 0;
        pageFootnotes.clear();
        deferredDraws.clear();
        annotations.clear();
        Cancellation.check();
        if (pageObjects.size() >= maxPages) {
            throw new DocumentValidationException("PDF: the document needs more than " + maxPages + " pages (ResourceLimits.MaxPages).");
        }
        pageListener.accept(pageObjects.size() + 1);
        pageNumber++;
        if (lineNumbering != null && lineNumbering.restart() == LineNumberRestart.NEW_PAGE) {
            lineCounter = 0;
        }
        pageStarted = true;
        pageObject = file.reserveObject();
        structParents = structure.beginPage();
        drawWatermark();
        drawPictureWatermark();
        drawPageFrame();
        drawPageBorders();
        // The bands decide where the body starts and ends on this page (first/even variants may differ in height).
        double[] band = drawHeaderFooter();
        contentTop = band[0];
        contentBottomBase = band[1];
        contentBottom = band[1];
        cursorY = contentTop;
        bandLowest = contentTop;
        reservePendingFootnotes();
    }

    private void finishPage() {
        pageStarted = false;
        // Images in front of the text (OF-B06) are drawn last, so they cover the body text.
        for (Runnable draw : deferredDraws) {
            draw.run();
        }
        deferredDraws.clear();
        drawFootnotes();
        byte[] contentBytes = content.toArray();
        int contentObject = file.reserveObject();
        if (contentBytes.length == 0) {
            file.writeStreamObject(contentObject, new byte[0]);
        } else {
            file.writeStreamObject(contentObject, PdfStreamCompressor.compress(contentBytes), "/Filter /FlateDecode");
        }
        int currentPage = pageObject;

        // Link annotations for the hyperlinks of this page; the first page also holds the signature widget.
        List<Integer> annotationObjects = new ArrayList<>(annotations.size() + 1);
        if (pageObjects.isEmpty() && signatureWidget != null) {
            annotationObjects.add(signatureWidget);
        }
        boolean taggedLinks = annotations.stream().anyMatch(link -> link.structParent() != null);
        for (LinkAnnotation link : annotations) {
            int annotationObject = file.reserveObject();
            if (link.structParent() != null) {
                structure.setTaggedAnnotation(link.structParent(), annotationObject, currentPage);
            }
            file.writeObject(annotationObject, tokens -> tokens.writeDictionary(annotation -> {
                annotation.writeName("Type");
                annotation.writeName("Annot");
                annotation.writeName("Subtype");
                annotation.writeName("Link");
                annotation.writeName("Rect");
                annotation.writeArray(rect -> {
                    rect.writeNumber(link.x1());
                    rect.writeNumber(link.y1());
                    rect.writeNumber(link.x2());
                    rect.writeNumber(link.y2());
                });
                annotation.writeName("Border");
                annotation.writeArray(border -> {
                    border.writeInteger(0);
                    border.writeInteger(0);
                    border.writeInteger(0);
                });
                // Print flag: required for PDF/A and makes the link part of printed output.
                annotation.writeName("F");
                annotation.writeInteger(4);
                if (link.structParent() != null) {
                    // A tagged link describes itself (PDF/UA 7.18.5).
                    annotation.writeName("StructParent");
                    annotation.writeInteger(link.structParent());
                    annotation.writeName("Contents");
                    annotation.writeLiteralString(link.target().startsWith("#") ? "Link to " + link.target().substring(1) : link.target());
                }
                if (link.target().startsWith("#") && link.target().length() > 1) {
                    // An internal target is a bookmark: a named destination of this document.
                    annotation.writeName("Dest");
                    annotation.writeLiteralString(link.target().substring(1));
                } else {
                    annotation.writeName("A");
                    annotation.writeDictionary(action -> {
                        action.writeName("S");
                        action.writeName("URI");
                        action.writeName("URI");
                        action.writeLiteralString(PdfTextString.toAsciiUri(link.target()).getBytes(StandardCharsets.US_ASCII));
                    });
                }
            }));
            annotationObjects.add(annotationObject);
        }

        // OF-F01: sticky notes, highlights, stamps and free text boxes of this page.
        for (PdfAnnotation annotation : pdfAnnotations) {
            if (annotation.page() == pageNumber) {
                annotationObjects.add(writeAnnotation(annotation));
            }
        }
        for (PdfAnnotation comment : pageComments) {
            annotationObjects.add(writeAnnotation(comment.withPage(pageNumber)));
        }
        pageComments.clear();

        // ADR-0024: the widgets of the form fields of this page.
        for (Widget widget : widgets) {
            PdfStructureTree.Annotation tag = widget.tag();
            Integer formWidget = forms != null
                    ? forms.writeWidget(widget.field(), widget.x(), widget.y(), widget.width(), widget.height(), currentPage, tag.key(), widget.inBand())
                    : null;
            if (formWidget != null) {
                annotationObjects.add(formWidget);
                structure.setReference(tag.element(), formWidget, currentPage);
            } else {
                structure.remove(tag.element(), tag.key());
            }
        }
        widgets.clear();

        file.writeObject(currentPage, tokens -> tokens.writeDictionary(page -> {
            page.writeName("Type");
            page.writeName("Page");
            page.writeName("Parent");
            page.writeReference(pagesObject);
            page.writeName("Resources");
            resources.writePage(page, contentBytes);
            page.writeName("MediaBox");
            page.writeArray(mediaBox -> {
                mediaBox.writeInteger(0);
                mediaBox.writeInteger(0);
                mediaBox.writeNumber(pageWidth);
                mediaBox.writeNumber(pageHeight);
            });
            page.writeName("StructParents");
            page.writeInteger(structParents);
            if (taggedLinks) {
                // Annotations in the order of the structure (PDF/UA 7.18.3).
                page.writeName("Tabs");
                page.writeName("S");
            }
            page.writeName("Contents");
            page.writeReference(contentObject);
            if (!annotationObjects.isEmpty()) {
                page.writeName("Annots");
                page.writeArray(annots -> annotationObjects.forEach(annots::writeReference));
            }
        }));
        pageObjects.add(currentPage);
    }

    private int writeAnnotation(PdfAnnotation annotation) {
        int objectNumber = file.reserveObject();
        Integer appearance = writeAnnotationAppearances ? writeAnnotationAppearance(annotation) : null;
        String subtype = switch (annotation.kind()) {
            case HIGHLIGHT -> "Highlight";
            case STAMP -> "Stamp";
            case FREE_TEXT -> "FreeText";
            default -> "Text";
        };
        file.writeObject(objectNumber, tokens -> tokens.writeDictionary(annot -> {
            annot.writeName("Type");
            annot.writeName("Annot");
            annot.writeName("Subtype");
            annot.writeName(subtype);
            annot.writeName("Rect");
            annot.writeArray(rect -> {
                rect.writeNumber(annotation.x());
                rect.writeNumber(annotation.y());
                rect.writeNumber(annotation.x() + annotation.width());
                rect.writeNumber(annotation.y() + annotation.height());
            });
            // Print flag: the annotation belongs to the printed output (required for PDF/A).
            annot.writeName("F");
            annot.writeInteger(4);
            if (annotation.color() != null) {
                Color color = annotation.color();
                annot.writeName("C");
                annot.writeArray(components -> {
                    components.writeNumber(color.red() / 255.0);
                    components.writeNumber(color.green() / 255.0);
                    components.writeNumber(color.blue() / 255.0);
                });
            }
            // Required by the annotation types: without them a viewer draws nothing.
            if (annotation.kind() == PdfAnnotationKind.HIGHLIGHT) {
                double left = annotation.x();
                double bottom = annotation.y();
                double right = annotation.x() + annotation.width();
                double top = annotation.y() + annotation.height();
                annot.writeName("QuadPoints");
                annot.writeArray(points -> {
                    for (double value : new double[] {left, top, right, top, left, bottom, right, bottom}) {
                        points.writeNumber(value);
                    }
                });
            } else if (annotation.kind() == PdfAnnotationKind.FREE_TEXT) {
                annot.writeName("DA");
                annot.writeLiteralString("0 g /Helv 10 Tf");
            }
            if (appearance != null) {
                annot.writeName("AP");
                annot.writeDictionary(entries -> {
                    entries.writeName("N");
                    entries.writeReference(appearance);
                });
            }
            writeAnnotationText(annot, "T", annotation.author());
            writeAnnotationText(annot, "Subj", annotation.subject());
            writeAnnotationText(annot, "Contents", annotation.content());
            if ((annotation.kind() == PdfAnnotationKind.TEXT || annotation.kind() == PdfAnnotationKind.STAMP) && annotation.icon() != null
                    && !annotation.icon().isEmpty()) {
                annot.writeName("Name");
                annot.writeName(pdfAnnotationName(annotation.icon()));
            }
        }));
        return objectNumber;
    }

    private int writeAnnotationAppearance(PdfAnnotation annotation) {
        double width = annotation.width();
        double height = annotation.height();
        Color color = annotation.color() != null ? annotation.color() : new Color(255, 255, 0);
        PdfContentWriter appearance = new PdfContentWriter();
        switch (annotation.kind()) {
            case HIGHLIGHT, TEXT -> appearance.fillRectangle(0, 0, width, height, color);
            default -> {
                final double fontSize = 10;
                if (annotation.kind() == PdfAnnotationKind.STAMP) {
                    appearance.strokeRectangle(0.5, 0.5, Math.max(0, width - 1), Math.max(0, height - 1), annotation.color() != null ? annotation.color() : Color.BLACK, 1);
                }
                // shortcut: only explicit line breaks, no wrapping; wrap with the block renderer when long texts are needed.
                PdfFontHandle font = fonts.font(null, false, false);
                double y = height - (font.metrics().ascentEm() * fontSize) - 2;
                String text = annotation.content() != null ? annotation.content() : annotation.icon() != null ? annotation.icon() : "";
                for (String line : text.split("\n", -1)) {
                    writeLineTo(appearance, font, trimEndCarriageReturns(line), fontSize, Color.BLACK, 3, y, 0, 100, null);
                    y -= font.metrics().lineHeightEm() * fontSize;
                }
            }
        }
        // Multiply keeps the marked text readable.
        boolean multiply = annotation.kind() == PdfAnnotationKind.HIGHLIGHT;
        int form = file.reserveObject();
        String box = "/Type /XObject /Subtype /Form /BBox [0 0 " + NetFormat.fixed(width, 3) + " " + NetFormat.fixed(height, 3) + "] ";
        byte[] bytes = appearance.toArray();
        if (multiply) {
            byte[] prefix = "/M gs\n".getBytes(StandardCharsets.US_ASCII);
            byte[] joined = new byte[prefix.length + bytes.length];
            System.arraycopy(prefix, 0, joined, 0, prefix.length);
            System.arraycopy(bytes, 0, joined, prefix.length, bytes.length);
            bytes = joined;
        }
        file.writeStreamObject(form, bytes,
                box + (multiply ? "/Resources << /ExtGState << /M << /Type /ExtGState /BM /Multiply >> >> >>" : "/Resources " + resourcesObject + " 0 R"));
        return form;
    }

    private static void writeAnnotationText(PdfTokenWriter tokens, String key, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        tokens.writeName(key);
        tokens.writeHexString(PdfTextString.toUtf16Be(value));
    }

    /** A PDF name with every character outside [A-Za-z0-9-_+] written as #XX. */
    static String pdfAnnotationName(String name) {
        StringBuilder builder = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char character = name.charAt(i);
            if ((character >= 'A' && character <= 'Z') || (character >= 'a' && character <= 'z') || (character >= '0' && character <= '9') || character == '-'
                    || character == '_' || character == '+') {
                builder.append(character);
            } else {
                builder.append('#').append(String.format("%02X", (int) character));
            }
        }
        return builder.toString();
    }

    /** {top, bottom} of the body after drawing the header and footer bands of this page. */
    private double[] drawHeaderFooter() {
        double marginTop = section.margins().top().points();
        double marginBottom = section.margins().bottom().points();
        double top = pageHeight - marginTop;
        double bottom = marginBottom;
        boolean isFirst = pageNumber == sectionStartPage;
        boolean isEven = displayPageNumber() % 2 == 0;
        HeaderFooter headerBand = selectBand(header, firstHeader, evenHeader, isFirst, isEven);
        HeaderFooter footerBand = selectBand(footer, firstFooter, evenFooter, isFirst, isEven);
        double maxHeight = pageHeight * MAX_BAND_SHARE;
        if (headerBand != null && !headerBand.blocks().isEmpty()) {
            double distance = (section.headerDistance() != null ? section.headerDistance() : Typography.HEADER_FOOTER_DISTANCE).points();
            double bandTop = pageHeight - distance;
            double height = renderBand(headerBand, bandTop, maxHeight, false);
            if (section.headerPushesBody()) {
                top = Math.min(top, bandTop - height);
            }
        }
        if (footerBand != null && !footerBand.blocks().isEmpty()) {
            // The footer grows upward from its distance: measure first, then draw.
            double distance = (section.footerDistance() != null ? section.footerDistance() : Typography.HEADER_FOOTER_DISTANCE).points();
            double height = renderBand(footerBand, distance + maxHeight, maxHeight, true);
            renderBand(footerBand, distance + height, maxHeight, false);
            bottom = Math.max(bottom, distance + height);
        }
        return new double[] {top, bottom};
    }

    private double renderBand(HeaderFooter band, double top, double maxHeight, boolean measureOnly) {
        if (bandRenderer == null) {
            return 0;
        }
        // A band without page-dependent content looks the same on every page: lay it out once.
        boolean cacheable = isPageIndependent(band);
        BandKey key = new BandKey(top, maxHeight, measureOnly, fullContentLeft, fullContentWidth, pageHeight);
        if (cacheable && bandCache.containsKey(band)) {
            BandCacheEntry hit = bandCache.get(band).stream().filter(entry -> entry.key().equals(key)).findFirst().orElse(null);
            if (hit != null && hit.bytes() != null) {
                if (!measureOnly) {
                    content.appendBytes(hit.bytes());
                    annotations.addAll(hit.links());
                    replayWidgets(hit.widgets());
                }
                return hit.height();
            }
        }
        PdfContentWriter outer = content;
        if (cacheable && !measureOnly) {
            content = new PdfContentWriter();
        }
        double height;
        byte[] drawn = new byte[0];
        int firstLink = annotations.size();
        int firstWidget = widgets.size();
        try {
            height = renderBandCore(band, top, maxHeight, measureOnly, bandRenderer);
            if (cacheable && !measureOnly) {
                drawn = content.toArray();
            }
        } finally {
            content = outer;
        }
        if (cacheable) {
            content.appendBytes(measureOnly ? new byte[0] : drawn);
            // The links of the band (no structure element: a band is an artifact) are added again with its bytes, and its
            // form fields get a widget on each page, tagged where the page's reading order stands.
            bandCache.computeIfAbsent(band, ignored -> new ArrayList<>()).add(new BandCacheEntry(key, drawn, height,
                    List.copyOf(annotations.subList(firstLink, annotations.size())), List.copyOf(widgets.subList(firstWidget, widgets.size()))));
        }
        return height;
    }

    private void replayWidgets(List<Widget> items) {
        boolean wasInBand = inBand;
        inBand = true;
        try {
            for (Widget widget : items) {
                addFormWidget(widget.field(), widget.x(), widget.y(), widget.width(), widget.height());
            }
        } finally {
            inBand = wasInBand;
        }
    }

    /** PAGE, NUMPAGES and SECTIONPAGES change with the page or the pass; SEQ counts on. */
    private static boolean isPageDependentField(String instruction) {
        String upper = instruction.toUpperCase(java.util.Locale.ROOT);
        return upper.contains("PAGE") || upper.contains("SEQ");
    }

    private static boolean inlinesIndependent(List<Inline> inlines) {
        return inlines.stream().allMatch(inline -> switch (inline) {
            case com.maganati.reglet.Hyperlink link -> inlinesIndependent(link.inlines());
            case com.maganati.reglet.Field field -> field.result() != null || !isPageDependentField(field.instruction());
            default -> inline instanceof Comment || inline instanceof com.maganati.reglet.CommentEnd || inline instanceof TextRun
                    || inline instanceof Footnote || inline instanceof AlignmentTab || inline instanceof IndexEntry || inline instanceof DateField
                    || inline instanceof DocPropertyField || inline instanceof DocVariableField || inline instanceof com.maganati.reglet.PageCountField
                    || inline instanceof com.maganati.reglet.PageRefField || inline instanceof com.maganati.reglet.Bookmark
                    || inline instanceof com.maganati.reglet.BookmarkEnd || inline instanceof com.maganati.reglet.InlineImage
                    || inline instanceof com.maganati.reglet.TrackedChange || inline instanceof com.maganati.reglet.TrackedChangeEnd;
        });
    }

    private static boolean blocksIndependent(List<Block> blocks) {
        for (Block block : blocks) {
            boolean independent = switch (block) {
                case Paragraph paragraph -> inlinesIndependent(paragraph.inlines());
                case Heading heading -> inlinesIndependent(heading.inlines());
                case ListBlock list -> {
                    List<Block> children = new ArrayList<>();
                    for (ListItem item : list.items()) {
                        children.addAll(item.blocks());
                    }
                    yield blocksIndependent(children);
                }
                case TableBlock table -> {
                    List<Block> children = new ArrayList<>();
                    for (TableRow row : table.rows()) {
                        for (TableCell cell : row.cells()) {
                            children.addAll(cell.blocks());
                        }
                    }
                    yield blocksIndependent(children);
                }
                case ImageBlock image -> true;
                case Chart chart -> true;
                case FormField field -> true;
                case com.maganati.reglet.PageBreak pageBreak -> true;
                case com.maganati.reglet.ColumnBreak columnBreak -> true;
                case com.maganati.reglet.TableOfContents toc -> true;
                case com.maganati.reglet.TableOfFigures figures -> true;
                case com.maganati.reglet.AlphabeticalIndex index -> true;
                default -> false;
            };
            if (!independent) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a band draws the same on every page of a layout pass: text, images, charts, links and form fields (cached
     * with the bytes and added again), comments, bookmarks, and fields of constant value; not page numbers, SECTIONPAGES or
     * SEQ. Blocks a band does not draw (breaks, tables of contents and indexes) do not count.
     */
    private static boolean isPageIndependent(HeaderFooter band) {
        return blocksIndependent(band.blocks());
    }

    private double renderBandCore(HeaderFooter band, double top, double maxHeight, boolean measureOnly, Function<List<Block>, Double> render) {
        PdfContentWriter saved = content;
        double cursor = cursorY;
        double left = contentLeft;
        double width = contentWidth;
        double savedTop = contentTop;
        double savedBottom = contentBottom;
        if (measureOnly) {
            content = new PdfContentWriter();
        }
        inBand = true;
        suppressAnnotations = measureOnly;
        bandMaxHeight = maxHeight;
        cursorY = top;
        contentTop = top;
        contentBottom = Double.NEGATIVE_INFINITY;
        contentLeft = fullContentLeft;
        contentWidth = fullContentWidth;
        double height;
        try {
            content.beginArtifact();
            beginClip(0, top - maxHeight, pageWidth, maxHeight);
            height = render.apply(band.blocks());
            endClip();
            content.endMarkedContent();
        } finally {
            inBand = false;
            suppressAnnotations = false;
            content = saved;
            cursorY = cursor;
            contentLeft = left;
            contentWidth = width;
            contentTop = savedTop;
            contentBottom = savedBottom;
        }
        if (height > maxHeight + 1e-6 && !measureOnly && decoration != null) {
            decoration.handler().report("PDF: a header or footer is taller than a third of the page and is cut off.");
        }
        return Math.min(Math.max(0, height), maxHeight);
    }

    private static HeaderFooter selectBand(HeaderFooter defaultBand, HeaderFooter firstBand, HeaderFooter evenBand, boolean isFirst, boolean isEven) {
        // "First Page" applies only if a First variant exists (like w:titlePg); even pages only with an Even variant.
        if (isFirst && firstBand != null) {
            return firstBand;
        }
        if (isEven && evenBand != null) {
            return evenBand;
        }
        return defaultBand;
    }

    private void drawWatermark() {
        if (decoration == null || decoration.template() == null || decoration.template().watermark() == null || decoration.watermarkExtGState() == null) {
            return;
        }
        Watermark watermark = decoration.template().watermark();
        PdfFontHandle font = fonts.font(null, false, false);
        if (!font.canEncode(watermark.text())) {
            decoration.handler().report("PDF: characters outside WinAnsi in the watermark are replaced with '?'.");
        }
        double size = watermark.fontSize().points();
        double width = font.measure(watermark.text(), size);
        double radians = watermark.rotation() * Math.PI / 180.0;
        double cos = Math.cos(radians);
        double sin = Math.sin(radians);
        // Decorative: marked as an artifact so that screen readers do not read it (phase Q).
        content.beginArtifact();
        content.saveState();
        content.setExtGState(decoration.watermarkExtGState());
        content.setFillColor(watermark.color());
        content.concatMatrix(cos, sin, -sin, cos, pageWidth / 2, pageHeight / 2);
        content.beginText();
        content.setFont(font.resourceName(), size);
        content.moveText(-width / 2, -size * 0.35);
        content.showText(font.encode(watermark.text()));
        content.endText();
        content.restoreState();
        content.endMarkedContent();
    }

    private void drawPictureWatermark() {
        if (decoration == null || decoration.pictureWatermark() == null || decoration.pictureWatermarkExtGState() == null) {
            return;
        }
        PdfPictureWatermark watermark = decoration.pictureWatermark();
        double[] size = watermarkSize(watermark);
        if (size[0] <= 0 || size[1] <= 0) {
            return;
        }
        double x = (pageWidth - size[0]) / 2 + watermark.offsetX();
        double y = (pageHeight - size[1]) / 2 + watermark.offsetY();
        content.beginArtifact();
        content.saveState();
        content.setExtGState(decoration.pictureWatermarkExtGState());
        content.drawImage(watermark.resourceName(), size[0], size[1], x, y);
        content.restoreState();
        content.endMarkedContent();
    }

    private double[] watermarkSize(PdfPictureWatermark watermark) {
        double naturalWidth = watermark.naturalWidth();
        double naturalHeight = watermark.naturalHeight();
        if (naturalWidth <= 0 || naturalHeight <= 0) {
            return new double[] {0, 0};
        }
        double ratio = naturalHeight / naturalWidth;
        Length width = watermark.width();
        Length height = watermark.height();
        if (width != null && height != null) {
            // Both sides are given: the image is scaled into the box without distortion.
            double scale = Math.min(width.points() / naturalWidth, height.points() / naturalHeight);
            return new double[] {naturalWidth * scale, naturalHeight * scale};
        }
        if (width != null) {
            return new double[] {width.points(), width.points() * ratio};
        }
        if (height != null) {
            return new double[] {height.points() / ratio, height.points()};
        }
        double half = pageWidth / 2;
        return new double[] {half, half * ratio};
    }

    private void drawPageFrame() {
        if (decoration == null || decoration.template() == null || decoration.template().pageFrame() == null) {
            return;
        }
        PageFrame frame = decoration.template().pageFrame();
        double inset = frame.inset().points();
        double width = pageWidth - 2 * inset;
        double height = pageHeight - 2 * inset;
        if (width <= 0 || height <= 0) {
            return;
        }
        content.beginArtifact();
        content.strokeRectangle(inset, inset, width, height, frame.color(), frame.width().points());
        content.endMarkedContent();
    }

    private void drawPageBorders() {
        if (pageBorders == null || pageBorders.isEmpty()) {
            return;
        }
        PageBorders borders = pageBorders;
        double offset = (borders.offset() != null ? borders.offset() : Length.fromPoints(24)).points();
        double left = section.margins().left().points() - offset;
        double right = pageWidth - section.margins().right().points() + offset;
        double bottom = section.margins().bottom().points() - offset;
        double top = pageHeight - section.margins().top().points() + offset;
        if (right <= left || top <= bottom) {
            return;
        }
        content.beginArtifact();
        strokeBorder(borders.bottom(), left, bottom, right, bottom);
        strokeBorder(borders.top(), left, top, right, top);
        strokeBorder(borders.left(), left, bottom, left, top);
        strokeBorder(borders.right(), right, bottom, right, top);
        content.endMarkedContent();
    }

    private void strokeBorder(ParagraphBorder border, double x1, double y1, double x2, double y2) {
        if (border != null) {
            content.strokeLine(x1, y1, x2, y2, border.color(), border.width().points(), underlineStyle(border.style()));
        }
    }

    private static TextUnderlineStyle underlineStyle(BorderStyle style) {
        return switch (style) {
            case NONE -> TextUnderlineStyle.NONE;
            case DOUBLE -> TextUnderlineStyle.DOUBLE;
            case DOTTED -> TextUnderlineStyle.DOTTED;
            case DASHED -> TextUnderlineStyle.DASHED;
            default -> TextUnderlineStyle.SINGLE;
        };
    }
}
