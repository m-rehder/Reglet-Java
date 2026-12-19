package com.maganati.reglet.html;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import com.maganati.reglet.Block;
import com.maganati.reglet.Bookmark;
import com.maganati.reglet.BookmarkEnd;
import com.maganati.reglet.Color;
import com.maganati.reglet.ColumnBreak;
import com.maganati.reglet.DocumentFormatWriter;
import com.maganati.reglet.DrawingShape;
import com.maganati.reglet.Footnote;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.Heading;
import com.maganati.reglet.Hyperlink;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageWrap;
import com.maganati.reglet.Inline;
import com.maganati.reglet.InlineImage;
import com.maganati.reglet.Length;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.ListKind;
import com.maganati.reglet.NumberingDefinition;
import com.maganati.reglet.PageBreak;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.ParagraphStyle;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.PositionedArea;
import com.maganati.reglet.Section;
import com.maganati.reglet.ShapeDash;
import com.maganati.reglet.ShapeKind;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextAlignment;
import com.maganati.reglet.TextBaseline;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.TextStrikethrough;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.DocumentLimits;
import com.maganati.reglet.internal.ImageGuard;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.TableScan;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.internal.WriterOutput;

/** Writes a {@link PortableDocument} as one self-contained UTF-8 HTML5 file (ADR-0032). */
public final class HtmlDocumentWriter implements DocumentFormatWriter {
    /** Creates the writer. */
    public HtmlDocumentWriter() {}

    @Override
    public WriteResult write(PortableDocument document, OutputStream output) throws IOException {
        return write(document, output, null);
    }

    /** Writes the document as HTML to the stream; null options use {@link HtmlWriteOptions#DEFAULT}. */
    public WriteResult write(PortableDocument document, OutputStream output, HtmlWriteOptions options) throws IOException {
        Objects.requireNonNull(document, "document");
        Objects.requireNonNull(output, "output");
        Cancellation.check();
        HtmlWriteOptions effective = options != null ? options : HtmlWriteOptions.DEFAULT;

        // The same resource limits as the other writers (blocks, cells, text, nesting depth).
        DocumentLimits.enforce(document, effective.limits());
        List<WriteWarning> warnings = new ArrayList<>();
        UnsupportedFeatureHandler handler = new UnsupportedFeatureHandler(effective.unsupportedContent(), warnings);
        return WriterOutput.write(output, stream -> {
            TableScan.reportEmptyTables(document, handler, "HTML");
            String html = new HtmlBuilder(document, effective, handler).build();
            stream.write(html.getBytes(StandardCharsets.UTF_8));
            return null;
        }, warnings, effective);
    }
}

final class HtmlBuilder {
    private final PortableDocument document;
    private final HtmlWriteOptions options;
    private final UnsupportedFeatureHandler handler;
    private final StringBuilder out = new StringBuilder();
    private final List<List<Block>> notes = new ArrayList<>();
    private final Set<String> reported = new HashSet<>();
    private final Map<String, ListKind> kinds = new HashMap<>();

    HtmlBuilder(PortableDocument document, HtmlWriteOptions options, UnsupportedFeatureHandler handler) {
        this.document = document;
        this.options = options;
        this.handler = handler;
        for (NumberingDefinition definition : document.numbering()) {
            // ToDictionary: a repeated name is an error.
            if (kinds.put(definition.name(), definition.levels().isEmpty() ? ListKind.BULLET : definition.levels().get(0).kind()) != null) {
                throw new IllegalArgumentException("An item with the same key has already been added. Key: " + definition.name());
            }
        }
    }

