package com.maganati.reglet;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/** A vector shape or a text box (ADR-0022), inline or anchored like an {@link ImageBlock}. In version 1 the fill is a solid color; a text box holds paragraphs, headings, form fields, lists and tables. */
public final class DrawingShape extends Block implements Cloneable {
    private Color fill;
    private Color outline;
    private Length outlineWidth = Length.fromPoints(1);
    private ShapeDash dash = ShapeDash.SOLID;
    private ShapeArrow startArrow = ShapeArrow.NONE;
    private ShapeArrow endArrow = ShapeArrow.NONE;
    private ShapeArrowSize startArrowWidth = ShapeArrowSize.MEDIUM;
    private ShapeArrowSize startArrowLength = ShapeArrowSize.MEDIUM;
    private ShapeArrowSize endArrowWidth = ShapeArrowSize.MEDIUM;
    private ShapeArrowSize endArrowLength = ShapeArrowSize.MEDIUM;
    private HorizontalFloatAlignment labelHorizontalAlignment = HorizontalFloatAlignment.CENTER;
    private VerticalFloatAlignment labelVerticalAlignment = VerticalFloatAlignment.CENTER;
    private Length labelOffsetX = Length.ZERO;
    private Length labelOffsetY = Length.ZERO;
    private double rotation;
    private ImageWrap wrap = ImageWrap.NONE;
    private HorizontalAnchor horizontalRelativeTo = HorizontalAnchor.COLUMN;
    private VerticalAnchor verticalRelativeTo = VerticalAnchor.PARAGRAPH;
    private HorizontalFloatAlignment horizontalAlignment;
    private VerticalFloatAlignment verticalAlignment;
    private Length offsetX;
    private Length offsetY;
    private String altText;
    private PageMargins textInsets;
    private boolean growsWithText;

    private final ShapeKind kind;
    private final Length width;
    private final Length height;
    private final List<Block> content;
    private final List<ShapePathStep> path;

    /** Creates a shape without content or path (line, rectangle, round rectangle, ellipse). */
    public DrawingShape(ShapeKind kind, Length width, Length height) {
        this(kind, width, height, null, null);
    }

    /**
     * Creates a shape.
     *
     * @param content the paragraphs, headings and form fields of a text box; the label of a line or freeform, or null; otherwise null
     * @param path the path of a freeform, otherwise null
     * @throws IllegalArgumentException both sizes are zero (or one is zero for a kind other than a line), content or a
     *     path is given for the wrong kind or missing, or the content has a block other than a paragraph, heading or form field
     */
    public DrawingShape(ShapeKind kind, Length width, Length height, Collection<? extends Block> content, Collection<ShapePathStep> path) {
        Objects.requireNonNull(kind, "kind");
        checkSize(width);
        checkSize(height);
        boolean flat = width.points() == 0 || height.points() == 0;
        if (width.points() == 0 && height.points() == 0 || flat && kind != ShapeKind.LINE) {
            throw new IllegalArgumentException("Only a line may have a size of zero in one direction.");
        }
        if (kind == ShapeKind.TEXT_BOX ? content == null : content != null && kind != ShapeKind.LINE && kind != ShapeKind.FREEFORM) {
            throw new IllegalArgumentException("A text box needs content; only a line or freeform may have it as a label.");
        }
        if ((path != null) != (kind == ShapeKind.FREEFORM)) {
            throw new IllegalArgumentException("Only a freeform has a path, and a freeform needs it.");
        }
        this.kind = kind;
        this.width = width;
        this.height = height;
        this.content = content == null ? null : List.copyOf(content);
        // A form field in a text box places it in a positioned area (ADR-0051).
        // A text box holds lists and tables too (Word's and LibreOffice's templates put tables in boxes); a label does not.
        if (this.content != null && (kind == ShapeKind.TEXT_BOX ? !com.maganati.reglet.internal.TextBoxContent.holds(this.content)
                : this.content.stream().anyMatch(block -> !(block instanceof Paragraph || block instanceof Heading || block instanceof FormField)))) {
            throw new IllegalArgumentException("A text box holds paragraphs, headings, form fields, and lists and tables of them only; a label paragraphs, headings and form fields.");
        }
        this.path = path == null ? null : List.copyOf(path);
        if (this.path != null && (this.path.isEmpty() || this.path.get(0).command() != ShapePathCommand.MOVE_TO
            || this.path.stream().anyMatch(step -> !Double.isFinite(step.x().points()) || !Double.isFinite(step.y().points())
                || !Double.isFinite(step.x1().points()) || !Double.isFinite(step.y1().points())
                || !Double.isFinite(step.x2().points()) || !Double.isFinite(step.y2().points())))) {
            throw new IllegalArgumentException("A path starts with MoveTo and has finite coordinates.");
        }
    }

