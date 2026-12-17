package com.maganati.reglet.pdf;

import java.util.function.Consumer;
import com.maganati.reglet.pdf.internal.FontMeasure;
import com.maganati.reglet.pdf.internal.PageDrawing;
import com.maganati.reglet.pdf.internal.PdfCanvasAccess;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageInfo;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.internal.CanvasBlock;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A PDF drawn page by page at fixed coordinates, without the flow layout: text, lines, rectangles and images. Units are
 * points, the origin is the top left of the page and y points down. The file is written with the same
 * {@link PdfWriteOptions} as a flow document.
 */
public final class PdfCanvas {
    static {
        PdfCanvasAccess.set(new PdfCanvasAccess() {
            @Override
            public FontMeasure font(PdfCanvas canvas, PdfCanvasFont font) {
                return canvas.measureFonts.font(font.family(), font.bold(), font.italic());
            }

            @Override
            public void draw(PdfCanvasPage page, Consumer<PageDrawing> operation) {
                page.draw(operation);
            }

            @Override
            public void addBookmark(PdfCanvasPage page, String name, double y) {
                page.addBookmark(name, y);
            }
        });
    }

    private final List<PdfCanvasPage> pages = new ArrayList<>();
    private final Map<String, ImageBlock> images = new HashMap<>();
    private final PdfWriteOptions options;
    private final PdfFontCatalog measureFonts;
    private DocumentMetadata metadata = new DocumentMetadata();

    /** Creates an empty canvas document with the default options. */
    public PdfCanvas() {
        this(null);
    }

    /** Creates an empty canvas document; the fonts of {@link PdfWriteOptions#fontCollection()} are drawn and measured. */
    public PdfCanvas(PdfWriteOptions options) {
        this.options = options != null ? options : PdfWriteOptions.DEFAULT;
        // Measuring goes through the same catalog the writer builds, so width and drawing agree.
        PdfFileWriter file = new PdfFileWriter(OutputStream.nullOutputStream());
        PdfResourceManager resources = new PdfResourceManager();
        measureFonts = new PdfFontCatalog(new PdfStandardFontManager(file, resources),
                new PdfTrueTypeFontManager(file, resources, this.options.kerning(), this.options.ligatures()),
                PdfDocumentBuilder.resolveFonts(this.options),
                this.options.pdfA() != PdfAConformance.NONE, null, null, null, this.options.pdfUA());
    }

    /** Title, author, creator and the other metadata of the file. */
    public DocumentMetadata metadata() {
        return metadata;
    }

    /** Sets the metadata of the file. */
    public void setMetadata(DocumentMetadata value) {
        metadata = Objects.requireNonNull(value, "metadata");
    }

    /** The pages added so far. */
    public List<PdfCanvasPage> pages() {
        return Collections.unmodifiableList(pages);
    }

    /** Adds a portrait page. */
    public PdfCanvasPage addPage(PageSize size) {
        return addPage(size, PageOrientation.PORTRAIT);
    }

    /** Adds a page; landscape swaps width and height. */
    public PdfCanvasPage addPage(PageSize size, PageOrientation orientation) {
        Objects.requireNonNull(size, "size");
        boolean landscape = orientation == PageOrientation.LANDSCAPE;
        PdfCanvasPage page = new PdfCanvasPage(this, size, orientation, landscape ? size.height().points() : size.width().points(),
                landscape ? size.width().points() : size.height().points());
        pages.add(page);
        return page;
    }

    /** The width of a text in points, exactly as {@link PdfCanvasPage#drawText} draws it. */
    public double measureText(String text, PdfCanvasFont font, double size) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(font, "font");
        return measureFonts.font(font.family(), font.bold(), font.italic()).measure(text, size);
    }

    /**
     * Writes the pages as PDF.
     *
     * @throws IllegalStateException no page was added
     */
    public WriteResult write(OutputStream output) throws IOException {
        Objects.requireNonNull(output, "output");
        return new PdfDocumentWriter().write(toDocument(), output, options);
    }

    /**
     * Writes the pages as paged HTML (ADR-0039): one element per page, every drawing at the coordinates of the PDF.
     *
     * @throws IllegalStateException no page was added
     */
    public WriteResult writeHtml(OutputStream output, PdfHtmlOptions html) throws IOException {
        Objects.requireNonNull(output, "output");
        return PdfHtmlWriter.write(toDocument(), output, options, html != null ? html : PdfHtmlOptions.DEFAULT);
    }

    /** The pages as a document of margin-less sections. */
    PortableDocument toDocument() {
        if (pages.isEmpty()) {
            throw new IllegalStateException("The canvas has no page; call AddPage first.");
        }
        List<Section> sections = new ArrayList<>();
        for (PdfCanvasPage page : pages) {
            sections.add(new Section(new CanvasBlock(page)).withPageSize(page.size()).withOrientation(page.orientation()).withMargins(new PageMargins(Length.ZERO)));
        }
        return new PortableDocument(metadata, sections);
    }

    PdfWriteOptions options() {
        return options;
    }

    /** One image block per distinct content, so the same bytes are embedded once. */
    ImageBlock image(byte[] data) {
        String key = HexFormat.of().withUpperCase().formatHex(PdfCrypto.sha256(data));
        return images.computeIfAbsent(key, ignored -> new ImageBlock(data.clone(), ImageInfo.read(data).mediaType()));
    }
}
