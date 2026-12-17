package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFontDecoder;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfLexer;
import com.maganati.reglet.pdf.internal.PdfName;
import com.maganati.reglet.pdf.internal.PdfObjectParser;
import com.maganati.reglet.pdf.internal.PdfReal;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfToken;
import com.maganati.reglet.pdf.internal.PdfTokenKind;
import com.maganati.reglet.pdf.internal.PdfValue;
import com.maganati.reglet.pdf.internal.PdfWinAnsi;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Extracts positioned text segments from a content stream: text state, form XObjects, ActualText replacements, and
 * (for the structure recovery) image positions, rules and operator outlines.
 */
final class PdfTextExtractor {
    private static final int MAX_FORM_DEPTH = 16;

    /** A form XObject: content, its fonts, nested forms, matrix and image lookup. */
    record FormXObject(byte[] content, Map<String, PdfFontDecoder> fonts, Function<String, FormXObject> forms, double[] matrix, Function<String, Integer> images) {}

    /** The segments and whether a code had no Unicode mapping. */
    record Result(List<PdfTextSegment> segments, boolean hadUnmappedGlyphs) {}

    private PdfTextExtractor() {}

    static Result extract(byte[] content, Map<String, PdfFontDecoder> fonts) {
        return extract(content, fonts, name -> null, null);
    }

    static Result extract(byte[] content, Map<String, PdfFontDecoder> fonts, Function<String, FormXObject> forms, Function<String, Integer> images) {
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(fonts, "fonts");
        Objects.requireNonNull(forms, "forms");
        List<PdfTextSegment> segments = new ArrayList<>();
        run(content, fonts, forms, Matrix.IDENTITY, segments, 0, images);
        return new Result(segments, segments.stream().anyMatch(PdfTextSegment::unmapped));
    }

