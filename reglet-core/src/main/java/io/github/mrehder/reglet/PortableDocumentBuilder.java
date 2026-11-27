package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.ImageMetadata;
import io.github.mrehder.reglet.internal.ImageMetadataReader;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Fluent builder for a {@link PortableDocument}. It collects metadata, page settings and blocks and
 * produces in {@link #build()} a validated, immutable document.
 */
public final class PortableDocumentBuilder {
    private final List<Block> blocks = new ArrayList<>();
    private DocumentMetadata metadata = new DocumentMetadata();
    private DocumentDefaults defaults = DocumentDefaults.DEFAULT;
    private PageSize pageSize = PageSize.A4;
    private PageMargins margins = PageMargins.NORMAL;
    private PageOrientation orientation = PageOrientation.PORTRAIT;
    private LineNumbering lineNumbering;
    private final List<NumberingDefinition> numbering = new ArrayList<>();
    private int listCount;

    PortableDocumentBuilder() {}

    /** Sets title and author; null values remain unchanged. */
    public PortableDocumentBuilder metadata(String title, String author) {
        return metadata(title, author, null, null, null, null);
    }

    /** Sets document metadata; null values remain unchanged. */
    public PortableDocumentBuilder metadata(String title, String author, String subject, List<String> keywords,
        String language, OffsetDateTime created) {
        metadata = new DocumentMetadata()
            .withTitle(title != null ? title : metadata.title())
            .withAuthor(author != null ? author : metadata.author())
            .withSubject(subject != null ? subject : metadata.subject())
            .withKeywords(keywords != null ? keywords : metadata.keywords())
            .withLanguage(language != null ? language : metadata.language())
            .withCreated(created != null ? created : metadata.created());
        return this;
    }

    /** Sets the document-wide default values (default style). */
    public PortableDocumentBuilder defaults(DocumentDefaults defaults) {
        this.defaults = Objects.requireNonNull(defaults, "defaults");
        return this;
    }

    /** Sets the paper size; margins, orientation stay, line numbering is removed. */
    public PortableDocumentBuilder page(PageSize size) {
        return page(size, null, PageOrientation.PORTRAIT, null);
    }

    /** Sets paper size and margins (null keeps the margins). */
    public PortableDocumentBuilder page(PageSize size, PageMargins margins) {
        return page(size, margins, PageOrientation.PORTRAIT, null);
    }

    /** Sets paper size, margins (null keeps them) and orientation. */
    public PortableDocumentBuilder page(PageSize size, PageMargins margins, PageOrientation orientation) {
        return page(size, margins, orientation, null);
    }

    /**
     * Sets paper size, margins (null keeps them), orientation and line numbering (null for none).
     *
     * @throws IllegalArgumentException the margins leave no content area
     */
    public PortableDocumentBuilder page(PageSize size, PageMargins margins, PageOrientation orientation, LineNumbering lineNumbering) {
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(orientation, "orientation");
        PageMargins selected = margins != null ? margins : this.margins;
        double pageWidth = orientation == PageOrientation.LANDSCAPE ? size.height().points() : size.width().points();
        double pageHeight = orientation == PageOrientation.LANDSCAPE ? size.width().points() : size.height().points();
        if (selected.left().points() + selected.right().points() >= pageWidth
            || selected.top().points() + selected.bottom().points() >= pageHeight) {
            throw new IllegalArgumentException("The page margins leave no content area.");
        }
        this.pageSize = size;
        this.margins = selected;
        this.orientation = orientation;
        this.lineNumbering = lineNumbering;
        return this;
    }

    /**
     * Adds numbering definitions that lists can reference by name. {@link #bulletList} and
     * {@link #numberedList} create one definition per call, so they restart their numbering; a
     * definition added here lets several lists continue each other.
     */
    public PortableDocumentBuilder numbering(NumberingDefinition... definitions) {
        numbering.addAll(List.of(definitions));
        return this;
    }

    /** Creates the validated, immutable document. */
    public PortableDocument build() {
        Section section = new Section(blocks).withPageSize(pageSize).withOrientation(orientation).withMargins(margins)
            .withLineNumbering(lineNumbering);
        return new PortableDocument(metadata, section).withDefaults(defaults).withNumbering(numbering);
    }

    /** Adds a heading of level 1. */
    public PortableDocumentBuilder heading(String text) {
        return heading(text, 1);
    }

    /**
     * Adds a heading of level 1–6.
     *
     * @throws IllegalArgumentException the level is outside 1–6
     */
    public PortableDocumentBuilder heading(String text, int level) {
        Objects.requireNonNull(text, "text");
        blocks.add(new Heading(HeadingLevel.of(level), new TextRun(text)));
        return this;
    }

    /** Adds a paragraph from plain text. */
    public PortableDocumentBuilder paragraph(String text) {
        blocks.add(new Paragraph(new TextRun(text)));
        return this;
    }

    /** Adds a paragraph via the paragraph builder. */
    public PortableDocumentBuilder paragraph(Consumer<ParagraphBuilder> configure) {
        ParagraphBuilder builder = new ParagraphBuilder();
        configure.accept(builder);
        blocks.add(builder.build());
        return this;
    }

    /** Adds a bullet list. */
    public PortableDocumentBuilder bulletList(String... items) {
        return addList(ListKind.BULLET, items);
    }

    /** Adds a numbered list. */
    public PortableDocumentBuilder numberedList(String... items) {
        return addList(ListKind.NUMBER, items);
    }

    /** Adds a table via the table builder. */
    public PortableDocumentBuilder table(Consumer<TableBuilder> configure) {
        TableBuilder builder = new TableBuilder();
        configure.accept(builder);
        blocks.add(builder.build());
        return this;
    }

    /** Adds an image in its original size. */
    public PortableDocumentBuilder image(byte[] data, ImageMediaType mediaType) {
        return image(data, mediaType, null, null, null, ImageScaleMode.ORIGINAL);
    }

    /**
     * Adds an image.
     *
     * @throws ImageException the image header is invalid
     */
    public PortableDocumentBuilder image(byte[] data, ImageMediaType mediaType, String altText, Length width, Length height,
        ImageScaleMode scaleMode) {
        ImageBlock image = new ImageBlock(data, mediaType).withAltText(altText).withWidth(width).withHeight(height)
            .withScaleMode(scaleMode);
        ImageMetadata metadata = ImageMetadataReader.read(data, mediaType);
        if (metadata.pixelWidth() <= 0 || metadata.pixelHeight() <= 0) {
            throw new ImageException("Image width and height must be positive.");
        }
        blocks.add(image);
        return this;
    }

    /** Adds a list that uses a numbering definition added via {@link #numbering}. Several such lists continue each other. */
    public PortableDocumentBuilder list(String numberingName, String... items) {
        Objects.requireNonNull(numberingName, "numberingName");
        blocks.add(new ListBlock(numberingName, items(items)));
        return this;
    }

    /** Adds a manual page break. */
    public PortableDocumentBuilder pageBreak() {
        blocks.add(new PageBreak());
        return this;
    }

    private PortableDocumentBuilder addList(ListKind kind, String[] items) {
        List<ListItem> listItems = items(items);
        String name = "Numbering" + ++listCount;
        numbering.add(new NumberingDefinition(name, List.of(new NumberingLevel().withKind(kind))));
        blocks.add(new ListBlock(name, listItems));
        return this;
    }

    private static List<ListItem> items(String[] items) {
        List<ListItem> result = new ArrayList<>();
        for (String item : items) {
            result.add(new ListItem(new Paragraph(new TextRun(item))));
        }
        return result;
    }
}
