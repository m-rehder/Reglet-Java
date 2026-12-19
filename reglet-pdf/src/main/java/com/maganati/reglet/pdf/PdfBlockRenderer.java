package com.maganati.reglet.pdf;

import com.maganati.reglet.AlphabeticalIndex;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BorderStyle;
import com.maganati.reglet.CharacterStyle;
import com.maganati.reglet.Chart;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.Comment;
import com.maganati.reglet.DateField;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.EmbeddedObject;
import com.maganati.reglet.Equation;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HorizontalAnchor;
import com.maganati.reglet.HorizontalFloatAlignment;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.HyphenationPatterns;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageCrop;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.LineSpacing;
import com.maganati.reglet.LineSpacingRule;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.ListSuffix;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphBorders;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TabStop;
import com.maganati.reglet.TabStopAlignment;
import com.maganati.reglet.TabStopLeader;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableOfContents;
import com.maganati.reglet.TableOfFigures;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TableRowHeightRule;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.TextUnderlineStyle;
import com.maganati.reglet.Typography;
import com.maganati.reglet.VerticalAnchor;
import com.maganati.reglet.VerticalFloatAlignment;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.CanvasBlock;
import com.maganati.reglet.internal.DatePicture;
import com.maganati.reglet.internal.DiagramLayout;
import com.maganati.reglet.internal.FigureIndexScan;
import com.maganati.reglet.internal.FloatPlacement;
import com.maganati.reglet.internal.HeadingScan;
import com.maganati.reglet.internal.ImageLayout;
import com.maganati.reglet.internal.ListIndents;
import com.maganati.reglet.internal.ListNumbers;
import com.maganati.reglet.internal.MathLayout;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.NumberingLookup;
import com.maganati.reglet.internal.ParagraphSpacing;
import com.maganati.reglet.internal.ParagraphStyleResolver;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.RunFormatResolver;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.pdf.internal.PdfFontMetrics;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.DoubleSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Lays out the blocks of the model on the pages of a {@link PdfPageRenderer}: paragraphs (wrapping, justification, tabs,
 * bidi, footnotes, widow control), headings, lists, tables, images, shapes, charts, diagrams, equations, form fields and
 * the generated lists (table of contents, figures, index).
 */
final class PdfBlockRenderer {
    private static final double SUPERSCRIPT_SHIFT_FACTOR = 0.33;
    private static final double SUBSCRIPT_SHIFT_FACTOR = 0.15;
    private static final double SMALL_CAPS_SIZE_FACTOR = 0.8;
    private static final double STRIKETHROUGH_POSITION_FACTOR = 0.3;
    private static final double UNDERLINE_POSITION_FACTOR = 0.1;
    private static final double UNDERLINE_THICKNESS_FACTOR = 0.05;
    private static final double MIN_TAB_GAP_EM = 0.25;
    private static final int MAX_NESTED_TABLE_DEPTH = 4;
    private static final ParagraphBorder DEFAULT_TABLE_BORDER = new ParagraphBorder(BorderStyle.SINGLE, Typography.TABLE_BORDER_WIDTH, Color.BLACK);

    /** A heading of the document: level and plain text. */
    record HeadingEntry(int level, String text) {}

    private record OutlineHeading(int level, String title, int page, double y) {}

    private record Endnote(int number, String text, List<String> bookmarks) {}

    private record ListCounter(String name, int level) {}

    /** Draws something into a box: width, height, x, y. */
    @FunctionalInterface
    private interface BoxDrawer {
        void draw(double width, double height, double x, double y);
    }

    private record Margins(double left, double right) {}

    private record FloatZone(double left, double right, double top, double bottom, boolean leftSide, int page, ImageContour contour) {
        Margins extents(double lineTop, double lineBottom) {
            if (contour == null) {
                return new Margins(left, right);
            }
            // The page grows downwards: top is above bottom.
            double height = top - bottom;
            if (height <= 0) {
                return new Margins(left, right);
            }
            double[] extent = contour.extents((top - lineTop) / height, (top - lineBottom) / height);
            if (extent[1] <= extent[0]) {
                return new Margins(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY); // no visible image here
            }
            return new Margins(left + (extent[0] * (right - left)), left + (extent[1] * (right - left)));
        }
    }

    private final PdfPageRenderer page;
    private final Map<ImageBlock, SvgDrawing> vectorDrawings = new IdentityHashMap<>();

    /** One picture an object, so that its drawing is converted once however often the object is laid out. */
    private final Map<EmbeddedObject, ImageBlock> previews = new IdentityHashMap<>();
    private final PdfImageManager images;
    private final PdfOutline outline;
    private final List<HeadingEntry> headings;
    private final List<Integer> tocPages;
    private final List<Integer> collectedPages;
    private final PdfFieldContext fields;
    private final HyphenationPatterns hyphenation;
    private final boolean band;
    private final boolean applyDefaults;
    private int headingIndex;
    private final TreeMap<Integer, OutlineHeading> outlineHeadings = new TreeMap<>();
    private boolean repeatingTableHeader;
    private final UnsupportedFeatureHandler handler;
    private final ParagraphSpacing spacing = new ParagraphSpacing();
    private DocumentDefaults defaults = DocumentDefaults.DEFAULT;
    private final NumberingLookup numbering;
    private List<CharacterStyle> characterStyles = List.of();
    private List<ParagraphStyle> paragraphStyles = List.of();
    private List<ParagraphStyle> sourceStyles = List.of();
    private int footnoteNumber;
    private int endnoteNumber;
    private final List<Endnote> endnotes = new ArrayList<>();
    private final Map<Integer, List<String>> noteBookmarks = new HashMap<>();
    private final List<FloatZone> floatZones = new ArrayList<>();
    private final Map<ListCounter, Integer> listNumbers = new HashMap<>();
    private double trailingSpace;
    private double lastAfter;
    private double carriedAfter;
    private double tableIndent;

    PdfBlockRenderer(PdfPageRenderer page, PdfImageManager images, UnsupportedFeatureHandler handler, PdfOutline outline, List<HeadingEntry> headings,
            NumberingLookup numbering, List<Integer> tocPages, List<Integer> collectedPages, PdfFieldContext fields, HyphenationPatterns hyphenation,
            boolean band, boolean applyDefaults) {
        this.page = Objects.requireNonNull(page, "page");
        this.numbering = Objects.requireNonNull(numbering, "numbering");
        this.images = Objects.requireNonNull(images, "images");
        this.handler = Objects.requireNonNull(handler, "handler");
        this.outline = Objects.requireNonNull(outline, "outline");
        this.headings = Objects.requireNonNull(headings, "headings");
        this.tocPages = tocPages;
        this.collectedPages = collectedPages;
        this.fields = fields != null ? fields : new PdfFieldContext(new com.maganati.reglet.DocumentMetadata(), null, null);
        this.hyphenation = hyphenation;
        this.band = band;
        this.applyDefaults = applyDefaults;
        page.noteBookmark = (names, baseline) -> {
            for (String name : names) {
                this.outline.addBookmark(name, this.page.currentPageObject(), baseline);
                this.fields.recordBookmark(name, this.page.displayPageNumber());
            }
        };
    }

    void render(List<Block> blocks, DocumentDefaults defaults, List<CharacterStyle> characterStyles, List<ParagraphStyle> paragraphStyles,
            List<ParagraphStyle> sourceStyles) {
        Objects.requireNonNull(blocks, "blocks");
        this.defaults = Objects.requireNonNull(defaults, "defaults");
        this.characterStyles = characterStyles;
        this.paragraphStyles = paragraphStyles;
        this.sourceStyles = sourceStyles;
        for (int index = 0; index < blocks.size(); index++) {
            Cancellation.check();
            carriedAfter = lastAfter;
            lastAfter = 0;
            renderBlock(blocks.get(index), 0, 0, index + 1 < blocks.size() ? blocks.get(index + 1) : null);
            if (!(blocks.get(index) instanceof Paragraph || blocks.get(index) instanceof Heading)) {
                lastAfter = 0;
            }
        }
    }

    double renderBand(List<Block> blocks, DocumentDefaults defaults, List<ParagraphStyle> paragraphStyles, List<ParagraphStyle> sourceStyles) {
        Objects.requireNonNull(blocks, "blocks");
        this.defaults = Objects.requireNonNull(defaults, "defaults");
        this.paragraphStyles = paragraphStyles;
        this.sourceStyles = sourceStyles;
        floatZones.clear();
        double top = page.cursorY();
        for (int index = 0; index < blocks.size(); index++) {
            // The band is clipped there: the blocks below it would be laid out on every page for nothing.
            if (top - page.cursorY() > page.bandMaxHeight()) {
                break;
            }
            trailingSpace = 0;
            carriedAfter = lastAfter;
            lastAfter = 0;
            renderBlock(blocks.get(index), 0, 0, index + 1 < blocks.size() ? blocks.get(index + 1) : null);
            if (!(blocks.get(index) instanceof Paragraph || blocks.get(index) instanceof Heading)) {
                lastAfter = 0;
            }
        }
        // A floating image (a logo beside the address) can reach below the last text line.
        double bottom = page.cursorY() + trailingSpace;
        if (!floatZones.isEmpty()) {
            for (FloatZone zone : floatZones) {
                bottom = Math.min(bottom, zone.bottom());
            }
            floatZones.clear();
        }
        return top - bottom;
    }

    private void renderAnchorParagraph(ImageWrap wrap, double indent, int listLevel, Block next) {
        if (wrap != ImageWrap.NONE) {
            renderBlock(new Paragraph(List.of()), indent, listLevel, next);
        }
    }

    private void renderBlock(Block block, double indent, int listLevel, Block next) {
        if (band && (block instanceof PageBreak || block instanceof ColumnBreak || block instanceof TableOfContents || block instanceof TableOfFigures
                || block instanceof AlphabeticalIndex)) {
            handler.report("PDF: " + block.getClass().getSimpleName() + " in a header or footer is not rendered.");
            return;
        }
        switch (block) {
            case Paragraph paragraph -> {
                ParagraphStyle style = styleOf(paragraph);
                new ParagraphLayout(style, paragraph.inlines(), null, indent).compact(spacing.isCompact(paragraph))
                        .keepWithNext(Boolean.TRUE.equals(style.keepWithNext()) ? firstLineHeight(next) : 0).render();
            }
            case Heading heading -> renderHeading(heading, indent, null, firstLineHeight(next));
            case ListBlock list -> renderList(list, listLevel);
            case TableBlock table -> renderTable(table);
            case PageBreak pageBreak -> page.newPageByBreak();
            case ColumnBreak columnBreak -> page.nextColumnByBreak();
            case ImageBlock image -> {
                renderImage(image, indent);
                if (image.takesAnchorLine()) {
                    renderAnchorParagraph(image.wrap(), indent, listLevel, next);
                }
            }
            case CanvasBlock canvas when canvas.drawing() instanceof PdfCanvasPage canvasPage -> canvasPage.render(page, images, (name, y) -> outline.addBookmark(name, page.currentPageObject(), y));
            case EmbeddedObject embedded -> {
                ImageBlock previewImage = previewImage(embedded);
                if (previewImage != null) {
                    renderImage(previewImage, indent);
                }
            }
            case TableOfContents toc -> renderTableOfContents(toc);
            case TableOfFigures figures -> renderTableOfFigures(figures);
            case AlphabeticalIndex index -> renderAlphabeticalIndex(index);
            case DrawingShape shape -> {
                renderShape(shape, indent);
                renderAnchorParagraph(shape.wrap(), indent, listLevel, next);
            }
            case FormField field -> renderFormField(field, indent);
            case Chart chart -> renderChart(chart, indent);
            case ShapeGroup group -> {
                renderShapeGroup(group, indent);
                renderAnchorParagraph(group.wrap(), indent, listLevel, next);
            }
            case Equation equation -> renderEquation(equation, indent);
            default -> {
            }
        }
    }

    private void renderEquation(Equation equation, double indent) {
        double gap = Math.min(6, page.contentHeight() / 10);
        MathLayout.Box box = page.mathLayout().layout(equation.root(), defaults.fontSize().points());
        double available = Math.max(1, page.contentWidth() - indent);
        double scale = Math.min(1, Math.min(available / Math.max(1, box.width), Math.max(1, page.contentHeight() - gap) / Math.max(1, box.height())));
        double width = box.width * scale;
        double x = page.contentLeft() + indent + switch (equation.alignment()) {
            case LEFT -> 0;
            case RIGHT -> available - width;
            case null, default -> (available - width) / 2;
        };
        reportMissingMathGlyphs(box);
        page.ensureSpace(box.height() * scale + gap);
        page.beginStructure("Formula", equation.altText());
        page.drawMath(box, x, page.cursorY() - box.ascent * scale, scale);
        page.endStructure();
        page.advance(box.height() * scale + gap);
    }

    /**
     * A diagram (ADR-0030) or a positioned area (ADR-0048) in the text flow: its shapes at their positions in a
     * reserved area, scaled down to fit the page, text included. A diagram is a figure followed by a small space; an
     * area takes exactly its height.
     */
    private void renderShapeGroup(ShapeGroup group, double indent) {
        if (group.wrap() != ImageWrap.NONE) {
            renderFloating(group.wrap(), group.placement(), group.altText(), null, () -> null, group.width().points(), group.height().points(),
                    (width, height, x, y) -> drawShapeGroup(group, Math.min(1, width / group.width().points()), x, y + height), group.isFigure() ? "Figure" : "Div");
            return;
        }

        double gap = group.isFigure() ? Math.min(6, page.contentHeight() / 10) : 0;
        double scale = Math.min(1, Math.min(Math.max(1, page.contentWidth() - indent) / group.width().points(),
                Math.max(1, page.contentHeight() - gap) / group.height().points()));
        double height = group.height().points() * scale;
        page.ensureSpace(height + gap);
        double left = page.contentLeft() + indent;
        double top = page.cursorY();
        page.beginStructure(group.isFigure() ? "Figure" : "Div", group.altText());
        drawShapeGroup(group, scale, left, top);
        page.endStructure();
        page.advance(height + gap);
    }

    /** The shapes of a diagram or area at their positions below the top-left corner, scaled (text included). */
    private void drawShapeGroup(ShapeGroup group, double scale, double left, double top) {
        double inset = group.isFigure() ? 4 * scale : 0;
        for (PlacedShape placed : DiagramLayout.scale(group.shapes(), scale)) {
            double width = placed.shape().width().points();
            double shapeHeight = placed.shape().height().points();
            double x = left + placed.x().points();
            double y = top - placed.y().points() - shapeHeight;
            drawTurnedShape(placed.shape(), width, shapeHeight, x, y, inset);
        }
    }

    /** A shape with its text, turned about its centre; (x, y) is the lower left corner of the unturned box. */
    private void drawTurnedShape(DrawingShape shape, double width, double height, double x, double y, double inset) {
        if (shape.rotation() != 0) {
            page.beginRotation(x + width / 2, y + height / 2, shape.rotation());
        }
        page.drawShape(shape, width, height, x, y);
        if (shape.kind() == ShapeKind.TEXT_BOX && shape.textInsets() != null) {
            // The insets of the box, shrunk with a box drawn smaller; the text is laid out in what is left.
            com.maganati.reglet.PageMargins insets = shape.textInsets();
            double scale = shape.width().points() > 0 ? width / shape.width().points() : 1;
            double left = insets.left().points() * scale;
            double right = insets.right().points() * scale;
            double top = insets.top().points() * scale;
            double bottom = insets.bottom().points() * scale;
            drawTextBoxContent(shape.content(), Math.max(1, width - left - right), Math.max(1, height - top - bottom), x + left, y + bottom, 0);
        } else if (shape.kind() == ShapeKind.TEXT_BOX) {
            drawTextBoxContent(shape.content(), width, height, x, y, inset);
        } else if (shape.content() != null) {
            // The label of a line, as wide as its longest line, aligned in the box as LibreOffice aligns it (also on a bent
            // connector); its offsets shrink with a shape drawn smaller.
            double[] label = measureLabel(shape.content(), 2);
            double scale = shape.width().points() > 0 ? width / shape.width().points() : shape.height().points() > 0 ? height / shape.height().points() : 1;
            double left = x + shape.labelOffsetX().points() * scale + switch (shape.labelHorizontalAlignment()) {
                case LEFT -> 0;
                case RIGHT -> width - label[0];
                default -> (width - label[0]) / 2;
            };
            double bottom = y - shape.labelOffsetY().points() * scale + switch (shape.labelVerticalAlignment()) {
                case TOP -> height - label[1];
                case BOTTOM -> 0;
                default -> (height - label[1]) / 2;
            };
            drawTextBoxContent(shape.content(), label[0], label[1], left, bottom, 2);
        }
        if (shape.rotation() != 0) {
            page.endRotation();
        }
    }

    private void reportMissingMathGlyphs(MathLayout.Box box) {
        for (MathLayout.Item item : box.items) {
            if (item instanceof MathLayout.Glyphs glyphs && !page.fonts().font(null, false, glyphs.italic()).canEncode(glyphs.text())) {
                handler.report("PDF: the equation text '" + glyphs.text()
                        + "' has characters the document font does not have; embed a font that has them (PdfWriteOptions.Fonts).");
            }
        }
    }

    private ImageBlock previewImage(EmbeddedObject embedded) {
        if (embedded.preview() == null) {
            handler.report("PDF: an embedded object without a preview is not drawn.");
            return null;
        }
        ImageBlock preview = embedded.preview();
        return previews.computeIfAbsent(embedded, object -> new ImageBlock(preview.rawData(), preview.mediaType()).withWidth(object.width())
                .withHeight(object.height()).withAltText(!object.progId().isEmpty() ? object.progId() : null));
    }