    String build() {
        out.append("<!DOCTYPE html>\n<html");
        String language = document.metadata().language();
        if (language != null && !language.isEmpty()) {
            out.append(" lang=\"").append(escape(language)).append('"');
        }

        String title = document.metadata().title();
        out.append(">\n<head>\n<meta charset=\"utf-8\">\n<title>").append(escape(title != null ? title : "")).append("</title>\n");
        out.append("<style>body{font-family:serif;line-height:1.4;max-width:50em;margin:2em auto}table{border-collapse:collapse}td,th{padding:.2em .5em;vertical-align:top}table.b td,table.b th{border:1px solid #000}.area p,.area h1,.area h2,.area h3,.area h4,.area h5,.area h6{margin:0}</style>\n</head>\n<body>\n");
        for (Section section : document.sections()) {
            blocks(section.blocks());
        }

        if (!notes.isEmpty()) {
            out.append("<hr>\n<ol class=\"notes\">\n");
            for (int i = 0; i < notes.size(); i++) {
                out.append("<li id=\"note").append(i + 1).append("\">");
                blocks(notes.get(i));
                out.append("</li>\n");
            }

            out.append("</ol>\n");
        }

        out.append("</body>\n</html>\n");
        return out.toString();
    }

    private void report(String what) {
        if (reported.add(what)) {
            handler.report("HTML: " + what + " is not written.");
        }
    }

    static String escape(String text) {
        return NetText.htmlEncode(text);
    }