    /** The kind of the shape. */
    public ShapeKind kind() {
        return kind;
    }

    /** The width of the bounding box. */
    public Length width() {
        return width;
    }

    /** The height of the bounding box. */
    public Length height() {
        return height;
    }

    /**
     * The paragraphs of a text box, or the label of a line or freeform: text centred on the middle of its bounding box, as
     * LibreOffice draws the text of a connector. Null for a shape without text.
     */
    public List<Block> content() {
        return content;
    }

    /** The path of a freeform; null for another kind. */
    public List<ShapePathStep> path() {
        return path;
    }

    private static void checkSize(Length size) {
        if (!Double.isFinite(size.points()) || size.points() < 0) {
            throw new IllegalArgumentException("A size must be finite and not negative.");
        }
    }

    /** The fill color; null means no fill. */
    public Color fill() {
        return fill;
    }

    /** Returns a copy with {@link #fill()} set. */
    public DrawingShape withFill(Color value) {
        DrawingShape copy = copy();
        copy.fill = value;
        return copy;
    }

    /** The outline color; null means no outline. */
    public Color outline() {
        return outline;
    }

    /** Returns a copy with {@link #outline()} set. */
    public DrawingShape withOutline(Color value) {
        DrawingShape copy = copy();
        copy.outline = value;
        return copy;
    }

    /** The outline width (default one point). */
    public Length outlineWidth() {
        return outlineWidth;
    }

    /** Returns a copy with {@link #outlineWidth()} set. */
    public DrawingShape withOutlineWidth(Length value) {
        Objects.requireNonNull(value, "outlineWidth");
        if (!Double.isFinite(value.points()) || value.points() <= 0) {
            throw new IllegalArgumentException("The outline width must be positive.");
        }
        DrawingShape copy = copy();
        copy.outlineWidth = value;
        return copy;
    }

    /** The dash pattern of the outline. */
    public ShapeDash dash() {
        return dash;
    }

    /** Returns a copy with {@link #dash()} set. */
    public DrawingShape withDash(ShapeDash value) {
        Objects.requireNonNull(value, "dash");
        DrawingShape copy = copy();
        copy.dash = value;
        return copy;
    }

    /**
     * The mark at the start of a {@link ShapeKind#LINE} (its top left end) or of an open {@link ShapeKind#FREEFORM} (its first
     * point); other kinds draw none.
     */
    public ShapeArrow startArrow() {
        return startArrow;
    }

    /** Returns a copy with {@link #startArrow()} set. */
    public DrawingShape withStartArrow(ShapeArrow value) {
        Objects.requireNonNull(value, "startArrow");
        DrawingShape copy = copy();
        copy.startArrow = value;
        return copy;
    }

    /** The mark at the end of a line (its bottom right end) or of an open freeform (its last point). */
    public ShapeArrow endArrow() {
        return endArrow;
    }

    /** Returns a copy with {@link #endArrow()} set. */
    public DrawingShape withEndArrow(ShapeArrow value) {
        Objects.requireNonNull(value, "endArrow");
        DrawingShape copy = copy();
        copy.endArrow = value;
        return copy;
    }

    /** The width of the start mark across the line. */
    public ShapeArrowSize startArrowWidth() {
        return startArrowWidth;
    }

    /** Returns a copy with {@link #startArrowWidth()} set. */
    public DrawingShape withStartArrowWidth(ShapeArrowSize value) {
        Objects.requireNonNull(value, "startArrowWidth");
        DrawingShape copy = copy();
        copy.startArrowWidth = value;
        return copy;
    }

