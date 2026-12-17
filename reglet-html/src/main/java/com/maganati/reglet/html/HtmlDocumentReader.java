package com.maganati.reglet.html;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import com.maganati.reglet.Block;
import com.maganati.reglet.Color;
import com.maganati.reglet.DocumentDefaults;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.DocumentFormatReader;
import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.Heading;
import com.maganati.reglet.HeadingLevel;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.Inline;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.NumberingLevel;
import com.maganati.reglet.PageMargins;
import com.maganati.reglet.PageSize;
import com.maganati.reglet.PageCountField;
import com.maganati.reglet.PageNumberField;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphBorder;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.Typography;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.internal.ImageReading;
import com.maganati.reglet.internal.WarningList;

/**
 * Reads HTML into the content model (ADR-0032): a tolerant subset reader. It maps text, headings, lists, tables,
 * images from {@code data:} URIs and links; it never fetches anything and drops scripts and styles.
 */
public final class HtmlDocumentReader implements DocumentFormatReader {
    /** Creates the reader. */
    public HtmlDocumentReader() {}

    @Override
    public ReadResult read(InputStream input) throws IOException {
        Objects.requireNonNull(input, "input");
        Cancellation.check();
        byte[] bytes = ReaderGuard.readAllBounded(input, "HTML");
        return ReaderGuard.run("HTML", () -> {
            WarningList warnings = new WarningList();
            String html = HtmlEncoding.decode(bytes, warnings::addOnce);
            HtmlNode root = HtmlParser.parse(html);
            HtmlStylesheet.apply(root, warnings::addOnce);
            return new HtmlConverter(warnings).convert(root);
        });
    }

    /**
     * Writes HTML as XHTML, so an XML parser reads it: the tree as a browser builds it (implied end tags, void elements
     * such as {@code <meta>} or {@code <br>}, unquoted attributes, any case) in XML syntax with lowercase names, under
     * {@code <!DOCTYPE html>}. Comments, scripts and processing instructions are left out, and so are tags and
     * attributes whose names XML cannot take (their content stays). The text and the style sheets are kept.
     *
     * @param html the HTML, for example HTML 4 written by a program
     * @return the XHTML
     * @throws DocumentValidationException the HTML has too many elements
     */
    public static String toXhtml(String html) {
        Objects.requireNonNull(html, "html");
        return HtmlXhtml.write(html);
    }

    /**
     * Writes HTML bytes as XHTML (see {@link #toXhtml(String)}), read in their character set as the reader reads
     * them: a byte order mark, else the {@code charset} of a meta tag (Windows-1252, ISO-8859-1, UTF-16), else UTF-8. The
     * XHTML is text, so its meta tags name UTF-8, the encoding it is saved in.
     *
     * @param html the HTML file's bytes
     * @return the XHTML
     * @throws DocumentValidationException the HTML has too many elements
     */
    public static String toXhtml(byte[] html) {
        Objects.requireNonNull(html, "html");
        return HtmlXhtml.write(HtmlEncoding.decode(html, warning -> { }), true);
    }
}

/** Finds the character set of an HTML byte stream: a byte order mark, then a meta tag in the first 1,024 bytes. */
final class HtmlEncoding {
    private HtmlEncoding() {}

    static String decode(byte[] bytes, Consumer<String> warn) {
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }

        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xFE) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16LE);
        }

        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }

        String head = new String(bytes, 0, Math.min(bytes.length, 1024), StandardCharsets.ISO_8859_1);
        int index = head.toLowerCase(Locale.ROOT).indexOf("charset");
        if (index >= 0) {
            int start = index + "charset".length();
            while (start < head.length() && "= \"'".indexOf(head.charAt(start)) >= 0) {
                start++;
            }

            int end = start;
            while (end < head.length() && (Character.isLetterOrDigit(head.charAt(end)) || head.charAt(end) == '-' || head.charAt(end) == '_')) {
                end++;
            }

            String name = head.substring(start, end);
            switch (name.toLowerCase(Locale.ROOT)) {
                case "utf-8", "utf8", "" -> { }
                case "iso-8859-1", "latin1", "windows-1252", "cp1252", "us-ascii", "ascii" -> {
                    return decodeWindows1252(bytes);
                }
                // Encoding.Unicode without a byte order mark is little endian.
                case "utf-16", "utf-16le" -> {
                    return new String(bytes, StandardCharsets.UTF_16LE);
                }
                case "utf-16be" -> {
                    return new String(bytes, StandardCharsets.UTF_16BE);
                }
                default -> warn.accept("HTML: the character set the file names is not known; the file is read as UTF-8.");
            }
        }

        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static final char[] CP1252_HIGH = {
        '€', '\u0081', '‚', 'ƒ', '„', '…', '†', '‡', 'ˆ', '‰', 'Š', '‹', 'Œ', '\u008D', 'Ž', '\u008F',
        '\u0090', '‘', '’', '“', '”', '•', '–', '—', '˜', '™', 'š', '›', 'œ', '\u009D', 'ž', 'Ÿ',
    };

    static String decodeWindows1252(byte[] bytes) {
        char[] chars = new char[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xFF;
            chars[i] = value >= 0x80 && value <= 0x9F ? CP1252_HIGH[value - 0x80] : (char) value;
        }
        return new String(chars);
    }
}

/** Walks the parsed tree and builds the blocks. */
final class HtmlConverter {
    private static final String BULLET_LIST = "html-bullet";
    private static final String NUMBER_LIST = "html-number";
    private static final double BASE_SIZE = 11;

    private static final Set<String> BLOCK_TAGS = Set.of(
        "p", "div", "h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "table", "pre", "blockquote", "hr", "center", "section",
        "article", "aside", "header", "footer", "nav", "main", "figure", "figcaption", "address", "form", "fieldset", "dl", "dt", "dd",
        "details", "summary", "li", "body", "html");

    private static final Set<String> SKIPPED = Set.of("script", "style", "head", "noscript", "template", "meta", "link", "title");

