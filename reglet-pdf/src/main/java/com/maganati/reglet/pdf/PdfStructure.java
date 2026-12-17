package com.maganati.reglet.pdf;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfLexer;
import com.maganati.reglet.pdf.internal.PdfObjectParser;
import com.maganati.reglet.pdf.internal.PdfReal;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfToken;
import com.maganati.reglet.pdf.internal.PdfTokenKind;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage 3 of the PDF check (ADR-0044): every object parses and ends with {@code endobj}, every stream's /Length lands on
 * {@code endstream} and its data decodes; the page tree has the right types, /Parent links and /Count and no cycle;
 * every page has a valid /MediaBox and /Resources; content streams use known operators, balance q/Q and BT/ET and name
 * only fonts and XObjects their resources hold; fonts have their required entries; annotations have /Subtype and /Rect.
 * shortcut: form XObjects' own content and operand counts are not checked; add them when needed.
 */
final class PdfStructure {
    private static final Set<String> OPERATORS = Set.of(
            "b", "B", "b*", "B*", "BDC", "BI", "BMC", "BT", "BX", "c", "cm", "CS", "cs", "d", "d0", "d1", "Do", "DP", "EI",
            "EMC", "ET", "EX", "f", "F", "f*", "G", "g", "gs", "h", "i", "ID", "j", "J", "K", "k", "l", "m", "M", "MP", "n",
            "q", "Q", "re", "RG", "rg", "ri", "s", "S", "SC", "sc", "SCN", "scn", "sh", "T*", "Tc", "Td", "TD", "Tf", "Tj",
            "TJ", "TL", "Tm", "Tr", "Ts", "Tw", "Tz", "v", "w", "W", "W*", "y", "'", "\"", "true", "false", "null");

    private static final Set<String> STANDARD_FONTS = Set.of(
            "Times-Roman", "Times-Bold", "Times-Italic", "Times-BoldItalic", "Helvetica", "Helvetica-Bold", "Helvetica-Oblique",
            "Helvetica-BoldOblique", "Courier", "Courier-Bold", "Courier-Oblique", "Courier-BoldOblique", "Symbol", "ZapfDingbats");

    /** The deepest page tree that is walked; real files stay far below it, a deeper one would exhaust the stack. */
    private static final int MAX_TREE_DEPTH = 256;

    /** The bytes all decoded streams may add up to; beyond it the remaining streams are not decoded. */
    private static final long MAX_DECODED_TOTAL = 512L * 1024 * 1024;

    private static final byte[] ENDSTREAM = "endstream".getBytes(StandardCharsets.US_ASCII);

    private PdfStructure() {}

    /** The decoding budget of one check, shared by the object and the content checks. */
    private static final class Budget {
        long remaining = MAX_DECODED_TOTAL;
        boolean exhausted;
    }

    private record Inherited(PdfValue mediaBox, PdfValue resources) {
        static final Inherited EMPTY = new Inherited(null, null);
    }

    /** The walk's running state: the page number so far. */
    private static final class Walk {
        final PdfFile file;
        final Set<Integer> visited = new HashSet<>();
        final Budget budget = new Budget();
        final IssueList issues;
        int pageNumber;

        Walk(PdfFile file, IssueList issues) {
            this.file = file;
            this.issues = issues;
        }
    }

    static void check(byte[] data, PdfFile file, Map<Integer, Integer> sortedOffsets, PdfDictionary trailer, IssueList issues) {
        Walk walk = new Walk(file, issues);
        sortedOffsets.forEach((number, offset) -> {
            Cancellation.check();
            if (number > 0) {
                checkObject(data, file, number, offset, walk.budget, issues);
            }
        });
        PdfDictionary catalog = file.dictionary(trailer.get("Root"));
        PdfDictionary pages = file.dictionary(catalog != null ? catalog.get("Pages") : null);
        if (pages == null) {
            issues.error("catalog", null, "The catalog has no /Pages page tree.");
            return;
        }
        int rootNumber = catalog.get("Pages") instanceof PdfReference reference ? reference.objectNumber() : -1;
        walk.visited.add(rootNumber);
        walk(walk, pages, rootNumber, Inherited.EMPTY, 0);
        if (walk.budget.exhausted) {
            issues.warning("[file]", null, "The streams decode to more than " + (MAX_DECODED_TOTAL / (1024 * 1024)) + " MB; the rest were not decoded and checked.");
        }
    }

    /** Decodes a stream within the budget; null when the budget is spent. */
    private static byte[] decode(PdfFile file, PdfStreamValue stream, Budget budget) {
        if (budget.remaining <= 0) {
            budget.exhausted = true;
            return null;
        }
        byte[] decoded = file.decodeStream(stream);
        budget.remaining -= decoded.length;
        return decoded;
    }

