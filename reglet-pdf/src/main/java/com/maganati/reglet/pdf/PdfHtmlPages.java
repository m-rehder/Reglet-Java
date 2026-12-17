package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.WriteProgress;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.NetText;
import com.maganati.reglet.internal.UnsupportedFeatureHandler;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfCrypto;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfFontDecoder;
import com.maganati.reglet.pdf.internal.PdfLexer;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfObjectParser;
import com.maganati.reglet.pdf.internal.PdfPages;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfToken;
import com.maganati.reglet.pdf.internal.PdfTokenKind;
import com.maganati.reglet.pdf.internal.PdfValue;
import com.maganati.reglet.pdf.internal.TrueTypeSubsetter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Draws the pages of a PDF as HTML: one element per page with an SVG of its graphics and its real text (ADR-0039). */
final class PdfHtmlPages {
    private PdfHtmlPages() {}

    static String pagesToHtml(byte[] data, DocumentMetadata metadata, FontCollection fonts, PdfHtmlOptions settings, UnsupportedFeatureHandler handler,
            Consumer<WriteProgress> progress) {
        PdfFile file = PdfFile.load(data);
        List<PdfDocumentReader.PageEntry> pages = PdfDocumentReader.pages(file);
        // Ids and font families carry a token of the document, so two fragments on one host page do not collide.
        String p = settings.classPrefix();
        String token = p + HexFormat.of().formatHex(PdfCrypto.sha256(data)).substring(0, 8).toLowerCase(Locale.ROOT);
        HtmlPagePainter painter = new HtmlPagePainter(file, fonts, p, token, handler);
        StringBuilder body = new StringBuilder();
        for (int index = 0; index < pages.size(); index++) {
            Cancellation.check();
            painter.paint(pages.get(index), body);
            if (progress != null) {
                progress.accept(new WriteProgress("html page", index + 1, pages.size()));
            }
        }
        StringBuilder html = new StringBuilder();
        if (settings.output() != HtmlOutput.FRAGMENT) {
            html.append("<!DOCTYPE html>\n<html");
            if (metadata.language() != null && !metadata.language().isEmpty()) {
                html.append(" lang=\"").append(NetText.htmlEncode(metadata.language())).append('"');
            }
            html.append(">\n<head>\n<meta charset=\"utf-8\">\n<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n<title>")
                    .append(NetText.htmlEncode(metadata.title() != null ? metadata.title() : "")).append("</title>\n")
                    .append("<style>body{margin:0;padding:12pt 0;background:#e6e6e6}</style>\n</head>\n<body>\n");
        }
        html.append("<div class=\"").append(p).append("document\">\n<style>").append('.').append(p)
                .append("page{position:relative;overflow:hidden;background:#fff;margin:0 auto 12pt}").append('.').append(p).append("page>svg{display:block;width:100%;height:100%}")
                .append('.').append(p).append("page text{white-space:pre}");
        painter.writeStyles(html);
        html.append("</style>\n<svg width=\"0\" height=\"0\" style=\"position:absolute\" aria-hidden=\"true\"><defs>");
        painter.writeDefinitions(html);
        html.append("</defs></svg>\n").append(body).append("</div>\n");
        if (settings.output() != HtmlOutput.FRAGMENT) {
            html.append("</body>\n</html>\n");
        }
        return html.toString();
    }

    private record Matrix(double a, double b, double c, double d, double e, double f) {
        static final Matrix IDENTITY = new Matrix(1, 0, 0, 1, 0, 0);

        static Matrix translation(double x, double y) {
            return new Matrix(1, 0, 0, 1, x, y);
        }

        static Matrix multiply(Matrix left, Matrix right) {
            return new Matrix((left.a * right.a) + (left.b * right.c), (left.a * right.b) + (left.b * right.d), (left.c * right.a) + (left.d * right.c),
                    (left.c * right.b) + (left.d * right.d), (left.e * right.a) + (left.f * right.c) + right.e, (left.e * right.b) + (left.f * right.d) + right.f);
        }
    }

    /** Paints pages; prefix is the class prefix, token the prefix plus a token of the document (ids, font families). */
    private static final class HtmlPagePainter {
        private static final int MAX_FORM_DEPTH = 16;

        /** A PDF font: its decoder, its CSS, and the PostScript name of its face in the collection when that face is embedded. */
        private record FontInfo(PdfFontDecoder decoder, String css, String face) {}

        private record Face(String family, FontFace face) {}