    private static final Set<String> EMBEDDED = Set.of("iframe", "object", "embed", "video", "audio", "canvas", "svg", "math", "map");

    private static final Set<String> FORM_CONTROLS = Set.of("input", "select", "textarea", "button", "datalist");

    /** The input types of HTML that are not form fields here. */
    private static final Set<String> INPUT_TYPES = Set.of(
        "button", "color", "date", "datetime-local", "file", "hidden", "image", "month", "range", "reset", "submit", "time", "week");

    private final ReaderGuard.MediaBudget media = new ReaderGuard.MediaBudget();
    private final WarningList warnings;
    private int blocks;
    private boolean usesBullet;
    private boolean usesNumber;

    HtmlConverter(WarningList warnings) {
        this.warnings = warnings;
    }

    private void warn(String message) {
        warnings.addOnce(message);
    }

    ReadResult convert(HtmlNode root) {
        String title = findTitle(root);
        List<Block> output = new ArrayList<>();
        Builder builder = new Builder(null);
        flow(root, HtmlFormat.NONE, builder, output, 0, 0);
        flush(builder, output);
        if (output.isEmpty()) {
            output.add(new Paragraph(new TextRun("")));
        }

        List<NumberingDefinition> numbering = new ArrayList<>();
        if (usesBullet) {
            numbering.add(definition(BULLET_LIST, ListKind.BULLET));
        }

        if (usesNumber) {
            numbering.add(definition(NUMBER_LIST, ListKind.NUMBER));
        }

        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle(title), new Section(output)).withNumbering(numbering);
        return ReadResult.of(document, warnings);
    }

    private static NumberingDefinition definition(String name, ListKind kind) {
        List<NumberingLevel> levels = new ArrayList<>();
        for (int level = 0; level < NumberingDefinition.MAX_LEVELS; level++) {
            levels.add(new NumberingLevel().withKind(kind));
        }
        return new NumberingDefinition(name, levels);
    }

    private static String findTitle(HtmlNode root) {
        Deque<HtmlNode> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            HtmlNode node = stack.pop();
            if ("title".equals(node.name)) {
                String title = HtmlStyles.trim(collapse(node.textContent()));
                return title.isEmpty() ? null : title;
            }

            if (node.name != null && Set.of("svg", "math", "template").contains(node.name)) {
                continue;
            }

            for (int i = node.children.size() - 1; i >= 0; i--) {
                stack.push(node.children.get(i));
            }
        }

        return null;
    }

    /** The paragraph that is being built: its inlines, the open run and the images that follow it. */
    private static final class Builder {
        final ParagraphStyle style;
        final List<Inline> inlines = new ArrayList<>();
        final List<Block> images = new ArrayList<>();
        HtmlFormat runFormat;
        final StringBuilder run = new StringBuilder();
        boolean pendingSpace;
        /** The format around the first page field; fields have no format of their own and take the paragraph's. */
        HtmlFormat fieldFormat;
        /** How often the inlines were flushed into a paragraph (a block inside a link does that). */
        int flushes;

        Builder(ParagraphStyle style) {
            this.style = style;
        }

        boolean hasContent() {
            return !inlines.isEmpty() || !run.isEmpty();
        }
    }

    private static boolean isHtmlSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static String collapse(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        boolean space = false;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (isHtmlSpace(c)) {
                space = true;
                continue;
            }

            if (space) {
                builder.append(' ');
                space = false;
            }

            builder.append(c);
        }

        if (space) {
            builder.append(' ');
        }

        return builder.toString();
    }

    private static TextRun makeRun(String text, HtmlFormat format) {
        return new TextRun(text)
                .withBold(format.bold() ? Boolean.TRUE : null)
                .withItalic(format.italic() ? Boolean.TRUE : null)
                .withUnderline(format.underline() ? Boolean.TRUE : null)
                .withStrikethrough(format.strike() ? TextStrikethrough.SINGLE : null)
                .withBaseline(format.baseline())
                .withColor(format.color())
                .withBackground(format.background())
                .withFontFamily(format.family())
                .withFontSize(format.size() != null ? Length.fromPoints(format.size()) : null);
    }

    private static void closeRun(Builder builder) {
        if (!builder.run.isEmpty() && builder.runFormat != null) {
            builder.inlines.add(makeRun(builder.run.toString(), builder.runFormat));
        }

        builder.run.setLength(0);
        builder.runFormat = null;
    }

    private static void append(Builder builder, String text, HtmlFormat format) {
        if (text.isEmpty()) {
            return;
        }

        if (builder.runFormat != null && !builder.runFormat.equals(format)) {
            closeRun(builder);
        }

        builder.runFormat = format;
        builder.run.append(text);
    }

    private static void appendText(Builder builder, String raw, HtmlFormat format) {
        if (format.preformatted()) {
            append(builder, raw.replace("\r\n", "\n").replace('\r', '\n').replace("\f", ""), format);
            return;
        }

        StringBuilder text = new StringBuilder(raw.length());
        boolean last = builder.pendingSpace || !builder.hasContent();
        for (int index = 0; index < raw.length(); index++) {
            char c = raw.charAt(index);
            boolean isSpace = isHtmlSpace(c);
            if (isSpace && last) {
                continue;
            }

            text.append(isSpace ? ' ' : c);
            last = isSpace;
        }

        builder.pendingSpace = last;
        append(builder, text.toString(), format);
    }

    /** Drops the trailing spaces of the last run (and the run when nothing else is left). */
    private static void trimTrailingSpace(List<Inline> inlines) {
        if (!inlines.isEmpty() && inlines.get(inlines.size() - 1) instanceof TextRun last && last.text().endsWith(" ")) {
            String trimmed = last.text().replaceFirst(" +$", "");
            inlines.remove(inlines.size() - 1);
            if (!trimmed.isEmpty()) {
                inlines.add(copyWithText(last, trimmed));
            }
        }
    }

    private void flush(Builder builder, List<Block> output) {
        closeRun(builder);
        trimTrailingSpace(builder.inlines);

        if (!builder.inlines.isEmpty()) {
            count();
            ParagraphStyle style = builder.style != null ? builder.style : ParagraphStyle.DEFAULT;
            HtmlFormat field = builder.fieldFormat;
            if (field != null && style.fontSize() == null && style.fontFamily() == null) {
                style = style.withFontSize(field.size() != null ? Length.fromPoints(field.size()) : null).withFontFamily(field.family());

                // The field takes the paragraph's font; text without a size or font of its own keeps the default it had.
                List<Inline> pinned = pin(builder.inlines, style.fontSize() != null, style.fontFamily() != null);
                builder.inlines.clear();
                builder.inlines.addAll(pinned);
            }

            // A browser puts a paragraph's top margin after a table; the model only has the space after paragraphs.
            if (!output.isEmpty() && output.get(output.size() - 1) instanceof TableBlock && style.spaceBefore() == null) {
                style = style.withSpaceBefore(Typography.PARAGRAPH_SPACE_AFTER);
            }

            output.add(new Paragraph(List.copyOf(builder.inlines)).withStyle(style));
        }

        output.addAll(builder.images);
        builder.inlines.clear();
        builder.images.clear();
        builder.pendingSpace = false;
        builder.fieldFormat = null;
        builder.flushes++;
    }

    /** The inlines with the document's default size and font on text runs (also in links) that have none. */
    private static List<Inline> pin(List<Inline> inlines, boolean size, boolean family) {
        List<Inline> result = new ArrayList<>(inlines.size());
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run && ((size && run.fontSize() == null) || (family && run.fontFamily() == null))) {
                result.add(copyWithText(run, run.text(),
                        run.fontSize() != null ? run.fontSize() : size ? DocumentDefaults.DEFAULT.fontSize() : null,
                        run.fontFamily() != null ? run.fontFamily() : family ? DocumentDefaults.DEFAULT.fontFamily() : null));
            } else if (inline instanceof Hyperlink link) {
                result.add(new Hyperlink(link.target(), pin(link.inlines(), size, family)));
            } else {
                result.add(inline);
            }
        }
        return result;
    }

    private static TextRun copyWithText(TextRun run, String text) {
        return copyWithText(run, text, run.fontSize(), run.fontFamily());
    }

    private static TextRun copyWithText(TextRun run, String text, Length fontSize, String fontFamily) {
        return new TextRun(text)
                .withBold(run.bold()).withItalic(run.italic()).withUnderline(run.underline()).withStrikethrough(run.strikethrough())
                .withBaseline(run.baseline()).withColor(run.color()).withBackground(run.background())
                .withFontFamily(fontFamily).withFontSize(fontSize);
    }

    private void count() {
        if (++blocks > ResourceLimits.DEFAULT.maxBlocks()) {
            throw new DocumentValidationException("The HTML document has too many blocks.", "input");
        }
    }

    private void flow(HtmlNode node, HtmlFormat format, Builder builder, List<Block> output, int depth, int listDepth) {
        Cancellation.check();
        ReaderGuard.ensureStack();
        for (HtmlNode child : node.children) {
            if (child.isText()) {
                appendText(builder, child.text, format);
                continue;
            }

            String name = child.name;
            if (SKIPPED.contains(name)) {
                continue;
            }

            if (EMBEDDED.contains(name)) {
                warn("HTML: <" + name + "> is not mapped when reading.");
                continue;
            }

            if (FORM_CONTROLS.contains(name)) {
                // A field is a block (ADR-0051): the paragraph so far ends before it, as DOCX and ODT place a field.
                FormField formField = readField(child, format);
                if (formField != null) {
                    flush(builder, output);
                    count();
                    output.add(formField);
                }

                continue;
            }

            if (name.equals("br")) {
                append(builder, "\n", format);
                builder.pendingSpace = true;
                continue;
            }

            if (name.equals("img")) {
                readImage(child, format, builder);
                continue;
            }

            if (BLOCK_TAGS.contains(name) || name.equals("caption")) {
                flush(builder, output);
                block(child, format, output, depth, listDepth, builder.style);
                continue;
            }

            HtmlFormat inner = HtmlStyles.apply(format, child, BASE_SIZE);
            Inline pageField = child.attribute("data-field") != null ? pageField(child.attribute("data-field")) : null;
            if (pageField != null) {
                // <span data-field="page"> and "pages": the content is only a placeholder for the browser.
                closeRun(builder);
                builder.inlines.add(pageField);
                if (builder.fieldFormat == null) {
                    builder.fieldFormat = inner;
                }
                builder.pendingSpace = false;
                continue;
            }

            String href = child.attribute("href");
            if (name.equals("a") && !NetChar.isNullOrWhiteSpace(href)) {
                closeRun(builder);
                int start = builder.inlines.size();
                int flushes = builder.flushes;
                flow(child, inner, builder, output, depth + 1, listDepth);
                closeRun(builder);

                // A block inside the link flushed the inlines before it: the link holds what follows the block.
                if (builder.flushes != flushes) {
                    start = 0;
                }

                List<Inline> linked = new ArrayList<>(builder.inlines.subList(start, builder.inlines.size()));
                if (!linked.isEmpty() && ReaderGuard.isAllowedLinkTarget(href)) {
                    builder.inlines.subList(start, builder.inlines.size()).clear();
                    builder.inlines.add(new Hyperlink(HtmlStyles.trim(href), linked));
                } else if (!linked.isEmpty()) {
                    warn("HTML: a link with a disallowed target is read as text.");
                }

                continue;
            }

            flow(child, inner, builder, output, depth + 1, listDepth);
        }
    }

    private static Inline pageField(String name) {
        return switch (name.trim().toLowerCase(Locale.ROOT)) {
            case "page" -> new PageNumberField();
            case "pages" -> new PageCountField();
            default -> null;
        };
    }

    private static boolean breaks(Map<String, String> css, String side) {
        return "always".equalsIgnoreCase(css.get("page-break-" + side)) || "page".equalsIgnoreCase(css.get("break-" + side));
    }

    private void block(HtmlNode element, HtmlFormat format, List<Block> output, int depth, int listDepth, ParagraphStyle outerStyle) {
        // A page break before or after a block (CSS page-break-* or break-*), as the HTML writer writes one.
        Map<String, String> css = HtmlStyles.declarations(element.attribute("style"));
        if (breaks(css, "before")) {
            count();
            output.add(new PageBreak());
        }

        blockContent(element, format, output, depth, listDepth, outerStyle);
        if (breaks(css, "after")) {
            count();
            output.add(new PageBreak());
        }
    }

    private void blockContent(HtmlNode element, HtmlFormat format, List<Block> output, int depth, int listDepth, ParagraphStyle outerStyle) {
        String name = element.name;
        HtmlFormat inner = HtmlStyles.apply(format, element, BASE_SIZE);
        if (isArea(element)) {
            readArea(element, inner, output, depth, listDepth);
            return;
        }

        ParagraphStyle style = HtmlStyles.paragraphOf(element, outerStyle);
        if (Set.of("p", "h1", "h2", "h3", "h4", "h5", "h6").contains(name)) {
            // Only the element's own paragraph takes its top and bottom margin (a div's would go to every paragraph in it).
            Double[] margins = HtmlStyles.margins(element, inner.size() != null ? inner.size() : BASE_SIZE);
            boolean heading = name.charAt(0) == 'h';
            if (margins[0] != null || margins[1] != null) {
                // A heading with one margin keeps the default of the other (the PDF takes both defaults only when neither is set).
                style = (style != null ? style : ParagraphStyle.DEFAULT)
                        .withSpaceBefore(margins[0] != null ? Length.fromPoints(margins[0]) : heading ? Typography.HEADING_SPACE_BEFORE : null)
                        .withSpaceAfter(margins[1] != null ? Length.fromPoints(margins[1]) : heading ? Typography.HEADING_SPACE_AFTER : null);
            }
        }

        switch (name) {
            case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                Builder builder = new Builder(null);
                flow(element, inner, builder, output, depth + 1, listDepth);
                closeRun(builder);
                trimTrailingSpace(builder.inlines);

                if (!builder.inlines.isEmpty()) {
                    count();
                    // The heading keeps its style name (Heading1…), which DOCX and ODT write the heading as.
                    HeadingLevel level = HeadingLevel.of(name.charAt(1) - '0');
                    ParagraphStyle own = style != null ? style : ParagraphStyle.DEFAULT;
                    output.add(new Heading(level, List.copyOf(builder.inlines))
                            .withStyle(own.styleName() != null ? own : own.withStyleName(Heading.styleNameFor(level))));
                }

                output.addAll(builder.images);
            }
            case "ul", "ol" -> readList(element, inner, output, depth, listDepth + 1);
            case "table" -> readTable(element, inner, output, depth);
            case "pre" -> {
                Builder builder = new Builder(style);
                String text = element.textContent();
                if (text.startsWith("\n")) {
                    text = text.substring(1);
                }

                HtmlFormat preformatted = inner.withPreformatted(true).withFamily(inner.family() != null ? inner.family() : "Courier New");
                append(builder, text.replaceFirst("\n+$", ""), preformatted);
                flush(builder, output);
            }
            case "hr" -> warn("HTML: a horizontal rule is not mapped when reading.");
            case "blockquote" -> {
                ParagraphStyle quote = (style != null ? style : ParagraphStyle.DEFAULT)
                        .withLeftIndent(Length.fromPoints((style != null && style.leftIndent() != null ? style.leftIndent().points() : 0) + 36));
                container(element, inner, quote, output, depth, listDepth);
            }
            case "center" -> container(element, inner, (style != null ? style : ParagraphStyle.DEFAULT).withAlignment(TextAlignment.CENTER), output, depth, listDepth);
            case "dd" -> container(element, inner, (style != null ? style : ParagraphStyle.DEFAULT).withLeftIndent(Length.fromPoints(36)), output, depth, listDepth);
            default -> container(element, inner, style, output, depth, listDepth);
        }
    }

    private int fields;

    /** A text area drops one line break right after its start tag, as HTML does. */
    private static String trimFirstBreak(String text) {
        return text.startsWith("\r\n") ? text.substring(2) : text.startsWith("\n") ? text.substring(1) : text;
    }

    private static FormField resized(FormField field, Length width, Length height) {
        return new FormField(field.kind(), field.name(), width, height, field.options())
                .withValue(field.value())
                .withChecked(field.checked())
                .withExportValue(field.exportValue())
                .withMultiline(field.multiline())
                .withMaxLength(field.maxLength())
                .withReadOnly(field.readOnly())
                .withRequired(field.required())
                .withFontSize(field.fontSize())
                .withToolTip(field.toolTip());
    }

    /**
     * A form control as a form field (ADR-0051): {@code input} of type text (and the other text types), checkbox or
     * radio, {@code select} and {@code textarea}; the name from {@code name} (else {@code id}, else a number), the value,
     * the checked state, the options, {@code maxlength}, {@code readonly} (or {@code disabled}), {@code required},
     * {@code title} as tool tip, and the size from the CSS {@code width} and {@code height}. Buttons, hidden and file
     * inputs are reported and left out.
     */
    private FormField readField(HtmlNode element, HtmlFormat format) {
        String name = element.name;
        String type = name.equals("input")
                ? HtmlStyles.trim(Objects.requireNonNullElse(element.attribute("type"), "text")).toLowerCase(Locale.ROOT) : name;
        FormFieldKind kind = switch (type) {
            case "text", "email", "tel", "url", "number", "date", "search", "password", "textarea" -> FormFieldKind.TEXT;
            case "checkbox" -> FormFieldKind.CHECK_BOX;
            case "radio" -> FormFieldKind.RADIO_BUTTON;
            case "select" -> FormFieldKind.DROP_DOWN;
            default -> null;
        };
        if (kind == null) {
            // Only a type HTML knows is named: the warnings carry no values of the file, and each other one would be its own.
            warn("HTML: a <" + name + (name.equals("input") && INPUT_TYPES.contains(type) ? " type=\"" + type + "\"" : "") + "> is not a form field Reglet writes; it is left out.");
            return null;
        }

        // A field name has no period (it separates the levels of a PDF field name); empty names get a number.
        String given = element.attribute("name") != null ? element.attribute("name") : element.attribute("id") != null ? element.attribute("id") : "";
        String fieldName = HtmlStyles.trim(given).replace('.', '_');
        if (fieldName.isEmpty()) {
            fieldName = "Field" + (++fields);
        }

        Map<String, String> style = HtmlStyles.declarations(element.attribute("style"));
        HtmlFormat own = HtmlStyles.apply(format, element, BASE_SIZE); // the control's own font size
        double fontReference = own.size() != null ? own.size() : BASE_SIZE;
        Function<String, Length> size = property -> {
            Double points = HtmlStyles.parseLength(style.get(property), fontReference);
            return points != null && points > 1 && points < 5000 && !HtmlStyles.trim(style.get(property)).endsWith("%") ? Length.fromPoints(points) : null;
        };
        List<HtmlNode> entries = new ArrayList<>();
        for (HtmlNode child : element.children) {
            for (HtmlNode entry : "optgroup".equals(child.name) ? child.children : List.of(child)) {
                if ("option".equals(entry.name)) {
                    entries.add(entry);
                }
            }
        }
        List<String> options = null;
        if (kind == FormFieldKind.DROP_DOWN) {
            options = entries.stream().map(option -> HtmlStyles.trim(collapse(option.textContent()))).filter(text -> !text.isEmpty()).toList();
            if (options.isEmpty()) {
                warn("HTML: a <select> without options is left out.");
                return null;
            }
        }

        try {
            Integer limit = HtmlStyles.digits(element.attribute("maxlength"));
            Integer maxLength = limit != null && limit > 0 && kind == FormFieldKind.TEXT ? limit : null;
            String value = switch (kind) {
                case TEXT -> name.equals("textarea") ? trimFirstBreak(element.textContent()) : element.attribute("value");
                case DROP_DOWN -> entries.stream().filter(option -> option.attribute("selected") != null)
                        .map(option -> HtmlStyles.trim(collapse(option.textContent()))).filter(text -> !text.isEmpty()).findFirst().orElse(null);
                default -> null;
            };
            String title = element.attribute("title");
            FormField field = new FormField(kind, fieldName, size.apply("width"), size.apply("height"), options)
                    .withValue(value)
                    .withChecked(element.attribute("checked") != null)
                    .withExportValue(kind == FormFieldKind.RADIO_BUTTON ? Objects.requireNonNullElse(element.attribute("value"), "on") : null)
                    .withMultiline(name.equals("textarea"))
                    .withMaxLength(maxLength)
                    .withReadOnly(element.attribute("readonly") != null || element.attribute("disabled") != null)
                    .withRequired(element.attribute("required") != null)
                    .withToolTip(title != null && !title.isEmpty() ? title : null)
                    .withFontSize(own.size() != null ? Length.fromPoints(own.size()) : null);
            if (type.equals("password") || type.equals("date") || type.equals("number")) {
                warn("HTML: an <input type=\"" + type + "\"> is read as a plain text field.");
            }

            return field;
        } catch (IllegalArgumentException exception) {
            warn("HTML: a form field is left out: " + exception.getMessage());
            return null;
        }
    }

    /** A box with a height and position:relative whose element children are placed absolutely (ADR-0048). */
    private static boolean isArea(HtmlNode element) {
        Map<String, String> style = HtmlStyles.declarations(element.attribute("style"));
        String position = style.get("position");
        return position != null && position.trim().equals("relative") && style.containsKey("height")
                && element.children.stream().anyMatch(child -> !child.isText() && absolute(child));
    }

    private static boolean absolute(HtmlNode element) {
        String position = HtmlStyles.declarations(element.attribute("style")).get("position");
        return position != null && position.trim().equals("absolute");
    }

    /**
     * A positioned area (ADR-0048): each absolutely placed child becomes a text box at its left/top with its width and
     * height (its text, border and background), a box without text a rectangle, a box of no height or width a line.
     * The area is as wide as its width, else as its items reach.
     */
    private void readArea(HtmlNode element, HtmlFormat format, List<Block> output, int depth, int listDepth) {
        Map<String, String> style = HtmlStyles.declarations(element.attribute("style"));
        Double parsedHeight = HtmlStyles.parseLength(style.get("height"), BASE_SIZE);
        double height = parsedHeight != null ? parsedHeight : 0;
        List<DrawingShape> items = new ArrayList<>();
        for (HtmlNode child : element.children) {
            if (child.isText()) {
                if (!NetChar.isNullOrWhiteSpace(child.text)) {
                    warn("HTML: text in a positioned area outside its placed boxes is not read.");
                }
                continue;
            }

            if (!absolute(child)) {
                warn("HTML: an element in a positioned area that is not placed absolutely is not read.");
                continue;
            }

            DrawingShape item = item(child, format, depth, listDepth, height);
            if (item != null) {
                items.add(item);
            }
        }

        Double given = HtmlStyles.parseLength(style.get("width"), 0);
        double width = given != null && !style.get("width").trim().endsWith("%") ? given
                : items.stream().mapToDouble(item -> (item.offsetX() != null ? item.offsetX().points() : 0) + item.width().points()).max().orElse(1);
        if (height <= 0 || width <= 0 || !Double.isFinite(width) || !Double.isFinite(height) || items.size() > PositionedArea.MAX_ITEMS) {
            warn("HTML: a positioned area without a height or with too many items is not read.");
            return;
        }

        count();
        output.add(new PositionedArea(Length.fromPoints(width), Length.fromPoints(height), items));
    }

    private DrawingShape item(HtmlNode child, HtmlFormat format, int depth, int listDepth, double areaHeight) {
        Map<String, String> style = HtmlStyles.declarations(child.attribute("style"));
        Function<String, Double> size = name -> {
            Double value = HtmlStyles.parseLength(style.get(name), BASE_SIZE);
            return value != null && Double.isFinite(value) ? Math.max(0, value) : null;
        };
        double left = Objects.requireNonNullElse(size.apply("left"), 0.0);
        double top = Objects.requireNonNullElse(size.apply("top"), 0.0);
        double width = Objects.requireNonNullElse(size.apply("width"), 0.0);
        Double givenHeight = size.apply("height");
        double height = givenHeight != null ? givenHeight : Math.max(0, areaHeight - top);
        String borderValue = style.get("border") != null ? style.get("border") : style.get("border-top") != null ? style.get("border-top") : style.get("border-left");
        Color outline = borderColor(borderValue);
        Double outlineWidth = outline != null ? borderWidth(borderValue) : null;
        Color fill = HtmlStyles.parseColor(style.get("background-color") != null ? style.get("background-color") : style.get("background"));
        List<Block> blocks = new ArrayList<>();
        container(child, HtmlStyles.apply(format, child, BASE_SIZE), HtmlStyles.paragraphOf(child, null), blocks, depth, listDepth);
        if (blocks.stream().anyMatch(block -> !(block instanceof Paragraph || block instanceof Heading || block instanceof FormField))) {
            warn("HTML: a positioned box holds paragraphs, headings and form fields only; lists, tables and images in it are not read.");
            blocks.removeIf(block -> !(block instanceof Paragraph || block instanceof Heading || block instanceof FormField));
        }

        // A box that holds only a field is the field's frame (ADR-0051): the field takes the box's size.
        if (blocks.size() == 1 && blocks.get(0) instanceof FormField only && width > 1 && height > 1) {
            blocks.set(0, resized(only, Length.fromPoints(width), Length.fromPoints(height)));
        }

        ShapeKind kind = !blocks.isEmpty() ? ShapeKind.TEXT_BOX
                : width == 0 || height == 0 ? ShapeKind.LINE
                : ShapeKind.RECTANGLE;
        if (kind == ShapeKind.LINE && (outline == null || (width == 0 && height == 0)) || kind == ShapeKind.TEXT_BOX && (width == 0 || height == 0)
                || kind == ShapeKind.RECTANGLE && outline == null && fill == null) {
            return null;
        }

        return new DrawingShape(kind, Length.fromPoints(width), Length.fromPoints(height), kind == ShapeKind.TEXT_BOX ? blocks : null, null)
                .withOffsetX(Length.fromPoints(left))
                .withOffsetY(Length.fromPoints(top))
                .withOutline(outline)
                .withFill(fill)
                .withOutlineWidth(Length.fromPoints(outlineWidth != null && outlineWidth > 0 ? outlineWidth : 1));
    }

    /** The colour of a CSS border shorthand ("0.5pt solid #000"), black when none is given; null for no border. */
    private static Color borderColor(String value) {
        if (NetChar.isNullOrWhiteSpace(value) || value.toLowerCase(Locale.ROOT).contains("none")) {
            return null;
        }

        Color color = null;
        for (String part : value.split(" ")) {
            if (!part.isEmpty() && !startsNumber(part) && color == null) {
                color = HtmlStyles.parseColor(part);
            }
        }
        return color != null ? color : new Color(0, 0, 0);
    }

    /** The width of a CSS border shorthand, the last length in it. */
    private static Double borderWidth(String value) {
        Double width = null;
        for (String part : value.split(" ")) {
            if (!part.isEmpty() && startsNumber(part)) {
                width = HtmlStyles.parseLength(part, BASE_SIZE);
            }
        }
        return width;
    }

    private static boolean startsNumber(String part) {
        return Character.isDigit(part.charAt(0)) || part.charAt(0) == '.';
    }

    private void container(HtmlNode element, HtmlFormat format, ParagraphStyle style, List<Block> output, int depth, int listDepth) {
        Builder builder = new Builder(style);
        flow(element, format, builder, output, depth + 1, listDepth);
        flush(builder, output);
    }

    private void readList(HtmlNode list, HtmlFormat format, List<Block> output, int depth, int level) {
        boolean ordered = list.name.equals("ol");
        usesBullet |= !ordered;
        usesNumber |= ordered;
        List<ListItem> items = new ArrayList<>();
        for (HtmlNode li : list.children) {
            if (!"li".equals(li.name)) {
                continue;
            }
            HtmlFormat inner = HtmlStyles.apply(format, li, BASE_SIZE);
            List<Block> blocks = new ArrayList<>();
            Builder builder = new Builder(HtmlStyles.paragraphOf(li, null));
            flow(li, inner, builder, blocks, depth + 1, level);
            flush(builder, blocks);
            if (blocks.isEmpty()) {
                blocks.add(new Paragraph(new TextRun("")));
            }

            items.add(new ListItem(blocks));
        }

        if (items.isEmpty()) {
            return;
        }

        count();
        output.add(new ListBlock(ordered ? NUMBER_LIST : BULLET_LIST, items).withNestingLevel(Math.min(level, ListBlock.MAX_NESTING_LEVEL)));
    }

    private record Row(HtmlNode row, boolean inHead) {}

    private void readTable(HtmlNode table, HtmlFormat format, List<Block> output, int depth) {
        List<Row> rows = new ArrayList<>();
        for (HtmlNode child : table.children) {
            if ("tr".equals(child.name)) {
                rows.add(new Row(child, false));
            } else if ("thead".equals(child.name) || "tbody".equals(child.name) || "tfoot".equals(child.name)) {
                for (HtmlNode row : child.children) {
                    if ("tr".equals(row.name)) {
                        rows.add(new Row(row, child.name.equals("thead")));
                    }
                }
            } else if ("caption".equals(child.name)) {
                List<Block> caption = new ArrayList<>();
                container(child, format, null, caption, depth, 0);
                output.addAll(caption);
            }
        }

        int cellCount = 0;
        List<TableRow> tableRows = new ArrayList<>();
        for (Row entry : rows) {
            List<TableCell> cells = new ArrayList<>();
            boolean allHeader = true;
            for (HtmlNode cell : entry.row().children) {
                if (!"td".equals(cell.name) && !"th".equals(cell.name)) {
                    continue;
                }
                allHeader &= cell.name.equals("th");
                if (++cellCount > ResourceLimits.DEFAULT.maxTableCells()) {
                    throw new DocumentValidationException("The HTML table has too many cells.", "input");
                }

                HtmlFormat inner = HtmlStyles.apply(format, cell, BASE_SIZE);
                List<Block> blocks = new ArrayList<>();
                Builder builder = new Builder(HtmlStyles.paragraphOf(cell, null));
                flow(cell, cell.name.equals("th") ? inner.withBold(true) : inner, builder, blocks, depth + 1, 0);
                flush(builder, blocks);
                if (blocks.isEmpty()) {
                    blocks.add(new Paragraph(new TextRun("")));
                }

                TextAlignment alignment = HtmlStyles.alignmentOf(cell);
                cells.add(new TableCell(blocks)
                        .withColumnSpan(span(cell.attribute("colspan")))
                        .withRowSpan(span(cell.attribute("rowspan")))
                        .withBackground(HtmlStyles.backgroundOf(cell))
                        .withAlignment(alignment != null ? alignment : TextAlignment.LEFT));
            }

            if (!cells.isEmpty()) {
                tableRows.add(new TableRow(cells).withHeader(entry.inHead() || allHeader));
            }
        }

        if (tableRows.isEmpty()) {
            return;
        }

        try {
            count();
            Integer width = HtmlStyles.digits(table.attribute("border"));
            // As in a browser: no grid without a border attribute, columns sized by their content unless widths are given.
            ParagraphBorder border = width != null && width > 0 ? new ParagraphBorder() : ParagraphBorder.NONE;
            List<Double> percents = columnPercents(table, rows, tableRows);
            // table-layout:fixed as in a browser: the widths of the first row (or col elements), the rest shared equally,
            // whatever the content; a word wider than its column breaks inside.
            String layout = HtmlStyles.declarations(table.attribute("style")).get("table-layout");
            boolean fixedLayout = layout != null && HtmlStyles.trim(layout).equalsIgnoreCase("fixed");
            output.add(new TableBlock(tableRows)
                    .withBorder(border)
                    .withColumnWidthPercents(percents)
                    .withAutoFit(percents == null && !fixedLayout)
                    .withFixedColumnWidths(fixedLayout)
                    .withWidthPercent(tableWidthPercent(table)));
        } catch (IllegalArgumentException exception) {
            // As in .NET, where DocumentValidationException is an ArgumentException: the block limit lands here too.
            warn("HTML: a table with inconsistent rows is read as text.");
            for (TableRow row : tableRows) {
                for (TableCell cell : row.cells()) {
                    output.addAll(cell.blocks());
                }
            }
        }
    }

    /**
     * Column widths in percent from {@code col} elements or, without them, from the cells of the first row; columns
     * without a width share the rest. Null when no column has a percent width or the widths do not fit the table.
     */
    // shortcut: only percent widths are read (pixel widths are ignored); add pixels when templates need fixed widths.
    private List<Double> columnPercents(HtmlNode table, List<Row> rows, List<TableRow> tableRows) {
        List<HtmlNode> cols = new ArrayList<>();
        for (HtmlNode child : table.children) {
            for (HtmlNode col : "colgroup".equals(child.name) ? child.children : List.of(child)) {
                if ("col".equals(col.name)) {
                    cols.add(col);
                }
            }
        }

        // The width of a col applies to each column it spans; the width of a cell to all its columns together.
        List<HtmlNode> sources = new ArrayList<>(cols);
        boolean fromCells = cols.isEmpty();
        if (fromCells && !rows.isEmpty()) {
            for (HtmlNode cell : rows.get(0).row().children) {
                if ("td".equals(cell.name) || "th".equals(cell.name)) {
                    sources.add(cell);
                }
            }
        }

        int columns = 0;
        for (TableRow row : tableRows) {
            columns = Math.max(columns, row.cells().stream().mapToInt(TableCell::columnSpan).sum());
        }

        List<Double> declared = new ArrayList<>();
        for (HtmlNode node : sources) {
            // More declared columns than the table has cannot fit; stop before many col spans grow the list.
            if (declared.size() > columns) {
                break;
            }

            int span = span(node.attribute(fromCells ? "colspan" : "span"));
            Double percent = percent(node);
            Double each = percent != null ? percent / (fromCells ? span : 1) : null;
            for (int i = 0; i < span; i++) {
                declared.add(each);
            }
        }

        if (declared.stream().allMatch(Objects::isNull)) {
            return null;
        }

        double known = declared.stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).sum();
        long missing = declared.stream().filter(Objects::isNull).count();
        if (declared.size() != columns || known > 100 + 1e-9 || (missing > 0 && known >= 100)) {
            warn("HTML: column widths that do not fit the table are ignored.");
            return null;
        }

        return declared.stream().map(percent -> percent != null ? percent : (100 - known) / missing).toList();
    }

    /**
     * The width of a table in percent of the text width: a percent width as it is, an absolute one (cm, mm, in, pt, px)
     * against the text width of the default page, at most 100 % (a table wider than the text shrinks to it, as Reglet
     * does with wide tables).
     */
    // shortcut: an absolute width is measured against the default page (A4, 1 in margins), not the section's; a page set
    // later with other margins changes the result only for tables narrower than the text.
    private static Double tableWidthPercent(HtmlNode table) {
        Double percent = percent(table);
        if (percent != null) {
            return percent <= TableBlock.MAX_WIDTH_PERCENT ? percent : null;
        }

        String value = HtmlStyles.declarations(table.attribute("style")).get("width");
        if (value == null) {
            value = table.attribute("width");
        }
        if (value == null) {
            return null;
        }

        value = HtmlStyles.trim(value);
        Double points = value.endsWith("%") || value.toLowerCase(Locale.ROOT).endsWith("em") ? null : HtmlStyles.parseLength(value, BASE_SIZE);
        if (points == null || points <= 0) {
            return null;
        }

        double textWidth = PageSize.A4.width().points() - PageMargins.NORMAL.left().points() - PageMargins.NORMAL.right().points();
        return Math.min(100, Math.max(1, points / textWidth * 100));
    }

    /** A width in percent from the {@code style} or the {@code width} attribute; null for other units. */
    private static Double percent(HtmlNode element) {
        String value = HtmlStyles.declarations(element.attribute("style")).get("width");
        if (value == null) {
            value = element.attribute("width");
        }

        if (value == null || !(value = value.trim()).endsWith("%")) {
            return null;
        }

        Double percent = NetFormat.tryParseDouble(value.substring(0, value.length() - 1));
        // Below 0.1 % a browser keeps the content's width; the column is one without a width of its own.
        return percent != null && Double.isFinite(percent) && percent >= 0.1 ? percent : null;
    }

    private static int span(String value) {
        Integer span = HtmlStyles.digits(value);
        return span != null ? Math.clamp(span, 1, TableCell.MAX_SPAN) : 1;
    }

    private void readImage(HtmlNode element, HtmlFormat format, Builder builder) {
        String alt = element.attribute("alt") != null ? element.attribute("alt") : "";
        String source = element.attribute("src");
        DataImage image = decodeDataUri(source, this::warn, media);
        if (image == null) {
            // A data: URI that cannot be read has been reported where it was decoded.
            if (source == null || !source.regionMatches(true, 0, "data:", 0, 5)) {
                warn("HTML: an image that is not a data: URI is not read (nothing is fetched).");
            }
            if (!alt.isEmpty()) {
                appendText(builder, alt, format);
            }

            return;
        }

        try {
            count();
            ImageBlock block = new ImageBlock(image.data(), image.type())
                    .withAltText(alt.isEmpty() ? null : alt)
                    .withWidth(pixelLength(element.attribute("width")))
                    .withHeight(pixelLength(element.attribute("height")));
            closeRun(builder);
            builder.images.add(block);
        } catch (IllegalArgumentException exception) {
            // As in .NET, where DocumentValidationException is an ArgumentException: the block limit lands here too.
            warn("HTML: an image that cannot be decoded is not read.");
            if (!alt.isEmpty()) {
                appendText(builder, alt, format);
            }
        }
    }

    private static Length pixelLength(String value) {
        if (value == null) {
            return null;
        }

        String text = HtmlStyles.trim(value);
        if (text.toLowerCase(Locale.ROOT).endsWith("px")) {
            text = text.substring(0, text.length() - 2);
        }

        Double pixels = NetFormat.tryParseDouble(text);
        return pixels != null && pixels > 0 && pixels < 100_000 ? Length.fromPoints(pixels * 0.75) : null;
    }

    record DataImage(byte[] data, ImageMediaType type) {}

    /** The picture of a {@code data:} URI (PNG, JPEG, SVG; GIF, BMP and TIFF converted), charged against {@code media}. */
    static DataImage decodeDataUri(String source, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        if (source == null || !source.regionMatches(true, 0, "data:", 0, 5)) {
            return null;
        }

        int comma = source.indexOf(',');
        if (comma < 0) {
            warn.accept("HTML: an image data: URI cannot be decoded.");
            return null;
        }

        String header = source.substring(5, comma).toLowerCase(Locale.ROOT);
        ImageMediaType type = switch (header.split(";", -1)[0]) {
            case "image/png" -> ImageMediaType.PNG;
            case "image/jpeg", "image/jpg" -> ImageMediaType.JPEG;
            case "image/svg+xml" -> ImageMediaType.SVG;
            // Converted to PNG below (ADR-0053).
            case "image/gif", "image/bmp", "image/x-ms-bmp", "image/tiff" -> ImageMediaType.PNG;
            default -> null;
        };
        if (type == null) {
            warn.accept("HTML: an image of a type other than PNG, JPEG, SVG, GIF, BMP or TIFF is not read.");
            return null;
        }

        String payload = source.substring(comma + 1);
        if (payload.length() > ResourceLimits.DEFAULT.maxImageBytes() * 4 / 3 + 16) {
            warn.accept("HTML: an image exceeds the size limit and is not read.");
            return null;
        }

        byte[] bytes = header.contains(";base64") ? fromBase64(payload.replace(" ", "")) : unescape(payload);
        if (bytes == null) {
            warn.accept("HTML: an image data: URI cannot be decoded.");
            return null;
        }

        // The bytes decide the type: BMP, GIF and TIFF become PNG, a picture under another MIME type is taken as it is.
        ImageReading.Picture picture = ImageReading.forReading(bytes, type, "HTML", "data: URI", warn, media);
        return picture == null ? null : new DataImage(picture.data(), picture.type());
    }

    /** {@code Convert.FromBase64String}: tab, CR and LF are ignored, the rest must be complete base64; null otherwise. */
    private static byte[] fromBase64(String text) {
        String compact = text.replaceAll("[\\t\\r\\n]", "");
        if (compact.length() % 4 != 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(compact);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /**
     * The UTF-8 bytes of {@code Uri.UnescapeDataString(text)}: percent escapes become their bytes.
     * shortcut: an escape sequence that is no valid UTF-8 gives its bytes here, .NET keeps it as text; upgrade if
     * such SVGs turn up.
     */
    private static byte[] unescape(String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream(utf8.length);
        for (int index = 0; index < utf8.length; index++) {
            if (utf8[index] == '%' && index + 2 < utf8.length
                    && Character.digit(utf8[index + 1], 16) >= 0 && Character.digit(utf8[index + 2], 16) >= 0) {
                result.write(Character.digit(utf8[index + 1], 16) * 16 + Character.digit(utf8[index + 2], 16));
                index += 2;
            } else {
                result.write(utf8[index]);
            }
        }
        return result.toByteArray();
    }
}