    private static void run(byte[] content, Map<String, PdfFontDecoder> fonts, Function<String, FormXObject> forms, Matrix ctm, List<PdfTextSegment> segments, int depth,
            Function<String, Integer> images) {
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(content));
        List<PdfValue> operands = new ArrayList<>();
        TextState state = new TextState();
        state.ctm = ctm;
        state.collectRules = images != null;
        Deque<TextState> stack = new ArrayDeque<>();
        List<MarkedContentFrame> marked = new ArrayList<>();
        while (true) {
            PdfToken token = parser.peek(0);
            if (token.kind() == PdfTokenKind.END_OF_FILE) {
                break;
            }
            if (token.kind() != PdfTokenKind.KEYWORD) {
                // Operands without an operator are bounded (a hostile stream could otherwise accumulate millions).
                if (operands.size() > 4096) {
                    operands.clear();
                }
                operands.add(parser.parseValue());
                continue;
            }
            String operation = parser.advance().text();
            String formName = name(operands, 0);
            FormXObject form = "Do".equals(operation) && depth < MAX_FORM_DEPTH && formName != null ? forms.apply(formName) : null;
            Integer imageIndex = "Do".equals(operation) && form == null && images != null && formName != null ? images.apply(formName) : null;
            if ("BI".equals(operation)) {
                // ADR-0034: TeX output (dvips) draws fraction bars and root overbars as thin image masks.
                PdfTextSegment inlineRule = state.collectRules ? thinImageRule(state.ctm) : null;
                if (inlineRule != null) {
                    segments.add(inlineRule);
                }
                skipInlineImage(content, parser);
            } else if (form != null) {
                Matrix formMatrix = form.matrix().length == 6
                        ? new Matrix(form.matrix()[0], form.matrix()[1], form.matrix()[2], form.matrix()[3], form.matrix()[4], form.matrix()[5])
                        : Matrix.IDENTITY;
                run(form.content(), form.fonts(), form.forms(), Matrix.multiply(formMatrix, state.ctm), segments, depth + 1, form.images());
            } else if (imageIndex != null) {
                // ADR-0033: an image XObject becomes a positioned pseudo segment; a thin one is also a rule (ADR-0034).
                PdfTextSegment imageRule = thinImageRule(state.ctm);
                if (imageRule != null) {
                    segments.add(imageRule);
                }
                Matrix c = state.ctm;
                segments.add(new PdfTextSegment(Math.min(c.e(), c.e() + c.a()), Math.max(c.f(), c.f() + c.d()), Math.abs(c.d()), "", false, false, false,
                        Math.max(c.e(), c.e() + c.a()), imageIndex, false, false, false));
            } else {
                state = execute(operation, operands, state, stack, segments, fonts, marked);
            }
            operands.clear();
        }
    }

    static void skipInlineImage(byte[] content, PdfObjectParser parser) {
        int position = parser.position();
        int id = findOperator(content, 'I', 'D', position);
        if (id < 0) {
            parser.resetTo(content.length);
            return;
        }
        // Exactly one white-space byte follows ID before the data.
        int data = id + 3;
        int end = findOperator(content, 'E', 'I', data);
        parser.resetTo(end < 0 ? content.length : end + 2);
    }

    private static boolean isWhite(byte value) {
        return value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32;
    }

    private static int findOperator(byte[] content, char first, char second, int start) {
        for (int index = Math.max(start, 0); index + 1 < content.length; index++) {
            if (content[index] == first && content[index + 1] == second && (index == 0 || isWhite(content[index - 1]))
                    && (index + 2 >= content.length || isWhite(content[index + 2]))) {
                return index;
            }
        }
        return -1;
    }

    private static double orDefault(Double value, double fallback) {
        return value != null ? value : fallback;
    }

    /** Executes an operator; returns the (possibly restored) state. */
    private static TextState execute(String operation, List<PdfValue> operands, TextState state, Deque<TextState> stack, List<PdfTextSegment> segments,
            Map<String, PdfFontDecoder> fonts, List<MarkedContentFrame> marked) {
        switch (operation) {
            case "BT" -> {
                state.textMatrix = Matrix.IDENTITY;
                state.lineMatrix = Matrix.IDENTITY;
            }
            case "Tf" -> {
                state.fontName = name(operands, 0);
                state.fontSize = orDefault(number(operands, 1), state.fontSize);
            }
            case "Tc" -> state.charSpacing = orDefault(number(operands, 0), 0);
            case "Tw" -> state.wordSpacing = orDefault(number(operands, 0), 0);
            case "Tz" -> state.scale = orDefault(number(operands, 0), 100) / 100.0;
            case "Td" -> moveLine(state, orDefault(number(operands, 0), 0), orDefault(number(operands, 1), 0));
            case "TD" -> {
                state.leading = -orDefault(number(operands, 1), 0);
                moveLine(state, orDefault(number(operands, 0), 0), orDefault(number(operands, 1), 0));
            }
            case "Tm" -> {
                state.textMatrix = new Matrix(orDefault(number(operands, 0), 1), orDefault(number(operands, 1), 0), orDefault(number(operands, 2), 0),
                        orDefault(number(operands, 3), 1), orDefault(number(operands, 4), 0), orDefault(number(operands, 5), 0));
                state.lineMatrix = state.textMatrix;
            }
            case "T*" -> moveLine(state, 0, -state.leading);
            case "TL" -> state.leading = orDefault(number(operands, 0), state.leading);
            case "Tj" -> show(state, segments, fonts, marked, string(operands, 0));
            case "'" -> {
                moveLine(state, 0, -state.leading);
                show(state, segments, fonts, marked, string(operands, operands.size() - 1));
            }
            case "\"" -> {
                state.wordSpacing = orDefault(number(operands, 0), state.wordSpacing);
                state.charSpacing = orDefault(number(operands, 1), state.charSpacing);
                moveLine(state, 0, -state.leading);
                show(state, segments, fonts, marked, string(operands, operands.size() - 1));
            }
            case "TJ" -> {
                if (operands.size() == 1 && operands.get(0) instanceof PdfArray array) {
                    for (PdfValue item : array.items()) {
                        if (item instanceof PdfString element) {
                            show(state, segments, fonts, marked, element.bytes());
                        } else if (item instanceof PdfInteger || item instanceof PdfReal) {
                            // A negative adjustment moves to the right (ISO 32000-1, 9.4.3).
                            double adjustment = item instanceof PdfInteger integer ? integer.value() : ((PdfReal) item).value();
                            advance(state, -adjustment / 1000.0 * state.fontSize * state.scale);
                        }
                    }
                }
            }
            case "BMC" -> marked.add(new MarkedContentFrame(null));
            case "BDC" -> marked.add(new MarkedContentFrame(actualText(operands)));
            case "EMC" -> {
                if (!marked.isEmpty()) {
                    MarkedContentFrame frame = marked.remove(marked.size() - 1);
                    if (frame.actualText != null && frame.first != null && marked.stream().noneMatch(outer -> outer.actualText != null)) {
                        segments.add(frame.first.withText(frame.actualText));
                    }
                }
            }
            case "q" -> stack.push(state.copy());
            case "Q" -> {
                if (!stack.isEmpty()) {
                    // The graphics state is restored; the text and line matrices belong to the text object and continue.
                    TextState saved = stack.pop();
                    saved.textMatrix = state.textMatrix;
                    saved.lineMatrix = state.lineMatrix;
                    return saved;
                }
            }
            case "w" -> state.lineWidth = orDefault(number(operands, 0), 1);
            case "re" -> {
                if (state.collectRules && state.rects.size() < 256) {
                    state.rects.add(new double[] {orDefault(number(operands, 0), 0), orDefault(number(operands, 1), 0), orDefault(number(operands, 2), 0),
                        orDefault(number(operands, 3), 0)});
                }
            }
            case "m" -> {
                state.current = new double[] {orDefault(number(operands, 0), 0), orDefault(number(operands, 1), 0)};
                if (state.collectRules && state.subpaths.size() < 256) {
                    List<double[]> subpath = new ArrayList<>();
                    subpath.add(state.current);
                    state.subpaths.add(subpath);
                }
            }
            case "c", "v", "y" -> {
                if (state.collectRules && !state.subpaths.isEmpty() && state.subpaths.get(state.subpaths.size() - 1).size() < 256 && operands.size() >= 2) {
                    // A curve counts by its end point: enough to recognise the outline of an operator.
                    state.subpaths.get(state.subpaths.size() - 1)
                            .add(new double[] {orDefault(number(operands, operands.size() - 2), 0), orDefault(number(operands, operands.size() - 1), 0)});
                }
            }
            case "l" -> {
                if (state.collectRules) {
                    state.current = new double[] {orDefault(number(operands, 0), 0), orDefault(number(operands, 1), 0)};
                    if (!state.subpaths.isEmpty() && state.subpaths.get(state.subpaths.size() - 1).size() < 256) {
                        state.subpaths.get(state.subpaths.size() - 1).add(state.current);
                    }
                }
            }
            case "f", "F", "f*", "B", "B*", "b", "b*" -> {
                if (state.collectRules) {
                    for (double[] rect : state.rects) {
                        double x = rect[0];
                        double y = rect[1];
                        double w = rect[2];
                        double h = rect[3];
                        Matrix c = state.ctm;
                        double width = Math.abs(w * c.a());
                        double height = Math.abs(h * c.d());
                        if (height <= 2 && width >= 2 && Math.abs(c.b()) < 1e-6 && Math.abs(c.c()) < 1e-6) {
                            double left = (Math.min(x, x + w) * c.a()) + c.e();
                            segments.add(PdfTextSegment.ruleOf(left, ((y + (h / 2)) * c.d()) + c.f(), Math.max(height, 0.1), left + width));
                        } else {
                            addInk(state, segments, List.of(new double[] {x, y}, new double[] {x + w, y + h}));
                        }
                    }
                    for (List<double[]> subpath : state.subpaths) {
                        addInk(state, segments, subpath);
                    }
                }
                state.rects.clear();
                state.subpaths.clear();
            }
            case "S", "s" -> {
                if (state.collectRules) {
                    for (List<double[]> subpath : state.subpaths) {
                        PdfTextSegment shape = operatorShape(subpath, state.ctm);
                        if (shape != null) {
                            segments.add(shape);
                        } else if (subpath.size() != 2 || Math.abs(subpath.get(0)[1] - subpath.get(1)[1]) * Math.abs(state.ctm.d()) >= 0.2) {
                            addInk(state, segments, subpath);
                        }
                    }
                    // A rule is a subpath of one horizontal segment; the edges of an outline are not rules.
                    for (List<double[]> subpath : state.subpaths) {
                        if (subpath.size() != 2) {
                            continue;
                        }
                        Matrix c = state.ctm;
                        double ya = (subpath.get(0)[1] * c.d()) + c.f();
                        double yb = (subpath.get(1)[1] * c.d()) + c.f();
                        double xa = (subpath.get(0)[0] * c.a()) + c.e();
                        double xb = (subpath.get(1)[0] * c.a()) + c.e();
                        if (Math.abs(ya - yb) < 0.2 && Math.abs(xb - xa) >= 2 && Math.abs(c.b()) < 1e-6 && Math.abs(c.c()) < 1e-6) {
                            segments.add(PdfTextSegment.ruleOf(Math.min(xa, xb), ya, Math.max(0.1, state.lineWidth * Math.abs(c.d())), Math.max(xa, xb)));
                        }
                    }
                }
                state.rects.clear();
                state.subpaths.clear();
            }
            case "n" -> {
                state.rects.clear();
                state.subpaths.clear();
            }
            case "cm" -> state.ctm = Matrix.multiply(new Matrix(orDefault(number(operands, 0), 1), orDefault(number(operands, 1), 0), orDefault(number(operands, 2), 0),
                    orDefault(number(operands, 3), 1), orDefault(number(operands, 4), 0), orDefault(number(operands, 5), 0)), state.ctm);
            default -> {
            }
        }
        return state;
    }

    private static PdfTextSegment operatorShape(List<double[]> raw, Matrix c) {
        if (raw.size() < 2) {
            return null;
        }
        int n = raw.size();
        double[] px = new double[n];
        double[] py = new double[n];
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            double[] p = raw.get(i);
            px[i] = (p[0] * c.a()) + (p[1] * c.c()) + c.e();
            py[i] = (p[0] * c.b()) + (p[1] * c.d()) + c.f();
            minX = Math.min(minX, px[i]);
            maxX = Math.max(maxX, px[i]);
            minY = Math.min(minY, py[i]);
            maxY = Math.max(maxY, py[i]);
        }
        double w = maxX - minX;
        double h = maxY - minY;
        if (h < 3 || h > 80 || w > 80) {
            return null;
        }
        double[] u = new double[n];
        double[] v = new double[n];
        for (int i = 0; i < n; i++) {
            u[i] = w < 1e-6 ? 0.5 : (px[i] - minX) / w;
            v[i] = (py[i] - minY) / h;
        }
        String op = null;
        if (n == 2 && w < 0.3) {
            op = "|";
        } else if (n >= 8 && Math.abs(u[0] - u[n - 1]) < 0.1 && Math.abs(v[0] - v[n - 1]) < 0.1) {
            op = "○";
        } else if (n >= 3 && n <= 5 && u[n - 1] >= 0.9 && v[n - 1] >= 0.9 && u[0] <= 0.1 && v[0] > 0.15 && v[0] < 0.75 && any(1, n - 1, i -> v[i] <= 0.1 && u[i] > 0.2 && u[i] < 0.8)) {
            op = "√";
        } else if (n >= 6 && near(u, v, 0, 1) && near(u, v, 1, 1) && near(u, v, 0, 0) && near(u, v, 1, 0) && any(0, n, i -> v[i] >= 0.3 && v[i] <= 0.7 && u[i] >= 0.3 && u[i] <= 0.8)) {
            op = "∑";
        } else if (n >= 5 && v[0] >= 0.9 && v[n - 1] >= 0.9 && u[0] <= 0.1 && u[n - 1] >= 0.9 && any(0, n, i -> v[i] <= 0.05 && u[i] > 0.3 && u[i] < 0.7)) {
            op = "⋃";
        } else if (n >= 5 && v[0] <= 0.1 && v[n - 1] <= 0.1 && u[0] <= 0.1 && u[n - 1] >= 0.9 && any(0, n, i -> v[i] >= 0.95 && u[i] > 0.3 && u[i] < 0.7)) {
            op = "⋂";
        } else if (n >= 5 && w <= 0.6 * h && v[0] >= 0.7 && u[0] >= 0.6 && v[n - 1] <= 0.3 && u[n - 1] <= 0.4) {
            op = "∫";
        }
        return op == null ? null : PdfTextSegment.pathOf(minX, (minY + maxY) / 2, h, op, maxX);
    }

    private static boolean any(int from, int to, java.util.function.IntPredicate predicate) {
        for (int i = from; i < to; i++) {
            if (predicate.test(i)) {
                return true;
            }
        }
        return false;
    }

    private static boolean near(double[] u, double[] v, double pu, double pv) {
        for (int i = 0; i < u.length; i++) {
            if (Math.abs(u[i] - pu) <= 0.15 && Math.abs(v[i] - pv) <= 0.15) {
                return true;
            }
        }
        return false;
    }

    private static void addInk(TextState state, List<PdfTextSegment> segments, List<double[]> raw) {
        if (raw.isEmpty() || state.inkCount >= 4000) {
            return;
        }
        Matrix c = state.ctm;
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (double[] p : raw) {
            double x = (p[0] * c.a()) + (p[1] * c.c()) + c.e();
            double y = (p[0] * c.b()) + (p[1] * c.d()) + c.f();
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        state.inkCount++;
        segments.add(PdfTextSegment.pathOf(minX, (minY + maxY) / 2, maxY - minY, "", maxX));
    }

    private static PdfTextSegment thinImageRule(Matrix c) {
        if (Math.abs(c.b()) > 1e-6 || Math.abs(c.c()) > 1e-6 || Math.abs(c.d()) > 2 || Math.abs(c.a()) < 2) {
            return null;
        }
        double left = Math.min(c.e(), c.e() + c.a());
        return PdfTextSegment.ruleOf(left, c.f() + (c.d() / 2), Math.max(Math.abs(c.d()), 0.1), left + Math.abs(c.a()));
    }

    private static void moveLine(TextState state, double x, double y) {
        state.lineMatrix = Matrix.multiply(Matrix.translation(x, y), state.lineMatrix);
        state.textMatrix = state.lineMatrix;
    }

    private static void advance(TextState state, double tx) {
        state.textMatrix = Matrix.multiply(Matrix.translation(tx, 0), state.textMatrix);
    }

    private static void show(TextState state, List<PdfTextSegment> segments, Map<String, PdfFontDecoder> fonts, List<MarkedContentFrame> marked, byte[] bytes) {
        if (bytes == null || bytes.length == 0 || state.fontName == null) {
            return;
        }
        PdfFontDecoder font = fonts.get(state.fontName);
        int codeLength = font != null ? font.codeLength() : 1;
        // Trm = Tm × CTM (ISO 32000-1, 9.4.4); font size and rise do not change the origin.
        Matrix start = Matrix.multiply(state.textMatrix, state.ctm);
        StringBuilder text = new StringBuilder(bytes.length);
        boolean unmapped = false;
        for (int index = 0; index + codeLength <= bytes.length; index += codeLength) {
            int code = codeLength == 2 ? ((bytes[index] & 0xFF) << 8) | (bytes[index + 1] & 0xFF) : bytes[index] & 0xFF;
            PdfFontDecoder.Glyph glyph = font != null ? font.decodeCode(code) : new PdfFontDecoder.Glyph(PdfWinAnsi.decode(new byte[] {(byte) code}), 500d, false);
            text.append(glyph.text());
            unmapped |= glyph.unmapped();
            // Word spacing applies to the single-byte code 32 only (ISO 32000-1, 9.3.3).
            double spacing = state.charSpacing + (codeLength == 1 && code == 32 ? state.wordSpacing : 0);
            advance(state, ((glyph.width() / 1000.0 * state.fontSize) + spacing) * state.scale);
        }
        if (text.length() == 0) {
            return;
        }
        Matrix end = Matrix.multiply(state.textMatrix, state.ctm);
        double measured = state.fontSize * Math.max(Math.abs(start.d()), Math.abs(start.b()));
        double size = measured > 0 ? measured : state.fontSize;
        MarkedContentFrame actualText = null;
        for (int i = marked.size() - 1; i >= 0; i--) {
            if (marked.get(i).actualText != null) {
                actualText = marked.get(i);
                break;
            }
        }
        if (actualText != null) {
            // The marked content replaces the glyphs; keep the position of the first run and emit the replacement at EMC.
            if (actualText.first == null) {
                actualText.first = new PdfTextSegment(start.e(), start.f(), size, "", font != null && font.bold(), font != null && font.italic(), false, end.e());
            }
            return;
        }
        segments.add(new PdfTextSegment(start.e(), start.f(), size, text.toString(), font != null && font.bold(), font != null && font.italic(), unmapped, end.e(), -1,
                Math.abs(start.b()) + Math.abs(start.c()) > Math.abs(start.a()) + Math.abs(start.d()), false, false));
    }

    private static String actualText(List<PdfValue> operands) {
        return operands.size() > 1 && operands.get(1) instanceof PdfDictionary properties && properties.get("ActualText") instanceof PdfString text
                ? PdfTextString.decode(text.bytes()) : null;
    }

    private static String name(List<PdfValue> operands, int index) {
        return index < operands.size() && operands.get(index) instanceof PdfName name ? name.name() : null;
    }

    private static byte[] string(List<PdfValue> operands, int index) {
        return index >= 0 && index < operands.size() && operands.get(index) instanceof PdfString text ? text.bytes() : null;
    }

    private static Double number(List<PdfValue> operands, int index) {
        if (index >= operands.size()) {
            return null;
        }
        PdfValue value = operands.get(index);
        if (value instanceof PdfInteger integer) {
            return (double) integer.value();
        }
        if (value instanceof PdfReal real) {
            return real.value();
        }
        return null;
    }

    private static final class MarkedContentFrame {
        final String actualText;
        PdfTextSegment first;

        MarkedContentFrame(String actualText) {
            this.actualText = actualText;
        }
    }

    /** The text and graphics state (a C# struct: {@link #copy} shares the path lists, as the struct copy does). */
    private static final class TextState implements Cloneable {
        Matrix ctm = Matrix.IDENTITY;
        Matrix textMatrix = Matrix.IDENTITY;
        Matrix lineMatrix = Matrix.IDENTITY;
        String fontName;
        double fontSize = 12;
        double leading;
        double charSpacing;
        double wordSpacing;
        double scale = 1;
        // ADR-0034: thin filled rectangles and horizontal strokes (fraction bars) are recorded as rule pseudo segments.
        boolean collectRules;
        double lineWidth = 1;
        List<double[]> rects = new ArrayList<>();
        double[] current = {0, 0};
        List<List<double[]>> subpaths = new ArrayList<>();
        int inkCount;

        TextState copy() {
            try {
                return (TextState) clone();
            } catch (CloneNotSupportedException exception) {
                throw new AssertionError(exception);
            }
        }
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
}