        /**
         * A text piece with its position in PDF space (for the reading order of PdfDocumentReader), its placement in page
         * space, its advance as the PDF has it, its style (font, size, paint, as CSS) and its clip.
         */
        private record TextItem(double x, double y, double size, double endX, String text, Matrix placement, double advance, String style, String clip) {}

        /** The graphics state (a C# struct; {@link #copy} is its value copy). */
        private static final class State implements Cloneable {
            Matrix ctm = Matrix.IDENTITY;
            String fill = "#000";
            String stroke = "#000";
            double fillAlpha = 1;
            double strokeAlpha = 1;
            double lineWidth = 1;
            String dash;
            int cap;
            int join;
            double miter = 10;
            String clip;
            FontInfo font;
            double fontSize = 12;
            double leading;
            double charSpacing;
            double wordSpacing;
            double scale = 1;
            double rise;
            int render;

            State copy() {
                try {
                    return (State) clone();
                } catch (CloneNotSupportedException exception) {
                    throw new AssertionError(exception);
                }
            }
        }

        private final PdfFile file;
        private final FontCollection collection;
        private final String prefix;
        private final String token;
        private final UnsupportedFeatureHandler handler;
        private final Map<PdfDictionary, FontInfo> fonts = new IdentityHashMap<>();
        private final Map<PdfStreamValue, String> images = new IdentityHashMap<>();
        private final Map<String, Face> faces = new LinkedHashMap<>();
        // The characters written in each embedded face; the face is embedded reduced to their glyphs.
        private final Map<String, Set<Integer>> written = new HashMap<>();
        private final Map<String, String> textClasses = new LinkedHashMap<>();
        private final StringBuilder definitions = new StringBuilder();
        private final Set<String> reported = new HashSet<>();
        private int clipCount;
        private int pageNumber;

        HtmlPagePainter(PdfFile file, FontCollection collection, String prefix, String token, UnsupportedFeatureHandler handler) {
            this.file = file;
            this.collection = collection;
            this.prefix = prefix;
            this.token = token;
            this.handler = handler;
        }

        void paint(PdfDocumentReader.PageEntry page, StringBuilder output) {
            pageNumber++;
            double x0 = 0.0;
            double y0 = 0.0;
            double x1 = 595.28;
            double y1 = 841.89;
            PdfArray items = file.array(page.mediaBox());
            if (items != null && items.items().size() == 4) {
                Double[] values = items.items().stream().map(file::number).toArray(Double[]::new);
                if (values[0] != null && values[1] != null && values[2] != null && values[3] != null) {
                    x0 = Math.min(values[0], values[2]);
                    y0 = Math.min(values[1], values[3]);
                    x1 = Math.max(values[0], values[2]);
                    y1 = Math.max(values[1], values[3]);
                }
            }
            double width = x1 - x0;
            double height = y1 - y0;
            // PDF space (y up) to page space (y down, origin at the top left of the media box).
            Matrix flip = new Matrix(1, 0, 0, -1, -x0, y1);
            StringBuilder graphics = new StringBuilder();
            List<TextItem> texts = new ArrayList<>();
            State initial = new State();
            initial.ctm = flip;
            run(PdfPages.readContents(file, page.page()), page.resources(), initial, graphics, texts, 0);
            output.append("<div class=\"").append(prefix).append("page\" data-page=\"").append(pageNumber).append("\" style=\"width:").append(n(width)).append("pt;height:")
                    .append(n(height)).append("pt\">").append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ").append(n(width)).append(' ').append(n(height))
                    .append("\">\n").append(graphics);
            writeTexts(texts, output);
            output.append("</svg></div>\n");
        }

        void writeStyles(StringBuilder output) {
            for (Map.Entry<String, Face> entry : faces.entrySet()) {
                Face face = entry.getValue();
                output.append("@font-face{font-family:\"").append(face.family()).append("\";src:url(data:font/ttf;base64,")
                        .append(Base64.getEncoder().encodeToString(embedded(face.face(), written.get(entry.getKey())))).append(") format(\"truetype\")}");
            }
            for (Map.Entry<String, String> entry : textClasses.entrySet()) {
                output.append('.').append(entry.getValue()).append('{').append(entry.getKey()).append('}');
            }
        }