    /** Returns the number of pages below the node. */
    private static int walk(Walk walk, PdfDictionary node, int nodeNumber, Inherited inherited, int depth) {
        ReaderGuard.ensureStack();
        PdfFile file = walk.file;
        IssueList issues = walk.issues;
        String part = nodeNumber > 0 ? "object " + nodeNumber : "page tree";
        if (depth > MAX_TREE_DEPTH) {
            issues.error(part, null, "The page tree is nested deeper than " + MAX_TREE_DEPTH + " levels; it is not walked further.");
            return 0;
        }
        Inherited here = new Inherited(node.get("MediaBox") != null ? node.get("MediaBox") : inherited.mediaBox(),
                node.get("Resources") != null ? node.get("Resources") : inherited.resources());
        if (!"Pages".equals(file.name(node.get("Type")))) {
            issues.error(part, null, "A page tree node is not /Type /Pages.");
        }
        int leaves = 0;
        PdfArray kids = file.array(node.get("Kids"));
        for (PdfValue kid : kids != null ? kids.items() : List.<PdfValue>of()) {
            Cancellation.check();
            int kidNumber = kid instanceof PdfReference reference ? reference.objectNumber() : -1;
            if (kidNumber > 0 && !walk.visited.add(kidNumber)) {
                issues.error(part, null, "The page tree refers to object " + kidNumber + " twice (a cycle or a shared page).");
                continue;
            }
            PdfDictionary child = file.dictionary(kid);
            if (child == null) {
                issues.error(part, null, "A /Kids entry is not a dictionary.");
                continue;
            }
            if (nodeNumber > 0 && !(child.get("Parent") instanceof PdfReference parent && parent.objectNumber() == nodeNumber)) {
                issues.error(kidNumber > 0 ? "object " + kidNumber : part, null, "/Parent does not point back to its page tree node " + nodeNumber + ".");
            }
            String type = file.name(child.get("Type"));
            if ("Pages".equals(type)) {
                leaves += walk(walk, child, kidNumber, here, depth + 1);
            } else if ("Page".equals(type)) {
                leaves++;
                walk.pageNumber++;
                checkPage(file, child, walk.pageNumber, here, walk.budget, issues);
            } else {
                issues.error(kidNumber > 0 ? "object " + kidNumber : part, null, "A /Kids entry is neither /Type /Page nor /Type /Pages.");
            }
        }
        if (!(file.resolve(node.get("Count")) instanceof PdfInteger count) || count.value() != leaves) {
            String stated = file.resolve(node.get("Count")) instanceof PdfInteger count ? Long.toString(count.value()) : "missing";
            issues.error(part, null, "/Count is " + stated + ", but the node holds " + leaves + " page(s).");
        }
        return leaves;
    }

    private static void checkPage(PdfFile file, PdfDictionary page, int number, Inherited inherited, Budget budget, IssueList issues) {
        String part = "page " + number;
        PdfArray box = file.array(page.get("MediaBox") != null ? page.get("MediaBox") : inherited.mediaBox());
        List<Double> values = box != null ? box.items().stream().map(item -> number(file.resolve(item))).toList() : null;
        if (values == null || values.size() != 4 || values.contains(null) || values.get(2).equals(values.get(0)) || values.get(3).equals(values.get(1))) {
            issues.error(part, null, "The page has no valid /MediaBox (four numbers enclosing an area), here or inherited.");
        }
        PdfDictionary resources = file.dictionary(page.get("Resources") != null ? page.get("Resources") : inherited.resources());
        if (resources == null) {
            issues.warning(part, null, "The page has no /Resources, here or inherited (most readers assume none).");
        }
        PdfDictionary fonts = file.dictionary(resources != null ? resources.get("Font") : null);
        if (fonts != null) {
            fonts.entries().forEach((name, value) -> checkFont(file, name, file.dictionary(value), part, issues));
        }
        PdfValue contents = page.get("Contents");
        if (contents != null) {
            List<PdfValue> streams = file.resolve(contents) instanceof PdfArray array ? array.items() : List.of(contents);
            ByteArrayOutputStream content = new ByteArrayOutputStream();
            for (PdfValue item : streams) {
                PdfStreamValue stream = file.stream(item);
                if (stream == null) {
                    issues.error(part, null, "/Contents is not a stream or an array of streams.");
                    return;
                }
                try {
                    byte[] decoded = decode(file, stream, budget);
                    if (decoded == null) {
                        return;
                    }
                    content.writeBytes(decoded);
                    content.write('\n');
                } catch (RuntimeException exception) {
                    if (PdfValidator.stops(exception)) {
                        throw exception;
                    }
                    issues.error(part, null, "A content stream cannot be decoded: " + exception.getMessage());
                    return;
                }
            }
            checkContent(content.toByteArray(), fonts, file.dictionary(resources != null ? resources.get("XObject") : null), part, issues);
        }
        PdfArray annotations = file.array(page.get("Annots"));
        for (PdfValue annotation : annotations != null ? annotations.items() : List.<PdfValue>of()) {
            PdfDictionary dictionary = file.dictionary(annotation);
            if (dictionary == null) {
                issues.error(part, null, "An /Annots entry is not a dictionary.");
                continue;
            }
            String subtype = file.name(dictionary.get("Subtype"));
            if (subtype == null) {
                issues.error(part, null, "An annotation has no /Subtype.");
            }
            PdfArray rect = file.array(dictionary.get("Rect"));
            if (rect == null || rect.items().size() != 4 || rect.items().stream().anyMatch(item -> number(file.resolve(item)) == null)) {
                issues.error(part, null, "An annotation (" + (subtype != null ? subtype : "?") + ") has no valid /Rect.");
            }
        }
    }

