package com.maganati.reglet.css;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Length;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.html.internal.HtmlEncoding;
import com.maganati.reglet.html.internal.HtmlNode;
import com.maganati.reglet.html.internal.HtmlParser;
import com.maganati.reglet.html.internal.HtmlStylesheet;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.pdf.PdfCanvas;
import com.maganati.reglet.pdf.PdfCanvasPage;
import com.maganati.reglet.pdf.internal.PageDrawing;
import com.maganati.reglet.pdf.internal.PdfCanvasAccess;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Writes HTML as PDF with a CSS layout: the boxes of CSS 2.1 laid out on pages, not mapped to the document model as
 * {@link com.maganati.reglet.html.HtmlDocumentReader} does: blocks and inline text with the box model (margins that collapse,
 * padding, borders, backgrounds), lists, tables, floats, positioned boxes, flex containers, grids, images from {@code data:} URIs and
 * pages from {@code @page} with their margin boxes and named pages. Nothing is fetched: external style sheets and images are
 * left out.
 */
public final class HtmlPdfWriter {
    // The parts a box tree is split into for pages of another width at most; the pages after keep the width (reported).
    private static final int MAX_SPLITS = 100;

    /** Creates the writer. */
    public HtmlPdfWriter() {}

    /** Writes an HTML document or fragment as PDF with the default options. */
    public WriteResult write(String html, OutputStream output) throws IOException {
        return write(html, output, null);
    }

    /**
     * Writes an HTML document or fragment as PDF; the result holds the warnings: what the layout left out or laid out otherwise
     * than CSS says.
     *
     * @param options paper, margins and PDF options; {@link HtmlPdfOptions#DEFAULT} when null
     * @throws com.maganati.reglet.DocumentValidationException when the document is too large (elements, boxes or pages)
     */
    public WriteResult write(String html, OutputStream output, HtmlPdfOptions options) throws IOException {
        Objects.requireNonNull(html, "html");
        Objects.requireNonNull(output, "output");
        return write(html, output, options, new LinkedHashSet<>());
    }

    /** Writes HTML given as bytes with the default options. */
    public WriteResult write(byte[] html, OutputStream output) throws IOException {
        return write(html, output, null);
    }

    /**
     * Writes HTML given as bytes, its encoding taken from a byte order mark or {@code <meta charset>} (UTF-8 by default).
     *
     * @param options paper, margins and PDF options; {@link HtmlPdfOptions#DEFAULT} when null
     * @throws com.maganati.reglet.DocumentValidationException when the document is too large (elements, boxes or pages)
     */
    public WriteResult write(byte[] html, OutputStream output, HtmlPdfOptions options) throws IOException {
        Objects.requireNonNull(html, "html");
        Objects.requireNonNull(output, "output");
        var warnings = new LinkedHashSet<String>();
        return write(HtmlEncoding.decode(html, message -> warnings.add(ofPdf(message))), output, options, warnings);
    }

    private static WriteResult write(String html, OutputStream output, HtmlPdfOptions options, Set<String> messages) throws IOException {
        var result = layout(html, options == null ? HtmlPdfOptions.DEFAULT : options, messages::add).write(output);
        var warnings = new ArrayList<WriteWarning>();
        messages.forEach(message -> warnings.add(new WriteWarning(message)));
        warnings.addAll(result.warnings());
        return new WriteResult(warnings);
    }

    private static String ofPdf(String message) {
        return message.replace("HTML: ", "HTML to PDF: ");
    }