        /**
         * The font file to embed: reduced to the glyphs of the characters the page text writes with it (with the browser's
         * cmap kept for them), as in the PDF; the whole file when the license forbids subsetting or the reduction is not
         * possible. The glyphs come from the characters, not from the PDF's glyph ids, since the browser lays out the text.
         */
        private static byte[] embedded(FontFace face, Set<Integer> characters) {
            if (!face.allowsSubsetting() || characters == null) {
                return face.data();
            }
            Set<Integer> glyphs = new HashSet<>();
            for (int character : characters) {
                int glyph = face.font().glyphId(character);
                if (glyph != 0) {
                    glyphs.add(glyph);
                }
            }
            byte[] subset = TrueTypeSubsetter.trySubset(face.font(), glyphs);
            return subset != null ? subset : face.data();
        }

        /** The class of a text style; font, size and paint are written once per document, not on every text. */
        private String textClass(String style) {
            return textClasses.computeIfAbsent(style, key -> token + "-t" + (textClasses.size() + 1));
        }

        void writeDefinitions(StringBuilder output) {
            output.append(definitions);
        }

        /**
         * Text goes last and in the order PdfDocumentReader extracts it, so selection, search and copy follow the reading
         * order. Pieces of a line that go on where the one before ends, in the same style, become one text whose length is
         * the sum of their PDF advances; a gap (justification, a tab, kerning) starts a new text at its own place.
         */
        private void writeTexts(List<TextItem> texts, StringBuilder output) {
            List<List<TextItem>> lines = new ArrayList<>();
            List<TextItem> byY = new ArrayList<>(texts);
            byY.sort(Comparator.comparingDouble(TextItem::y).reversed());
            for (TextItem item : byY) {
                List<TextItem> line = lines.isEmpty() ? null : lines.get(lines.size() - 1);
                if (line != null && Math.abs(line.get(0).y() - item.y()) <= Math.max(1, item.size() * 0.3)) {
                    line.add(item);
                } else {
                    List<TextItem> next = new ArrayList<>();
                    next.add(item);
                    lines.add(next);
                }
            }
            for (List<TextItem> line : lines) {
                TextItem previous = null;
                List<TextItem> byX = new ArrayList<>(line);
                byX.sort(Comparator.comparingDouble(TextItem::x));
                for (int index = 0; index < byX.size();) {
                    TextItem item = byX.get(index);
                    // An invisible space where the reader inserts one, so a copied line keeps its words apart.
                    if (previous != null && !previous.text().endsWith(" ") && !item.text().startsWith(" ")
                            && (item.x() - previous.endX() > Math.max(1, Math.min(previous.size(), item.size())) * 0.15
                                    || item.x() < previous.x() - (Math.max(1, Math.min(previous.size(), item.size())) * 0.5))) {
                        output.append("<text x=\"").append(n(previous.endX())).append("\" y=\"").append(n(-previous.y())).append("\" font-size=\"")
                                .append(n(Math.max(1, previous.size()))).append("\" fill-opacity=\"0\"> </text>");
                    }
                    StringBuilder text = new StringBuilder(item.text());
                    double advance = item.advance();
                    int last = index;
                    while (last + 1 < byX.size() && continues(byX.get(last), byX.get(last + 1))) {
                        last++;
                        text.append(byX.get(last).text());
                        advance += byX.get(last).advance();
                    }
                    writeText(item, text.toString(), advance, output);
                    previous = byX.get(last);
                    index = last + 1;
                }
                output.append('\n');
            }
        }

        /** Whether a piece goes on seamlessly from the one before: same style and clip, upright and not mirrored, same baseline, no gap. */
        private static boolean continues(TextItem before, TextItem next) {
            Matrix a = before.placement();
            Matrix b = next.placement();
            return before.style().equals(next.style()) && java.util.Objects.equals(before.clip(), next.clip()) && before.advance() > 0 && next.advance() > 0
                    && a.a() > 0 && a.d() > 0 && Math.abs(a.b()) < 1e-9 && Math.abs(a.c()) < 1e-9 && Math.abs(a.a() - b.a()) < 1e-9 && Math.abs(a.d() - b.d()) < 1e-9
                    && Math.abs(b.b()) < 1e-9 && Math.abs(b.c()) < 1e-9 && Math.abs(a.f() - b.f()) < 0.001 && Math.abs(next.x() - before.endX()) < 0.01;
        }