    /** The length of the start mark along the line. */
    public ShapeArrowSize startArrowLength() {
        return startArrowLength;
    }

    /** Returns a copy with {@link #startArrowLength()} set. */
    public DrawingShape withStartArrowLength(ShapeArrowSize value) {
        Objects.requireNonNull(value, "startArrowLength");
        DrawingShape copy = copy();
        copy.startArrowLength = value;
        return copy;
    }

    /** The width of the end mark across the line. */
    public ShapeArrowSize endArrowWidth() {
        return endArrowWidth;
    }

    /** Returns a copy with {@link #endArrowWidth()} set. */
    public DrawingShape withEndArrowWidth(ShapeArrowSize value) {
        Objects.requireNonNull(value, "endArrowWidth");
        DrawingShape copy = copy();
        copy.endArrowWidth = value;
        return copy;
    }

    /** The length of the end mark along the line. */
    public ShapeArrowSize endArrowLength() {
        return endArrowLength;
    }

    /** Returns a copy with {@link #endArrowLength()} set. */
    public DrawingShape withEndArrowLength(ShapeArrowSize value) {
        Objects.requireNonNull(value, "endArrowLength");
        DrawingShape copy = copy();
        copy.endArrowLength = value;
        return copy;
    }

    /** Where the label ({@link #content()} of a line or freeform) stands across its bounding box: centred by default. */
    public HorizontalFloatAlignment labelHorizontalAlignment() {
        return labelHorizontalAlignment;
    }

    /** Returns a copy with {@link #labelHorizontalAlignment()} set. */
    public DrawingShape withLabelHorizontalAlignment(HorizontalFloatAlignment value) {
        Objects.requireNonNull(value, "labelHorizontalAlignment");
        DrawingShape copy = copy();
        copy.labelHorizontalAlignment = value;
        return copy;
    }

    /** Where the label stands up and down its bounding box: centred by default. */
    public VerticalFloatAlignment labelVerticalAlignment() {
        return labelVerticalAlignment;
    }

    /** Returns a copy with {@link #labelVerticalAlignment()} set. */
    public DrawingShape withLabelVerticalAlignment(VerticalFloatAlignment value) {
        Objects.requireNonNull(value, "labelVerticalAlignment");
        DrawingShape copy = copy();
        copy.labelVerticalAlignment = value;
        return copy;
    }

    /**
     * Moves the label from its aligned place to the right (negative: to the left), as the padding of LibreOffice's text area
     * does; it may move the label outside the box.
     */
    public Length labelOffsetX() {
        return labelOffsetX;
    }

    /** Returns a copy with {@link #labelOffsetX()} set. */
    public DrawingShape withLabelOffsetX(Length value) {
        DrawingShape copy = copy();
        copy.labelOffsetX = finite(value, "labelOffsetX");
        return copy;
    }

    /** Moves the label from its aligned place down (negative: up). */
    public Length labelOffsetY() {
        return labelOffsetY;
    }

    /** Returns a copy with {@link #labelOffsetY()} set. */
    public DrawingShape withLabelOffsetY(Length value) {
        DrawingShape copy = copy();
        copy.labelOffsetY = finite(value, "labelOffsetY");
        return copy;
    }

    private static Length finite(Length value, String name) {
        Objects.requireNonNull(value, name);
        if (!Double.isFinite(value.points())) {
            throw new IllegalArgumentException("The " + name + " must be finite.");
        }
        return value;
    }

    /** Rotation in degrees, clockwise. */
    public double rotation() {
        return rotation;
    }

    /** Returns a copy with {@link #rotation()} set. */
    public DrawingShape withRotation(double value) {
        DrawingShape copy = copy();
        copy.rotation = value;
        return copy;
    }

    /** Wrapping of the text; {@link ImageWrap#NONE} is inline. */
    public ImageWrap wrap() {
        return wrap;
    }

    /** Returns a copy with {@link #wrap()} set. */
    public DrawingShape withWrap(ImageWrap value) {
        Objects.requireNonNull(value, "wrap");
        DrawingShape copy = copy();
        copy.wrap = value;
        return copy;
    }