    private static void checkFont(PdfFile file, String name, PdfDictionary font, String part, IssueList issues) {
        if (font == null) {
            issues.error(part, null, "The font resource /" + name + " is not a dictionary.");
            return;
        }
        String subtype = file.name(font.get("Subtype"));
        String baseFont = file.name(font.get("BaseFont"));
        // C# interpolates a null string as empty.
        String shown = baseFont != null ? baseFont : "";
        switch (subtype != null ? subtype : "") {
            case "Type1", "MMType1", "TrueType" -> {
                boolean standard = "Type1".equals(subtype) && baseFont != null && STANDARD_FONTS.contains(baseFont);
                if (!standard) {
                    Double first = number(file.resolve(font.get("FirstChar")));
                    Double last = number(file.resolve(font.get("LastChar")));
                    PdfArray widths = file.array(font.get("Widths"));
                    if (first == null || last == null || widths == null) {
                        issues.error(part, null, "The font /" + name + " (" + shown + ") lacks /FirstChar, /LastChar or /Widths.");
                    } else if (widths.items().size() != (int) (last - first) + 1) {
                        issues.error(part, null, "The font /" + name + " (" + shown + ") has " + widths.items().size() + " widths for the codes "
                                + NetFormat.roundTrip(first) + "–" + NetFormat.roundTrip(last) + ".");
                    }
                    if (file.dictionary(font.get("FontDescriptor")) == null) {
                        issues.error(part, null, "The font /" + name + " (" + shown + ") has no /FontDescriptor.");
                    }
                }
            }
            case "Type0" -> {
                PdfArray descendants = file.array(font.get("DescendantFonts"));
                PdfDictionary descendant = descendants != null && descendants.items().size() == 1 ? file.dictionary(descendants.items().get(0)) : null;
                if (descendant == null) {
                    issues.error(part, null, "The composite font /" + name + " (" + shown + ") has no single /DescendantFonts entry.");
                } else if (file.dictionary(descendant.get("FontDescriptor")) == null) {
                    issues.error(part, null, "The descendant font of /" + name + " (" + shown + ") has no /FontDescriptor.");
                }
                if (font.get("Encoding") == null) {
                    issues.error(part, null, "The composite font /" + name + " (" + shown + ") has no /Encoding.");
                }
            }
            case "Type3" -> {
                if (font.get("CharProcs") == null || font.get("FontMatrix") == null) {
                    issues.error(part, null, "The Type 3 font /" + name + " lacks /CharProcs or /FontMatrix.");
                }
            }
            default -> issues.error(part, null, "The font /" + name + " has the unknown /Subtype " + (subtype != null ? subtype : "(none)") + ".");
        }
    }