        private void writeText(TextItem first, String text, double advance, StringBuilder output) {
            Matrix m = first.placement();
            StringBuilder element = new StringBuilder("<text class=\"").append(textClass(first.style())).append('"');
            if (Math.abs(m.a() - 1) < 1e-9 && Math.abs(m.b()) < 1e-9 && Math.abs(m.c()) < 1e-9 && Math.abs(m.d() - 1) < 1e-9) {
                element.append(" x=\"").append(n(m.e())).append("\" y=\"").append(n(m.f())).append('"');
            } else {
                element.append(" transform=\"").append(m(m)).append('"');
            }
            if (advance > 0) {
                element.append(" textLength=\"").append(n(advance)).append("\" lengthAdjust=\"spacingAndGlyphs\"");
            }
            element.append('>').append(NetText.htmlEncode(text)).append("</text>");
            if (first.clip() != null) {
                output.append("<g clip-path=\"url(#").append(first.clip()).append(")\">").append(element).append("</g>");
            } else {
                output.append(element);
            }
        }

        private void run(byte[] content, PdfDictionary resources, State initial, StringBuilder graphics, List<TextItem> texts, int depth) {
            PdfObjectParser parser = new PdfObjectParser(new PdfLexer(content));
            List<PdfValue> operands = new ArrayList<>();
            State state = initial.copy();
            Deque<State> stack = new ArrayDeque<>();
            StringBuilder path = new StringBuilder();
            double currentX = 0.0;
            double currentY = 0.0;
            double startX = 0.0;
            double startY = 0.0;
            String pendingClip = null;
            Matrix text = Matrix.IDENTITY;
            Matrix line = Matrix.IDENTITY;
            while (true) {
                PdfToken next = parser.peek(0);
                if (next.kind() == PdfTokenKind.END_OF_FILE) {
                    break;
                }
                if (next.kind() != PdfTokenKind.KEYWORD) {
                    if (operands.size() > 4096) {
                        operands.clear();
                    }
                    operands.add(parser.parseValue());
                    continue;
                }
                String operation = parser.advance().text();
                double[] v;
                switch (operation) {
                    case "BI" -> {
                        PdfTextExtractor.skipInlineImage(content, parser);
                        report("an inline image is not shown");
                    }
                    case "q" -> stack.push(state.copy());
                    case "Q" -> {
                        if (!stack.isEmpty()) {
                            state = stack.pop();
                        }
                    }
                    case "cm" -> {
                        if ((v = numbers(operands, 6)) != null) {
                            state.ctm = Matrix.multiply(new Matrix(v[0], v[1], v[2], v[3], v[4], v[5]), state.ctm);
                        }
                    }
                    case "w" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.lineWidth = v[0];
                        }
                    }
                    case "J" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.cap = (int) v[0];
                        }
                    }
                    case "j" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.join = (int) v[0];
                        }
                    }
                    case "M" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.miter = v[0];
                        }
                    }
                    case "d" -> state.dash = !operands.isEmpty() && operands.get(0) instanceof PdfArray dash && !dash.items().isEmpty()
                            ? String.join(" ", dash.items().stream().map(item -> {
                                Double value = file.number(item);
                                return n(value != null ? value : 0);
                            }).toList()) : null;
                    case "gs" -> {
                        String stateName = name(operands, 0);
                        PdfDictionary extGStates = stateName != null && resources != null ? file.dictionary(resources.get("ExtGState")) : null;
                        PdfDictionary extGState = extGStates != null ? file.dictionary(extGStates.get(stateName)) : null;
                        if (extGState != null) {
                            Double ca = file.number(extGState.get("ca"));
                            Double strokeCa = file.number(extGState.get("CA"));
                            state.fillAlpha = ca != null ? ca : state.fillAlpha;
                            state.strokeAlpha = strokeCa != null ? strokeCa : state.strokeAlpha;
                            PdfValue mask = extGState.get("SMask");
                            if (mask != null && !"None".equals(file.name(mask))) {
                                report("a soft mask (the mask or opacity group of an SVG image) is ignored");
                            }
                        }
                    }
                    case "g", "rg", "k", "sc", "scn" -> {
                        String color = color(operands);
                        state.fill = color != null ? color : state.fill;
                    }
                    case "G", "RG", "K", "SC", "SCN" -> {
                        String color = color(operands);
                        state.stroke = color != null ? color : state.stroke;
                    }
                    case "cs" -> state.fill = "#000";
                    case "CS" -> state.stroke = "#000";
                    case "m" -> {
                        if ((v = numbers(operands, 2)) != null) {
                            path.append('M').append(point(v[0], v[1]));
                            currentX = v[0];
                            currentY = v[1];
                            startX = v[0];
                            startY = v[1];
                        }
                    }
                    case "l" -> {
                        if ((v = numbers(operands, 2)) != null) {
                            path.append('L').append(point(v[0], v[1]));
                            currentX = v[0];
                            currentY = v[1];
                        }
                    }
                    case "c" -> {
                        if ((v = numbers(operands, 6)) != null) {
                            path.append('C').append(point(v[0], v[1])).append(' ').append(point(v[2], v[3])).append(' ').append(point(v[4], v[5]));
                            currentX = v[4];
                            currentY = v[5];
                        }
                    }
                    case "v" -> {
                        if ((v = numbers(operands, 4)) != null) {
                            // The first control point is the current point.
                            path.append('C').append(point(currentX, currentY)).append(' ').append(point(v[0], v[1])).append(' ').append(point(v[2], v[3]));
                            currentX = v[2];
                            currentY = v[3];
                        }
                    }
                    case "y" -> {
                        if ((v = numbers(operands, 4)) != null) {
                            // The second control point is the end point.
                            path.append('C').append(point(v[0], v[1])).append(' ').append(point(v[2], v[3])).append(' ').append(point(v[2], v[3]));
                            currentX = v[2];
                            currentY = v[3];
                        }
                    }
                    case "h" -> {
                        path.append('Z');
                        currentX = startX;
                        currentY = startY;
                    }
                    case "re" -> {
                        if ((v = numbers(operands, 4)) != null) {
                            path.append('M').append(point(v[0], v[1])).append('L').append(point(v[0] + v[2], v[1])).append('L').append(point(v[0] + v[2], v[1] + v[3])).append('L')
                                    .append(point(v[0], v[1] + v[3])).append('Z');
                            currentX = v[0];
                            currentY = v[1];
                            startX = v[0];
                            startY = v[1];
                        }
                    }
                    case "W", "W*" -> pendingClip = operation;
                    case "S", "s", "f", "F", "f*", "B", "B*", "b", "b*", "n" -> {
                        if (operation.equals("s") || operation.equals("b") || operation.equals("b*")) {
                            path.append('Z');
                        }
                        if (path.length() > 0 && !operation.equals("n")) {
                            emit(graphics, state, pathElement(path.toString(), state, operation));
                        }
                        if (pendingClip != null && path.length() > 0) {
                            state.clip = addClip(path.toString(), state, pendingClip.equals("W*"));
                        }
                        pendingClip = null;
                        path.setLength(0);
                    }
                    case "sh" -> report("a gradient is shown as a flat area or not at all");
                    case "Do" -> {
                        String xobjectName = name(operands, 0);
                        PdfDictionary xobjects = xobjectName != null && resources != null ? file.dictionary(resources.get("XObject")) : null;
                        PdfStreamValue xobject = xobjects != null ? file.stream(xobjects.get(xobjectName)) : null;
                        if (xobject == null) {
                            break;
                        }
                        if ("Image".equals(file.name(xobject.dictionary().get("Subtype")))) {
                            String id = image(xobject);
                            if (id != null) {
                                Matrix placement = Matrix.multiply(new Matrix(1, 0, 0, -1, 0, 1), state.ctm);
                                emit(graphics, state, "<use href=\"#" + id + "\" transform=\"" + m(placement) + "\"" + opacity("opacity", state.fillAlpha) + "/>");
                            }
                        } else if (depth < MAX_FORM_DEPTH) {
                            State formState = state.copy();
                            PdfArray matrixArray = file.array(xobject.dictionary().get("Matrix"));
                            double[] f = numbers(matrixArray != null ? matrixArray.items() : List.of(), 6);
                            if (f != null) {
                                formState.ctm = Matrix.multiply(new Matrix(f[0], f[1], f[2], f[3], f[4], f[5]), state.ctm);
                            }
                            // shortcut: the form's /BBox is not applied as a clip; Reglet's forms draw inside it.
                            PdfDictionary formResources = file.dictionary(xobject.dictionary().get("Resources"));
                            run(file.decodeStream(xobject), formResources != null ? formResources : resources, formState, graphics, texts, depth + 1);
                        }
                    }
                    case "BT" -> {
                        text = Matrix.IDENTITY;
                        line = Matrix.IDENTITY;
                    }
                    case "Tf" -> {
                        String fontName = name(operands, 0);
                        double[] size = operands.size() > 1 ? numbers(operands.subList(1, operands.size()), 1) : null;
                        if (fontName != null && size != null) {
                            state.fontSize = size[0];
                            PdfDictionary fontResources = resources != null ? file.dictionary(resources.get("Font")) : null;
                            PdfDictionary fontDictionary = fontResources != null ? file.dictionary(fontResources.get(fontName)) : null;
                            state.font = fontDictionary != null ? font(fontDictionary) : null;
                        }
                    }
                    case "Tc" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.charSpacing = v[0];
                        }
                    }
                    case "Tw" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.wordSpacing = v[0];
                        }
                    }
                    case "Tz" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.scale = v[0] / 100;
                        }
                    }
                    case "TL" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.leading = v[0];
                        }
                    }
                    case "Ts" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.rise = v[0];
                        }
                    }
                    case "Tr" -> {
                        if ((v = numbers(operands, 1)) != null) {
                            state.render = (int) v[0] % 4;
                        }
                    }
                    case "Td", "TD" -> {
                        if ((v = numbers(operands, 2)) != null) {
                            if (operation.equals("TD")) {
                                state.leading = -v[1];
                            }
                            line = Matrix.multiply(Matrix.translation(v[0], v[1]), line);
                            text = line;
                        }
                    }
                    case "Tm" -> {
                        if ((v = numbers(operands, 6)) != null) {
                            line = new Matrix(v[0], v[1], v[2], v[3], v[4], v[5]);
                            text = line;
                        }
                    }
                    case "T*" -> {
                        line = Matrix.multiply(Matrix.translation(0, -state.leading), line);
                        text = line;
                    }
                    case "Tj" -> {
                        byte[] shown = string(operands, 0);
                        if (shown != null) {
                            text = show(shown, text, state, graphics, texts);
                        }
                    }
                    case "'" -> {
                        byte[] shown = string(operands, 0);
                        if (shown != null) {
                            line = Matrix.multiply(Matrix.translation(0, -state.leading), line);
                            text = show(shown, line, state, graphics, texts);
                        }
                    }
                    case "\"" -> {
                        double[] spacing = operands.size() >= 3 ? numbers(operands, 2) : null;
                        byte[] quoted = spacing != null ? string(operands, 2) : null;
                        if (quoted != null) {
                            state.wordSpacing = spacing[0];
                            state.charSpacing = spacing[1];
                            line = Matrix.multiply(Matrix.translation(0, -state.leading), line);
                            text = show(quoted, line, state, graphics, texts);
                        }
                    }
                    case "TJ" -> {
                        if (!operands.isEmpty() && operands.get(0) instanceof PdfArray array) {
                            for (PdfValue item : array.items()) {
                                if (item instanceof PdfString piece) {
                                    text = show(piece.bytes(), text, state, graphics, texts);
                                } else {
                                    Double adjustment = file.number(item);
                                    if (adjustment != null) {
                                        text = Matrix.multiply(Matrix.translation(-adjustment / 1000 * state.fontSize * state.scale, 0), text);
                                    }
                                }
                            }
                        }
                    }
                    default -> {
                    }
                }
                operands.clear();
            }
        }

        private Matrix show(byte[] bytes, Matrix textMatrix, State state, StringBuilder graphics, List<TextItem> texts) {
            if (state.font == null || bytes.length == 0) {
                return textMatrix;
            }
            PdfFontDecoder decoder = state.font.decoder();
            StringBuilder content = new StringBuilder(bytes.length);
            double advance = 0.0;
            int codeLength = decoder.codeLength();
            for (int index = 0; index + codeLength <= bytes.length; index += codeLength) {
                int code = codeLength == 2 ? ((bytes[index] & 0xFF) << 8) | (bytes[index + 1] & 0xFF) : bytes[index] & 0xFF;
                PdfFontDecoder.Glyph glyph = decoder.decodeCode(code);
                content.append(glyph.text());
                advance += (glyph.width() / 1000 * state.fontSize) + state.charSpacing + (codeLength == 1 && code == 32 ? state.wordSpacing : 0);
            }
            Matrix start = Matrix.multiply(textMatrix, state.ctm);
            Matrix after = Matrix.multiply(Matrix.translation(advance * state.scale, 0), textMatrix);
            if (content.length() == 0) {
                return after;
            }
            if (state.font.face() != null) {
                content.codePoints().forEach(written.computeIfAbsent(state.font.face(), key -> new HashSet<>())::add);
            }
            // Glyphs upright in page space: rise and horizontal scaling in text space, then the text and page matrices.
            Matrix placement = Matrix.multiply(new Matrix(1, 0, 0, -1, 0, 0), Matrix.multiply(new Matrix(state.scale, 0, 0, 1, 0, state.rise), start));
            String paint = switch (state.render) {
                case 1 -> "fill:none;stroke:" + state.stroke + ";stroke-width:" + n(state.lineWidth) + cssOpacity("stroke-opacity", state.strokeAlpha);
                case 2 -> "fill:" + state.fill + cssOpacity("fill-opacity", state.fillAlpha) + ";stroke:" + state.stroke + ";stroke-width:" + n(state.lineWidth)
                        + cssOpacity("stroke-opacity", state.strokeAlpha);
                case 3 -> "fill-opacity:0";
                default -> "fill:" + state.fill + cssOpacity("fill-opacity", state.fillAlpha);
            };
            // Page space has y down; the negated y orders lines like the reader's y-up baselines.
            Matrix end = Matrix.multiply(after, state.ctm);
            texts.add(new TextItem(start.e(), -start.f(), state.fontSize * Math.max(Math.abs(start.d()), Math.abs(start.b())), end.e(), content.toString(),
                    placement, advance, state.font.css() + ";font-size:" + n(state.fontSize) + "px;" + paint, state.clip));
            return after;
        }

        private String pathElement(String d, State state, String operation) {
            boolean fill = List.of("f", "F", "f*", "B", "B*", "b", "b*").contains(operation);
            boolean stroke = List.of("S", "s", "B", "B*", "b", "b*").contains(operation);
            StringBuilder element = new StringBuilder("<path d=\"").append(d).append("\" transform=\"").append(m(state.ctm)).append('"');
            element.append(" fill=\"").append(fill ? state.fill : "none").append('"');
            if (fill) {
                element.append(opacity("fill-opacity", state.fillAlpha));
                if (operation.equals("f*") || operation.equals("B*") || operation.equals("b*")) {
                    element.append(" fill-rule=\"evenodd\"");
                }
            }
            if (stroke) {
                element.append(" stroke=\"").append(state.stroke).append("\" stroke-width=\"").append(n(Math.max(state.lineWidth, 0.01))).append('"')
                        .append(opacity("stroke-opacity", state.strokeAlpha));
                if (state.cap != 0) {
                    element.append(" stroke-linecap=\"").append(state.cap == 1 ? "round" : "square").append('"');
                }
                if (state.join != 0) {
                    element.append(" stroke-linejoin=\"").append(state.join == 1 ? "round" : "bevel").append('"');
                } else if (Math.abs(state.miter - 4) > 1e-9) {
                    element.append(" stroke-miterlimit=\"").append(n(Math.max(1, state.miter))).append('"');
                }
                if (state.dash != null) {
                    element.append(" stroke-dasharray=\"").append(state.dash).append('"');
                }
            }
            return element.append("/>").toString();
        }

        private static void emit(StringBuilder graphics, State state, String element) {
            if (state.clip != null) {
                graphics.append("<g clip-path=\"url(#").append(state.clip).append(")\">").append(element).append("</g>\n");
            } else {
                graphics.append(element).append('\n');
            }
        }

        private String addClip(String d, State state, boolean evenOdd) {
            String id = token + "-c" + ++clipCount;
            definitions.append("<clipPath id=\"").append(id).append("\" clipPathUnits=\"userSpaceOnUse\"");
            if (state.clip != null) {
                definitions.append(" clip-path=\"url(#").append(state.clip).append(")\"");
            }
            definitions.append("><path d=\"").append(d).append("\" transform=\"").append(m(state.ctm)).append('"').append(evenOdd ? " clip-rule=\"evenodd\"" : "")
                    .append("/></clipPath>");
            return id;
        }

        private String image(PdfStreamValue stream) {
            if (images.containsKey(stream)) {
                return images.get(stream);
            }
            List<ReadWarning> readWarnings = new ArrayList<>();
            String id = null;
            ImageBlock image = PdfImageRecovery.decode(file, stream, readWarnings);
            if (image != null) {
                id = token + "-i" + (images.size() + 1);
                definitions.append("<image id=\"").append(id).append("\" width=\"1\" height=\"1\" preserveAspectRatio=\"none\" href=\"data:")
                        .append(image.mediaType() == ImageMediaType.JPEG ? "image/jpeg" : "image/png").append(";base64,").append(Base64.getEncoder().encodeToString(image.rawData()))
                        .append("\"/>");
            } else {
                report("an image could not be converted and is not shown");
            }
            images.put(stream, id);
            return id;
        }

        private static boolean isSubsetTag(String text) {
            for (int i = 0; i < 6; i++) {
                if (text.charAt(i) < 'A' || text.charAt(i) > 'Z') {
                    return false;
                }
            }
            return true;
        }

        private FontInfo font(PdfDictionary dictionary) {
            FontInfo known = fonts.get(dictionary);
            if (known != null) {
                return known;
            }
            String baseFont = file.name(dictionary.get("BaseFont"));
            if (baseFont == null) {
                baseFont = "";
            }
            String postScriptName = baseFont.length() > 7 && baseFont.charAt(6) == '+' && isSubsetTag(baseFont) ? baseFont.substring(7) : baseFont;
            PdfFontDecoder decoder = PdfFontDecoder.create(file, dictionary);
            String css;
            Face face = faces.get(postScriptName);
            if (face == null && collection != null) {
                FontFace match = null;
                for (String family : collection.families()) {
                    for (FontFace item : collection.faces(family)) {
                        if (item.postScriptName().equals(postScriptName)) {
                            match = item;
                            break;
                        }
                    }
                    if (match != null) {
                        break;
                    }
                }
                if (match != null) {
                    face = new Face(token + "-f" + (faces.size() + 1), match);
                    faces.put(postScriptName, face);
                }
            }
            if (face != null) {
                css = "font-family:'" + face.family() + "'";
            } else {
                String family = baseFont.startsWith("Times") ? "'Times New Roman',Times,serif" : baseFont.startsWith("Courier") ? "'Courier New',Courier,monospace"
                        : baseFont.startsWith("Symbol") || baseFont.startsWith("ZapfDingbats") ? "serif" : "Helvetica,Arial,sans-serif";
                css = "font-family:" + family + (decoder.bold() ? ";font-weight:bold" : "") + (decoder.italic() ? ";font-style:italic" : "");
                if (decoder.isType0()) {
                    report("the font '" + postScriptName + "' is not in the font collection and is shown in a system font");
                }
            }
            FontInfo info = new FontInfo(decoder, css, face != null ? postScriptName : null);
            fonts.put(dictionary, info);
            return info;
        }

        private String color(List<PdfValue> operands) {
            if (!operands.isEmpty() && operands.get(operands.size() - 1) instanceof PdfName) {
                report("a pattern fill is shown in grey");
                return "#808080";
            }
            Double[] values = operands.stream().map(file::number).toArray(Double[]::new);
            for (Double value : values) {
                if (value == null) {
                    return null;
                }
            }
            return switch (values.length) {
                case 1 -> hex(toByte(values[0]), toByte(values[0]), toByte(values[0]));
                case 3 -> hex(toByte(values[0]), toByte(values[1]), toByte(values[2]));
                case 4 -> hex(toByte((1 - values[0]) * (1 - values[3])), toByte((1 - values[1]) * (1 - values[3])), toByte((1 - values[2]) * (1 - values[3])));
                default -> null;
            };
        }

        private static int toByte(double value) {
            return (int) Math.rint(Math.clamp(value, 0, 1) * 255);
        }

        private static String hex(int red, int green, int blue) {
            return String.format("#%02x%02x%02x", red, green, blue);
        }

        private void report(String message) {
            if (reported.add(message)) {
                // With UnsupportedContent = Fail this throws, as the other writers do.
                handler.report("HTML: " + message + ".");
            }
        }

        private double[] numbers(List<PdfValue> operands, int count) {
            if (operands.size() < count) {
                return null;
            }
            double[] values = new double[count];
            for (int index = 0; index < count; index++) {
                Double value = file.number(operands.get(index));
                if (value == null) {
                    return null;
                }
                values[index] = value;
            }
            return values;
        }

        private static String name(List<PdfValue> operands, int index) {
            return index < operands.size() && operands.get(index) instanceof PdfName name ? name.name() : null;
        }

        private static byte[] string(List<PdfValue> operands, int index) {
            return index < operands.size() && operands.get(index) instanceof PdfString text ? text.bytes() : null;
        }

        private static String point(double x, double y) {
            return n(x) + " " + n(y);
        }

        private static String cssOpacity(String name, double value) {
            return value < 1 ? ";" + name + ":" + n(Math.max(0, value)) : "";
        }

        private static String opacity(String attribute, double value) {
            return value < 1 ? " " + attribute + "=\"" + n(Math.max(0, value)) + "\"" : "";
        }

        private static String m(Matrix matrix) {
            return "matrix(" + n(matrix.a()) + " " + n(matrix.b()) + " " + n(matrix.c()) + " " + n(matrix.d()) + " " + n(matrix.e()) + " " + n(matrix.f()) + ")";
        }

        private static String n(double value) {
            String fast = PdfContentWriter.fastNumber(value);
            if (fast != null) {
                return fast;
            }
            double rounded = NetMath.round(value, 3);
            return NetFormat.fixed(rounded == 0 ? 0 : rounded, 3);
        }
    }

}