    private static String css(Color color) {
        return String.format("#%02x%02x%02x", color.red(), color.green(), color.blue());
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private void blocks(List<Block> blocks) {
        Cancellation.check();
        ReaderGuard.ensureStack();
        for (Block block : blocks) {
            if (block instanceof Paragraph paragraph) {
                element("p", style(paragraph.style()), paragraph.inlines());
            } else if (block instanceof Heading heading) {
                element("h" + heading.level().value(), style(heading.style()), heading.inlines());
            } else if (block instanceof ListBlock list) {
                writeList(list);
            } else if (block instanceof TableBlock table) {
                writeTable(table);
            } else if (block instanceof ImageBlock image) {
                writeImage(image, false);
            } else if (block instanceof PositionedArea area) {
                writeArea(area);
            } else if (block instanceof FormField field) {
                out.append("<div>");
                writeField(field);
                out.append("</div>\n");
            } else if (block instanceof PageBreak) {
                out.append("<div style=\"page-break-after:always\"></div>\n");
            } else if (!(block instanceof ColumnBreak)) {
                report(block.getClass().getSimpleName());
            }
        }
    }

    /** A form field as the HTML control the reader reads back (ADR-0051), with its size as CSS. */
    private void writeField(FormField field) {
        String tag = field.kind() == FormFieldKind.DROP_DOWN ? "select"
                : field.kind() == FormFieldKind.TEXT && field.multiline() ? "textarea"
                : "input";
        out.append('<').append(tag);
        if (tag.equals("input")) {
            out.append(" type=\"").append(switch (field.kind()) {
                case CHECK_BOX -> "checkbox";
                case RADIO_BUTTON -> "radio";
                default -> "text";
            }).append('"');
        }

        out.append(" name=\"").append(escape(field.name())).append('"');
        if (field.kind() == FormFieldKind.RADIO_BUTTON && field.exportValue() != null) {
            out.append(" value=\"").append(escape(field.exportValue())).append('"');
        } else if (tag.equals("input") && field.kind() == FormFieldKind.TEXT && field.value() != null) {
            out.append(" value=\"").append(escape(field.value())).append('"');
        }

        if (field.checked() && (field.kind() == FormFieldKind.CHECK_BOX || field.kind() == FormFieldKind.RADIO_BUTTON)) {
            out.append(" checked");
        }

        if (field.maxLength() != null) {
            out.append(" maxlength=\"").append(field.maxLength()).append('"');
        }

        if (field.readOnly()) {
            out.append(tag.equals("input") && field.kind() != FormFieldKind.TEXT || tag.equals("select") ? " disabled" : " readonly");
        }
        if (field.required()) {
            out.append(" required");
        }
        if (field.toolTip() != null) {
            out.append(" title=\"").append(escape(field.toolTip())).append('"');
        }
        if (field.kind() == FormFieldKind.TEXT && field.placeholder() != null) {
            out.append(" placeholder=\"").append(escape(field.placeholder())).append('"');
        }

        out.append(" style=\"width:").append(pt(field.width())).append(";height:").append(pt(field.height()));
        if (field.fontSize() != null) {
            out.append(";font-size:").append(pt(field.fontSize()));
        }
        out.append("\">");
        if (tag.equals("textarea")) {
            out.append(escape(field.value() != null ? field.value() : "")).append("</textarea>");
        } else if (tag.equals("select")) {
            for (String option : field.options()) {
                out.append("<option").append(option.equals(field.value()) ? " selected" : "").append('>').append(escape(option)).append("</option>");
            }
            out.append("</select>");
        }
    }

    private static String style(ParagraphStyle style) {
        if (style == null) {
            return "";
        }

        StringBuilder css = new StringBuilder();
        if (style.alignment() != null && style.alignment() != TextAlignment.LEFT) {
            css.append("text-align:").append(lower(style.alignment())).append(';');
        }

        if (style.leftIndent() != null && style.leftIndent().points() > 0) {
            css.append("margin-left:").append(NetFormat.fixed(style.leftIndent().points(), 2)).append("pt;");
        }

        return css.isEmpty() ? "" : " style=\"" + escape(css.toString()) + "\"";
    }

    private void element(String tag, String attributes, List<Inline> inlines) {
        out.append('<').append(tag).append(attributes).append('>');
        inlines(inlines);
        out.append("</").append(tag).append(">\n");
    }

    private void inlines(List<Inline> inlines) {
        for (Inline inline : inlines) {
            if (inline instanceof TextRun run) {
                writeRun(run);
            } else if (inline instanceof Hyperlink link) {
                boolean allowed = ReaderGuard.isAllowedLinkTarget(link.target());
                if (allowed) {
                    out.append("<a href=\"").append(escape(link.target())).append("\">");
                } else {
                    report("a link with a disallowed target (kept as text)");
                }

                inlines(link.inlines());
                if (allowed) {
                    out.append("</a>");
                }
            } else if (inline instanceof Bookmark bookmark) {
                out.append("<a id=\"").append(escape(bookmark.name())).append("\"></a>");
            } else if (inline instanceof BookmarkEnd) {
                continue;
            } else if (inline instanceof InlineImage image) {
                writeImage(image.image(), true);
            } else if (inline instanceof Footnote note) {
                notes.add(note.blocks());
                out.append("<sup><a href=\"#note").append(notes.size()).append("\">").append(notes.size()).append("</a></sup>");
            } else {
                report(inline.getClass().getSimpleName());
            }
        }
    }

    /** A font name comes from foreign files: only name characters, so neither a quote nor a character reference can end the CSS string. */
    private static String fontName(String name) {
        StringBuilder builder = new StringBuilder();
        for (int index = 0; index < name.length(); index++) {
            char c = name.charAt(index);
            if (Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_' || c == '.') {
                builder.append(c);
            }
        }
        return builder.toString();
    }

    private void writeRun(TextRun run) {
        StringBuilder css = new StringBuilder();
        if (run.color() != null) {
            css.append("color:").append(css(run.color())).append(';');
        }

        if (run.background() != null || run.highlight() != null) {
            css.append("background-color:").append(css(run.background() != null ? run.background() : run.highlight())).append(';');
        }

        String family = run.fontFamily();
        if (family != null && !family.isEmpty()) {
            css.append("font-family:'").append(fontName(family)).append('\'');
            // The East Asian font follows as the browser's fallback for the characters the first one lacks.
            String eastAsian = run.eastAsianFontFamily();
            if (eastAsian != null && !eastAsian.isEmpty()) {
                css.append(",'").append(fontName(eastAsian)).append('\'');
            }

            css.append(';');
        }

        if (run.fontSize() != null) {
            css.append("font-size:").append(NetFormat.fixed(run.fontSize().points(), 2)).append("pt;");
        }

        if (Boolean.TRUE.equals(run.smallCaps())) {
            css.append("font-variant:small-caps;");
        }

        if (Boolean.TRUE.equals(run.allCaps())) {
            css.append("text-transform:uppercase;");
        }

        List<String> tags = new ArrayList<>();
        if (Boolean.TRUE.equals(run.bold())) {
            tags.add("b");
        }
        if (Boolean.TRUE.equals(run.italic())) {
            tags.add("i");
        }
        if (Boolean.TRUE.equals(run.underline())) {
            tags.add("u");
        }
        if (run.strikethrough() != null && run.strikethrough() != TextStrikethrough.NONE) {
            tags.add("s");
        }
        if (run.baseline() == TextBaseline.SUPERSCRIPT) {
            tags.add("sup");
        }
        if (run.baseline() == TextBaseline.SUBSCRIPT) {
            tags.add("sub");
        }

        boolean styled = !css.isEmpty();
        if (styled) {
            out.append("<span style=\"").append(escape(css.toString())).append("\">");
        }

        for (String tag : tags) {
            out.append('<').append(tag).append('>');
        }

        out.append(escape(run.text()).replace("\r\n", "\n").replace("\n", "<br>").replace("\t", "&emsp;"));
        for (int i = tags.size() - 1; i >= 0; i--) {
            out.append("</").append(tags.get(i)).append('>');
        }

        if (styled) {
            out.append("</span>");
        }
    }

    private void writeList(ListBlock list) {
        boolean ordered = kinds.getOrDefault(list.numberingName(), ListKind.BULLET) == ListKind.NUMBER;
        String tag = ordered ? "ol" : "ul";
        out.append('<').append(tag).append(">\n");
        for (ListItem item : list.items()) {
            out.append("<li>");
            blocks(item.blocks());
            out.append("</li>\n");
        }

        out.append("</").append(tag).append(">\n");
    }

    private void writeTable(TableBlock table) {
        out.append("<table class=\"b\">\n");
        for (TableRow row : table.rows()) {
            out.append(row.keepTogether() ? "<tr style=\"break-inside:avoid\">" : "<tr>");
            for (TableCell cell : row.cells()) {
                String tag = row.isHeader() ? "th" : "td";
                out.append('<').append(tag);
                if (cell.columnSpan() > 1) {
                    out.append(" colspan=\"").append(cell.columnSpan()).append('"');
                }

                if (cell.rowSpan() > 1) {
                    out.append(" rowspan=\"").append(cell.rowSpan()).append('"');
                }

                String css = "";
                if (cell.background() != null) {
                    css += "background-color:" + css(cell.background()) + ";";
                }

                if (cell.alignment() != TextAlignment.LEFT) {
                    css += "text-align:" + lower(cell.alignment()) + ";";
                }

                if (!css.isEmpty()) {
                    out.append(" style=\"").append(escape(css)).append('"');
                }

                out.append('>');
                blocks(cell.blocks());
                out.append("</").append(tag).append('>');
            }

            out.append("</tr>\n");
        }

        out.append("</table>\n");
    }

    /**
     * A positioned area (ADR-0048): a box of its size whose items are placed absolutely, text boxes with their text,
     * rectangles and ellipses with outline and fill, straight horizontal and vertical lines as borders.
     */
    private void writeArea(PositionedArea area) {
        if (area.wrap() != ImageWrap.NONE) {
            report("The floating of a positioned area (it stands in the text flow)");
        }

        out.append("<div class=\"area\" style=\"position:relative;width:").append(pt(area.width())).append(";height:").append(pt(area.height())).append("\">\n");
        for (DrawingShape item : area.items()) {
            StringBuilder css = new StringBuilder("position:absolute;box-sizing:border-box;overflow:hidden;left:")
                .append(pt(item.offsetX() == null ? Length.ZERO : item.offsetX())).append(";top:").append(pt(item.offsetY() == null ? Length.ZERO : item.offsetY()))
                .append(";width:").append(pt(item.width())).append(";height:").append(pt(item.height()));
            String border = item.outline() != null
                ? pt(item.outlineWidth()) + " " + (item.dash() == ShapeDash.SOLID ? "solid" : item.dash() == ShapeDash.DASH ? "dashed" : "dotted") + " " + css(item.outline())
                : null;
            if (item.kind() == ShapeKind.LINE && (item.height().points() == 0 || item.width().points() == 0)) {
                if (item.startArrow() != com.maganati.reglet.ShapeArrow.NONE || item.endArrow() != com.maganati.reglet.ShapeArrow.NONE) {
                    report("The arrowheads of a line in a positioned area");
                }
                css.append(item.height().points() == 0 ? ";border-top:" : ";border-left:").append(border != null ? border : "1pt solid #000");
            } else if (item.kind() == ShapeKind.LINE || item.kind() == ShapeKind.FREEFORM) {
                report("A slanted line or a freeform shape in a positioned area");
                writeLabel(item);
                continue;
            } else {
                if (border != null) {
                    css.append(";border:").append(border);
                }
                if (item.fill() != null) {
                    css.append(";background:").append(css(item.fill()));
                }
                if (item.kind() == ShapeKind.ELLIPSE) {
                    css.append(";border-radius:50%");
                } else if (item.kind() == ShapeKind.ROUND_RECTANGLE) {
                    css.append(";border-radius:").append(pt(Length.fromPoints(Math.min(item.width().points(), item.height().points()) / 6)));
                }
            }

            out.append("<div style=\"").append(css).append("\">");
            if (item.kind() == ShapeKind.TEXT_BOX) {
                out.append('\n');
                blocks(item.content());
            }
            out.append("</div>\n");
            writeLabel(item);
        }
        out.append("</div>\n");
    }

    /** The label of a line or freeform in a positioned area: aligned in its box as in the PDF, outside the box so that it is not clipped. */
    private void writeLabel(DrawingShape item) {
        if (item.kind() == ShapeKind.TEXT_BOX || item.content() == null) {
            return;
        }
        // The aligned edge or middle of the label at the same place in the box, moved by its offsets.
        double across = switch (item.labelHorizontalAlignment()) { case LEFT -> 0; case RIGHT -> 1; default -> 0.5; };
        String shiftX = switch (item.labelHorizontalAlignment()) { case LEFT -> "0"; case RIGHT -> "-100%"; default -> "-50%"; };
        double down = switch (item.labelVerticalAlignment()) { case TOP -> 0; case BOTTOM -> 1; default -> 0.5; };
        String shiftY = switch (item.labelVerticalAlignment()) { case TOP -> "0"; case BOTTOM -> "-100%"; default -> "-50%"; };
        double left = (item.offsetX() == null ? 0 : item.offsetX().points()) + item.width().points() * across + item.labelOffsetX().points();
        double top = (item.offsetY() == null ? 0 : item.offsetY().points()) + item.height().points() * down + item.labelOffsetY().points();
        out.append("<div style=\"position:absolute;transform:translate(").append(shiftX).append(',').append(shiftY)
            .append(");white-space:nowrap;left:").append(pt(Length.fromPoints(left))).append(";top:").append(pt(Length.fromPoints(top))).append("\">\n");
        blocks(item.content());
        out.append("</div>\n");
    }

    private static String pt(Length length) {
        return NetFormat.fixed(length.points(), 2) + "pt";
    }

    private void writeImage(ImageBlock image, boolean inLine) {
        ImageGuard.check(image, options.limits());
        if (!options.embedImages()) {
            report("an image (EmbedImages is off)");
            return;
        }

        String mime = switch (image.mediaType()) {
            case PNG -> "image/png";
            case JPEG -> "image/jpeg";
            case SVG -> "image/svg+xml";
            default -> null;
        };
        if (mime == null) {
            report("an image of this type");
            return;
        }

        out.append(inLine ? "<img style=\"vertical-align:baseline\" src=\"data:" : "<p><img src=\"data:").append(mime).append(";base64,")
                .append(Base64.getEncoder().encodeToString(image.rawData())).append("\" alt=\"")
                .append(escape(image.altText() != null ? image.altText() : "")).append('"');
        if (image.width() != null) {
            out.append(" width=\"").append(NetFormat.fixed(image.width().points() / 0.75, 0)).append('"');
        }

        if (image.height() != null) {
            out.append(" height=\"").append(NetFormat.fixed(image.height().points() / 0.75, 0)).append('"');
        }

        out.append(inLine ? ">" : "></p>\n");
    }
}