    /** The laid out pages as a canvas. */
    static PdfCanvas layout(String html, HtmlPdfOptions options, Consumer<String> warn) {
        var root = normalize(HtmlParser.parse(html));
        HtmlStylesheet.apply(root, message -> warn.accept(ofPdf(message)));
        var setup = CssPage.read(root, options.pageSize(), options.margins(), warn);
        var canvas = new PdfCanvas(options.pdf());
        var fonts = new CssFonts(canvas, options.pdf().fontCollection());
        var builder = new CssBoxBuilder(warn);
        var boxes = builder.build(root);

        // The flow has the width of the first page's area, placed at each page's left margin. A named page of another area width
        // starts a part of the box tree laid out again in that width; other pages of another width (a :left page narrower than a
        // :right one) keep the width of the part they are in.
        var first = setup.box(0, CssLayout.startName(boxes));
        var layout = new CssLayout(fonts, setup::box, warn);
        layout.layout(boxes, first.left(), first.areaWidth());
        var splits = new ArrayList<CssSegments.Part>();
        var width = first.areaWidth();
        for (var change : layout.nameChanges) {
            if (Math.abs(change.width() - width) > 0.01 && splits.size() < MAX_SPLITS) {
                splits.add(new CssSegments.Part(change.box(), change.name()));
                width = change.width();
            }
        }

        if (!splits.isEmpty()) {
            layout = new CssLayout(fonts, setup::box, warn);
            layout.layout(CssSegments.split(boxes, splits), first.left(), first.areaWidth());
        }

        var background = builder.rootStyle != null && builder.rootStyle.background != null ? builder.rootStyle.background
            : builder.bodyStyle != null ? builder.bodyStyle.background : null;
        if (background != null) {
            layout.paintCanvas(background);
        }

        // The language of the document (the tagged PDF's /Lang) from <html lang>.
        var element = child(root, "html");
        var language = element == null || element.attribute("lang") == null ? "" : NetText.trim(element.attribute("lang"));
        canvas.setMetadata(new DocumentMetadata().withTitle(title(root)).withLanguage(language.isEmpty() ? null : language));
        var pages = new ArrayList<PdfCanvasPage>();
        var shifts = new double[layout.pageCount()];
        for (var i = 0; i < shifts.length; i++) {
            var paper = layout.pageBox(i);
            var flow = layout.flow(i);
            pages.add(canvas.addPage(new PageSize(Length.fromPoints(paper.width()), Length.fromPoints(paper.height()))));
            shifts[i] = paper.left() - flow.left();
            if (Math.abs(paper.areaWidth() - flow.width()) > 0.01) {
                warn.accept("HTML to PDF: a page whose area is wider or narrower than the page its content starts on is laid out at the width of that page.");
            }
        }

        var access = PdfCanvasAccess.get();
        for (var operation : layout.operations()) {
            var shift = shifts[operation.page()];
            access.draw(pages.get(operation.page()), shift == 0 ? operation.draw() : moved(operation.draw(), shift));
        }

        for (var operation : new CssMarginBoxes(setup, fonts, warn).draw(layout.pageNames(), layout.strings(), layout::pageBox)) {
            access.draw(pages.get(operation.page()), operation.draw());
        }

        // As in a browser, a link to an id goes to the first element that has it.
        var named = new HashSet<String>();
        for (var place : layout.bookmarks()) {
            if (named.add(place.name())) {
                access.addBookmark(pages.get(place.page()), place.name(), place.y());
            }
        }

        return canvas;
    }

    private static Consumer<PageDrawing> moved(Consumer<PageDrawing> draw, double shift) {
        return page -> {
            page.beginTranslation(shift, 0);
            draw.accept(page);
            page.endTranslation();
        };
    }

    private static HtmlNode child(HtmlNode parent, String name) {
        return parent.children.stream().filter(child -> name.equals(child.name)).findFirst().orElse(null);
    }

    /** The tree with the {@code html} and {@code body} elements a browser implies when the document leaves them out. */
    static HtmlNode normalize(HtmlNode root) {
        var element = child(root, "html");
        if (element != null && child(element, "body") != null) {
            return root;
        }

        var result = new HtmlNode("#root", null);
        var html = new HtmlNode("html", result);
        result.children.add(html);
        if (element != null) {
            html.attributes.putAll(element.attributes);
        }

        var body = new HtmlNode("body", html);
        for (var child : element != null ? element.children : root.children) {
            var parent = "head".equals(child.name) ? html : body;
            parent.children.add(copy(child, parent));
        }

        html.children.add(body);
        return result;
    }

    private record Pair(HtmlNode source, HtmlNode target) {}

    /** A copy of a subtree under a new parent, without recursion. */
    private static HtmlNode copy(HtmlNode node, HtmlNode parent) {
        var copy = copyNode(node, parent);
        var stack = new ArrayDeque<Pair>();
        stack.push(new Pair(node, copy));
        while (!stack.isEmpty()) {
            var pair = stack.pop();
            for (var child : pair.source.children) {
                var childCopy = copyNode(child, pair.target);
                pair.target.children.add(childCopy);
                stack.push(new Pair(child, childCopy));
            }
        }

        return copy;
    }

    private static HtmlNode copyNode(HtmlNode node, HtmlNode parent) {
        var copy = new HtmlNode(node.name, parent);
        copy.text = node.text;
        copy.attributes.putAll(node.attributes);
        return copy;
    }

    private static String title(HtmlNode root) {
        var stack = new ArrayDeque<HtmlNode>();
        stack.push(root);
        while (!stack.isEmpty()) {
            var node = stack.pop();
            if (node.name.equals("title")) {
                var title = String.join(" ", NetText.splitWhitespace(node.textContent()));
                return title.isEmpty() ? null : title;
            }

            // The first title in tree order, also one the parser put into the body; titles of SVG, MathML and templates are no
            // document title.
            if (List.of("svg", "math", "template").contains(node.name)) {
                continue;
            }

            for (var i = node.children.size() - 1; i >= 0; i--) {
                if (!node.children.get(i).isText()) {
                    stack.push(node.children.get(i));
                }
            }
        }

        return null;
    }
}