    void renderEndnotes() {
        if (endnotes.isEmpty()) {
            return;
        }
        page.newPage();
        new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(new TextRun("Endnotes")), null, 0).render();
        for (Endnote endnote : endnotes) {
            String[] parts = endnote.text().split("\n", -1);
            for (int index = 0; index < parts.length; index++) {
                String label = index == 0 ? endnote.number() + ". " + parts[index] : parts[index];
                List<Inline> inlines = new ArrayList<>();
                if (index == 0) {
                    for (String bookmark : endnote.bookmarks()) {
                        inlines.add(new Bookmark(bookmark));
                    }
                }
                inlines.add(new TextRun(label));
                new ParagraphLayout(ParagraphStyle.DEFAULT, inlines, null, 0).compact(true).render();
            }
        }
    }

    private void renderFloatingImage(ImageBlock image, double imageWidth, double imageHeight, BoxDrawer draw) {
        renderFloating(image.wrap(), FloatPlacement.of(image), image.altText(), image.crop(),
                () -> image.wrap() == ImageWrap.THROUGH ? ImageContour.from(image.rawData(), image.mediaType()) : null, imageWidth, imageHeight, draw, "Figure");
    }

    private void renderFloating(ImageWrap wrap, FloatPlacement placement, String altText, ImageCrop crop, Supplier<ImageContour> contourOf, double imageWidth,
            double imageHeight, BoxDrawer draw, String tag) {
        double gap = 6.0;
        double scale = Math.min(1, Math.min(page.contentWidth() / imageWidth, Math.max(1, page.contentHeight() - gap) / imageHeight));
        double width = imageWidth * scale;
        double height = imageHeight * scale;
        double offsetY = placement.offsetY() != null ? placement.offsetY().points() : 0;
        PdfPageRenderer.PageBox box = page.pageBox();
        // R5: a page- or margin-relative position does not depend on the paragraph that carries it.
        if (!placement.isPageRelative()) {
            page.ensureSpace(Math.min(height + Math.max(0, offsetY), page.contentHeight()));
        }
        double left;
        double right;
        if (placement.horizontalRelativeTo() == HorizontalAnchor.PAGE) {
            left = 0.0;
            right = box.width();
        } else if (placement.horizontalRelativeTo() == HorizontalAnchor.MARGIN) {
            left = box.marginLeft();
            right = box.marginRight();
        } else {
            left = page.contentLeft();
            right = page.contentLeft() + page.contentWidth();
        }
        double x;
        if (placement.horizontalAlignment() == HorizontalFloatAlignment.LEFT) {
            x = left;
        } else if (placement.horizontalAlignment() == HorizontalFloatAlignment.CENTER) {
            x = (left + right - width) / 2;
        } else if (placement.horizontalAlignment() == HorizontalFloatAlignment.RIGHT) {
            x = right - width;
        } else {
            x = left + (placement.offsetX() != null ? placement.offsetX().points() : 0);
        }
        double upper;
        double lower;
        if (placement.verticalRelativeTo() == VerticalAnchor.PAGE) {
            upper = box.height();
            lower = 0.0;
        } else if (placement.verticalRelativeTo() == VerticalAnchor.MARGIN) {
            upper = box.marginTop();
            lower = box.marginBottom();
        } else {
            upper = page.cursorY();
            lower = page.cursorY() - height;
        }
        double top;
        if (placement.verticalAlignment() == VerticalFloatAlignment.TOP) {
            top = upper;
        } else if (placement.verticalAlignment() == VerticalFloatAlignment.CENTER) {
            top = (upper + lower + height) / 2;
        } else if (placement.verticalAlignment() == VerticalFloatAlignment.BOTTOM) {
            top = lower + height;
        } else {
            top = upper - offsetY;
        }
        double y = top - height;
        Runnable drawIt = () -> {
            page.beginStructure(tag, altText);
            drawCropped(crop, width, height, x, y, draw);
            page.endStructure();
        };
        // OF-B06: an image in front of the text is drawn at the end of the page, one behind the text right here.
        if (wrap == ImageWrap.IN_FRONT) {
            page.drawDeferred(drawIt);
        } else {
            drawIt.run();
        }
        if (wrap == ImageWrap.SQUARE || wrap == ImageWrap.THROUGH) {
            // A through wrap reserves only the visible shape; the image itself is unchanged.
            ImageContour contour = contourOf.get();
            double leftSpace = x - page.contentLeft();
            double rightSpace = page.contentLeft() + page.contentWidth() - x - width;
            floatZones.add(new FloatZone(x, x + width, top, y, rightSpace >= leftSpace, page.pageNumber(), contour));
        } else if (wrap == ImageWrap.TOP_AND_BOTTOM && (!placement.isPageRelative() || (page.cursorY() <= top && page.cursorY() > y))) {
            // A page-relative object moves the text only when it covers the cursor.
            page.advance(Math.max(0, page.cursorY() - y));
        }
    }

    private void renderShape(DrawingShape shape, double indent) {
        String tag = shape.kind() == ShapeKind.TEXT_BOX ? "Div" : null;
        BoxDrawer draw = (width, height, x, y) -> drawTurnedShape(shape, width, height, x, y, 4);
        double shapeHeight = heightOf(shape);
        if (shape.wrap() != ImageWrap.NONE) {
            renderFloating(shape.wrap(), FloatPlacement.of(shape), shape.altText(), null, () -> null, shape.width().points(), Math.max(shapeHeight, 1),
                    draw, tag != null ? tag : "Figure");
            return;
        }
        double gap = Math.min(6, page.contentHeight() / 10);
        double scale = Math.min(1, Math.min(Math.max(1, page.contentWidth() - indent) / Math.max(1, shape.width().points()),
                Math.max(1, page.contentHeight() - gap) / Math.max(1, shapeHeight)));
        double boxWidth = shape.width().points() * scale;
        double boxHeight = shapeHeight * scale;
        page.ensureSpace(boxHeight + gap);
        double y = page.cursorY() - boxHeight;
        page.beginStructure(tag != null ? tag : "Figure", shape.altText());
        draw.draw(boxWidth, boxHeight, page.contentLeft() + indent, y);
        page.endStructure();
        page.advance(boxHeight + gap);
    }

    private void renderChart(Chart chart, double indent) {
        double gap = Math.min(6, page.contentHeight() / 10);
        double scale = Math.min(1, Math.min(Math.max(1, page.contentWidth() - indent) / chart.width().points(),
                Math.max(1, page.contentHeight() - gap) / chart.height().points()));
        double width = chart.width().points() * scale;
        double height = chart.height().points() * scale;
        page.ensureSpace(height + gap);
        double y = page.cursorY() - height;
        page.beginStructure("Figure", chart.altText() != null ? chart.altText() : chart.title());
        page.drawChart(chart, width, height, page.contentLeft() + indent, y, handler::report);
        page.endStructure();
        page.advance(height + gap);
    }

    private void renderFormField(FormField field, double indent) {
        final double gap = 4;
        double width = Math.min(field.width().points(), Math.max(1, page.contentWidth() - indent));
        double height = Math.min(field.height().points(), Math.max(1, page.contentHeight() - gap));
        page.ensureSpace(height + gap);
        page.addFormWidget(field, page.contentLeft() + indent, page.cursorY() - height, width, height);
        page.advance(height + gap);
    }

    private void drawTextBoxContent(List<Block> content, double width, double height, double x, double y, double padding) {
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(content).withPadding(Length.fromPoints(padding)))
                .withHeight(Length.fromPoints(Math.max(1, height))).withHeightRule(TableRowHeightRule.EXACTLY)))
                .withColumnWidths(List.of(Length.fromPoints(width))).withBorder(new ParagraphBorder(BorderStyle.NONE));
        int savedHeadingIndex = headingIndex;
        List<RowLayout> rows = layoutTable(table, width, 0);
        headingIndex = savedHeadingIndex;
        if (rows.isEmpty()) {
            return;
        }
        CellLayout cell = rows.get(0).cells.get(0);
        for (int index = 0; index < cell.lines.size(); index++) {
            CellLine line = cell.lines.get(index).copy();
            line.heading = null;
            cell.lines.set(index, line);
        }
        page.beginContainer("Div");
        page.beginClip(x, y, width, height);
        drawRowSlice(rows.get(0), x, y + height, height, new int[] {0}, new int[] {cell.lines.size()}, false, true, "Div", TableCorners.NONE, 0);
        page.endClip();
        page.endContainer();
    }

    /** The height of a shape: for a text box that grows with its text, at least what its text needs inside the insets. */
    private double heightOf(DrawingShape shape) {
        if (shape.kind() != ShapeKind.TEXT_BOX || !shape.growsWithText() || shape.content() == null) {
            return shape.height().points();
        }
        com.maganati.reglet.PageMargins insets = shape.textInsets();
        double left = insets != null ? insets.left().points() : 4;
        double right = insets != null ? insets.right().points() : 4;
        double top = insets != null ? insets.top().points() : 4;
        double bottom = insets != null ? insets.bottom().points() : 4;
        double width = Math.max(1, shape.width().points() - left - right);
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(shape.content()).withPadding(Length.ZERO))))
                .withColumnWidths(List.of(Length.fromPoints(width))).withBorder(new ParagraphBorder(BorderStyle.NONE));
        int savedHeadingIndex = headingIndex;
        List<RowLayout> rows = layoutTable(table, width, 0);
        headingIndex = savedHeadingIndex;
        double needed = 0;
        if (!rows.isEmpty()) {
            RowLayout row = rows.get(0);
            for (CellLine line : row.cells.get(0).lines) {
                needed += row.heightOf(line);
            }
            needed += top + bottom;
        }
        return Math.max(shape.height().points(), needed);
    }

    /** The size a label needs (width, height): its lines laid out at most as wide as the column, the longest one and the padding. */
    private double[] measureLabel(List<Block> content, double padding) {
        double available = Math.max(1, page.contentWidth());
        TableBlock table = new TableBlock(List.of(new TableRow(new TableCell(content).withPadding(Length.fromPoints(padding)))))
                .withColumnWidths(List.of(Length.fromPoints(available))).withBorder(new ParagraphBorder(BorderStyle.NONE));
        int savedHeadingIndex = headingIndex;
        List<RowLayout> rows = layoutTable(table, available, 0);
        headingIndex = savedHeadingIndex;
        if (rows.isEmpty()) {
            return new double[] {1, 1};
        }
        RowLayout row = rows.get(0);
        CellLayout cell = row.cells.get(0);
        double width = 0;
        double height = 0;
        for (CellLine line : cell.lines) {
            width = Math.max(width, line.indent + (line.atoms != null ? lineWidth(line.atoms) : line.width));
            height += row.heightOf(line);
        }
        // A point to spare so that the same lines come out again at this width.
        return new double[] {Math.min(available, width + 2 * cell.padX + 1), height + 2 * cell.padY + 1};
    }

    private void drawCropped(ImageCrop crop, double width, double height, double x, double y, BoxDrawer draw) {
        if (crop == null || crop.isEmpty()) {
            draw.draw(width, height, x, y);
            return;
        }
        double scaledWidth = width / (1 - crop.left() - crop.right());
        double scaledHeight = height / (1 - crop.top() - crop.bottom());
        page.beginClip(x, y, width, height);
        draw.draw(scaledWidth, scaledHeight, x - crop.left() * scaledWidth, y - crop.bottom() * scaledHeight);
        page.endClip();
    }

    private Margins wrapMargins() {
        // A zone ends where the image ends: only the cursor decides that, never a measured line.
        floatZones.removeIf(zone -> zone.page() != page.pageNumber() || page.cursorY() <= zone.bottom());
        return wrapMarginsAt(page.cursorY(), defaults.fontSize().points() * Typography.LINE_HEIGHT_FACTOR);
    }

    private Margins wrapMarginsAt(double top, double height) {
        final double gap = 6;
        double left = 0;
        double right = 0;
        for (FloatZone zone : floatZones) {
            if (zone.right() <= page.contentLeft() || zone.left() >= page.contentLeft() + page.contentWidth() || top <= zone.bottom() || top - height >= zone.top()) {
                continue;
            }
            // LeftSide means the text flows to the right of the zone: the insets count from the near edge.
            Margins extent = zone.extents(top, top - Math.max(0, height));
            if (zone.leftSide()) {
                left = Math.max(left, extent.right() - page.contentLeft() + gap);
            } else {
                right = Math.max(right, page.contentLeft() + page.contentWidth() - extent.left() + gap);
            }
        }
        return new Margins(left, right);
    }

    private void renderTableOfContents(TableOfContents toc) {
        if (toc.title() != null && !toc.title().isEmpty()) {
            new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(new TextRun(toc.title())), null, 0).render();
        }
        for (int index = 0; index < headings.size(); index++) {
            HeadingEntry heading = headings.get(index);
            if (heading.level() > toc.maxLevel()) {
                continue;
            }
            String pageText = tocPages != null && index < tocPages.size() ? Integer.toString(tocPages.get(index)) : "0";
            // Entry text, dot leader and the page number right-aligned at the content edge.
            double entryIndent = (heading.level() - 1) * 18.0;
            new ParagraphLayout(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(entryIndent))
                    .withTabStops(List.of(new TabStop(Length.fromPoints(page.contentWidth()), TabStopAlignment.RIGHT, TabStopLeader.DOT))),
                    List.of(new Hyperlink("#" + tocAnchor(index), List.of(new TextRun(heading.text() + "\t" + pageText)))), null, 0).compact(true).render();
        }
    }

    private void renderTableOfFigures(TableOfFigures figures) {
        if (figures.title() != null && !figures.title().isEmpty()) {
            new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(new TextRun(figures.title())), null, 0).render();
        }
        List<PdfListMarks.CaptionMark> captions = fields.lists() != null ? fields.lists().captions() : List.of();
        for (PdfListMarks.CaptionMark caption : captions) {
            if (!caption.label().equalsIgnoreCase(figures.label())) {
                continue;
            }
            String anchor = PdfListMarks.captionAnchor(caption.id());
            Integer known = fields.bookmarkPage(anchor);
            String pageText = known != null ? Integer.toString(known) : "0";
            new ParagraphLayout(ParagraphStyle.DEFAULT.withTabStops(List.of(new TabStop(Length.fromPoints(page.contentWidth()), TabStopAlignment.RIGHT, TabStopLeader.DOT))),
                    List.of(new Hyperlink("#" + anchor, List.of(new TextRun(caption.text() + "\t" + pageText)))), null, 0).compact(true).render();
        }
    }

    private record IndexKey(String text, String subText) {}

    private void renderAlphabeticalIndex(AlphabeticalIndex index) {
        if (index.title() != null && !index.title().isEmpty()) {
            new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(new TextRun(index.title())), null, 0).render();
        }
        List<PdfListMarks.IndexMark> marks = fields.lists() != null ? fields.lists().marks() : List.of();
        String group = null;
        String previousMain = null;
        List<IndexKey> keys = new ArrayList<>(new LinkedHashSet<>(marks.stream().map(mark -> new IndexKey(mark.entry().text(), mark.entry().subText())).toList()));
        Comparator<String> ordinalNullsFirst = Comparator.nullsFirst(Comparator.naturalOrder());
        keys.sort(Comparator.comparing((IndexKey key) -> FigureIndexScan.sortKey(key.text()))
                .thenComparing(key -> key.subText() == null ? "" : FigureIndexScan.sortKey(key.subText())).thenComparing(IndexKey::text)
                .thenComparing(IndexKey::subText, ordinalNullsFirst));
        for (IndexKey key : keys) {
            String text = key.text();
            String subText = key.subText();
            String letter = FigureIndexScan.groupOf(text);
            if (!letter.equals(group)) {
                group = letter;
                new ParagraphLayout(ParagraphStyle.DEFAULT.withKeepWithNext(true), List.of(new TextRun(letter).withBold(true)), null, 0).compact(true).render();
            }
            // The pages of the marks with exactly this entry, in ascending order.
            List<PdfListMarks.IndexMark> own = marks.stream().filter(mark -> mark.entry().text().equals(text) && Objects.equals(mark.entry().subText(), subText))
                    .toList();
            TreeSet<Integer> pageNumbers = new TreeSet<>();
            for (PdfListMarks.IndexMark mark : own) {
                Integer pageNumber = fields.bookmarkPage(PdfListMarks.markAnchor(mark.id()));
                pageNumbers.add(pageNumber != null ? pageNumber : 0);
            }
            String anchor = PdfListMarks.markAnchor(own.get(0).id());
            if ((subText == null || !text.equals(previousMain)) && subText != null) {
                // A main entry that only has sub entries stands alone as their heading.
                new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(new TextRun(text)), null, 0).compact(true).render();
            }
            previousMain = text;
            String line = (subText != null ? subText : text) + ", " + String.join(", ", pageNumbers.stream().map(String::valueOf).toList());
            new ParagraphLayout(ParagraphStyle.DEFAULT.withLeftIndent(Length.fromPoints(subText == null ? 0 : 18)),
                    List.of(new Hyperlink("#" + anchor, List.of(new TextRun(line)))), null, 0).compact(true).render();
        }
    }

    private static String tocAnchor(int index) {
        return "_Toc" + index;
    }

    private void renderImage(ImageBlock image, double indent) {
        if (image.mediaType() == ImageMediaType.SVG) {
            renderVectorImage(image, indent);
            return;
        }
        PdfImageHandle handle = images.image(image);
        if (image.wrap() != ImageWrap.NONE) {
            renderFloatingImage(image, handle.width(), handle.height(), (width, height, x, y) -> page.drawImage(handle.resourceName(), width, height, x, y));
            return;
        }
        double gap = Math.min(6, page.contentHeight() / 10);
        double scale = Math.min(1, Math.min(Math.max(1, page.contentWidth() - indent) / handle.width(), (page.contentHeight() - gap) / handle.height()));
        double width = handle.width() * scale;
        double height = handle.height() * scale;
        page.ensureSpace(height + gap);
        double y = page.cursorY() - height;
        page.beginStructure("Figure", image.altText());
        drawCropped(image.crop(), width, height, page.contentLeft() + indent, y,
                (drawWidth, drawHeight, drawX, drawY) -> page.drawImage(handle.resourceName(), drawWidth, drawHeight, drawX, drawY));
        page.endStructure();
        page.advance(height + gap);
    }

    /** An SVG converted once (the resources it registers are the document's), null (reported) when it cannot be. */
    private SvgDrawing vectorDrawing(ImageBlock image) {
        if (vectorDrawings.containsKey(image)) {
            return vectorDrawings.get(image);
        }

        images.check(image);
        List<String> warnings = new ArrayList<>();
        SvgDrawing drawing = SvgConverter.tryConvert(image.rawData(), page::alphaState, warnings, page::renderSvgText, page::registerSvgGradient,
                page::registerSvgPattern, (bytes, type) -> {
                    PdfPageRenderer.RegisteredImage registered = page.registerSvgImage(bytes, type);
                    return registered != null ? new PdfImageHandle(registered.resourceName(), registered.width(), registered.height()) : null;
                }, page.registerForm, page.registerMask, page.registerAlphaMask);
        warnings.forEach(handler::report);
        if (drawing == null) {
            handler.report("PDF: the SVG image could not be converted.");
        }
        vectorDrawings.put(image, drawing);
        return drawing;
    }

    private void renderVectorImage(ImageBlock image, double indent) {
        SvgDrawing drawing = vectorDrawing(image);
        if (drawing == null) {
            return;
        }
        ImageLayout.Size size = ImageLayout.resolve(image);
        if (size.width().points() <= 0 || size.height().points() <= 0) {
            return;
        }
        if (image.wrap() != ImageWrap.NONE) {
            renderFloatingImage(image, size.width().points(), size.height().points(), (drawWidth, drawHeight, x, y) -> page.drawVector(drawing, drawWidth, drawHeight, x, y));
            return;
        }
        double gap = Math.min(6, page.contentHeight() / 10);
        double scale = Math.min(1, Math.min(Math.max(1, page.contentWidth() - indent) / size.width().points(), (page.contentHeight() - gap) / size.height().points()));
        double boxWidth = size.width().points() * scale;
        double boxHeight = size.height().points() * scale;
        page.ensureSpace(boxHeight + gap);
        double y = page.cursorY() - boxHeight;
        page.beginStructure("Figure", image.altText());
        drawCropped(image.crop(), boxWidth, boxHeight, page.contentLeft() + indent, y,
                (drawWidth, drawHeight, drawX, drawY) -> page.drawVector(drawing, drawWidth, drawHeight, drawX, drawY));
        page.endStructure();
        page.advance(boxHeight + gap);
    }

    private ParagraphStyle styleOf(Paragraph paragraph) {
        ParagraphStyleResolver.Resolution resolution = ParagraphStyleResolver.tryResolve(paragraph.style(), paragraph.sourceStyleBase(), paragraphStyles, sourceStyles);
        if (resolution != null) {
            return resolution.effective();
        }
        // A paragraph without a kept named style inherits the document paragraph defaults (for a read document only
        // when the paragraph has no style reference).
        return applyDefaults || paragraph.style().styleName() == null ? ParagraphStyleResolver.applyDefaults(paragraph.style(), defaults.paragraphStyle())
                : paragraph.style();
    }

    private double firstLineHeight(Block next) {
        double textLine = defaultLineHeight(defaults.fontSize().points());
        return switch (next) {
            case Paragraph paragraph -> lengthOrZero(styleOf(paragraph).spaceBefore()) + textLine;
            case Heading heading -> lengthOrZero(headingStyle(heading).spaceBefore()) + defaultLineHeight(Typography.headingSize(heading.level()).points());
            case ListBlock list -> textLine + 2 * Typography.TABLE_CELL_PADDING_VERTICAL.points();
            case TableBlock table -> textLine + 2 * Typography.TABLE_CELL_PADDING_VERTICAL.points();
            case ImageBlock image -> imageHeight(image);
            case null, default -> 0;
        };
    }

    private static double lengthOrZero(Length length) {
        return length != null ? length.points() : 0;
    }

    private double defaultLineHeight(double fontSize) {
        return page.fonts().font(null, false, false).metrics().lineHeightEm() * fontSize;
    }

    private double imageHeight(ImageBlock image) {
        ImageLayout.Size size = ImageLayout.resolve(image);
        double gap = Math.min(6, page.contentHeight() / 10);
        double scale = Math.min(1, Math.min(page.contentWidth() / size.width().points(), (page.contentHeight() - gap) / size.height().points()));
        return size.height().points() * scale + gap;
    }

    private ParagraphStyle headingStyle(Heading heading) {
        ParagraphStyle style = heading.style().spaceBefore() == null && heading.style().spaceAfter() == null
                ? heading.style().withSpaceBefore(Typography.HEADING_SPACE_BEFORE).withSpaceAfter(Typography.HEADING_SPACE_AFTER)
                : heading.style();
        return applyDefaults ? ParagraphStyleResolver.applyDefaults(style, defaults.paragraphStyle()) : style;
    }

    private void renderHeading(Heading heading, double indent, ListMarker marker, double keepWithNext) {
        // In a document with a table of contents every heading gets a named destination that its entry links to.
        String text = HeadingScan.plainText(heading.inlines());
        String anchor = null;
        Integer index = null;
        if (!band && !text.isEmpty()) {
            index = headingIndex++;
            if (tocPages != null || collectedPages != null) {
                anchor = tocAnchor(index);
            }
        }
        ParagraphLayout layout = new ParagraphLayout(headingStyle(heading), heading.inlines(), Typography.headingSize(heading.level()).points(), indent)
                .marker(marker).keepWithNext(keepWithNext).role("H" + heading.level().value()).anchor(anchor);
        if (index != null) {
            layout.outlineHeading(heading.level().value(), text, index);
        }
        layout.render();
    }

    void writeOutlineEntries() {
        for (OutlineHeading heading : outlineHeadings.values()) {
            outline.addHeading(heading.title(), heading.level(), heading.page(), heading.y());
        }
    }

    private void recordHeadingPage(int index) {
        if (collectedPages == null) {
            return;
        }
        while (collectedPages.size() <= index) {
            collectedPages.add(0);
        }
        collectedPages.set(index, page.pageNumber());
    }

    private static List<String> noteBookmarkNames(List<Block> blocks) {
        List<String> names = new ArrayList<>();
        collectNoteBookmarks(blocks, names);
        return names;
    }

    private static void collectNoteBookmarks(List<Block> content, List<String> names) {
        for (Block block : content) {
            switch (block) {
                case Paragraph paragraph -> collectNoteBookmarkInlines(paragraph.inlines(), names);
                case Heading heading -> collectNoteBookmarkInlines(heading.inlines(), names);
                case ListBlock list -> list.items().forEach(item -> collectNoteBookmarks(item.blocks(), names));
                case TableBlock table -> table.rows().forEach(row -> row.cells().forEach(cell -> collectNoteBookmarks(cell.blocks(), names)));
                default -> {
                }
            }
        }
    }

    private static void collectNoteBookmarkInlines(List<Inline> inlines, List<String> names) {
        for (Inline inline : inlines) {
            switch (inline) {
                case Bookmark bookmark when !names.contains(bookmark.name()) -> names.add(bookmark.name());
                case Hyperlink hyperlink -> collectNoteBookmarkInlines(hyperlink.inlines(), names);
                case Footnote note -> collectNoteBookmarks(note.blocks(), names);
                default -> {
                }
            }
        }
    }

    private String plainText(List<Block> blocks) {
        ReaderGuard.ensureStack();
        List<String> parts = new ArrayList<>();
        for (Block block : blocks) {
            switch (block) {
                case Paragraph paragraph -> parts.add(inlineText(paragraph.inlines()));
                case Heading heading -> parts.add(inlineText(heading.inlines()));
                case ListBlock list -> {
                    for (ListItem item : list.items()) {
                        parts.add("• " + plainText(item.blocks()));
                    }
                }
                case TableBlock table -> {
                    for (TableRow row : table.rows()) {
                        parts.add(String.join(" | ", row.cells().stream().map(cell -> plainText(cell.blocks()).replace('\n', ' ')).toList()));
                    }
                }
                default -> {
                }
            }
        }
        return String.join("\n", parts);
    }

    private String inlineText(List<Inline> inlines) {
        StringBuilder builder = new StringBuilder();
        appendInlines(builder, inlines);
        return NetText.trim(builder.toString());
    }

    private static String dateText(DateField field) {
        return DatePicture.format(field.value() != null ? field.value() : OffsetDateTime.now(), field.format());
    }

    private void appendInlines(StringBuilder builder, List<Inline> inlines) {
        for (Inline inline : inlines) {
            switch (inline) {
                case TextRun run when !Boolean.TRUE.equals(RunFormatResolver.resolve(run, null, RunFormatResolver.find(characterStyles, run.characterStyleName())).hidden()) ->
                    builder.append(run.text());
                case Hyperlink hyperlink -> appendInlines(builder, hyperlink.inlines());
                case DateField dateField -> builder.append(dateText(dateField));
                default -> {
                }
            }
        }
    }

    /** A paragraph laid out at the cursor (C# {@code RenderParagraph} with its local functions as methods). */
    private final class ParagraphLayout {
        private final ParagraphStyle style;
        private final List<Inline> inlines;
        private final Double headingSize;
        private final double indent;
        private ListMarker marker;
        private boolean compact;
        private double keepWithNext;
        private String role = "P";
        private int outlineLevel;
        private String outlineTitle;
        private Integer outlineIndex;
        private String anchor;

        private List<TextAtom> atoms;
        private PdfFontHandle defaultFont;
        private double fontSize;
        private double leftIndent;
        private double rightIndent;
        private double firstLineIndent;
        private double wrapLeft;
        private double wrapRight;
        private Double mirrorAxis;
        private double available;
        private double leftEdge;
        private double firstLineOffset;
        private double markerStart;
        private List<List<TextAtom>> lines = new ArrayList<>();
        private double[] lineHeights = new double[0];
        private List<Margins> lineMargins;
        private boolean startsAtPageTop;
        private int structurePage = -1;
        private double borderLeft;
        private double borderRight;
        private double segmentTop;
        private double segmentHeight;
        // for the per-line width callback
        private double plannedTop;
        private double plannedLimit;
        private double maximumHeight;

        ParagraphLayout(ParagraphStyle style, List<Inline> inlines, Double headingSize, double indent) {
            this.style = style;
            this.inlines = inlines;
            this.headingSize = headingSize;
            this.indent = indent;
        }

        ParagraphLayout marker(ListMarker value) {
            marker = value;
            return this;
        }

        ParagraphLayout compact(boolean value) {
            compact = value;
            return this;
        }

        ParagraphLayout keepWithNext(double value) {
            keepWithNext = value;
            return this;
        }

        ParagraphLayout role(String value) {
            role = value;
            return this;
        }

        ParagraphLayout outlineHeading(int level, String title, int index) {
            outlineLevel = level;
            outlineTitle = title;
            outlineIndex = index;
            return this;
        }

        ParagraphLayout anchor(String value) {
            anchor = value;
            return this;
        }

        private double mirror(double left, double width) {
            return mirrorAxis != null ? mirrorAxis - left - width : left;
        }

        void render() {
            if (Boolean.TRUE.equals(style.pageBreakBefore()) && !page.isAtPageTop()) {
                page.newPageByBreak();
            }
            atoms = buildAtoms(inlines, headingSize, style);
            // An empty paragraph occupies a blank line as in Word, in the font of its paragraph mark.
            FontAndSize mark = markFormat(headingSize, style);
            defaultFont = mark.font();
            List<TextAtom> visible = measured(atoms);
            fontSize = visible.isEmpty() ? mark.size() : visible.stream().mapToDouble(atom -> atom.fontSize).max().orElseThrow();
            // left, right and first-line indent limit the wrap width and shift the start position (N06).
            leftIndent = lengthOrZero(style.leftIndent());
            rightIndent = lengthOrZero(style.rightIndent());
            firstLineIndent = lengthOrZero(style.firstLineIndent());
            Margins initial = wrapMargins();
            wrapLeft = initial.left();
            wrapRight = initial.right();
            if (wrapLeft + wrapRight > 0 && wrapLeft + wrapRight + indent + leftIndent + rightIndent >= page.contentWidth() && !floatZones.isEmpty()) {
                double bottom = floatZones.stream().filter(zone -> zone.right() > page.contentLeft() && zone.left() < page.contentLeft() + page.contentWidth())
                        .mapToDouble(FloatZone::bottom).min().orElseThrow();
                page.advance(Math.max(0, page.cursorY() - bottom + 6));
                floatZones.clear();
                wrapLeft = 0;
                wrapRight = 0;
            }
            // Right to left the paragraph is laid out from the start edge and mirrored at the content area.
            mirrorAxis = Boolean.TRUE.equals(style.rightToLeft()) ? (2 * page.contentLeft()) + page.contentWidth() : null;
            if (mirrorAxis != null) {
                double swap = wrapLeft;
                wrapLeft = wrapRight;
                wrapRight = swap;
            }
            layoutAtPosition();
            double carried = carriedAfter;
            carriedAfter = 0;
            double spaceAfter = ParagraphSpacing.spaceAfter(style, compact);
            // Word keeps the space before at the top of a page that a break began, and drops it at a page the flow began.
            double spaceBefore = lengthOrZero(style.spaceBefore());
            // The gap between two paragraphs is the larger of the space after and the space before, not their sum.
            if (!page.isAtTopAfterBreak() && !page.isAtTopOfContinuedPage()) {
                spaceBefore = Math.max(0, spaceBefore - carried);
            }
            double together = spaceBefore + sum(lineHeights) + spaceAfter + keepWithNext;
            boolean keepBlockTogether = (keepWithNext > 0 || Boolean.TRUE.equals(style.keepTogether())) && together <= page.contentHeight();
            List<TextAtom> firstLineAtoms = lines.get(0);
            int firstNoteCount = (int) firstLineAtoms.stream().filter(atom -> atom.note != null).count();
            double firstNoteHeight = 0;
            for (TextAtom atom : firstLineAtoms) {
                if (atom.note != null) {
                    firstNoteHeight += page.footnoteHeight(atom.note.number(), atom.note.text(), firstNoteCount);
                }
            }
            if (firstNoteHeight > 0) {
                while (page.hasPendingFootnotes()) {
                    page.newPage();
                }
            }
            page.ensureSpace((keepBlockTogether ? together : spaceBefore + lineHeights[0]) + firstNoteHeight);
            // A paragraph that starts at the top of a page does not move on for widow control.
            startsAtPageTop = page.isAtPageTop();
            if (!page.isAtTopOfContinuedPage()) {
                page.advance(spaceBefore);
            }
            // The final layout happens where the paragraph stands.
            layoutAtPosition();
            if (keepBlockTogether && sum(lineHeights) + spaceAfter + keepWithNext > page.cursorY() - page.contentBottom()) {
                page.newPage();
                layoutAtPosition();
            }
            double boxTop = page.cursorY();
            if (outlineIndex != null && !outlineTitle.isEmpty() && !band) {
                putOutlineHeading(outlineIndex, new OutlineHeading(outlineLevel, outlineTitle, page.currentPageObject(), boxTop));
                recordHeadingPage(outlineIndex);
            }
            if (anchor != null) {
                outline.addBookmark(anchor, page.currentPageObject(), boxTop);
            }
            boolean firstLine = true;
            int flowPage = page.pageNumber();
            // The border box spans every line of the paragraph, also the lines the floating images made narrower.
            borderLeft = leftEdge;
            borderRight = leftEdge + available;
            segmentTop = boxTop;
            segmentHeight = 0.0;
            int breakAt = planBreak(0);
            for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
                // A band is clipped there: the lines below it would be drawn on every page for nothing (its height still counts).
                if (page.isBelowBand()) {
                    double rest = 0;
                    for (int index = lineIndex; index < lineHeights.length; index++) {
                        rest += lineHeights[index];
                    }
                    page.advance(rest);
                    break;
                }
                if (lineIndex == breakAt) {
                    closeSegment();
                    page.nextColumn();
                    breakAt = planBreak(lineIndex);
                }
                List<TextAtom> line = lines.get(lineIndex);
                double lineHeight = lineHeights[lineIndex];
                int noteCount = (int) line.stream().filter(atom -> atom.note != null).count();
                double noteHeight = 0;
                for (TextAtom atom : line) {
                    if (atom.note != null) {
                        noteHeight += page.footnoteHeight(atom.note.number(), atom.note.text(), noteCount);
                    }
                }
                if ((noteHeight > 0 && page.hasPendingFootnotes()) || !page.hasSpaceFor(lineHeight + noteHeight)) {
                    closeSegment();
                }
                if (noteHeight > 0) {
                    while (page.hasPendingFootnotes()) {
                        page.newPage();
                    }
                }
                page.ensureSpace(lineHeight + noteHeight);
                if (segmentHeight == 0) {
                    segmentTop = page.cursorY();
                }
                for (TextAtom atom : line) {
                    if (atom.note != null) {
                        page.addFootnote(atom.note.number(), atom.note.text(), noteCount, noteBookmarks.get(atom.note.number()));
                    }
                }
                // tagged paragraph: on a page change the structure element is continued on the new page.
                if (structurePage < 0) {
                    page.beginStructure(role);
                    structurePage = page.pageNumber();
                }
                // A page change in the middle of a paragraph leaves its floating images on their page.
                if (flowPage != page.pageNumber() && lineMargins != null) {
                    flowPage = page.pageNumber();
                    for (int rest = lineIndex; rest < lineMargins.size(); rest++) {
                        lineMargins.set(rest, new Margins(0, 0));
                    }
                    wrapLeft = 0;
                    wrapRight = 0;
                }
                // The baseline lies at the ascender below the line start so that the glyphs fill the line upward.
                double baseline = page.cursorY() - lineAscentOf(line);
                if (!line.isEmpty()) {
                    // Line numbering (phase D): the number is drawn in the left margin.
                    page.writeLineNumber(baseline, defaults.fontSize().points());
                }
                if (firstLine && marker != null) {
                    // AJ04: the number or the bullet may have its own color and weight.
                    PdfFontHandle markerFont = page.fonts().font(null, marker.bold(), false);
                    // Right to left the marker reads in the paragraph direction: "1." is shown as ".1".
                    String markerText = mirrorAxis == null ? marker.text() : visualText(marker.text(), true);
                    double markerX = mirror(markerStart, markerFont.measure(markerText, defaults.fontSize().points()));
                    page.writeLine(markerFont, markerText, defaults.fontSize().points(), marker.color() != null ? marker.color() : defaults.textColor(), markerX, baseline);
                }
                firstLine = false;
                Margins margins = lineMargins != null && lineIndex < lineMargins.size() ? lineMargins.get(lineIndex) : new Margins(wrapLeft, wrapRight);
                // Computed from the current column: a paragraph may continue in the next text column.
                double currentLeft = page.contentLeft() + indent + leftIndent + margins.left();
                double currentWidth = Math.max(1, page.contentWidth() - indent - leftIndent - rightIndent - margins.left() - margins.right());
                double lineStart = currentLeft + (lineIndex == 0 ? firstLineOffset : 0);
                double lineAvailable = Math.max(1, currentWidth - (lineIndex == 0 ? firstLineOffset : 0));
                borderLeft = Math.min(borderLeft, currentLeft);
                borderRight = Math.max(borderRight, currentLeft + currentWidth);
                Double currentMirrorAxis = lineMargins != null && Boolean.TRUE.equals(style.rightToLeft()) ? Double.valueOf((2 * page.contentLeft()) + page.contentWidth()) : mirrorAxis;
                if (style.background() != null) {
                    // Line by line, so it stays on the page of its line; the small overlap avoids hairlines between lines.
                    double overlap = lineIndex < lines.size() - 1 ? 0.25 : 0;
                    double backgroundLeft = currentMirrorAxis != null ? currentMirrorAxis - currentLeft - currentWidth : currentLeft;
                    page.fillRectangle(backgroundLeft, page.cursorY() - lineHeight - overlap, currentWidth, lineHeight + overlap, style.background());
                }
                double lineWidth = lineWidth(line);
                // justification (N07): all lines except the last fill the wrap width over the word gaps.
                if (style.alignment() == TextAlignment.JUSTIFY && lineIndex < lines.size() - 1 && !line.isEmpty()) {
                    double extra = justification(line, lineStart, lineStart + lineAvailable, style.tabStops(), page.contentLeft());
                    writeAtoms(line, lineStart, baseline, extra, style.tabStops(), currentMirrorAxis, page.contentLeft());
                } else {
                    double x = lineStart + alignmentOffset(style.alignment() != null ? style.alignment() : TextAlignment.LEFT, lineAvailable, lineWidth);
                    writeAtoms(line, x, baseline, 0, style.tabStops(), currentMirrorAxis, page.contentLeft());
                }
                page.advance(lineHeight);
                segmentHeight += lineHeight;
            }
            closeSegment();
            page.advance(spaceAfter);
            trailingSpace = spaceAfter;
            lastAfter = spaceAfter;
        }

        /** AA01: lays the paragraph out at the cursor; every line takes the width the floats of its band leave. */
        private void layoutAtPosition() {
            Margins current = wrapMargins();
            wrapLeft = current.left();
            wrapRight = current.right();
            if (mirrorAxis != null) {
                double swap = wrapLeft;
                wrapLeft = wrapRight;
                wrapRight = swap;
            }
            available = Math.max(1, page.contentWidth() - indent - leftIndent - rightIndent - wrapLeft - wrapRight);
            leftEdge = page.contentLeft() + indent + leftIndent + wrapLeft;
            // A floating image on the first line's band also moves the list marker aside.
            markerStart = (marker != null ? marker.x() : 0) + wrapLeft;
            // A list marker wider than the hanging indent pushes the first line to the next default tab stop.
            firstLineOffset = firstLineIndent;
            if (marker != null) {
                PdfFontHandle hangingFont = page.fonts().font(null, marker.bold(), false);
                double markerEnd = markerStart + hangingFont.measure(marker.text(), defaults.fontSize().points());
                double minGap = defaults.fontSize().points() * MIN_TAB_GAP_EM;
                if (marker.suffix() == ListSuffix.NOTHING) {
                    // The text follows the marker directly (SPACE: after the width of a space).
                    firstLineOffset = markerEnd - leftEdge;
                } else if (marker.suffix() == ListSuffix.SPACE) {
                    firstLineOffset = markerEnd + hangingFont.measure(" ", defaults.fontSize().points()) - leftEdge;
                } else if (markerEnd + minGap > leftEdge + firstLineOffset) {
                    firstLineOffset = nextTab(null, page.contentLeft(), markerEnd, minGap).x() - leftEdge;
                }
            }
            double firstLineWidth = Math.max(1, available - firstLineOffset);
            List<TextAtom> visible = band ? bandVisibleAtoms(atoms, available) : atoms;
            if (floatZones.isEmpty()) {
                lineMargins = null;
                lines = wrapAtoms(visible, available, style.tabStops(), firstLineWidth, null, indent + leftIndent, indent + leftIndent + firstLineOffset);
            } else {
                plannedTop = page.cursorY();
                plannedLimit = page.contentBottom();
                maximumHeight = scaledLineHeight(atoms.isEmpty() ? List.of() : atoms);
                lineMargins = new ArrayList<>();
                lines = wrapAtoms(visible, available, style.tabStops(), firstLineWidth, this::widthForLine, indent + leftIndent, indent + leftIndent + firstLineOffset);
            }
            lineHeights = new double[lines.size()];
            for (int i = 0; i < lines.size(); i++) {
                lineHeights[i] = scaledLineHeight(lines.get(i));
            }
        }

        private double widthForLine(List<List<TextAtom>> completed) {
            while (lineMargins.size() <= completed.size()) {
                if (!lineMargins.isEmpty()) {
                    plannedTop -= scaledLineHeight(completed.get(lineMargins.size() - 1));
                }
                Margins margins = plannedTop > plannedLimit ? wrapMarginsAt(plannedTop, maximumHeight) : new Margins(0.0, 0.0);
                if (mirrorAxis != null) {
                    margins = new Margins(margins.right(), margins.left());
                }
                lineMargins.add(margins);
            }
            Margins current = lineMargins.get(completed.size());
            double lineWidth = page.contentWidth() - indent - leftIndent - rightIndent - current.left() - current.right();
            return Math.max(1, lineWidth - (completed.isEmpty() ? firstLineOffset : 0));
        }

        /** Marked content and the border box end with the page or column: what follows starts afresh there. */
        private void closeSegment() {
            if (structurePage >= 0) {
                page.endStructure();
                structurePage = -1;
            }
            if (segmentHeight > 0 && style.borders() != null) {
                double borderWidth = borderRight - borderLeft;
                drawParagraphBorders(style.borders(), mirror(borderLeft, borderWidth), borderWidth, segmentTop, segmentHeight);
            }
            segmentHeight = 0;
        }

        /** Widow and orphan control (ADR-0033): a split leaves at least two lines on each page; a short one moves as a whole. */
        private int planBreak(int start) {
            if (band || Boolean.FALSE.equals(style.widowControl()) || lines.size() < 2) {
                return -1;
            }
            for (int index = start; index < lines.size(); index++) {
                if (lines.get(index).stream().anyMatch(atom -> atom.note != null)) {
                    return -1;
                }
            }
            int remaining = lines.size() - start;
            double used = 0.0;
            int fit = 0;
            for (int index = start; index < lines.size(); index++) {
                used += lineHeights[index];
                if (!page.hasSpaceFor(used)) {
                    break;
                }
                fit++;
            }
            if (fit >= remaining) {
                return -1;
            }
            int split = remaining - fit < 2 ? remaining - 2 : fit;
            if (start == 0 && split < 2) {
                split = 0;
            }
            if (split <= 0 && (start > 0 || page.isAtPageTop() || startsAtPageTop)) {
                return -1;
            }
            return start + split;
        }

        /** As in Word, a line with text takes its height from its runs; the paragraph mark sizes only an empty paragraph. */
        private double lineHeightOf(List<TextAtom> line) {
            List<TextAtom> visibleAtoms = measured(line);
            return !visibleAtoms.isEmpty() ? visibleAtoms.stream().mapToDouble(PdfBlockRenderer::atomLineHeight).max().orElseThrow()
                    : defaultFont.metrics().lineHeightEm() * fontSize;
        }

        /**
         * The atoms of a band paragraph that can show above its clip: as many as fill the lines that fit at the smallest line
         * height of the text, and two more lines; the text after them would be wrapped on every page for nothing. What is
         * kept still fills at least that many lines, so the band stays taller than its clip and is reported.
         */
        private List<TextAtom> bandVisibleAtoms(List<TextAtom> atoms, double width) {
            TextAtom smallest = atoms.stream().filter(atom -> !atom.text.isEmpty()).min(java.util.Comparator.comparingDouble(atom -> atom.fontSize)).orElse(null);
            double minLine = smallest == null ? 0 : scaledLineHeight(List.of(smallest));
            if (minLine <= 0) {
                return atoms;
            }
            double budget = (Math.ceil(Math.max(0, page.cursorY() - page.bandBottom()) / minLine) + 2) * width;
            double used = 0;
            for (int index = 0; index < atoms.size(); index++) {
                TextAtom atom = atoms.get(index);
                double atomWidth = Math.max(0, atom.font.measure(atom.text, atom.fontSize) * atom.horizontalScaling / 100
                        + atom.characterSpacing * atom.text.length());
                if (used + atomWidth > budget) {
                    // A run is one atom: keep the share of its text that fills the budget, and a little more.
                    int cut = (int) Math.min(atom.text.length(), Math.ceil(atom.text.length() * (budget - used) / atomWidth) + 16);
                    if (cut < atom.text.length() && Character.isHighSurrogate(atom.text.charAt(cut - 1))) {
                        cut++;
                    }
                    List<TextAtom> kept = new ArrayList<>(atoms.subList(0, index));
                    if (cut == atom.text.length()) {
                        kept.add(atom);
                    } else {
                        TextAtom piece = atom.copy();
                        piece.text = atom.text.substring(0, cut);
                        piece.bidiLevels = atom.bidiLevels == null ? null : Arrays.copyOf(atom.bidiLevels, Math.min(cut, atom.bidiLevels.length));
                        kept.add(piece);
                    }
                    return kept;
                }
                used += atomWidth;
            }
            return atoms;
        }

        private double scaledLineHeight(List<TextAtom> line) {
            double height = lineHeightOf(line);
            LineSpacing lineSpacing = style.lineSpacing();
            if (lineSpacing == null) {
                return height;
            }
            return switch (lineSpacing.rule()) {
                case MULTIPLE -> height * lineSpacing.factor();
                case AT_LEAST -> Math.max(height, lineSpacing.height().points());
                default -> lineSpacing.height().points();
            };
        }

        /** The baseline below the line start: the largest ascender, in a line of exact height at a fixed share of it. */
        private double lineAscentOf(List<TextAtom> line) {
            LineSpacing lineSpacing = style.lineSpacing();
            if (lineSpacing != null && lineSpacing.rule() == LineSpacingRule.EXACTLY) {
                return exactLineAscent(lineSpacing);
            }
            List<TextAtom> visibleAtoms = measured(line);
            double ascent = !visibleAtoms.isEmpty() ? visibleAtoms.stream().mapToDouble(PdfBlockRenderer::atomAscent).max().orElseThrow()
                    : defaultFont.metrics().ascentEm() * fontSize;
            return ascent + atLeastExtra(lineSpacing, lineHeightOf(line));
        }
    }

    private static double sum(double[] values) {
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total;
    }

    private static List<TextAtom> measured(List<TextAtom> line) {
        List<TextAtom> result = new ArrayList<>(line.size());
        for (TextAtom atom : line) {
            if (atom.bookmark == null && atom.comment == null && (!atom.text.isEmpty() || atom.image != null || atom.isHardBreak || atom.isTab)) {
                result.add(atom);
            }
        }
        return result;
    }

    private static double exactLineAscent(LineSpacing exact) {
        return 0.8 * exact.height().points();
    }

    private static double atLeastExtra(LineSpacing spacing, double naturalHeight) {
        return spacing != null && spacing.rule() == LineSpacingRule.AT_LEAST ? Math.max(0, spacing.height().points() - naturalHeight) : 0;
    }

    private static double alignmentOffset(TextAlignment alignment, double available, double lineWidth) {
        return switch (alignment) {
            case CENTER -> (available - lineWidth) / 2;
            case RIGHT -> available - lineWidth;
            case null, default -> 0;
        };
    }

    private void drawParagraphBorders(ParagraphBorders borders, double x, double width, double top, double height) {
        double bottom = top - height;
        drawBorderLine(borders.top(), x, top, x + width, top);
        drawBorderLine(borders.bottom(), x, bottom, x + width, bottom);
        drawBorderLine(borders.left(), x, top, x, bottom);
        drawBorderLine(borders.right(), x + width, top, x + width, bottom);
    }

    private void drawBorderLine(ParagraphBorder border, double x1, double y1, double x2, double y2) {
        if (border == null || border.style() == BorderStyle.NONE) {
            return;
        }
        TextUnderlineStyle lineStyle = switch (border.style()) {
            case DOTTED -> TextUnderlineStyle.DOTTED;
            case DASHED -> TextUnderlineStyle.DASHED;
            default -> TextUnderlineStyle.SINGLE;
        };
        page.drawLine(x1, y1, x2, y2, border.color(), border.width().points(), lineStyle);
        if (border.style() != BorderStyle.DOUBLE) {
            return;
        }
        // Offset the second line perpendicular to the first (not lengthwise).
        double dx = x2 - x1;
        double dy = y2 - y1;
        double length = Math.sqrt(dx * dx + dy * dy);
        if (length <= 0) {
            return;
        }
        double offset = border.width().points() * 2.5;
        double nx = -dy / length * offset;
        double ny = dx / length * offset;
        page.drawLine(x1 + nx, y1 + ny, x2 + nx, y2 + ny, border.color(), border.width().points(), TextUnderlineStyle.SINGLE);
    }

    @SuppressWarnings("try") // the scope only restores the list spacing
    private void renderList(ListBlock list, int parentLevel) {
        // The level follows the actual nesting; NestingLevel can increase it.
        int level = Math.max(list.nestingLevel(), parentLevel + 1);
        try (ParagraphSpacing.Scope scope = spacing.enterList(list)) {
            NumberingLevel spec = numbering.level(list, level);
            NumberingDefinition definition = numbering.definition(list);
            int levelIndex = Math.clamp(level, 1, NumberingDefinition.MAX_LEVELS) - 1;
            // The text starts at the level's indent (ListIndents), the marker at its first-line indent.
            double contentIndent = ListIndents.left(spec, levelIndex);
            // OF-B02: a list continues the numbering of the same definition and level.
            ListCounter counter = new ListCounter(list.numberingName(), level);
            int number = spec.kind() == ListKind.NUMBER ? listNumbers.getOrDefault(counter, spec.start() - 1) : 0;
            for (ListItem item : list.items()) {
                // An item that only holds a nested list (as Word writes deeper ODT levels) has no number or marker of its
                // own: its lists are drawn at their own level, as DOCX writes them.
                if (holdsOnlyLists(item)) {
                    for (Block nested : item.blocks()) {
                        renderBlock(nested, contentIndent, level, null);
                    }
                    continue;
                }

                number++;
                // A new item restarts the deeper levels, as Word and LibreOffice count them; its own number is known to the
                // lists inside it (a label such as "%1.%2" shows it).
                for (int deeper = level + 1; deeper <= NumberingDefinition.MAX_LEVELS; deeper++) {
                    listNumbers.remove(new ListCounter(list.numberingName(), deeper));
                }
                if (spec.kind() == ListKind.NUMBER) {
                    listNumbers.put(counter, number);
                }

                // The marker stands where the item's first line starts: the paragraph's own indents over the level's.
                ParagraphStyle firstStyle = firstStyle(item);
                double markerX = page.contentLeft() + ListIndents.itemLeft(spec, levelIndex, firstStyle) + ListIndents.itemFirstLine(spec, firstStyle);
                ListMarker marker = new ListMarker(spec.kind() == ListKind.NUMBER
                        ? label(list, definition, levelIndex, number, listNumbers) : bulletOf(spec, level),
                        markerX, spec.numberColor(), spec.numberBold() || isMarkBold(firstStyle), spec.suffix());
                for (int index = 0; index < item.blocks().size(); index++) {
                    Block block = item.blocks().get(index);
                    Block next = index + 1 < item.blocks().size() ? item.blocks().get(index + 1) : null;
                    switch (block) {
                        // (the numbered paragraph's first line starts with its marker, which stands at its first-line indent)
                        case Paragraph paragraph -> new ParagraphLayout(marker == null ? styleOf(paragraph) : styleOf(paragraph).withFirstLineIndent(null),
                                paragraph.inlines(), null, contentIndent).marker(marker)
                                .compact(spacing.isCompact(paragraph)).render();
                        case Heading heading -> renderHeading(heading, contentIndent, marker, firstLineHeight(next));
                        default -> {
                            if (marker != null) {
                                // entry does not begin with text: marker on its own line.
                                new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(), null, contentIndent).marker(marker).compact(true).render();
                            }
                            renderBlock(block, contentIndent, level, next);
                        }
                    }
                    marker = null;
                }
                if (marker != null) {
                    new ParagraphLayout(ParagraphStyle.DEFAULT, List.of(), null, contentIndent).marker(marker).compact(true).render();
                }
            }
            // The counter moves on, so a later list with the same definition continues here.
            if (spec.kind() == ListKind.NUMBER) {
                listNumbers.put(counter, number);
            }
        }
    }

    private void renderTable(TableBlock table) {
        double outerIndent = tableIndent;
        tableIndent = lengthOrZero(table.leftIndent());
        try {
            renderTableRows(table);
        } finally {
            tableIndent = outerIndent;
        }
    }

    private void renderTableRows(TableBlock table) {
        List<RowLayout> rows = layoutTable(table, page.contentWidth(), 0);
        if (rows.isEmpty()) {
            return;
        }
        // Leading header rows are repeated at the top of every continuation page (as Word does for w:tblHeader).
        int headerCount = 0;
        while (headerCount < rows.size() && rows.get(headerCount).isHeader) {
            headerCount++;
        }
        List<RowLayout> header = List.copyOf(rows.subList(0, headerCount));
        double headerHeight = 0;
        for (RowLayout row : header) {
            headerHeight += row.naturalHeight();
        }
        boolean repeatHeader = headerCount > 0 && headerCount < rows.size()
                && header.stream().allMatch(row -> row.cells.stream().allMatch(cell -> !cell.merged && !cell.continuation)) && headerHeight <= page.contentHeight() / 2;
        // OF-B04: only the outer corners of the table round.
        double radius = lengthOrZero(table.cornerRadius());
        page.beginContainer("Table");
        for (int index = 0; index < rows.size(); index++) {
            // A band is clipped there: the rows below it would be drawn on every page for nothing.
            if (page.isBelowBand()) {
                break;
            }
            if (rows.get(index).keepHeight > page.cursorY() - page.contentBottom() && !page.isAtPageTop()) {
                newTablePage(repeatHeader && index >= headerCount ? header : null);
            }
            TableCorners corners = new TableCorners(index == 0 ? radius : 0, index == rows.size() - 1 ? radius : 0);
            renderTableRow(rows.get(index), repeatHeader && index >= headerCount ? header : null, corners);
        }
        page.advance(Math.min(tableBottomBand(rows), Math.max(0, page.cursorY() - page.contentBottom())));
        page.endContainer();
    }

    private static double maxOrZero(java.util.stream.DoubleStream values) {
        return values.max().orElse(0);
    }

    private List<RowLayout> layoutTable(TableBlock table, double availableWidth, int depth) {
        List<RowLayout> result = new ArrayList<>();
        int logicalColumns = com.maganati.reglet.internal.TableLayout.logicalColumns(table);
        if (logicalColumns == 0) {
            return result;
        }
        // Outside a fixed layout Word widens a column to its longest word rather than breaking inside it.
        double[] widths = com.maganati.reglet.internal.TableLayout.usesAutoFit(table) ? autoFitColumns(table, logicalColumns, availableWidth)
                : table.fixedColumnWidths() ? com.maganati.reglet.internal.TableLayout.resolveColumnWidthsWithPercent(table, logicalColumns, availableWidth)
                        : com.maganati.reglet.internal.TableLayout.widenToMinimums(
                                com.maganati.reglet.internal.TableLayout.resolveColumnWidthsWithPercent(table, logicalColumns, availableWidth),
                                columnContentWidths(table, logicalColumns, false)[0]);
        com.maganati.reglet.TableStyle style = table.style();
        ParagraphBorder styleBorder = table.border() != null ? table.border() : style != null ? style.border() : null;
        double tablePadY = com.maganati.reglet.internal.TableLayout.cellPadding(table, null).vertical().points();
        double size = defaults.fontSize().points();
        PdfFontMetrics defaultMetrics = page.fonts().font(null, false, false).metrics();
        int rowIndex = 0;
        int[] remaining = new int[logicalColumns];
        TableCell[] coveredCell = new TableCell[logicalColumns];
        Color[] coveredBackground = new Color[logicalColumns];
        boolean[] coveredAtStart = new boolean[logicalColumns];
        boolean[] coveredAtEnd = new boolean[logicalColumns];
        for (TableRow row : table.rows()) {
            Color conditional = row.isHeader() ? (style != null ? style.headerBackground() : null)
                    : com.maganati.reglet.internal.TableConditionalStyle.isBanded(table, rowIndex) ? (style != null ? style.bandBackground() : null) : null;
            if (rowIndex == table.rows().size() - 1 && !row.isHeader() && style != null && style.lastRowBackground() != null) {
                conditional = style.lastRowBackground();
            }
            List<CellLayout> cells = new ArrayList<>();
            int cellIndex = 0;
            int columnIndex = 0;
            while (columnIndex < logicalColumns) {
                if (remaining[columnIndex] > 0) {
                    remaining[columnIndex]--;
                    TableCell spanCell = coveredCell[columnIndex];
                    com.maganati.reglet.internal.TableLayout.Padding continuationPadding = com.maganati.reglet.internal.TableLayout.cellPadding(table, spanCell);
                    CellLayout continuation = new CellLayout(spanCell, widths[Math.min(columnIndex, widths.length - 1)], continuationPadding.horizontal().points(),
                            continuationPadding.vertical().points(), new ArrayList<>(), coveredBackground[columnIndex], true, false, remaining[columnIndex] == 0);
                    continuation.atSpanStart = coveredAtStart[columnIndex];
                    continuation.atSpanEnd = coveredAtEnd[columnIndex];
                    cells.add(continuation);
                    columnIndex++;
                    continue;
                }
                if (cellIndex >= row.cells().size()) {
                    columnIndex++;
                    continue;
                }
                TableCell cell = row.cells().get(cellIndex++);
                int span = Math.clamp(cell.columnSpan(), 1, Math.max(1, logicalColumns - columnIndex));
                double cellWidth = 0.0;
                for (int offset = 0; offset < span && columnIndex + offset < widths.length; offset++) {
                    cellWidth += widths[columnIndex + offset];
                }
                com.maganati.reglet.internal.TableLayout.Padding padding = com.maganati.reglet.internal.TableLayout.cellPadding(table, cell);
                double padX = padding.horizontal().points();
                double padY = padding.vertical().points();
                double available = Math.max(1, cellWidth - 2 * padX);
                com.maganati.reglet.TableStyleArea area = com.maganati.reglet.internal.TableConditionalStyle.areaOf(table, style, row, rowIndex, columnIndex, logicalColumns);
                // Boxes (images, nested tables) must fit on an empty page together with the padding.
                double maxBoxHeight = Math.max(1, page.contentHeight() - (2 * padY) - 1);
                List<CellLine> lines = buildCellLines(cell, available, maxBoxHeight, depth, area);
                Color styleBackground = conditional;
                if (!row.isHeader() && columnIndex == 0 && style != null && style.firstColumnBackground() != null) {
                    styleBackground = style.firstColumnBackground();
                } else if (!row.isHeader() && columnIndex + span - 1 == logicalColumns - 1 && style != null && style.lastColumnBackground() != null) {
                    styleBackground = style.lastColumnBackground();
                }
                Color background = cell.background() != null ? cell.background() : styleBackground;
                boolean merged = cell.rowSpan() > 1;
                if (merged) {
                    for (int offset = 0; offset < span && columnIndex + offset < logicalColumns; offset++) {
                        remaining[columnIndex + offset] = cell.rowSpan() - 1;
                        coveredCell[columnIndex + offset] = cell;
                        coveredBackground[columnIndex + offset] = background;
                        coveredAtStart[columnIndex + offset] = offset == 0;
                        coveredAtEnd[columnIndex + offset] = offset == span - 1;
                    }
                }
                CellLayout layout = new CellLayout(cell, cellWidth, padX, padY, lines, background, false, merged, false);
                layout.area = area;
                cells.add(layout);
                columnIndex += span;
            }
            // The line height comes from the text of the row's cells; the document's size only for a row without text.
            double lineHeight = 0.0;
            double ascent = 0.0;
            for (CellLayout cell : cells) {
                for (CellLine line : cell.lines) {
                    if (line.atoms == null) {
                        continue;
                    }
                    List<TextAtom> visible = measured(line.atoms);
                    if (visible.isEmpty()) {
                        lineHeight = Math.max(lineHeight, line.empty.height());
                        ascent = Math.max(ascent, line.empty.ascent());
                    }
                    // An inline image raises only its own line (RowLayout.imageRise), not every line of the row.
                    for (TextAtom atom : visible) {
                        if (atom.image == null) {
                            lineHeight = Math.max(lineHeight, atom.font.metrics().lineHeightEm() * atom.fontSize);
                            ascent = Math.max(ascent, atom.font.metrics().ascentEm() * atom.fontSize);
                        }
                    }
                }
            }
            if (lineHeight == 0) {
                lineHeight = defaultMetrics.lineHeightEm() * size;
                ascent = defaultMetrics.ascentEm() * size;
            }
            if (lineHeight + 2 * tablePadY > page.contentHeight()) {
                throw new com.maganati.reglet.UnsupportedFeatureException("PDF: a table row is taller than the available page content.");
            }
            // Row height (Y02): a minimum is for the content (padding and grid come on top), an exact height includes both.
            double requestedHeight = row.height() != null ? row.height().points() : 0;
            double minimumPadding = requestedHeight > 0 ? 2 * (cells.isEmpty() ? tablePadY : cells.stream().mapToDouble(cell -> cell.padY).max().orElseThrow()) : 0;
            result.add(new RowLayout(row.isHeader(), cells, lineHeight, ascent, row.heightRule() != TableRowHeightRule.EXACTLY ? requestedHeight + minimumPadding : 0,
                    row.heightRule() == TableRowHeightRule.EXACTLY ? requestedHeight : 0, tablePadY, styleBorder));
            rowIndex++;
        }
        // As Word does, a horizontal border takes its width in the row below it: the text starts below the border.
        double previousBottom = 0.0;
        for (int index = 0; index < result.size(); index++) {
            RowLayout row = result.get(index);
            double top = Math.max(previousBottom,
                    maxOrZero(row.cells.stream().filter(cell -> !cell.continuation).mapToDouble(cell -> borderWidth(cell, row.border, true))));
            previousBottom = maxOrZero(row.cells.stream().filter(cell -> !cell.merged).mapToDouble(cell -> borderWidth(cell, row.border, false)));
            // Only the table's grid takes its room in the row; Word draws a cell's own border inside the row.
            double grid = maxOrZero(row.cells.stream().filter(cell -> !cell.continuation).mapToDouble(cell -> gridWidth(
                    cell.area != null && cell.area.border() != null ? cell.area.border() : row.border != null ? row.border : DEFAULT_TABLE_BORDER)));
            if (row.exactHeight == 0) {
                RowLayout copy = row.copy();
                copy.borderTop = Math.min(grid, top);
                result.set(index, copy);
            }
        }
        spreadRowSpans(result);
        for (int index = 0; index < result.size(); index++) {
            // A row kept together moves whole to the next page, if a page can hold it.
            if (table.rows().get(index).keepTogether() && result.get(index).naturalHeight() <= page.contentHeight()) {
                RowLayout copy = result.get(index).copy();
                copy.keepHeight = Math.max(copy.keepHeight, copy.naturalHeight());
                result.set(index, copy);
            }
        }
        // A row with a paragraph that keeps with the next moves to the next page with the start of the next row.
        for (int index = result.size() - 2; index >= 0; index--) {
            boolean keeps = table.rows().get(index).cells().stream().anyMatch(cell -> cell.blocks().stream()
                    .anyMatch(block -> block instanceof Heading || (block instanceof Paragraph paragraph && Boolean.TRUE.equals(styleOf(paragraph).keepWithNext()))));
            if (!keeps) {
                continue;
            }
            RowLayout next = result.get(index + 1);
            double total = result.get(index).naturalHeight() + (next.keepHeight > 0 ? next.keepHeight : Math.min(next.naturalHeight(), firstPieceHeight(next)));
            if (total <= page.contentHeight()) {
                RowLayout copy = result.get(index).copy();
                copy.keepHeight = Math.max(copy.keepHeight, total);
                result.set(index, copy);
            }
        }
        return result;
    }

    private static double gridWidth(ParagraphBorder border) {
        return border.style() == BorderStyle.NONE ? 0 : border.width().points();
    }

    private static double borderWidth(CellLayout cell, ParagraphBorder tableBorder, boolean top) {
        ParagraphBorders borders = cell.cell.borders();
        ParagraphBorder border = borders != null ? (top ? borders.top() : borders.bottom()) : null;
        if (border == null) {
            border = cell.area != null && cell.area.border() != null ? cell.area.border() : tableBorder != null ? tableBorder : DEFAULT_TABLE_BORDER;
        }
        return border.style() == BorderStyle.NONE ? 0 : border.width().points();
    }

    private static double tableBottomBand(List<RowLayout> rows) {
        if (rows.isEmpty() || rows.get(rows.size() - 1).exactHeight > 0) {
            return 0;
        }
        RowLayout last = rows.get(rows.size() - 1);
        return maxOrZero(last.cells.stream().filter(cell -> !cell.merged).mapToDouble(cell -> borderWidth(cell, last.border, false)));
    }

    private void spreadRowSpans(List<RowLayout> rows) {
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            for (int index = 0; index < rows.get(rowIndex).cells.size(); index++) {
                CellLayout cell = rows.get(rowIndex).cells.get(index);
                int last = Math.min(rowIndex + cell.cell.rowSpan() - 1, rows.size() - 1);
                if (!cell.merged || last == rowIndex) {
                    continue;
                }
                CellLayout spanned = cell.copy();
                spanned.spanned = true;
                rows.get(rowIndex).cells.set(index, spanned);
                double height = 0;
                for (int i = rowIndex; i <= last; i++) {
                    height += rows.get(i).naturalHeight();
                }
                RowLayout current = rows.get(rowIndex);
                double content = current.borderTop + cell.lines.stream().mapToDouble(current::heightOf).sum() + (2 * cell.padY);
                double total = Math.max(height, content);
                if (total > page.contentHeight() || (content > height && rows.get(last).exactHeight > 0)) {
                    rows.get(rowIndex).cells.set(index, cell);
                    continue;
                }
                if (content > height) {
                    RowLayout lastRow = rows.get(last).copy();
                    lastRow.minHeight = rows.get(last).naturalHeight() - rows.get(last).borderTop + content - height;
                    rows.set(last, lastRow);
                }
                RowLayout kept = rows.get(rowIndex).copy();
                kept.keepHeight = Math.max(kept.keepHeight, total);
                rows.set(rowIndex, kept);
            }
        }
    }

    private List<CellLine> buildCellLines(TableCell cell, double available, double maxBoxHeight, int depth, com.maganati.reglet.TableStyleArea area) {
        List<CellLine> lines = new ArrayList<>();
        List<Block> textBlocks = new ArrayList<>();
        Runnable flushText = () -> flushCellText(textBlocks, lines, cell, available, area);
        for (Block cellBlock : flattenCellLists(cell.blocks(), 0, numbering, this::bullet)) {
            // An embedded object is its preview picture (ADR-0029).
            Block block = cellBlock instanceof EmbeddedObject embeddedObject ? previewImage(embeddedObject) : cellBlock;
            if (block == null) {
                continue;
            }
            switch (block) {
                case Paragraph paragraph -> textBlocks.add(block);
                case Heading heading -> textBlocks.add(block);
                case ImageBlock image when image.mediaType() == ImageMediaType.SVG -> {
                    // Vector graphics inside a cell are drawn like an image.
                    flushText.run();
                    images.check(image);
                    List<String> warnings = new ArrayList<>();
                    SvgDrawing drawing = SvgConverter.tryConvert(image.rawData(), page::alphaState, warnings, page::renderSvgText, page::registerSvgGradient,
                            page::registerSvgPattern, (bytes, type) -> {
                                PdfPageRenderer.RegisteredImage registered = page.registerSvgImage(bytes, type);
                                return registered != null ? new PdfImageHandle(registered.resourceName(), registered.width(), registered.height()) : null;
                            }, page.registerForm, page.registerMask, page.registerAlphaMask);
                    warnings.forEach(handler::report);
                    if (drawing == null) {
                        break;
                    }
                    ImageLayout.Size svgSize = ImageLayout.resolve(image);
                    double svgScale = Math.min(1, Math.min(available / svgSize.width().points(), maxBoxHeight / svgSize.height().points()));
                    double boxWidth = svgSize.width().points() * svgScale;
                    double boxHeight = svgSize.height().points() * svgScale;
                    CellLine line = new CellLine(null, boxWidth, boxHeight, (x, top) -> drawCropped(image.crop(), boxWidth, boxHeight, x, top - boxHeight,
                            (drawWidth, drawHeight, drawX, drawY) -> page.drawVector(drawing, drawWidth, drawHeight, drawX, drawY)));
                    line.figure = true;
                    line.altText = image.altText();
                    lines.add(line);
                }
                case ImageBlock image -> {
                    flushText.run();
                    PdfImageHandle handle = images.image(image);
                    double scale = Math.min(1, Math.min(available / handle.width(), maxBoxHeight / handle.height()));
                    double width = handle.width() * scale;
                    double height = handle.height() * scale;
                    CellLine line = new CellLine(null, width, height, (x, top) -> drawCropped(image.crop(), width, height, x, top - height,
                            (drawWidth, drawHeight, drawX, drawY) -> page.drawImage(handle.resourceName(), drawWidth, drawHeight, drawX, drawY)));
                    line.figure = true;
                    line.altText = image.altText();
                    lines.add(line);
                }
                case Chart chart -> {
                    flushText.run();
                    double chartScale = Math.min(1, Math.min(available / chart.width().points(), maxBoxHeight / chart.height().points()));
                    double chartWidth = chart.width().points() * chartScale;
                    double chartHeight = chart.height().points() * chartScale;
                    CellLine line = new CellLine(null, chartWidth, chartHeight,
                            (x, top) -> page.drawChart(chart, chartWidth, chartHeight, x, top - chartHeight, handler::report));
                    line.figure = true;
                    line.altText = chart.altText() != null ? chart.altText() : chart.title();
                    lines.add(line);
                }
                case Equation equation -> {
                    // A formula in a cell: laid out like a display equation, scaled down to the cell.
                    flushText.run();
                    MathLayout.Box mathBox = page.mathLayout().layout(equation.root(), defaults.fontSize().points());
                    reportMissingMathGlyphs(mathBox);
                    double mathScale = Math.min(1, Math.min(available / Math.max(1, mathBox.width), maxBoxHeight / Math.max(1, mathBox.height())));
                    double mathWidth = mathBox.width * mathScale;
                    double mathHeight = mathBox.height() * mathScale;
                    double shift = switch (equation.alignment()) {
                        case CENTER -> (available - mathWidth) / 2;
                        case RIGHT -> available - mathWidth;
                        case null, default -> 0;
                    };
                    lines.add(new CellLine(null, mathWidth, mathHeight, (x, top) -> {
                        page.beginStructure("Formula", equation.altText());
                        page.drawMath(mathBox, x + shift, top - mathBox.ascent * mathScale, mathScale);
                        page.endStructure();
                    }));
                }
                case DrawingShape shape -> {
                    // In a cell a shape stands in the line, also a floating one, as a picture does.
                    flushText.run();
                    double shapeScale = Math.min(1, Math.min(available / Math.max(1, shape.width().points()), maxBoxHeight / Math.max(1, shape.height().points())));
                    double shapeWidth = shape.width().points() * shapeScale;
                    double shapeHeight = shape.height().points() * shapeScale;
                    CellLine line = new CellLine(null, shapeWidth, Math.max(1, shapeHeight),
                            (x, top) -> drawTurnedShape(shape, shapeWidth, shapeHeight, x, top - shapeHeight, 4));
                    line.figure = shape.kind() != ShapeKind.TEXT_BOX;
                    line.altText = shape.altText();
                    lines.add(line);
                }
                case ShapeGroup group -> {
                    flushText.run();
                    double groupScale = Math.min(1, Math.min(available / group.width().points(), maxBoxHeight / group.height().points()));
                    double groupWidth = group.width().points() * groupScale;
                    double groupHeight = group.height().points() * groupScale;
                    CellLine line = new CellLine(null, groupWidth, groupHeight, (x, top) -> drawShapeGroup(group, groupScale, x, top));
                    line.figure = group.isFigure();
                    line.altText = group.altText();
                    lines.add(line);
                }
                case FormField field -> {
                    flushText.run();
                    double fieldWidth = Math.min(field.width().points(), available);
                    double fieldHeight = Math.min(field.height().points(), maxBoxHeight);
                    lines.add(new CellLine(null, fieldWidth, fieldHeight, (x, top) -> page.addFormWidget(field, x, top - fieldHeight, fieldWidth, fieldHeight)));
                }
                case TableBlock nested -> {
                    flushText.run();
                    int previousHeadingIndex = headingIndex;
                    int previousFootnoteNumber = footnoteNumber;
                    int previousEndnoteNumber = endnoteNumber;
                    int previousEndnoteCount = endnotes.size();
                    CellLine box = depth < MAX_NESTED_TABLE_DEPTH ? layoutNestedTable(nested, available, maxBoxHeight, depth + 1) : null;
                    if (box != null) {
                        if (box.height > 0) {
                            lines.add(box);
                        }
                    } else {
                        headingIndex = previousHeadingIndex;
                        footnoteNumber = previousFootnoteNumber;
                        endnoteNumber = previousEndnoteNumber;
                        endnotes.subList(previousEndnoteCount, endnotes.size()).clear();
                        handler.report("PDF: a nested table that is too deep or taller than a page is drawn as text.");
                        textBlocks.addAll(flattenNestedTable(nested));
                    }
                }
                default -> handler.report("PDF: " + block.getClass().getSimpleName() + " in table cells is not rendered.");
            }
        }
        flushText.run();
        if (lines.isEmpty()) {
            // A cell without blocks holds an empty paragraph in the document's font, as in Word.
            FontAndSize empty = markFormat(null, null);
            CellLine line = CellLine.text(new ArrayList<>(), true, 0, null, null);
            line.empty = new EmptyMetrics(empty.font().metrics().lineHeightEm() * empty.size(), empty.font().metrics().ascentEm() * empty.size());
            lines.add(line);
        }
        return lines;
    }

    private void flushCellText(List<Block> textBlocks, List<CellLine> lines, TableCell cell, double available, com.maganati.reglet.TableStyleArea area) {
        if (textBlocks.isEmpty()) {
            return;
        }
        // Per paragraph: its left, right and first-line indent apply inside the cell as in Word and LibreOffice.
        for (Block block : textBlocks) {
            ParagraphStyle style = block instanceof Heading heading ? heading.style() : styleOf((Paragraph) block);
            String title = block instanceof Heading cellHeading ? HeadingScan.plainText(cellHeading.inlines()) : "";
            Integer cellHeadingIndex = !band && !title.isEmpty() ? headingIndex++ : null;
            double left = Math.max(0, lengthOrZero(style.leftIndent()));
            double width = Math.max(1, available - left - Math.max(0, lengthOrZero(style.rightIndent())));
            double firstIndent = Math.max(-left, lengthOrZero(style.firstLineIndent()));
            double spaceBefore = lengthOrZero(style.spaceBefore());
            double spaceAfter = ParagraphSpacing.spaceAfter(style, true);
            List<TextAtom> atoms = extractAtoms(List.of(block), cell, area);
            FontAndSize empty = markFormat(block instanceof Heading sizedHeading ? Typography.headingSize(sizedHeading.level()).points() : null,
                    com.maganati.reglet.internal.TableLayout.cellParagraphStyle(style, cell));
            int segmentStart = 0;
            boolean firstSegment = true;
            int paragraphStart = lines.size();
            for (int index = 0; index <= atoms.size(); index++) {
                if (index < atoms.size() && !atoms.get(index).isHardBreak) {
                    continue;
                }
                double firstWidth = firstSegment ? Math.max(1, width - firstIndent) : width;
                List<List<TextAtom>> wrapped = wrapAtoms(new ArrayList<>(atoms.subList(segmentStart, index)), width, style.tabStops(), firstWidth, null, left,
                        left + (firstSegment ? firstIndent : 0));
                for (int line = 0; line < wrapped.size(); line++) {
                    boolean first = firstSegment && line == 0;
                    CellLine cellLine = CellLine.text(wrapped.get(line), line == wrapped.size() - 1, left + (first ? firstIndent : 0), first ? firstWidth : width,
                            style.tabStops());
                    cellLine.heading = first && block instanceof Heading h2 && !title.isEmpty() ? new HeadingRef(h2.level().value(), title, cellHeadingIndex) : null;
                    cellLine.before = first ? spaceBefore : 0;
                    cellLine.after = index == atoms.size() && line == wrapped.size() - 1 ? spaceAfter : 0;
                    cellLine.spacing = style.lineSpacing();
                    cellLine.empty = new EmptyMetrics(empty.font().metrics().lineHeightEm() * empty.size(), empty.font().metrics().ascentEm() * empty.size());
                    lines.add(cellLine);
                }
                segmentStart = index + 1;
                firstSegment = false;
            }
            // Widow and orphan control: the lines of the paragraph know it, so a page break keeps two on each side.
            if (!Boolean.FALSE.equals(style.widowControl()) && lines.size() - paragraphStart > 1) {
                for (int line = paragraphStart; line < lines.size(); line++) {
                    CellLine copy = lines.get(line).copy();
                    copy.keptParagraph = new int[] {paragraphStart, lines.size()};
                    lines.set(line, copy);
                }
            }
        }
        textBlocks.clear();
    }

    private List<Block> flattenNestedTable(TableBlock table) {
        ReaderGuard.ensureStack();
        List<Block> result = new ArrayList<>();
        for (TableRow row : table.rows()) {
            for (TableCell cell : row.cells()) {
                for (Block block : flattenCellLists(cell.blocks(), 0, numbering, this::bullet)) {
                    if (block instanceof Paragraph || block instanceof Heading) {
                        result.add(block);
                    } else if (block instanceof TableBlock nested) {
                        result.addAll(flattenNestedTable(nested));
                    }
                }
            }
        }
        return result;
    }

    private CellLine layoutNestedTable(TableBlock table, double width, double maxHeight, int depth) {
        List<RowLayout> rows = layoutTable(table, width, depth);
        if (rows.isEmpty()) {
            return new CellLine(null, 0, 0, (x, top) -> {
            });
        }
        double height = rows.stream().mapToDouble(RowLayout::naturalHeight).sum() + tableBottomBand(rows);
        if (height > maxHeight) {
            return null;
        }
        double tableWidth = rows.stream().mapToDouble(row -> row.cells.stream().mapToDouble(cell -> cell.width).sum()).max().orElseThrow();
        double indent = lengthOrZero(table.leftIndent());
        CellLine line = new CellLine(null, tableWidth, height, (left, top) -> {
            double x = left + indent;
            double y = top;
            for (RowLayout row : rows) {
                int[] from = new int[row.cells.size()];
                int[] to = row.cells.stream().mapToInt(cell -> cell.lines.size()).toArray();
                drawRowSlice(row, x, y, row.naturalHeight(), from, to, false, false, "TD", TableCorners.NONE, row.borderTop);
                y -= row.naturalHeight();
            }
        });
        List<Note> notes = new ArrayList<>();
        for (RowLayout row : rows) {
            for (CellLayout cell : row.cells) {
                for (CellLine cellLine : cell.lines) {
                    notes.addAll(cellNotes(cellLine));
                }
            }
        }
        line.notes = notes;
        return line;
    }

    private void renderTableRow(RowLayout row, List<RowLayout> header, TableCorners corners) {
        int[] offsets = new int[row.cells.size()];
        boolean first = true;
        boolean freshPage = false;
        double reservedNoteHeight = 0.0;
        String role = row.isHeader ? "TH" : "TD";
        page.beginContainer("TR");
        while (true) {
            double borderBand = first ? row.borderTop : 0;
            double room = page.cursorY() - page.contentBottom() - reservedNoteHeight - borderBand;
            int[] targets = new int[row.cells.size()];
            double consumed;
            double sliceHeight;
            if (first && row.exactHeight > 0) {
                // A row with a fixed height is not split; its content is clipped to the height.
                for (int index = 0; index < row.cells.size(); index++) {
                    targets[index] = row.cells.get(index).lines.size();
                }
                sliceHeight = row.exactHeight;
                consumed = 0;
            } else {
                consumed = 0;
                boolean blocked = false;
                for (int index = 0; index < row.cells.size(); index++) {
                    CellLayout cell = row.cells.get(index);
                    if (cell.spanned) {
                        targets[index] = cell.lines.size();
                        continue;
                    }
                    double cellAvailable = room - (2 * cell.padY);
                    double height = 0.0;
                    int target = offsets[index];
                    while (target < cell.lines.size() && height + row.heightOf(cell.lines.get(target)) <= cellAvailable + 1e-6) {
                        height += row.heightOf(cell.lines.get(target));
                        target++;
                    }
                    // Widow and orphan control, as in the text: a split paragraph keeps two lines on each page.
                    if (target < cell.lines.size() && target > offsets[index] && !freshPage && !page.isAtPageTop() && cell.lines.get(target).keptParagraph != null
                            && cell.lines.get(target).keptParagraph[0] < target) {
                        int[] kept = cell.lines.get(target).keptParagraph;
                        int start = Math.max(kept[0], offsets[index]);
                        int fit = target - start;
                        int remainingLines = kept[1] - start;
                        int split = remainingLines - fit < 2 ? remainingLines - 2 : fit;
                        if (start == kept[0] && split < 2) {
                            split = 0;
                        }
                        if (split > 0 || start == kept[0]) {
                            for (int moved = start + Math.max(0, split); moved < target; moved++) {
                                height -= row.heightOf(cell.lines.get(moved));
                            }
                            target = start + Math.max(0, split);
                        }
                    }
                    if (target == offsets[index] && target < cell.lines.size()) {
                        if (freshPage || page.isAtPageTop()) {
                            // Even an empty page cannot hold the next line: place it anyway instead of looping forever.
                            height = row.heightOf(cell.lines.get(target));
                            target++;
                        } else {
                            blocked = true;
                        }
                    }
                    targets[index] = target;
                    if (height > 0) {
                        consumed = Math.max(consumed, height + (2 * cell.padY));
                    }
                }
                // The start of a row stays together: if a cell cannot place its first line, the whole row moves on.
                if (blocked && (first || Arrays.equals(targets, offsets))) {
                    newTablePage(header);
                    freshPage = true;
                    reservedNoteHeight = 0;
                    continue;
                }
                if (consumed == 0) {
                    consumed = row.lineHeight + (2 * row.padY);
                }
                consumed += borderBand;
                sliceHeight = first ? Math.max(consumed, row.minHeight + row.borderTop) : consumed;
            }
            // A required height counts when the row is placed; a row that ends here needs room for its bottom border.
            double pageRoom = page.cursorY() - page.contentBottom();
            boolean endsHere = row.exactHeight > 0 || allDone(row, targets);
            double bottomBorder = endsHere ? maxOrZero(row.cells.stream().filter(cell -> !cell.merged).mapToDouble(cell -> borderWidth(cell, row.border, false))) : 0;
            if (first && sliceHeight + bottomBorder > pageRoom + 1e-6) {
                if (!freshPage && !page.isAtPageTop()) {
                    newTablePage(header);
                    freshPage = true;
                    reservedNoteHeight = 0;
                    continue;
                }
                if (row.exactHeight > pageRoom) {
                    handler.report("PDF: a table row with an exact height taller than the page is cut off at the page end.");
                }
                sliceHeight = Math.max(consumed, Math.min(sliceHeight, pageRoom));
            }
            List<Note> notes = new ArrayList<>();
            for (int index = 0; index < row.cells.size(); index++) {
                for (CellLine line : row.cells.get(index).lines.subList(offsets[index], Math.max(offsets[index], targets[index]))) {
                    notes.addAll(cellNotes(line));
                }
            }
            double noteHeight = 0;
            for (Note note : notes) {
                noteHeight += page.footnoteHeight(note.number(), note.text(), notes.size());
            }
            if (noteHeight > 0 && page.hasPendingFootnotes()) {
                newTablePage(header);
                freshPage = true;
                reservedNoteHeight = 0;
                continue;
            }
            if (reservedNoteHeight == 0 && noteHeight > 0 && sliceHeight + noteHeight > page.cursorY() - page.contentBottom()) {
                if (!freshPage && !page.isAtPageTop()) {
                    newTablePage(header);
                    freshPage = true;
                } else {
                    reservedNoteHeight = noteHeight;
                }
                continue;
            }
            for (Note note : notes) {
                page.addFootnote(note.number(), note.text(), notes.size(), noteBookmarks.get(note.number()));
            }
            boolean rowDone = row.exactHeight > 0 || allDone(row, targets);
            // The top radii belong to the first slice of the first row, the bottom radii to the last slice of the last row.
            TableCorners sliceCorners = new TableCorners(first ? corners.top() : 0, rowDone ? corners.bottom() : 0);
            drawRowSlice(row, page.contentLeft() + tableIndent, page.cursorY(), sliceHeight, offsets, targets, page.isAtPageTop(), true, role, sliceCorners, borderBand);
            page.advance(sliceHeight);
            offsets = targets;
            first = false;
            reservedNoteHeight = 0;
            if (rowDone) {
                break;
            }
            newTablePage(header);
            freshPage = true;
        }
        page.endContainer();
    }

    private static boolean allDone(RowLayout row, int[] targets) {
        for (int index = 0; index < targets.length; index++) {
            if (targets[index] < row.cells.get(index).lines.size()) {
                return false;
            }
        }
        return true;
    }

    void renderClosingParagraph() {
        page.ensureSpace(com.maganati.reglet.internal.ClosingParagraph.HEIGHT);
        page.advance(com.maganati.reglet.internal.ClosingParagraph.HEIGHT);
    }

    private void newTablePage(List<RowLayout> header) {
        page.newPage();
        if (header == null) {
            return;
        }
        page.beginArtifact();
        repeatingTableHeader = true;
        for (RowLayout row : header) {
            int[] from = new int[row.cells.size()];
            int[] to = row.cells.stream().mapToInt(cell -> cell.lines.size()).toArray();
            drawRowSlice(row, page.contentLeft() + tableIndent, page.cursorY(), row.naturalHeight(), from, to, page.isAtPageTop(), false, "TD", TableCorners.NONE, row.borderTop);
            page.advance(row.naturalHeight());
        }
        repeatingTableHeader = false;
        page.endArtifact();
    }

    private void putOutlineHeading(int index, OutlineHeading heading) {
        // C# SortedDictionary.Add: a second entry for the same heading is an error.
        if (outlineHeadings.containsKey(index)) {
            throw new IllegalArgumentException("An item with the same key has already been added. Key: " + index);
        }
        outlineHeadings.put(index, heading);
    }

    private void drawRowSlice(RowLayout row, double left, double top, double sliceHeight, int[] from, int[] to, boolean atPageTop, boolean tagged, String role,
            TableCorners corners, double borderBand) {
        // The border band lies above the text; the cell outline runs through the middle of it.
        double outlineTop = top - (borderBand / 2);
        // backgrounds and borders per cell (also for each part of a row across pages).
        double cellX = left;
        for (int index = 0; index < row.cells.size(); index++) {
            CellLayout cell = row.cells.get(index);
            // OF-B04: only the outermost cells of the first and last row take part in the rounded outline.
            double limit = Math.max(0, Math.min(cell.width, sliceHeight) / 2);
            double topRadius = Math.clamp(corners.top(), 0, limit);
            double bottomRadius = Math.clamp(corners.bottom(), 0, limit);
            CellCorners radii = new CellCorners(index == 0 ? topRadius : 0, index == row.cells.size() - 1 ? topRadius : 0, index == row.cells.size() - 1 ? bottomRadius : 0,
                    index == 0 ? bottomRadius : 0);
            if (cell.background != null) {
                page.fillRoundedRectangle(cellX, outlineTop - sliceHeight, cell.width, sliceHeight, radii.topLeft(), radii.topRight(), radii.bottomRight(),
                        radii.bottomLeft(), cell.background);
            }
            drawCellBorders(cell, row.border, cellX, outlineTop - sliceHeight, cell.width, sliceHeight, atPageTop, radii);
            cellX += cell.width;
        }
        double needed = 0.0;
        for (int index = 0; index < row.cells.size(); index++) {
            CellLayout cell = row.cells.get(index);
            if (!cell.spanned) {
                double lines = 0;
                for (int line = from[index]; line < to[index]; line++) {
                    lines += row.heightOf(cell.lines.get(line));
                }
                needed = Math.max(needed, borderBand + lines + (2 * cell.padY));
            }
        }
        double rowWidth = row.cells.stream().mapToDouble(cell -> cell.width).sum();
        boolean clip = row.exactHeight > 0 && sliceHeight < needed;
        if (clip) {
            page.beginClip(left, top - sliceHeight, rowWidth, sliceHeight);
        }
        cellX = left;
        for (int index = 0; index < row.cells.size(); index++) {
            CellLayout cell = row.cells.get(index);
            if (tagged) {
                page.beginContainer(role);
                page.beginStructure("P");
            }
            // vertical alignment (Y02) within the row slice.
            double contentHeight = cell.lines.isEmpty() ? row.lineHeight : cell.lines.stream().mapToDouble(row::heightOf).sum();
            double slack = Math.max(0, (cell.spanned ? Math.max(sliceHeight, row.keepHeight) : sliceHeight) - borderBand - 2 * cell.padY - contentHeight);
            double verticalOffset = switch (cell.cell.verticalAlignment()) {
                case CENTER -> slack / 2;
                case BOTTOM -> slack;
                case null, default -> 0;
            };
            double y = top - borderBand - cell.padY - verticalOffset;
            double innerWidth = cell.width - 2 * cell.padX;
            for (int lineIndex = from[index]; lineIndex < to[index] && y >= page.bandBottom(); lineIndex++) {
                CellLine line = cell.lines.get(lineIndex);
                if (!repeatingTableHeader && !band && line.heading != null && line.heading.index() != null) {
                    int index2 = line.heading.index();
                    putOutlineHeading(index2, new OutlineHeading(line.heading.level(), line.heading.title(), page.currentPageObject(), y));
                    if (tocPages != null || collectedPages != null) {
                        outline.addBookmark(tocAnchor(index2), page.currentPageObject(), y);
                    }
                    recordHeadingPage(index2);
                }
                if (line.atoms != null) {
                    List<TextAtom> atoms = line.atoms;
                    TextAlignment alignment = !atoms.isEmpty() ? atoms.get(0).alignment : TextAlignment.LEFT;
                    double lineWidth = lineWidth(atoms);
                    double lineAvailable = line.available != null ? line.available : innerWidth;
                    double lineX = cellX + cell.padX + line.indent + Math.max(0, alignmentOffset(alignment, lineAvailable, lineWidth));
                    double justifyExtra = 0.0;
                    if (alignment == TextAlignment.JUSTIFY && !line.lastOfParagraph) {
                        justifyExtra = justification(atoms, lineX, lineX + lineAvailable, line.tabStops, cellX + cell.padX);
                    }
                    // Right to left the line is mirrored inside the cell's inner box.
                    Double cellMirror = !atoms.isEmpty() && atoms.get(0).rightToLeft ? (2 * (cellX + cell.padX)) + innerWidth : null;
                    double ascent = line.spacing != null && line.spacing.rule() == LineSpacingRule.EXACTLY ? exactLineAscent(line.spacing)
                            : row.ascentOf(line) + atLeastExtra(line.spacing, row.textHeightOf(line));
                    writeAtoms(atoms, lineX, y - line.before - ascent - row.imageRise(line), justifyExtra, line.tabStops, cellMirror, cellX + cell.padX);
                    y -= row.heightOf(line);
                } else {
                    double boxX = cellX + cell.padX + Math.max(0, alignmentOffset(cell.cell.alignment(), innerWidth, line.width));
                    // An image is its own structure element, inside the paragraph of the cell.
                    if (tagged && line.figure) {
                        page.endStructure();
                        page.beginStructure("Figure", line.altText);
                        line.draw.draw(boxX, y);
                        page.endStructure();
                        page.beginStructure("P");
                    } else {
                        line.draw.draw(boxX, y);
                    }
                    y -= line.height;
                }
            }
            if (tagged) {
                page.endStructure();
                page.endContainer();
            }
            cellX += cell.width;
        }
        if (clip) {
            page.endClip();
        }
    }

    private static ParagraphBorder firstNonNull(ParagraphBorder... borders) {
        for (ParagraphBorder border : borders) {
            if (border != null) {
                return border;
            }
        }
        return null;
    }

    private void drawCellBorders(CellLayout cell, ParagraphBorder tableBorder, double x, double y, double width, double height, boolean atPageTop, CellCorners radii) {
        ParagraphBorders borders = cell.cell.borders();
        ParagraphBorder areaBorder = cell.area != null ? cell.area.border() : null;
        if (borders == null && tableBorder == null && areaBorder == null && !cell.merged && !cell.continuation && !radii.isRounded()) {
            page.strokeRectangle(x, y, width, height, Typography.TABLE_BORDER_WIDTH.points(), Color.BLACK);
            return;
        }
        // The border of the cell wins, then the conditional border of the area, then the border of the table.
        ParagraphBorder top = firstNonNull(borders != null ? borders.top() : null, areaBorder, tableBorder, DEFAULT_TABLE_BORDER);
        ParagraphBorder bottom = firstNonNull(borders != null ? borders.bottom() : null, areaBorder, tableBorder, DEFAULT_TABLE_BORDER);
        ParagraphBorder left = firstNonNull(borders != null ? borders.left() : null, areaBorder, tableBorder, DEFAULT_TABLE_BORDER);
        ParagraphBorder right = firstNonNull(borders != null ? borders.right() : null, areaBorder, tableBorder, DEFAULT_TABLE_BORDER);
        if (!cell.continuation || atPageTop) {
            drawCellBorderSide(top, x + radii.topLeft(), y + height, x + width - radii.topRight(), y + height);
        }
        if (!cell.merged && (!cell.continuation || cell.lastContinuation)) {
            drawCellBorderSide(bottom, x + radii.bottomLeft(), y, x + width - radii.bottomRight(), y);
        }
        if (!cell.continuation || cell.atSpanStart) {
            drawCellBorderSide(left, x, y + height - radii.topLeft(), x, y + radii.bottomLeft());
        }
        if (!cell.continuation || cell.atSpanEnd) {
            drawCellBorderSide(right, x + width, y + height - radii.topRight(), x + width, y + radii.bottomRight());
        }
        // The corner arcs belong to the horizontal border of their corner, so a rounded corner never invents a colour.
        drawCornerArc(top, x + radii.topLeft(), y + height, radii.topLeft(), Corner.TOP_LEFT);
        drawCornerArc(top, x + width - radii.topRight(), y + height, radii.topRight(), Corner.TOP_RIGHT);
        drawCornerArc(bottom, x + width - radii.bottomRight(), y, radii.bottomRight(), Corner.BOTTOM_RIGHT);
        drawCornerArc(bottom, x + radii.bottomLeft(), y, radii.bottomLeft(), Corner.BOTTOM_LEFT);
    }

    private enum Corner {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_RIGHT,
        BOTTOM_LEFT
    }

    private void drawCornerArc(ParagraphBorder border, double x, double y, double radius, Corner corner) {
        if (border == null || border.style() == BorderStyle.NONE || radius <= 0) {
            return;
        }
        // The quarter circle of radius r around (x, y); the control points sit at kappa × r from the tangents.
        final double kappa = 0.5522847498307933;
        double k = radius * kappa;
        double[] p = switch (corner) {
            case TOP_LEFT -> new double[] {x, y - radius, x, y - radius + k, x - radius + k, y, x - radius, y};
            case TOP_RIGHT -> new double[] {x, y - radius, x, y - radius + k, x + radius - k, y, x + radius, y};
            case BOTTOM_RIGHT -> new double[] {x, y + radius, x, y + radius - k, x + radius - k, y, x + radius, y};
            default -> new double[] {x, y + radius, x, y + radius - k, x - radius + k, y, x - radius, y};
        };
        page.strokeCurve(p[0], p[1], p[2], p[3], p[4], p[5], p[6], p[7], border.width().points(), border.color());
    }

    private void drawCellBorderSide(ParagraphBorder border, double x1, double y1, double x2, double y2) {
        if (border == null || border.style() == BorderStyle.NONE) {
            return;
        }
        if (Math.abs(x2 - x1) < 1e-6 && Math.abs(y2 - y1) < 1e-6) {
            // Both corners of that side are fully rounded: the arcs form the outline.
            return;
        }
        drawBorderLine(border, x1, y1, x2, y2);
    }

    private static double firstPieceHeight(RowLayout row) {
        return row.borderTop + Math.max(Math.max(row.minHeight, row.lineHeight + (2 * row.padY)),
                maxOrZero(row.cells.stream().filter(cell -> !cell.spanned && !cell.lines.isEmpty()).mapToDouble(cell -> row.heightOf(cell.lines.get(0)) + (2 * cell.padY))));
    }

    private static List<Note> cellNotes(CellLine line) {
        if (line.notes != null) {
            return line.notes;
        }
        List<Note> notes = new ArrayList<>();
        if (line.atoms != null) {
            for (TextAtom atom : line.atoms) {
                if (atom.note != null) {
                    notes.add(atom.note);
                }
            }
        }
        return notes;
    }

    private TextAtom plainAtom(String text, PdfFontHandle font, double size, Color color) {
        return new TextAtom(text, font, size, color);
    }

    private TextAtom markerAtom(Double headingSize) {
        return new TextAtom("", page.fonts().font(null, false, false), headingSize != null ? headingSize : defaults.fontSize().points(), defaults.textColor());
    }

    private List<TextAtom> buildAtoms(List<Inline> inlines, Double headingSize, ParagraphStyle paragraphStyle) {
        List<TextAtom> atoms = new ArrayList<>();
        List<Inline> expanded = new ArrayList<>();
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                expanded.addAll(splitByFont(run, headingSize, paragraphStyle));
            } else {
                expanded.add(inline);
            }
        }
        for (Inline inline : expanded) {
            if (inline instanceof Bookmark bookmark) {
                TextAtom atom = markerAtom(headingSize);
                atom.bookmark = bookmark;
                atoms.add(atom);
                continue;
            }
            if (inline instanceof Comment comment) {
                TextAtom atom = markerAtom(headingSize);
                atom.comment = comment;
                atoms.add(atom);
                continue;
            }
            if (inline instanceof Hyperlink hyperlink) {
                for (TextAtom atom : buildAtoms(hyperlink.inlines(), headingSize, paragraphStyle)) {
                    TextAtom linked = atom.copy();
                    linked.hyperlink = hyperlink.target();
                    atoms.add(linked);
                }
                continue;
            }
            if (inline instanceof com.maganati.reglet.PageNumberField) {
                // The page number follows the section's numbering (PageNumberStart), as in the header/footer.
                atoms.add(fieldAtom(page.displayPageNumberText(), headingSize, paragraphStyle));
                continue;
            }
            if (inline instanceof com.maganati.reglet.PageCountField) {
                if (page.totalPages() != null) {
                    atoms.add(fieldAtom(Integer.toString(page.totalPages()), headingSize, paragraphStyle));
                } else {
                    handler.report("PDF: the total page count (NUMPAGES) is not resolved.");
                }
                continue;
            }
            if (inline instanceof DateField dateField) {
                atoms.add(fieldAtom(dateText(dateField), headingSize, paragraphStyle));
                continue;
            }
            if (inline instanceof com.maganati.reglet.AlignmentTab) {
                // Left in a table cell or a text box (see AlignmentTabs): a plain tab there.
                TextAtom atom = markerAtom(headingSize);
                atom.isTab = true;
                atoms.add(atom);
                continue;
            }
            if (inline instanceof com.maganati.reglet.IndexEntry indexEntry) {
                // A zero-width target; the next pass reads its page for the index.
                String markAnchor = fields.lists() != null ? fields.lists().markAnchor(indexEntry) : null;
                if (markAnchor != null) {
                    TextAtom atom = markerAtom(headingSize);
                    atom.bookmark = new Bookmark(markAnchor);
                    atoms.add(atom);
                }
                continue;
            }
            if (inline instanceof com.maganati.reglet.Field caption && fields.lists() != null && fields.lists().captionAnchor(caption) != null) {
                TextAtom atom = markerAtom(headingSize);
                atom.bookmark = new Bookmark(fields.lists().captionAnchor(caption));
                atoms.add(atom);
            }
            if (inline instanceof com.maganati.reglet.PageRefField || inline instanceof com.maganati.reglet.DocPropertyField
                    || inline instanceof com.maganati.reglet.DocVariableField || inline instanceof com.maganati.reglet.Field) {
                String value = resolveField(inline);
                if (value != null) {
                    atoms.add(fieldAtom(value, headingSize, paragraphStyle));
                }
                continue;
            }
            if (inline instanceof Footnote bandNote && band) {
                // A band carries no note, so the text stays visible at the reference.
                handler.report("PDF: a note in a header or footer is written as text.");
                String bandText = com.maganati.reglet.internal.NoteScan.text(bandNote);
                if (bandText != null && !bandText.isEmpty()) {
                    atoms.add(plainAtom(bandText, page.fonts().font(null, false, false), headingSize != null ? headingSize : defaults.fontSize().points(),
                            defaults.textColor()));
                }
                continue;
            }
            if (inline instanceof Footnote footnote) {
                // The reference marker is a superscript number (phase Z, Z08).
                boolean isEndnote = footnote.kind() == com.maganati.reglet.NoteKind.ENDNOTE;
                int number = isEndnote ? ++endnoteNumber : ++footnoteNumber;
                String noteText = plainText(footnote.blocks());
                List<String> names = noteBookmarkNames(footnote.blocks());
                if (isEndnote) {
                    endnotes.add(new Endnote(number, noteText, names));
                } else {
                    noteBookmarks.put(number, names);
                }
                double base = headingSize != null ? headingSize : defaults.fontSize().points();
                TextAtom atom = plainAtom(Integer.toString(number), page.fonts().font(null, false, false), base * 0.7, defaults.textColor());
                atom.baselineShift = base * 0.33;
                atom.note = !isEndnote ? new Note(number, noteText) : null;
                atoms.add(atom);
                continue;
            }
            if (inline instanceof com.maganati.reglet.InlineImage inlineImage) {
                // An inline SVG (also an EMF or WMF read as one) is drawn as vectors; its raster fallback stands in when it cannot be.
                SvgDrawing vector = inlineImage.image().mediaType() == ImageMediaType.SVG ? vectorDrawing(inlineImage.image()) : null;
                ImageLayout.Size vectorSize = vector != null ? ImageLayout.resolve(inlineImage.image()) : null;
                if (vector != null && vectorSize.width().points() > 0 && vectorSize.height().points() > 0) {
                    double vectorFit = Math.min(1, Math.min(page.contentWidth() / vectorSize.width().points(), page.contentHeight() * 0.9 / vectorSize.height().points()));
                    RunFormat vectorFormat = plainRunFormat(null, headingSize, paragraphStyle);
                    TextAtom vectorAtom = plainAtom("\uFFFC", vectorFormat.font(), vectorFormat.size(), vectorFormat.color());
                    vectorAtom.image = new InlineImageBox(null, vectorSize.width().points() * vectorFit, vectorSize.height().points() * vectorFit,
                            inlineImage.image().crop(), inlineImage.image().altText(), vector);
                    atoms.add(vectorAtom);
                    continue;
                }

                ImageBlock image = inlineImage.image().mediaType() == ImageMediaType.SVG ? inlineImage.image().rasterFallback() : inlineImage.image();
                if (image == null) {
                    handler.report("PDF: an inline SVG image that cannot be drawn and has no raster fallback is left out.");
                    continue;
                }
                // As a block image does, a picture larger than the page is scaled down to fit.
                PdfImageHandle handle = images.image(image);
                double fit = Math.min(1, Math.min(page.contentWidth() / handle.width(), page.contentHeight() * 0.9 / handle.height()));
                RunFormat format = plainRunFormat(null, headingSize, paragraphStyle);
                TextAtom atom = plainAtom("￼", format.font(), format.size(), format.color());
                atom.image = new InlineImageBox(handle, handle.width() * fit, handle.height() * fit, image.crop(), inlineImage.image().altText(), null);
                atoms.add(atom);
                continue;
            }
            if (!(inline instanceof TextRun rawRun)) {
                continue;
            }
            // ADR-0010: the paragraph style provides the base, the character style overrides it and the run wins.
            TextRun run = RunFormatResolver.resolve(rawRun, paragraphStyle, RunFormatResolver.find(characterStyles, rawRun.characterStyleName()));
            if (Boolean.TRUE.equals(run.hidden())) {
                continue;
            }
            PdfFontHandle chosen = page.fonts().font(run.fontFamily(), Boolean.TRUE.equals(run.bold()) || headingSize != null, Boolean.TRUE.equals(run.italic()));
            double size = run.fontSize() != null ? run.fontSize().points() : headingSize != null ? headingSize : defaults.fontSize().points();
            Color color = run.color() != null ? run.color() : defaults.textColor();
            // Word's w:kern: kerning only from the threshold size on.
            if (run.kerning() != null && size < run.kerning().points()) {
                chosen = chosen.withoutKerning();
            }
            PdfFontHandle font = chosen;
            String renderedText = run.text().replace("\r", "").replace("\n", "");
            if (!font.canEncode(Boolean.TRUE.equals(run.allCaps()) || Boolean.TRUE.equals(run.smallCaps()) ? upperInvariant(renderedText) : renderedText)) {
                handler.report(font.isEmbedded() ? "PDF: the embedded font does not contain all required glyphs." : "PDF: characters outside WinAnsi are replaced with '?'.");
            }
            TextUnderlineStyle underlineStyle = run.underlineStyle() != null ? run.underlineStyle() : TextUnderlineStyle.NONE;
            double baselineShift = run.position() != null ? run.position().points()
                    : run.baseline() == com.maganati.reglet.TextBaseline.SUPERSCRIPT ? size * SUPERSCRIPT_SHIFT_FACTOR
                            : run.baseline() == com.maganati.reglet.TextBaseline.SUBSCRIPT ? -size * SUBSCRIPT_SHIFT_FACTOR : 0;
            Color background = run.highlight() != null ? run.highlight() : run.background();
            double characterSpacing = run.characterSpacing() != null ? run.characterSpacing().points() : 0;
            double horizontalScaling = run.horizontalScaling() != null ? run.horizontalScaling() : 100;
            TextRun format = run;
            java.util.function.Consumer<String> addText = text -> {
                // BJ01: the hyphenation patterns insert the soft hyphens (the break opportunities) into the text.
                if (hyphenation != null) {
                    text = hyphenation.applyToText(text);
                }
                String[] parts = text.split("\t", -1);
                for (int partIndex = 0; partIndex < parts.length; partIndex++) {
                    // A soft hyphen is a break opportunity: it is invisible, unless the line ends there.
                    String[] words = parts[partIndex].split("­", -1);
                    for (int wordIndex = 0; wordIndex < words.length; wordIndex++) {
                        for (CapsSegment segment : transformCaps(words[wordIndex], Boolean.TRUE.equals(format.allCaps()), Boolean.TRUE.equals(format.smallCaps()))) {
                            if (segment.text().isEmpty()) {
                                continue;
                            }
                            TextAtom atom = plainAtom(segment.text(), font, size * segment.sizeFactor(), color);
                            atom.underlineStyle = underlineStyle;
                            atom.underlineColor = format.underlineColor();
                            atom.strikethrough = format.strikethrough() != null ? format.strikethrough() : TextStrikethrough.NONE;
                            atom.baselineShift = baselineShift;
                            atom.background = background;
                            atom.characterSpacing = characterSpacing;
                            atom.horizontalScaling = horizontalScaling;
                            atom.border = format.border();
                            atoms.add(atom);
                        }
                        if (wordIndex < words.length - 1) {
                            TextAtom hyphen = plainAtom("", font, size, color);
                            hyphen.isSoftHyphen = true;
                            atoms.add(hyphen);
                        }
                    }
                    if (partIndex < parts.length - 1) {
                        TextAtom tab = plainAtom("", font, size, color);
                        tab.isTab = true;
                        atoms.add(tab);
                    }
                }
            };
            String text = run.text();
            int start = 0;
            for (int index = 0; index < text.length(); index++) {
                char character = text.charAt(index);
                if (character != '\r' && character != '\n' && character != ' ' && character != ' ') {
                    continue;
                }
                if (index > start) {
                    addText.accept(text.substring(start, index));
                }
                TextAtom hardBreak = plainAtom("", font, size, color);
                hardBreak.isHardBreak = true;
                atoms.add(hardBreak);
                if (character == '\r' && index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
                start = index + 1;
            }
            if (start < text.length()) {
                addText.accept(text.substring(start));
            }
        }
        return spaceEastAsianText(atoms, paragraphStyle);
    }

    /** C# {@code ToUpperInvariant}: simple per-code-point upper case (no expansion such as ß → SS). */
    static String upperInvariant(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            builder.appendCodePoint(Character.toUpperCase(codePoint));
        }
        return builder.toString();
    }

    private record RunFormat(PdfFontHandle font, double size, Color color) {}

    private record FontAndSize(PdfFontHandle font, double size) {}

    private TextAtom fieldAtom(String text, Double headingSize, ParagraphStyle paragraphStyle) {
        RunFormat format = plainRunFormat(null, headingSize, paragraphStyle);
        return new TextAtom(text, format.font(), format.size(), format.color());
    }

    private RunFormat plainRunFormat(TextRun raw, Double headingSize, ParagraphStyle paragraphStyle) {
        TextRun run = RunFormatResolver.resolve(raw != null ? raw : new TextRun(""), paragraphStyle,
                raw == null ? null : RunFormatResolver.find(characterStyles, raw.characterStyleName()));
        return new RunFormat(page.fonts().font(run.fontFamily(), Boolean.TRUE.equals(run.bold()) || headingSize != null, Boolean.TRUE.equals(run.italic())),
                run.fontSize() != null ? run.fontSize().points() : headingSize != null ? headingSize : defaults.fontSize().points(),
                run.color() != null ? run.color() : defaults.textColor());
    }

    private FontAndSize markFormat(Double headingSize, ParagraphStyle paragraphStyle) {
        TextRun mark = new TextRun("").withFontFamily(paragraphStyle != null ? paragraphStyle.markFontFamily() : null)
                .withFontSize(paragraphStyle != null ? paragraphStyle.markFontSize() : null);
        RunFormat format = plainRunFormat(mark, headingSize, paragraphStyle);
        return new FontAndSize(format.font(), format.size());
    }

    private String resolveField(Inline field) {
        switch (field) {
            case com.maganati.reglet.PageRefField pageRef -> {
                Integer pageNumber = fields.bookmarkPage(pageRef.bookmarkName());
                if (pageNumber != null) {
                    return Integer.toString(pageNumber);
                }
                if (!fields.hasBookmarkPages()) {
                    // First layout pass: a placeholder of typical width until the pages are known.
                    return "0";
                }
                handler.report(fields.isBandBookmark(pageRef.bookmarkName())
                        ? "PDF: the page reference to the bookmark '" + pageRef.bookmarkName() + "' is not resolved (the bookmark is in a header or a footer)."
                        : "PDF: the page reference to the bookmark '" + pageRef.bookmarkName() + "' is not resolved (bookmark not found).");
                return null;
            }
            case com.maganati.reglet.DocPropertyField property -> {
                String value = fields.documentProperty(property.name());
                if (value != null) {
                    return value;
                }
                handler.report("PDF: the document property '" + property.name() + "' is not set and is not rendered.");
                return null;
            }
            case com.maganati.reglet.DocVariableField variable -> {
                String value = fields.documentVariable(variable.name());
                if (value != null) {
                    return value;
                }
                handler.report("PDF: the document variable '" + variable.name() + "' is not set and is not rendered.");
                return null;
            }
            case com.maganati.reglet.Field generalField -> {
                if (generalField.result() != null) {
                    // The PDF draws the cached result.
                    return generalField.result();
                }
                // AJ02: a field without a cached result is calculated (IF, MERGEFIELD, SEQ, ...).
                com.maganati.reglet.FieldContext context = fields.context().forPage(page.displayPageNumber(), page.totalPages());
                String calculated = com.maganati.reglet.FieldEvaluator.evaluate(generalField, context);
                if (calculated != null) {
                    return calculated;
                }
                // OF-C03: a REF field whose bookmark is missing is reported once by the document (ReferenceScan).
                if (com.maganati.reglet.internal.ReferenceScan.refTarget(generalField.instruction()) != null) {
                    return null;
                }
                handler.report("PDF: the field '" + generalField.instruction() + "' has no result and is not drawn.");
                return null;
            }
            default -> {
                return null;
            }
        }
    }

    private record CapsSegment(String text, double sizeFactor) {}

    private static List<CapsSegment> transformCaps(String text, boolean allCaps, boolean smallCaps) {
        if (allCaps) {
            return List.of(new CapsSegment(upperInvariant(text), 1.0));
        }
        if (!smallCaps) {
            return List.of(new CapsSegment(text, 1.0));
        }
        List<CapsSegment> result = new ArrayList<>();
        StringBuilder builder = new StringBuilder();
        boolean previousIsLower = false;
        boolean hasPrevious = false;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            boolean isLower = Character.getType(character) == Character.LOWERCASE_LETTER;
            if (hasPrevious && isLower != previousIsLower) {
                result.add(new CapsSegment(builder.toString(), previousIsLower ? SMALL_CAPS_SIZE_FACTOR : 1.0));
                builder.setLength(0);
            }
            previousIsLower = isLower;
            hasPrevious = true;
            builder.append(isLower ? Character.toUpperCase(character) : character);
        }
        if (builder.length() > 0) {
            result.add(new CapsSegment(builder.toString(), previousIsLower ? SMALL_CAPS_SIZE_FACTOR : 1.0));
        }
        return result;
    }

    private static List<TextAtom> visualOrder(List<TextAtom> atoms, boolean rightToLeft) {
        List<Integer> codePointList = new ArrayList<>();
        int[] starts = new int[atoms.size()];
        for (int i = 0; i < atoms.size(); i++) {
            starts[i] = codePointList.size();
            for (int codePoint : TextShaper.codePoints(atoms.get(i).text)) {
                codePointList.add(codePoint);
            }
        }
        int paragraphLevel = rightToLeft ? 1 : 0;
        byte[] resolved = com.maganati.reglet.internal.BidiAlgorithm.resolve(codePointList.stream().mapToInt(Integer::intValue).toArray(), paragraphLevel).levels();
        byte[] levels = new byte[atoms.size()];
        boolean allZero = true;
        for (int i = 0; i < atoms.size(); i++) {
            // An atom without text (tab, soft hyphen) stays next to its predecessor.
            levels[i] = !atoms.get(i).text.isEmpty() ? resolved[starts[i]] : i > 0 ? levels[i - 1] : (byte) paragraphLevel;
            allZero &= levels[i] == 0;
        }
        if (!rightToLeft && allZero) {
            return atoms;
        }
        // Tab stops are positions from the start edge: only the words between two tabs move.
        List<TextAtom> result = new ArrayList<>(atoms.size());
        int segmentStart = 0;
        for (int i = 0; i <= atoms.size(); i++) {
            if (i < atoms.size() && !atoms.get(i).isTab) {
                continue;
            }
            int[] order = com.maganati.reglet.internal.BidiAlgorithm.reorderVisual(Arrays.copyOfRange(levels, segmentStart, i));
            for (int k = 0; k < order.length; k++) {
                int index = segmentStart + (rightToLeft ? order[order.length - 1 - k] : order[k]);
                // The shaper orders and mirrors the characters of a word by the levels of the whole line.
                int length = TextShaper.codePoints(atoms.get(index).text).length;
                if (length == 0) {
                    result.add(atoms.get(index));
                } else {
                    TextAtom withLevels = atoms.get(index).copy();
                    withLevels.bidiLevels = Arrays.copyOfRange(resolved, starts[index], starts[index] + length);
                    result.add(withLevels);
                }
            }
            if (i < atoms.size()) {
                result.add(atoms.get(i));
            }
            segmentStart = i + 1;
        }
        return result;
    }

    static String visualText(String text, boolean rightToLeft) {
        int[] codePoints = TextShaper.codePoints(text);
        byte[] levels = com.maganati.reglet.internal.BidiAlgorithm.resolve(codePoints, rightToLeft ? 1 : 0).levels();
        StringBuilder builder = new StringBuilder();
        for (int index : com.maganati.reglet.internal.BidiAlgorithm.reorderVisual(levels)) {
            int codePoint = codePoints[index];
            builder.appendCodePoint((levels[index] & 1) == 1 && com.maganati.reglet.internal.BidiData.hasMirror(codePoint)
                    ? com.maganati.reglet.internal.BidiData.mirror(codePoint) : codePoint);
        }
        return builder.toString();
    }

    /** The parts of an atom that fit the width a part must take, computed lazily like the C# iterator. */
    private static final class SplitToFit {
        private final TextAtom atom;
        private final DoubleSupplier maxWidthNow;
        private int[] runes;
        private int position;
        private double maxWidth;
        private boolean started;
        private boolean whole;
        private boolean done;

        SplitToFit(TextAtom atom, DoubleSupplier maxWidthNow) {
            this.atom = atom;
            this.maxWidthNow = maxWidthNow;
        }

        /** The next part, or null at the end. */
        TextAtom next() {
            if (done) {
                return null;
            }
            if (!started) {
                started = true;
                maxWidth = maxWidthNow.getAsDouble();
                if (atom.note != null || measureAtom(atom) <= maxWidth) {
                    whole = true;
                    done = true;
                    return atom;
                }
                runes = TextShaper.codePoints(atom.text);
            } else {
                // after a yielded part: the width of the next line
                maxWidth = maxWidthNow.getAsDouble();
            }
            StringBuilder part = new StringBuilder();
            double width = 0.0;
            while (position < runes.length) {
                String runeText = new String(Character.toChars(runes[position]));
                double runeWidth = atom.font.measure(runeText, atom.fontSize) * (atom.horizontalScaling / 100.0);
                double gap = part.length() > 0 ? atom.characterSpacing : 0;
                if (part.length() > 0 && width + gap + runeWidth > maxWidth) {
                    TextAtom result = atom.copy();
                    result.text = part.toString();
                    return result;
                }
                part.append(runeText);
                width += gap + runeWidth;
                position++;
            }
            done = true;
            if (part.length() > 0) {
                TextAtom result = atom.copy();
                result.text = part.toString();
                return result;
            }
            return null;
        }
    }

    private static final class WrapState {
        final List<List<TextAtom>> lines = new ArrayList<>();
        List<TextAtom> current = new ArrayList<>();
    }

    private static List<List<TextAtom>> wrapAtoms(List<TextAtom> atoms, double maxWidth) {
        return wrapAtoms(atoms, maxWidth, null, null, null, 0, 0);
    }

    private static List<List<TextAtom>> wrapAtoms(List<TextAtom> atoms, double maxWidth, List<TabStop> tabStops, Double firstLineWidth,
            Function<List<List<TextAtom>>, Double> widthForLine, double tabOffset, double firstTabOffset) {
        WrapState state = new WrapState();
        List<TextAtom> pendingBookmarks = new ArrayList<>();
        double width = 0.0;
        boolean softWrapped = false;
        // The width a part must fit: the current line while it is empty, otherwise the next one.
        DoubleSupplier splitWidth = () -> !state.current.isEmpty() ? maxWidth
                : widthForLine != null ? widthForLine.apply(state.lines) : state.lines.isEmpty() && firstLineWidth != null ? firstLineWidth : maxWidth;
        for (TextAtom atom : atoms) {
            if (atom.bookmark != null || atom.comment != null) {
                pendingBookmarks.add(atom);
                continue;
            }
            if (atom.isHardBreak) {
                state.current.addAll(pendingBookmarks);
                pendingBookmarks.clear();
                state.lines.add(state.current);
                state.current = new ArrayList<>();
                width = 0;
                softWrapped = false;
                continue;
            }
            if (atom.isSoftHyphen) {
                // A break opportunity: no width, invisible unless the line ends here (then the hyphen is drawn).
                state.current.add(atom);
                continue;
            }
            // A tab keeps at least a small gap while wrapping so that text and a right-aligned tab target do not run together.
            List<SplitToFit> sources = new ArrayList<>();
            if (atom.isTab || atom.gap > 0) {
                TextAtom copy = atom.copy();
                sources.add(new SplitToFit(copy, () -> Double.MAX_VALUE));
            } else {
                for (TextAtom part : splitAtSpaces(atom)) {
                    sources.add(new SplitToFit(part, splitWidth));
                }
            }
            for (SplitToFit source : sources) {
                for (TextAtom segment = source.next(); segment != null; segment = source.next()) {
                    boolean isSpace = !segment.isTab && isWhiteSpace(segment.text);
                    double segmentWidth = segment.isTab ? tabAdvance(tabStops, (state.lines.isEmpty() ? firstTabOffset : tabOffset) + width, segment.fontSize)
                            : measureAtom(segment);
                    double lineMax = widthForLine != null ? widthForLine.apply(state.lines) : state.lines.isEmpty() && firstLineWidth != null ? firstLineWidth : maxWidth;
                    if (!state.current.isEmpty() && width + segmentWidth > lineMax) {
                        // BJ01: a break at a soft hyphen of the last word is preferred: the word is split and the hyphen drawn.
                        if (!isSpace) {
                            for (int hyphenIndex : softHyphensOfLastWord(state.current)) {
                                TextAtom hyphen = state.current.get(hyphenIndex).copy();
                                hyphen.text = "-";
                                hyphen.isSoftHyphen = false;
                                List<TextAtom> tail = new ArrayList<>(state.current.subList(hyphenIndex + 1, state.current.size()));
                                double tailWidth = 0;
                                for (TextAtom tailAtom : tail) {
                                    tailWidth += measureAtom(tailAtom);
                                }
                                double headWidth = width - tailWidth;
                                if (headWidth + measureAtom(hyphen) > lineMax) {
                                    continue;
                                }
                                List<TextAtom> head = new ArrayList<>(state.current.subList(0, hyphenIndex));
                                head.add(hyphen);
                                state.lines.add(head);
                                state.current = tail;
                                width = tailWidth;
                                softWrapped = true;
                                lineMax = widthForLine != null ? widthForLine.apply(state.lines) : maxWidth;
                                break;
                            }
                        }
                        // automatic wrap: whitespace at the end of the line otherwise shifts the alignment.
                        if (!state.current.isEmpty() && width + segmentWidth > lineMax) {
                            while (!state.current.isEmpty()) {
                                TextAtom last = state.current.get(state.current.size() - 1);
                                if (last.isTab || last.isSoftHyphen || !isWhiteSpace(last.text)) {
                                    break;
                                }
                                state.current.remove(state.current.size() - 1);
                            }
                            state.lines.add(state.current);
                            state.current = new ArrayList<>();
                            width = 0;
                            softWrapped = true;
                        }
                    }
                    if (isSpace && softWrapped && state.current.isEmpty()) {
                        continue;
                    }
                    if (!isSpace || segment.isTab) {
                        state.current.addAll(pendingBookmarks);
                        pendingBookmarks.clear();
                    }
                    state.current.add(segment);
                    width += segmentWidth;
                }
            }
        }
        state.current.addAll(pendingBookmarks);
        // The last line may consist of a word placed right after a wrap: plan its margins too.
        if (widthForLine != null) {
            widthForLine.apply(state.lines);
        }
        state.lines.add(state.current);
        List<List<TextAtom>> result = new ArrayList<>(state.lines.size());
        for (List<TextAtom> line : state.lines) {
            result.add(joinHyphenParts(line));
        }
        return result;
    }

    private record FontPart(int start, String family, boolean own) {}

    private List<TextRun> splitByFont(TextRun raw, Double headingSize, ParagraphStyle paragraphStyle) {
        String eastAsian = raw.eastAsianFontFamily() != null ? raw.eastAsianFontFamily() : defaults.eastAsianFontFamily();
        List<String> fallbacks = page.fonts().fallbackFamilies();
        if ((eastAsian == null && fallbacks.isEmpty()) || raw.text().isEmpty()) {
            return List.of(raw);
        }
        TextRun run = RunFormatResolver.resolve(raw, paragraphStyle, RunFormatResolver.find(characterStyles, raw.characterStyleName()));
        boolean bold = Boolean.TRUE.equals(run.bold()) || headingSize != null;
        boolean italic = Boolean.TRUE.equals(run.italic());
        Map<String, PdfFontHandle> fonts = new HashMap<>();
        Function<String, PdfFontHandle> fontOf = family -> fonts.computeIfAbsent(family != null ? family : "", key -> page.fonts().font(family, bold, italic));
        List<String> candidates = new ArrayList<>();
        candidates.add(run.fontFamily());
        candidates.add(eastAsian);
        candidates.addAll(fallbacks);
        // Each part's start and family; own marks the run's own family, which the part then keeps as the run names it.
        List<FontPart> parts = new ArrayList<>();
        int position = 0;
        for (int codePoint : TextShaper.codePoints(raw.text())) {
            String text = new String(Character.toChars(codePoint));
            String family;
            boolean own;
            String previousFamily = !parts.isEmpty() ? parts.get(parts.size() - 1).family() : run.fontFamily();
            boolean previousOwn = parts.isEmpty() || parts.get(parts.size() - 1).own();
            // A space stays with the font before it, if that font has it; an East Asian space (U+3000) is East Asian text.
            if (Character.getType(codePoint) == Character.CONTROL
                    || (codePoint <= 0xFFFF && NetChar.isWhiteSpace((char) codePoint) && !isEastAsian(codePoint) && fontOf.apply(previousFamily).canEncode(text))) {
                family = previousFamily;
                own = previousOwn;
            } else {
                String preferred = isEastAsian(codePoint) && eastAsian != null ? eastAsian : run.fontFamily();
                String chosen = preferred;
                if (!fontOf.apply(preferred).canEncode(text)) {
                    for (String candidate : candidates) {
                        PdfFontHandle font = fontOf.apply(candidate);
                        if (font.isEmbedded() && font.canEncode(text)) {
                            chosen = candidate;
                            break;
                        }
                    }
                }
                family = chosen;
                own = Objects.equals(chosen, run.fontFamily());
            }
            if (parts.isEmpty() || !Objects.equals(parts.get(parts.size() - 1).family(), family) || parts.get(parts.size() - 1).own() != own) {
                parts.add(new FontPart(position, family, own));
            }
            position += Character.charCount(codePoint);
        }
        if (parts.size() == 1 && parts.get(0).own()) {
            return List.of(raw);
        }
        List<TextRun> result = new ArrayList<>(parts.size());
        for (int index = 0; index < parts.size(); index++) {
            FontPart part = parts.get(index);
            int end = index + 1 < parts.size() ? parts.get(index + 1).start() : raw.text().length();
            result.add(raw.withTextAndFontFamily(raw.text().substring(part.start(), end), part.own() ? raw.fontFamily() : part.family()));
        }
        return result;
    }

    private enum SpacingClass {
        OTHER,
        EAST_ASIAN,
        LATIN,
        DIGIT
    }

    private static boolean isText(TextAtom atom) {
        return !atom.text.isEmpty() && atom.image == null && !atom.isTab && !atom.isHardBreak && !atom.isSoftHyphen && atom.note == null && atom.bookmark == null
                && atom.comment == null;
    }

    private static List<TextAtom> spaceEastAsianText(List<TextAtom> atoms, ParagraphStyle style) {
        boolean latin = style == null || !Boolean.FALSE.equals(style.eastAsianLatinSpacing());
        boolean digits = style == null || !Boolean.FALSE.equals(style.eastAsianDigitSpacing());
        if (!latin && !digits) {
            return atoms;
        }
        java.util.function.BiPredicate<Integer, Integer> spaced = (left, right) -> {
            SpacingClass a = spacingKind(left);
            SpacingClass b = spacingKind(right);
            if ((a == SpacingClass.EAST_ASIAN && b == SpacingClass.LATIN) || (a == SpacingClass.LATIN && b == SpacingClass.EAST_ASIAN)) {
                return latin;
            }
            if ((a == SpacingClass.EAST_ASIAN && b == SpacingClass.DIGIT) || (a == SpacingClass.DIGIT && b == SpacingClass.EAST_ASIAN)) {
                return digits;
            }
            return false;
        };
        List<TextAtom> result = new ArrayList<>(atoms.size());
        java.util.function.Consumer<TextAtom> add = atom -> {
            if (!result.isEmpty()) {
                TextAtom previous = result.get(result.size() - 1);
                if (isText(previous) && isText(atom)) {
                    int next = scalar(atom.text.codePointAt(0));
                    if (spaced.test(scalar(previous.text.codePointBefore(previous.text.length())), next)) {
                        TextAtom eastAsian = spacingKind(next) == SpacingClass.EAST_ASIAN ? atom : previous;
                        TextAtom gap = atom.copy();
                        gap.text = "";
                        gap.gap = 0.25 * eastAsian.fontSize;
                        gap.hyperlink = null;
                        gap.joinsPrevious = false;
                        result.add(gap);
                    }
                }
            }
            result.add(atom);
        };
        for (TextAtom atom : atoms) {
            if (!isText(atom)) {
                add.accept(atom);
                continue;
            }
            // Within one atom (the same font for both scripts) the text is cut where the room goes.
            int start = 0;
            int previousRune = -1;
            int position = 0;
            String text = atom.text;
            while (position < text.length()) {
                int rune = text.codePointAt(position);
                int length = Character.charCount(rune);
                if (rune <= 0xFFFF && Character.isSurrogate((char) rune)) {
                    rune = 0xFFFD;
                }
                if (previousRune >= 0 && spaced.test(previousRune, rune)) {
                    TextAtom part = atom.copy();
                    part.text = text.substring(start, position);
                    add.accept(part);
                    start = position;
                }
                previousRune = rune;
                position += length;
            }
            if (start == 0) {
                add.accept(atom);
            } else {
                TextAtom rest = atom.copy();
                rest.text = text.substring(start);
                add.accept(rest);
            }
        }
        return result;
    }

    /** A lone surrogate (from a damaged source) counts as U+FFFD. */
    private static int scalar(int codePoint) {
        return codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE ? 0xFFFD : codePoint;
    }

    private static SpacingClass spacingKind(int codePoint) {
        if (isEastAsian(codePoint) && !((codePoint >= 0x3000 && codePoint <= 0x303F) || (codePoint >= 0xFE30 && codePoint <= 0xFE4F) || (codePoint >= 0xFF00 && codePoint <= 0xFFEF))) {
            return SpacingClass.EAST_ASIAN;
        }
        if (codePoint >= '0' && codePoint <= '9') {
            return SpacingClass.DIGIT;
        }
        boolean valid = codePoint >= 0 && codePoint <= 0x10FFFF && (codePoint < 0xD800 || codePoint > 0xDFFF);
        return !isEastAsian(codePoint) && valid && Character.isLetter(codePoint) ? SpacingClass.LATIN : SpacingClass.OTHER;
    }

    private static boolean isEastAsian(int codePoint) {
        return (codePoint >= 0x1100 && codePoint <= 0x11FF) || (codePoint >= 0x2E80 && codePoint <= 0x2FFF) || (codePoint >= 0x3000 && codePoint <= 0x4DBF)
                || (codePoint >= 0x4E00 && codePoint <= 0x9FFF) || (codePoint >= 0xA960 && codePoint <= 0xA97F) || (codePoint >= 0xAC00 && codePoint <= 0xD7FF)
                || (codePoint >= 0xF900 && codePoint <= 0xFAFF) || (codePoint >= 0xFE30 && codePoint <= 0xFE4F) || (codePoint >= 0xFF00 && codePoint <= 0xFFEF)
                || (codePoint >= 0x20000 && codePoint <= 0x3FFFF);
    }

    private static List<TextAtom> joinHyphenParts(List<TextAtom> line) {
        List<TextAtom> joined = new ArrayList<>(line.size());
        for (TextAtom atom : line) {
            TextAtom previous = joined.isEmpty() ? null : joined.get(joined.size() - 1);
            if (atom.joinsPrevious && previous != null && !previous.text.isEmpty()
                    && (previous.text.endsWith("-") || previous.text.endsWith("‐"))) {
                TextAtom merged = previous.copy();
                merged.text = previous.text + atom.text;
                joined.set(joined.size() - 1, merged);
            } else {
                joined.add(atom);
            }
        }
        return joined;
    }

    private static List<Integer> softHyphensOfLastWord(List<TextAtom> atoms) {
        List<Integer> result = new ArrayList<>();
        for (int index = atoms.size() - 1; index >= 0; index--) {
            if (atoms.get(index).isSoftHyphen) {
                result.add(index);
            } else if (atoms.get(index).isTab || (!atoms.get(index).text.isEmpty() && isWhiteSpace(atoms.get(index).text))) {
                break;
            }
        }
        return result;
    }

    private static double tabAdvance(List<TabStop> tabStops, double x, double fontSize) {
        Tab tab = nextTab(tabStops, 0, x, fontSize * MIN_TAB_GAP_EM);
        return tab.alignment() == TabStopAlignment.LEFT ? Math.max(tab.x() - x, 0) : fontSize;
    }

    /** All characters are breaking spaces (true for an empty text, like C# {@code All}). */
    private static boolean isWhiteSpace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!isBreakingSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBreakingSpace(char character) {
        return NetChar.isWhiteSpace(character) && character != ' ' && character != ' ' && character != ' ';
    }

    private static boolean isBreakAfterHyphen(String text, int index) {
        if (index < 2 || isBreakingSpace(text.charAt(index))) {
            return false;
        }
        char c = text.charAt(index);
        if ("-‐,.;:!?)]}\"'»›%­".indexOf(c) >= 0) {
            return false;
        }
        return text.charAt(index - 1) == '‐' || (text.charAt(index - 1) == '-' && Character.isLetterOrDigit(text.charAt(index - 2)));
    }

    private static List<TextAtom> splitAtSpaces(TextAtom atom) {
        List<TextAtom> result = new ArrayList<>();
        int start = 0;
        boolean joins = atom.joinsPrevious;
        String text = atom.text;
        for (int index = 1; index < text.length(); index++) {
            boolean hyphen = isBreakAfterHyphen(text, index);
            if (isBreakingSpace(text.charAt(index)) != isBreakingSpace(text.charAt(start)) || hyphen) {
                TextAtom part = atom.copy();
                part.text = text.substring(start, index);
                part.joinsPrevious = joins;
                result.add(part);
                start = index;
                joins = hyphen;
            }
        }
        if (start < text.length()) {
            TextAtom part = atom.copy();
            part.text = text.substring(start);
            part.joinsPrevious = joins;
            result.add(part);
        }
        return result;
    }

    private record Tab(double x, TabStopLeader leader, TabStopAlignment alignment) {}

    private static Tab nextTab(List<TabStop> tabStops, double lineStart, double x, double minGap) {
        final double defaultTabInterval = 36.0;
        double from = x + Math.max(0.01, minGap);
        if (tabStops != null) {
            List<TabStop> sorted = new ArrayList<>(tabStops);
            sorted.sort(Comparator.comparingDouble(stop -> stop.position().points()));
            for (TabStop stop : sorted) {
                double absolute = lineStart + stop.position().points();
                if (absolute > from) {
                    return new Tab(absolute, stop.leader(), stop.alignment());
                }
            }
        }
        return new Tab(lineStart + (Math.floor((from - lineStart) / defaultTabInterval) + 1) * defaultTabInterval, TabStopLeader.NONE, TabStopAlignment.LEFT);
    }

    private static double measureAtom(TextAtom atom) {
        if (atom.gap > 0) {
            return atom.gap;
        }
        if (atom.isTab) {
            return 0;
        }
        if (atom.image != null) {
            return atom.image.width();
        }
        double width = atom.font.measure(atom.text, atom.fontSize) * (atom.horizontalScaling / 100.0);
        if (Math.abs(atom.characterSpacing) > 1e-9 && !atom.text.isEmpty()) {
            int glyphs = TextShaper.codePoints(atom.text).length;
            if (glyphs > 1) {
                width += atom.characterSpacing * (glyphs - 1);
            }
        }
        return width;
    }

    private static double trailingWidth(List<TextAtom> atoms, int tabIndex, boolean toDecimal) {
        double width = 0.0;
        Double beforeSeparator = null;
        for (int index = tabIndex + 1; index < atoms.size(); index++) {
            TextAtom atom = atoms.get(index);
            if (atom.isTab) {
                break;
            }
            // shortcut: both separators count, whichever comes last; take the language when a text after the number needs it.
            int separator = Math.max(atom.text.lastIndexOf('.'), atom.text.lastIndexOf(','));
            if (toDecimal && separator >= 0) {
                TextAtom head = atom.copy();
                head.text = atom.text.substring(0, separator);
                beforeSeparator = width + measureAtom(head);
            }
            width += measureAtom(atom);
        }
        return beforeSeparator != null ? beforeSeparator : width;
    }

    private static double lineWidth(List<TextAtom> line) {
        double width = 0;
        int end = textEnd(line);
        for (int i = 0; i < end; i++) {
            width += measureAtom(line.get(i));
        }
        return width;
    }

    /**
     * What each word gap of a justified line widens by so that it ends at {@code end}. As in Word, only the gaps after the line's
     * last tab widen, from where that tab leads; text after a right, centre or decimal tab keeps its place.
     */
    private static double justification(List<TextAtom> line, double x, double end, List<TabStop> tabStops, double tabOrigin) {
        int stop = textEnd(line);
        int lastTab = lastTab(line);
        for (int i = 0; i <= lastTab; i++) {
            TextAtom atom = line.get(i);
            if (!atom.isTab) {
                x += measureAtom(atom);
                continue;
            }
            Tab tab = nextTab(tabStops, tabOrigin, x, atom.fontSize * MIN_TAB_GAP_EM);
            if (tab.alignment() != TabStopAlignment.LEFT) {
                return 0;
            }
            x = Math.max(x, tab.x());
        }
        int gaps = 0;
        for (int i = lastTab + 1; i < stop; i++) {
            x += measureAtom(line.get(i));
            gaps += !line.get(i).text.isEmpty() && isWhiteSpace(line.get(i).text) ? 1 : 0;
        }
        return gaps > 0 ? Math.max(0, end - x) / gaps : 0;
    }

    /** The index of the last tab of a line before its trailing spaces, -1 without one. */
    private static int lastTab(List<TextAtom> line) {
        for (int i = textEnd(line) - 1; i >= 0; i--) {
            if (line.get(i).isTab) {
                return i;
            }
        }
        return -1;
    }

    private static int textEnd(List<TextAtom> line) {
        int end = line.size();
        while (end > 0) {
            TextAtom atom = line.get(end - 1);
            if (atom.isTab || atom.image != null || atom.note != null || !isWhiteSpace(atom.text)) {
                break;
            }
            end--;
        }
        return end;
    }

    private static String mixedDirectionText(List<TextAtom> atoms) {
        StringBuilder builder = new StringBuilder();
        boolean rightToLeft = false;
        boolean latin = false;
        for (TextAtom atom : atoms) {
            if (atom.isTab || atom.isSoftHyphen || atom.bookmark != null || atom.comment != null || atom.text.isEmpty()) {
                continue;
            }
            builder.append(atom.text);
            for (int codePoint : TextShaper.codePoints(atom.text)) {
                switch (com.maganati.reglet.internal.BidiData.bidiClass(codePoint)) {
                    case R, AL -> rightToLeft = true;
                    case L -> latin = true;
                    default -> {
                    }
                }
            }
        }
        return rightToLeft && latin ? builder.toString() : null;
    }

    private void writeAtoms(List<TextAtom> atoms, double x, double baseline, double justifyExtra, List<TabStop> tabStops, Double mirrorAxis, Double tabOrigin) {
        new AtomWriter(mirrorAxis, baseline).write(atoms, x, justifyExtra, tabStops, tabOrigin);
    }

    /** Draws a line of atoms (C# {@code WriteAtoms} with its underline and strikethrough state). */
    private final class AtomWriter {
        private final Double mirrorAxis;
        private final double baseline;
        private double underlineStart;
        private double underlineEnd;
        private double underlineThickness;
        private double underlinePosition;
        private Color underlineColor = Color.BLACK;
        private TextUnderlineStyle underlineStyle = TextUnderlineStyle.NONE;
        private boolean inUnderline;
        private double strikeStart;
        private double strikeEnd;
        private double strikeThickness;
        private double strikePosition;
        private Color strikeColor = Color.BLACK;
        private TextUnderlineStyle strikeStyle = TextUnderlineStyle.NONE;
        private boolean inStrike;

        AtomWriter(Double mirrorAxis, double baseline) {
            this.mirrorAxis = mirrorAxis;
            this.baseline = baseline;
        }

        private double mirrorX(double left, double width) {
            return mirrorAxis != null ? mirrorAxis - left - width : left;
        }

        void write(List<TextAtom> atoms, double x, double justifyExtra, List<TabStop> tabStops, Double tabOrigin) {
            String actualText = mixedDirectionText(atoms);
            if (actualText != null) {
                page.beginActualText(actualText);
            }
            atoms = visualOrder(atoms, mirrorAxis != null);
            // Only the gaps after the last tab widen (see justification).
            int justifyFrom = justifyExtra > 0 ? lastTab(atoms) : -1;
            double lineStart = tabOrigin != null ? tabOrigin : x;
            for (int atomIndex = 0; atomIndex < atoms.size(); atomIndex++) {
                TextAtom atom = atoms.get(atomIndex);
                if (atom.comment != null) {
                    // A band repeats on every page and a repeated table header repeats its rows: no note there.
                    if (page.writeComments() && !band && !repeatingTableHeader) {
                        page.addComment(atom.comment, baseline + atom.font.metrics().ascentEm() * atom.fontSize);
                    }
                    continue;
                }
                if (atom.bookmark != null) {
                    // A band is drawn on every page; a band-only bookmark points at the first page.
                    Bookmark bookmark = atom.bookmark;
                    boolean record = !repeatingTableHeader && (!band || (fields.isBandBookmark(bookmark.name()) && !outline.containsBookmark(bookmark.name())));
                    if (record) {
                        outline.addBookmark(bookmark.name(), page.currentPageObject(), baseline + atom.font.metrics().ascentEm() * atom.fontSize);
                        fields.recordBookmark(bookmark.name(), page.displayPageNumber());
                    }
                    continue;
                }
                if (atom.isTab) {
                    Tab tab = nextTab(tabStops, lineStart, x, atom.fontSize * MIN_TAB_GAP_EM);
                    double textX = switch (tab.alignment()) {
                        case RIGHT -> tab.x() - trailingWidth(atoms, atomIndex, false);
                        case DECIMAL -> tab.x() - trailingWidth(atoms, atomIndex, true);
                        case CENTER -> tab.x() - (trailingWidth(atoms, atomIndex, false) / 2);
                        default -> tab.x();
                    };
                    // The leader fills the gap up to the text after the tab; for a right or center tab it ends there.
                    double leaderEnd = Math.min(tab.x(), textX) - (tab.alignment() == TabStopAlignment.LEFT ? 0 : 2);
                    if (tab.leader() != TabStopLeader.NONE && leaderEnd > x + 2) {
                        TextUnderlineStyle leaderStyle = switch (tab.leader()) {
                            case HYPHEN -> TextUnderlineStyle.DASHED;
                            case UNDERSCORE -> TextUnderlineStyle.SINGLE;
                            default -> TextUnderlineStyle.DOTTED;
                        };
                        page.drawLine(mirrorX(x + 2, 0), baseline, mirrorX(leaderEnd, 0), baseline, Color.BLACK, 0.5, leaderStyle);
                    }
                    x = Math.max(x, textX);
                    continue;
                }
                if (atom.gap > 0) {
                    x += atom.gap;
                    continue;
                }
                if (atom.image != null) {
                    InlineImageBox image = atom.image;
                    flushUnderline();
                    flushStrike();
                    double imageLeft = mirrorX(x, image.width());
                    boolean hasAlt = image.altText() != null && !image.altText().isEmpty();
                    if (hasAlt) {
                        page.beginAlt(image.altText());
                    }
                    drawCropped(image.crop(), image.width(), image.height(), imageLeft, baseline,
                            (drawWidth, drawHeight, drawX, drawY) -> {
                                if (image.vector() != null) {
                                    page.drawVector(image.vector(), drawWidth, drawHeight, drawX, drawY);
                                } else {
                                    page.drawImage(image.handle().resourceName(), drawWidth, drawHeight, drawX, drawY);
                                }
                            });
                    if (hasAlt) {
                        page.endMarkedContent();
                    }
                    if (atom.hyperlink != null) {
                        page.addLinkAnnotation(atom.hyperlink, imageLeft, imageLeft + image.width(), baseline, image.height() / 0.8);
                    }
                    x += image.width();
                    continue;
                }
                double width = measureAtom(atom);
                double atomBaseline = baseline + atom.baselineShift;
                if (atom.background != null && !atom.text.isEmpty()) {
                    double ascent = atom.font.metrics().ascentEm() * atom.fontSize;
                    double lineBox = atom.font.metrics().lineHeightEm() * atom.fontSize;
                    page.fillRectangle(mirrorX(x, width), atomBaseline + ascent - lineBox, width, lineBox, atom.background);
                }
                if (atom.border != null && !atom.text.isEmpty() && atom.border.style() != BorderStyle.NONE) {
                    double borderAscent = atom.font.metrics().ascentEm() * atom.fontSize;
                    double borderBox = atom.font.metrics().lineHeightEm() * atom.fontSize;
                    page.strokeRectangle(mirrorX(x, width), atomBaseline + borderAscent - borderBox, width, borderBox, atom.border.width().points(), atom.border.color());
                }
                if (atom.underlineStyle != TextUnderlineStyle.NONE && !atom.text.isEmpty()) {
                    double thickness = atom.fontSize * UNDERLINE_THICKNESS_FACTOR;
                    double position = atomBaseline - atom.fontSize * UNDERLINE_POSITION_FACTOR;
                    Color color = atom.underlineColor != null ? atom.underlineColor : atom.color;
                    if (inUnderline && Math.abs(thickness - underlineThickness) < 1e-9 && Math.abs(position - underlinePosition) < 1e-9 && underlineColor.equals(color)
                            && underlineStyle == atom.underlineStyle) {
                        underlineEnd = x + width;
                    } else {
                        flushUnderline();
                        underlineStart = x;
                        underlineEnd = x + width;
                        underlineThickness = thickness;
                        underlinePosition = position;
                        underlineColor = color;
                        underlineStyle = atom.underlineStyle;
                        inUnderline = true;
                    }
                } else {
                    flushUnderline();
                }
                if (atom.strikethrough != TextStrikethrough.NONE && !atom.text.isEmpty()) {
                    TextUnderlineStyle style = atom.strikethrough == TextStrikethrough.DOUBLE ? TextUnderlineStyle.DOUBLE : TextUnderlineStyle.SINGLE;
                    double thickness = atom.fontSize * UNDERLINE_THICKNESS_FACTOR;
                    double position = atomBaseline + atom.fontSize * STRIKETHROUGH_POSITION_FACTOR;
                    if (inStrike && Math.abs(thickness - strikeThickness) < 1e-9 && Math.abs(position - strikePosition) < 1e-9 && strikeColor.equals(atom.color)
                            && strikeStyle == style) {
                        strikeEnd = x + width;
                    } else {
                        flushStrike();
                        strikeStart = x;
                        strikeEnd = x + width;
                        strikeThickness = thickness;
                        strikePosition = position;
                        strikeColor = atom.color;
                        strikeStyle = style;
                        inStrike = true;
                    }
                } else {
                    flushStrike();
                }
                if (atom.hyperlink != null && !atom.text.isEmpty()) {
                    page.addLinkAnnotation(atom.hyperlink, mirrorX(x, width), mirrorX(x, width) + width, atomBaseline, atom.fontSize);
                }
                page.writeLine(atom.font, atom.text, atom.fontSize, atom.color, mirrorX(x, width), atomBaseline, atom.characterSpacing, atom.horizontalScaling, atom.bidiLevels);
                x += width;
                if (justifyExtra > 0 && !atom.text.isEmpty() && isWhiteSpace(atom.text) && atomIndex > justifyFrom) {
                    x += justifyExtra;
                }
            }
            flushUnderline();
            flushStrike();
            if (actualText != null) {
                page.endMarkedContent();
            }
        }

        private void flushUnderline() {
            if (!inUnderline) {
                return;
            }
            double left = mirrorX(underlineStart, underlineEnd - underlineStart);
            page.drawRule(underlineColor, left, left + underlineEnd - underlineStart, underlinePosition, underlineThickness, underlineStyle);
            inUnderline = false;
        }

        private void flushStrike() {
            if (!inStrike) {
                return;
            }
            double left = mirrorX(strikeStart, strikeEnd - strikeStart);
            page.drawRule(strikeColor, left, left + strikeEnd - strikeStart, strikePosition, strikeThickness, strikeStyle);
            inStrike = false;
        }
    }

    private static List<Inline> applyArea(List<Inline> inlines, com.maganati.reglet.TableStyleArea area) {
        if (!Boolean.TRUE.equals(area.bold()) && !Boolean.TRUE.equals(area.italic()) && area.textColor() == null) {
            return inlines;
        }
        List<Inline> result = new ArrayList<>(inlines.size());
        for (Inline inline : inlines) {
            if (!(inline instanceof TextRun run)) {
                result.add(inline);
                continue;
            }
            result.add(run.withBold(run.bold() != null ? run.bold() : Boolean.TRUE.equals(area.bold()) ? Boolean.TRUE : null)
                    .withItalic(run.italic() != null ? run.italic() : Boolean.TRUE.equals(area.italic()) ? Boolean.TRUE : null)
                    .withColor(run.color() != null ? run.color() : area.textColor()));
        }
        return result;
    }

    private double[] autoFitColumns(TableBlock table, int columns, double availableWidth) {
        double[][] widths = columnContentWidths(table, columns, true);
        double target = availableWidth * (table.widthPercent() != null ? table.widthPercent() : 100) / 100;
        return com.maganati.reglet.internal.TableLayout.autoFitWidths(widths[0], widths[1], target, table.widthPercent() != null);
    }

    /** {minimum, maximum} content widths per column. */
    private double[][] columnContentWidths(TableBlock table, int columns, boolean withMaximum) {
        double[] minimum = new double[columns];
        double[] maximum = new double[columns];
        int[] covered = new int[columns];
        List<double[]> spanned = new ArrayList<>(); // {column, span, maximum}
        for (TableRow row : table.rows()) {
            int column = 0;
            for (TableCell cell : row.cells()) {
                while (column < columns && covered[column] > 0) {
                    covered[column++]--;
                }
                if (column >= columns) {
                    break;
                }
                int span = Math.clamp(cell.columnSpan(), 1, columns - column);
                for (int offset = 0; offset < span && cell.rowSpan() > 1; offset++) {
                    covered[column + offset] = cell.rowSpan() - 1;
                }
                if (span > 1 && !withMaximum) {
                    column += span;
                    continue;
                }

                // shortcut: images and nested tables do not size the columns; measure them when a table needs it.
                double padding = 2 * com.maganati.reglet.internal.TableLayout.cellPadding(table, cell).horizontal().points();
                List<Block> textBlocks = cell.blocks().stream().filter(block -> block instanceof Paragraph || block instanceof Heading).toList();
                List<TextAtom> atoms = extractAtoms(textBlocks, cell, null).stream().filter(atom -> atom.bookmark == null && atom.comment == null).toList();
                double longestWord = 0;
                for (TextAtom atom : atoms) {
                    if (!atom.isTab && !atom.isHardBreak) {
                        for (TextAtom part : splitAtSpaces(atom)) {
                            longestWord = Math.max(longestWord, measureAtom(part));
                        }
                    }
                }
                double longestLine = 0;
                if (withMaximum) {
                    for (List<TextAtom> line : wrapAtoms(new ArrayList<>(atoms), Double.MAX_VALUE)) {
                        longestLine = Math.max(longestLine, lineWidth(line));
                    }
                }
                // 0.01 pt of slack: a column exactly as wide as its longest word lost it to rounding and split it ("Pos" | ".").
                double cellMaximum = Math.max(longestWord, longestLine) + padding + 0.01;
                if (span == 1) {
                    minimum[column] = Math.max(minimum[column], longestWord + padding + 0.01);
                    maximum[column] = Math.max(maximum[column], cellMaximum);
                } else {
                    spanned.add(new double[] {column, span, cellMaximum});
                }
                column += span;
            }
            for (; column < columns; column++) {
                if (covered[column] > 0) {
                    covered[column]--;
                }
            }
        }
        // What a cell over several columns would like beyond them (its unbroken text) is shared by those columns, after the
        // single-column cells (narrow spans first, so a wide one sees the columns they widened).
        // shortcut: its longest word does not widen the minimums, so a word longer than the columns breaks inside (as
        // before); a long unbroken value would otherwise squeeze every other column to a letter. Share the minimum too
        // with a cap at the table's width when a table needs it.
        spanned.sort(java.util.Comparator.comparingDouble(cell -> cell[1]));
        for (double[] cell : spanned) {
            widen(maximum, (int) cell[0], (int) cell[1], cell[2]);
        }

        return new double[][] {minimum, maximum};
    }

    /** Widens the columns {@code first} to first + span − 1 to {@code needed} together, in proportion to their widths (evenly when they have none). */
    private static void widen(double[] widths, int first, int span, double needed) {
        double have = 0.0;
        for (int column = first; column < first + span; column++) {
            have += widths[column];
        }

        if (needed <= have) {
            return;
        }

        for (int column = first; column < first + span; column++) {
            widths[column] += (needed - have) * (have > 0 ? widths[column] / have : 1.0 / span);
        }
    }

    private List<TextAtom> extractAtoms(List<Block> blocks, TableCell cell, com.maganati.reglet.TableStyleArea area) {
        List<TextAtom> atoms = new ArrayList<>();
        boolean firstBlock = true;
        for (Block block : blocks) {
            List<Inline> inlines = block instanceof Heading heading ? heading.inlines() : ((Paragraph) block).inlines();
            if (!firstBlock) {
                TextAtom hardBreak = new TextAtom("", page.fonts().font(null, false, false), defaults.fontSize().points(), defaults.textColor());
                hardBreak.isHardBreak = true;
                atoms.add(hardBreak);
            }
            Double headingSize = block instanceof Heading headingBlock ? Typography.headingSize(headingBlock.level()).points() : null;
            ParagraphStyle style = block instanceof Heading styledHeading ? styledHeading.style() : styleOf((Paragraph) block);
            ParagraphStyle cellStyle = com.maganati.reglet.internal.TableLayout.cellParagraphStyle(style, cell);
            TextAlignment alignment = cellStyle.alignment() != null ? cellStyle.alignment() : TextAlignment.LEFT;
            List<Inline> effective = area == null ? inlines : applyArea(inlines, area);
            for (TextAtom atom : buildAtoms(effective, headingSize, cellStyle)) {
                TextAtom aligned = atom.copy();
                aligned.alignment = alignment;
                aligned.rightToLeft = Boolean.TRUE.equals(style.rightToLeft());
                atoms.add(aligned);
            }
            firstBlock = false;
        }
        return atoms;
    }

    /** A bullet level's own character when the font can draw it, else the default bullet of the level. */
    private String bulletOf(NumberingLevel spec, int level) {
        return spec.label() != null && page.fonts().font(null, false, false).canEncode(spec.label()) ? spec.label() : bullet(level);
    }

    /** The label of a numbered item: its own number and, for a label such as "%1.%2", the counters of the levels above. */
    private static String label(ListBlock list, NumberingDefinition definition, int levelIndex, int number, Map<ListCounter, Integer> counters) {
        return ListNumbers.label(definition, levelIndex, at -> at == levelIndex ? number
                : counters.getOrDefault(new ListCounter(list.numberingName(), at + 1), definition.levels().get(at).start()));
    }

    private static boolean holdsOnlyLists(ListItem item) {
        return !item.blocks().isEmpty() && item.blocks().stream().allMatch(block -> block instanceof ListBlock);
    }

    /** The style of the item's first paragraph, the default without one. */
    private ParagraphStyle firstStyle(ListItem item) {
        return !item.blocks().isEmpty() && item.blocks().get(0) instanceof Paragraph paragraph ? styleOf(paragraph) : ParagraphStyle.DEFAULT;
    }

    private static boolean isMarkBold(ParagraphStyle style) {
        return Boolean.TRUE.equals(style.markBold() != null ? style.markBold() : style.bold());
    }

    private String bullet(int level) {
        String symbol = switch ((level - 1) % 3) {
            case 0 -> "•";
            case 1 -> "◦";
            default -> "▪";
        };
        return page.fonts().font(null, false, false).canEncode(symbol) ? symbol : "•";
    }

    /**
     * Lists in a table cell become paragraphs with a hanging indent, laid out as {@link #renderList} lays out a list in the
     * body: the text at the level's indent and the item's own ({@link ListIndents}), the marker at its first-line indent, the
     * label with the numbers of the levels above (counted through the cell), the level's suffix (a tab to the text, a space
     * or nothing) and the mark's bold; an item that only holds nested lists has no marker of its own. Further paragraphs of
     * an item line up with its text.
     */
    private List<Block> flattenCellLists(List<Block> blocks, int parentLevel, NumberingLookup lookup, Function<Integer, String> bulletOf) {
        return flattenCellLists(blocks, parentLevel, 0, lookup, bulletOf, new HashMap<>());
    }

    private List<Block> flattenCellLists(List<Block> blocks, int parentLevel, double parentIndent, NumberingLookup lookup, Function<Integer, String> bulletOf,
            Map<ListCounter, Integer> counters) {
        List<Block> result = new ArrayList<>();
        for (Block block : blocks) {
            if (!(block instanceof ListBlock list)) {
                // Further content of a list item is indented to the item's text.
                if (parentLevel == 0 || !(block instanceof Paragraph paragraph)) {
                    result.add(block);
                } else {
                    ParagraphStyle style = styleOf(paragraph);
                    result.add(new Paragraph(paragraph.inlines()).withStyle(style.withLeftIndent(Length.fromPoints(lengthOrZero(style.leftIndent()) + parentIndent))));
                }
                continue;
            }
            // The level follows the actual nesting; NestingLevel can increase it (as in renderList).
            int level = Math.max(list.nestingLevel(), parentLevel + 1);
            NumberingLevel spec = lookup.level(list, level);
            NumberingDefinition definition = lookup.definition(list);
            int levelIndex = Math.clamp(level, 1, NumberingDefinition.MAX_LEVELS) - 1;
            double contentIndent = ListIndents.left(spec, levelIndex);
            ListCounter counter = new ListCounter(list.numberingName(), level);
            int number = counters.getOrDefault(counter, spec.start() - 1);
            for (ListItem item : list.items()) {
                if (holdsOnlyLists(item)) {
                    result.addAll(flattenCellLists(item.blocks(), level, contentIndent, lookup, bulletOf, counters));
                    continue;
                }

                number++;
                for (int deeper = level + 1; deeper <= NumberingDefinition.MAX_LEVELS; deeper++) {
                    counters.remove(new ListCounter(list.numberingName(), deeper));
                }
                if (spec.kind() == ListKind.NUMBER) {
                    counters.put(counter, number);
                }

                ParagraphStyle firstStyle = firstStyle(item);
                String label = spec.kind() == ListKind.NUMBER ? label(list, definition, levelIndex, number, counters)
                        : spec.label() == null ? bulletOf.apply(level) : bulletOf(spec, level);
                TextRun marker = new TextRun(label + switch (spec.suffix()) {
                    case TAB -> "\t";
                    case SPACE -> " ";
                    default -> "";
                }).withBold(spec.numberBold() || isMarkBold(firstStyle)).withColor(spec.numberColor());

                // The marker goes onto the item's first paragraph; an item starting with something else gets its own line.
                List<Block> inner = flattenCellLists(item.blocks(), level, contentIndent, lookup, bulletOf, counters);
                if (!item.blocks().isEmpty() && item.blocks().get(0) instanceof Paragraph && !inner.isEmpty() && inner.get(0) instanceof Paragraph first) {
                    inner.set(0, hanging(first, marker, ListIndents.itemFirstLine(spec, firstStyle)));
                } else {
                    ParagraphStyle itemStyle = new ParagraphStyle().withLeftIndent(Length.fromPoints(contentIndent));
                    inner.add(0, hanging(new Paragraph(List.of()).withStyle(itemStyle), marker, ListIndents.firstLine(spec)));
                }
                result.addAll(inner);
            }

            // A later list of the same definition in the cell continues the count.
            if (spec.kind() == ListKind.NUMBER) {
                counters.put(counter, number);
            }
        }
        return result;
    }

    private Paragraph hanging(Paragraph paragraph, TextRun marker, double firstLine) {
        ParagraphStyle style = styleOf(paragraph);
        List<Inline> inlines = new ArrayList<>();
        inlines.add(marker);
        inlines.addAll(paragraph.inlines());
        List<TabStop> tabStops = new ArrayList<>();
        tabStops.add(new TabStop(style.leftIndent() != null ? style.leftIndent() : Length.ZERO));
        if (style.tabStops() != null) {
            tabStops.addAll(style.tabStops());
        }
        return new Paragraph(inlines).withStyle(style.withFirstLineIndent(Length.fromPoints(firstLine)).withTabStops(tabStops));
    }

    /** A footnote: its number and text. */
    private record Note(int number, String text) {}

    /** A heading inside a cell: level, title and index in the heading scan. */
    private record HeadingRef(int level, String title, Integer index) {}

    /** The height and ascent of an empty line (its paragraph mark). */
    private record EmptyMetrics(double height, double ascent) {}

    private record TableCorners(double top, double bottom) {
        static final TableCorners NONE = new TableCorners(0, 0);
    }

    private record CellCorners(double topLeft, double topRight, double bottomRight, double bottomLeft) {
        boolean isRounded() {
            return topLeft > 0 || topRight > 0 || bottomRight > 0 || bottomLeft > 0;
        }
    }

    /** An inline picture: a raster image's handle, or an SVG's drawing. */
    private record InlineImageBox(PdfImageHandle handle, double width, double height, ImageCrop crop, String altText, SvgDrawing vector) {}

    private record ListMarker(String text, double x, Color color, boolean bold, ListSuffix suffix) {}

    /** Draws a box line at (x, top). */
    @FunctionalInterface
    private interface LineDrawer {
        void draw(double x, double top);
    }

    /** A piece of text with one format (C# record {@code TextAtom}; {@link #copy} replaces {@code with}). */
    private static final class TextAtom implements Cloneable {
        String text;
        PdfFontHandle font;
        double fontSize;
        Color color;
        boolean isHardBreak;
        TextAlignment alignment = TextAlignment.LEFT;
        boolean rightToLeft;
        byte[] bidiLevels;
        TextUnderlineStyle underlineStyle = TextUnderlineStyle.NONE;
        Color underlineColor;
        TextStrikethrough strikethrough = TextStrikethrough.NONE;
        double baselineShift;
        Color background;
        double characterSpacing;
        double horizontalScaling = 100;
        ParagraphBorder border;
        boolean isTab;
        boolean isSoftHyphen;
        String hyperlink;
        Note note;
        Bookmark bookmark;
        Comment comment;
        InlineImageBox image;
        boolean joinsPrevious;
        double gap;

        TextAtom(String text, PdfFontHandle font, double fontSize, Color color) {
            this.text = text;
            this.font = font;
            this.fontSize = fontSize;
            this.color = color;
        }

        TextAtom copy() {
            try {
                return (TextAtom) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    private static double atomAscent(TextAtom atom) {
        PdfFontMetrics metrics = atom.font.metrics();
        return atom.image != null ? atom.image.height() + ((metrics.lineHeightEm() - metrics.ascentEm() - metrics.descentEm()) * atom.fontSize)
                : metrics.ascentEm() * atom.fontSize;
    }

    private static double atomLineHeight(TextAtom atom) {
        PdfFontMetrics metrics = atom.font.metrics();
        return atom.image != null ? atom.image.height() + ((metrics.lineHeightEm() - metrics.ascentEm()) * atom.fontSize) : metrics.lineHeightEm() * atom.fontSize;
    }

    /** A cell of a laid-out row. */
    private static final class CellLayout implements Cloneable {
        final TableCell cell;
        final double width;
        final double padX;
        final double padY;
        final List<CellLine> lines;
        final Color background;
        final boolean continuation;
        final boolean merged;
        final boolean lastContinuation;
        boolean atSpanStart = true;
        boolean atSpanEnd = true;
        com.maganati.reglet.TableStyleArea area;
        boolean spanned;

        CellLayout(TableCell cell, double width, double padX, double padY, List<CellLine> lines, Color background, boolean continuation, boolean merged,
                boolean lastContinuation) {
            this.cell = cell;
            this.width = width;
            this.padX = padX;
            this.padY = padY;
            this.lines = lines;
            this.background = background;
            this.continuation = continuation;
            this.merged = merged;
            this.lastContinuation = lastContinuation;
        }

        CellLayout copy() {
            try {
                return (CellLayout) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    /** A line of a cell: text atoms, or a box (image, nested table) drawn by {@link #draw}. */
    private static final class CellLine implements Cloneable {
        final List<TextAtom> atoms;
        final double width;
        final double height;
        final LineDrawer draw;
        boolean lastOfParagraph;
        double indent;
        Double available;
        List<TabStop> tabStops;
        HeadingRef heading;
        int[] keptParagraph;
        List<Note> notes;
        double before;
        double after;
        LineSpacing spacing;
        EmptyMetrics empty = new EmptyMetrics(0, 0);
        boolean figure;
        String altText;

        CellLine(List<TextAtom> atoms, double width, double height, LineDrawer draw) {
            this.atoms = atoms;
            this.width = width;
            this.height = height;
            this.draw = draw;
        }

        static CellLine text(List<TextAtom> atoms, boolean lastOfParagraph, double indent, Double available, List<TabStop> tabStops) {
            CellLine line = new CellLine(atoms, 0, 0, null);
            line.lastOfParagraph = lastOfParagraph;
            line.indent = indent;
            line.available = available;
            line.tabStops = tabStops;
            return line;
        }

        CellLine copy() {
            try {
                return (CellLine) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
    }

    /** A laid-out table row. */
    private static final class RowLayout implements Cloneable {
        final boolean isHeader;
        final List<CellLayout> cells;
        final double lineHeight;
        final double ascent;
        double minHeight;
        final double exactHeight;
        final double padY;
        final ParagraphBorder border;
        double keepHeight;
        double borderTop;

        RowLayout(boolean isHeader, List<CellLayout> cells, double lineHeight, double ascent, double minHeight, double exactHeight, double padY,
                ParagraphBorder border) {
            this.isHeader = isHeader;
            this.cells = cells;
            this.lineHeight = lineHeight;
            this.ascent = ascent;
            this.minHeight = minHeight;
            this.exactHeight = exactHeight;
            this.padY = padY;
            this.border = border;
        }

        RowLayout copy() {
            try {
                return (RowLayout) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }

        double heightOf(CellLine line) {
            if (line.atoms == null) {
                return line.height;
            }
            double natural = textHeightOf(line);
            double height;
            if (line.spacing == null) {
                height = natural;
            } else {
                height = switch (line.spacing.rule()) {
                    case MULTIPLE -> natural * line.spacing.factor();
                    case AT_LEAST -> Math.max(natural, line.spacing.height().points());
                    default -> line.spacing.height().points();
                };
            }
            return height + imageExtra(line, true, natural) + line.before + line.after;
        }

        double textHeightOf(CellLine line) {
            return lineMetrics(line).height();
        }

        double ascentOf(CellLine line) {
            return lineMetrics(line).ascent();
        }

        private EmptyMetrics lineMetrics(CellLine line) {
            List<TextAtom> visible = line.atoms != null ? measured(line.atoms) : List.of();
            if (visible.isEmpty()) {
                return line.empty.height() > 0 ? line.empty : new EmptyMetrics(lineHeight, ascent);
            }
            List<TextAtom> text = visible.stream().filter(atom -> atom.image == null).toList();
            return text.isEmpty() ? new EmptyMetrics(lineHeight, ascent)
                    : new EmptyMetrics(text.stream().mapToDouble(atom -> atom.font.metrics().lineHeightEm() * atom.fontSize).max().orElseThrow(),
                            text.stream().mapToDouble(atom -> atom.font.metrics().ascentEm() * atom.fontSize).max().orElseThrow());
        }

        double imageRise(CellLine line) {
            return imageExtra(line, false, ascentOf(line));
        }

        // As in a paragraph, an image line is as high as its image needs and its baseline as low.
        private static double imageExtra(CellLine line, boolean lineHeightMeasure, double rowValue) {
            if (line.atoms == null || line.atoms.stream().noneMatch(atom -> atom.image != null)) {
                return 0;
            }
            double max = line.atoms.stream().filter(atom -> atom.image != null).mapToDouble(atom -> lineHeightMeasure ? atomLineHeight(atom) : atomAscent(atom)).max()
                    .orElseThrow();
            return Math.max(0, max - rowValue);
        }

        double naturalHeight() {
            if (exactHeight > 0) {
                return exactHeight;
            }
            double cellsHeight = maxOrZero(cells.stream().filter(cell -> !cell.spanned && !cell.lines.isEmpty())
                    .mapToDouble(cell -> cell.lines.stream().mapToDouble(this::heightOf).sum() + (2 * cell.padY)));
            return borderTop + Math.max(Math.max(minHeight, lineHeight + (2 * padY)), cellsHeight);
        }
    }
}