    /** Tokenises the page content: operators, q/Q and BT/ET nesting, and the names Tf and Do use. */
    private static void checkContent(byte[] content, PdfDictionary fonts, PdfDictionary xObjects, String part, IssueList issues) {
        PdfLexer lexer = new PdfLexer(content);
        List<PdfToken> operands = new ArrayList<>();
        int saved = 0;
        boolean inText = false;
        int compatibility = 0;
        Set<String> reported = new HashSet<>();
        java.util.function.Consumer<String> report = message -> {
            if (reported.add(message)) {
                issues.error(part, null, message);
            }
        };
        try {
            while (true) {
                PdfToken token = lexer.next();
                if (token.kind() == PdfTokenKind.END_OF_FILE) {
                    break;
                }
                if (token.kind() != PdfTokenKind.KEYWORD) {
                    operands.add(token);
                    continue;
                }
                String op = token.text();
                int count = operands.size();
                switch (op) {
                    case "ID" -> {
                        // Inline image data runs to the EI that stands between white space.
                        int end = inlineImageEnd(content, token.end());
                        if (end < 0) {
                            report.accept("An inline image has no EI.");
                            return;
                        }
                        lexer.reset(end);
                    }
                    case "q" -> saved++;
                    case "Q" -> {
                        if (--saved < 0) {
                            report.accept("Q restores a graphics state that q never saved.");
                            saved = 0;
                        }
                    }
                    case "BT" -> {
                        if (inText) {
                            report.accept("BT opens a text object inside another one.");
                        }
                        inText = true;
                    }
                    case "ET" -> {
                        if (!inText) {
                            report.accept("ET closes a text object that BT never opened.");
                        }
                        inText = false;
                    }
                    case "BX" -> compatibility++;
                    case "EX" -> compatibility = Math.max(0, compatibility - 1);
                    default -> {
                        if (op.equals("Tf") && count >= 2 && operands.get(count - 2).kind() == PdfTokenKind.NAME) {
                            String font = operands.get(count - 2).text();
                            if (fonts == null || fonts.get(font) == null) {
                                report.accept("Tf selects the font /" + font + ", which the page resources do not hold.");
                            }
                        } else if (op.equals("Do") && count >= 1 && operands.get(count - 1).kind() == PdfTokenKind.NAME) {
                            String xObject = operands.get(count - 1).text();
                            if (xObjects == null || xObjects.get(xObject) == null) {
                                report.accept("Do paints the XObject /" + xObject + ", which the page resources do not hold.");
                            }
                        } else if (!OPERATORS.contains(op) && compatibility == 0) {
                            report.accept("The content uses the unknown operator '" + op + "'.");
                        }
                    }
                }
                operands.clear();
            }
        } catch (RuntimeException exception) {
            if (PdfValidator.stops(exception)) {
                throw exception;
            }
            report.accept("The content stream cannot be tokenised: " + exception.getMessage());
            return;
        }
        if (inText) {
            report.accept("A text object (BT) is not closed with ET.");
        }
        if (saved > 0) {
            issues.warning(part, null, saved + " graphics state(s) saved with q are not restored with Q.");
        }
    }

    private static int inlineImageEnd(byte[] content, int start) {
        for (int index = start; index + 2 < content.length; index++) {
            if (content[index] == 'E' && content[index + 1] == 'I' && PdfValidator.isWhite(content[index - 1])
                    && (index + 2 == content.length || PdfValidator.isWhite(content[index + 2]))) {
                return index + 2;
            }
        }
        return -1;
    }

    /** The object's syntax: header, value, endobj, and for a stream a /Length that lands on endstream. */
    private static void checkObject(byte[] data, PdfFile file, int number, int offset, Budget budget, IssueList issues) {
        String part = "object " + number;
        try {
            PdfObjectParser parser = new PdfObjectParser(new PdfLexer(data, offset));
            parser.advance();
            parser.advance();
            parser.advance();
            PdfValue value = parser.parseValue();
            if (value instanceof PdfDictionary dictionary && isKeyword(parser.peek(0), "stream")) {
                PdfToken keyword = parser.advance();
                int start = keyword.end() + (keyword.end() < data.length && data[keyword.end()] == '\r' ? 1 : 0);
                if (start < data.length && data[start] == '\n') {
                    start++;
                } else {
                    issues.warning(part, null, "The stream keyword is not followed by a line feed.");
                }
                Double length = number(file.resolve(dictionary.get("Length")));
                if (length == null || length < 0) {
                    issues.error(part, null, "The stream has no valid /Length.");
                    return;
                }
                long after = start + length.longValue();
                while (after < data.length && PdfValidator.isWhite(data[(int) after])) {
                    after++;
                }
                if (after + 9 > data.length || !Arrays.equals(data, (int) after, (int) after + 9, ENDSTREAM, 0, 9)) {
                    issues.error(part, null, "The stream's /Length " + NetFormat.roundTrip(length) + " does not end at 'endstream'.");
                    return;
                }
                PdfStreamValue stream = file.stream(new PdfReference(number));
                if (stream != null) {
                    try {
                        decode(file, stream, budget);
                    } catch (RuntimeException exception) {
                        if (PdfValidator.stops(exception)) {
                            throw exception;
                        }
                        issues.error(part, null, "The stream data cannot be decoded: " + exception.getMessage());
                    }
                }
                return;
            }
            if (!isKeyword(parser.peek(0), "endobj")) {
                issues.warning(part, null, "The object does not end with 'endobj'.");
            }
        } catch (RuntimeException exception) {
            if (PdfValidator.stops(exception)) {
                throw exception;
            }
            issues.error(part, null, "The object cannot be parsed: " + exception.getMessage());
        }
    }

    private static boolean isKeyword(PdfToken token, String text) {
        return token.kind() == PdfTokenKind.KEYWORD && text.equals(token.text());
    }

    private static Double number(PdfValue value) {
        return value instanceof PdfInteger integer ? Double.valueOf(integer.value()) : value instanceof PdfReal real ? Double.valueOf(real.value()) : null;
    }
}