    /** What {@link #offsetX()} or {@link #horizontalAlignment()} of a floating object counts from; the column by default. */
    public HorizontalAnchor horizontalRelativeTo() {
        return horizontalRelativeTo;
    }

    /** Returns a copy with {@link #horizontalRelativeTo()} set. */
    public DrawingShape withHorizontalRelativeTo(HorizontalAnchor value) {
        Objects.requireNonNull(value, "horizontalRelativeTo");
        DrawingShape copy = copy();
        copy.horizontalRelativeTo = value;
        return copy;
    }

    /** What {@link #offsetY()} or {@link #verticalAlignment()} of a floating object counts from; the paragraph by default. */
    public VerticalAnchor verticalRelativeTo() {
        return verticalRelativeTo;
    }

    /** Returns a copy with {@link #verticalRelativeTo()} set. */
    public DrawingShape withVerticalRelativeTo(VerticalAnchor value) {
        Objects.requireNonNull(value, "verticalRelativeTo");
        DrawingShape copy = copy();
        copy.verticalRelativeTo = value;
        return copy;
    }

    /** Aligns a floating object within {@link #horizontalRelativeTo()}; when set, {@link #offsetX()} is ignored. */
    public HorizontalFloatAlignment horizontalAlignment() {
        return horizontalAlignment;
    }

    /** Returns a copy with {@link #horizontalAlignment()} set. */
    public DrawingShape withHorizontalAlignment(HorizontalFloatAlignment value) {
        DrawingShape copy = copy();
        copy.horizontalAlignment = value;
        return copy;
    }

    /** Aligns a floating object within {@link #verticalRelativeTo()}; when set, {@link #offsetY()} is ignored. */
    public VerticalFloatAlignment verticalAlignment() {
        return verticalAlignment;
    }

    /** Returns a copy with {@link #verticalAlignment()} set. */
    public DrawingShape withVerticalAlignment(VerticalFloatAlignment value) {
        DrawingShape copy = copy();
        copy.verticalAlignment = value;
        return copy;
    }

    /** Horizontal offset of an anchored shape; null means 0. */
    public Length offsetX() {
        return offsetX;
    }

    /** Returns a copy with {@link #offsetX()} set. */
    public DrawingShape withOffsetX(Length value) {
        DrawingShape copy = copy();
        copy.offsetX = value;
        return copy;
    }

    /** Vertical offset of an anchored shape; null means 0. */
    public Length offsetY() {
        return offsetY;
    }

    /** Returns a copy with {@link #offsetY()} set. */
    public DrawingShape withOffsetY(Length value) {
        DrawingShape copy = copy();
        copy.offsetY = value;
        return copy;
    }

    /** Alternative text for accessibility. */
    public String altText() {
        return altText;
    }

    /** Returns a copy with {@link #altText()} set. */
    public DrawingShape withAltText(String value) {
        DrawingShape copy = copy();
        copy.altText = value;
        return copy;
    }

    /**
     * The space between the edge of a {@link ShapeKind#TEXT_BOX} and its text. Null means the default of the format written:
     * Word's 0.1 in left and right and 0.05 in top and bottom in DOCX and RTF, 0.14 cm (4 pt) in ODT and PDF. The readers set it
     * as the source means it, so a text box keeps the room for its text across formats.
     */
    public PageMargins textInsets() {
        return textInsets;
    }

    /** Returns a copy with {@link #textInsets()} set. */
    public DrawingShape withTextInsets(PageMargins value) {
        DrawingShape copy = copy();
        copy.textInsets = value;
        return copy;
    }

    /**
     * Whether a {@link ShapeKind#TEXT_BOX} grows with its text: {@link #height()} is then the least height and the box is as
     * tall as its text needs (ODT fo:min-height, DOCX a:spAutoFit). Without it the text is cut off at the height.
     */
    public boolean growsWithText() {
        return growsWithText;
    }

    /** Returns a copy with {@link #growsWithText()} set. */
    public DrawingShape withGrowsWithText(boolean value) {
        DrawingShape copy = copy();
        copy.growsWithText = value;
        return copy;
    }

    private DrawingShape copy() {
        try {
            return (DrawingShape) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }
}
