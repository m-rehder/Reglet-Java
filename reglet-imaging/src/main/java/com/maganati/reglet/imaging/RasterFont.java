package com.maganati.reglet.imaging;

import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfFontDecoder;
import com.maganati.reglet.pdf.internal.PdfFontMetrics;
import com.maganati.reglet.pdf.internal.PdfGlyphNames;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfLexer;
import com.maganati.reglet.pdf.internal.PdfObjectParser;
import com.maganati.reglet.pdf.internal.PdfStandardFontMetrics;
import com.maganati.reglet.pdf.internal.PdfStandardFonts;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfToUnicodeMap;
import com.maganati.reglet.pdf.internal.PdfTokenKind;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * A PDF font as the rasterizer draws it: how a string splits into codes, the width of each, and the glyph outline a code
 * shows, from the embedded program (TrueType, CFF, Type 1), from an installed font that stands in for one that is not
 * embedded, or from a Type 3 glyph procedure.
 */
final class RasterFont {
    private static final int MAX_CID_MAPPINGS = 65_536;

    /** Real CMaps have a handful of code space ranges; each code is matched against all of them. */
    private static final int MAX_CODESPACE_RANGES = 256;

    private static final List<String> SANS =
        List.of("Helvetica", "Arial", "Liberation Sans", "Arimo", "Nimbus Sans", "Nimbus Sans L", "DejaVu Sans", "Noto Sans");
    private static final List<String> SERIF =
        List.of("Times", "Times New Roman", "Liberation Serif", "Tinos", "Nimbus Roman", "DejaVu Serif", "Noto Serif");
    private static final List<String> MONO =
        List.of("Courier", "Courier New", "Liberation Mono", "Cousine", "Nimbus Mono PS", "DejaVu Sans Mono", "Noto Sans Mono");

    /** A code of a string: the code, its CID (composite fonts) and whether word spacing applies. */
    record Code(int code, int cid, boolean space) {}

    /** The outline of a code and the matrix from its units to text space. */
    record Glyph(RasterPath outline, Affine matrix) {}

    /** Codes of a number of bytes from one to another, and the CID of the first. */
    private record Range(int length, long low, long high, int cid) {}

    private final List<Range> codespace = new ArrayList<>();
    private final List<Range> cidRanges = new ArrayList<>();
    private final Map<Long, Glyph> glyphs = new HashMap<>();
    private Range[][] cidsByLength;
    private Range[][] codespaceByLength;
    private final String[] names = new String[256];
    private IntFunction<Double> widths = code -> null;
    private PdfFontMetrics standard;
    private FontProgram program;
    private byte[] cidToGid;
    private TrueTypeProgram substitute;
    private TrueTypeFont substituteFont;
    private boolean substituteEmbeddable;
    private boolean syntheticItalic;
    private PdfToUnicodeMap toUnicode;
    private boolean composite;

    boolean vertical;

    /** The vertical origin and advance of a vertical font ({@code /DW2}, glyph units). */
    double verticalOrigin = 880;
    double verticalAdvance = -1000;

    /** A Type 3 font: its glyph procedures, resources and matrix. */
    PdfDictionary charProcs;
    PdfDictionary resources;
    Affine fontMatrix = new Affine(0.001, 0, 0, 0.001, 0, 0);

    /** Why the font's text cannot be drawn, or null. */
    String problem;

    /** Whether a stand-in font lacked a character it was asked for. */
    boolean missing;

    /** A note on how the font is drawn (a stand-in for a damaged program), or null. */
    String note;

    private RasterFont() {}

    static RasterFont broken(String problem) {
        var font = new RasterFont();
        font.problem = problem;
        return font;
    }

    /** The operators, points and components the font's programs have read: the page's work counts them. */
    long effort() {
        return (program == null ? 0 : program.effort) + (substitute == null ? 0 : substitute.effort);
    }

    static RasterFont load(PdfFile file, PdfDictionary font, FontCache cache) {
        var result = new RasterFont();
        var subtype = file.name(font.get("Subtype"));
        var baseName = file.name(font.get("BaseFont"));
        var baseFont = baseName == null ? "" : baseName;
        var descriptor = file.dictionary(font.get("FontDescriptor"));
        var map = file.stream(font.get("ToUnicode"));
        if (map != null) {
            result.toUnicode = PdfToUnicodeMap.parse(new String(cache.decode(map), StandardCharsets.ISO_8859_1));
        }

        if ("Type3".equals(subtype)) {
            result.charProcs = file.dictionary(font.get("CharProcs"));
            result.resources = file.dictionary(font.get("Resources"));
            var m = numbers(file, font.get("FontMatrix"), 6);
            if (m != null && Math.abs(m[0] * m[3] - m[1] * m[2]) > 1e-12) {
                result.fontMatrix = new Affine(m[0], m[1], m[2], m[3], m[4], m[5]);
            }

            result.readEncoding(file, font, null);
            result.widths = PdfFontDecoder.simpleWidths(file, font);
            return result;
        }

        if ("Type0".equals(subtype)) {
            result.composite = true;
            var descendants = file.array(font.get("DescendantFonts"));
            var descendant = descendants == null || descendants.items().isEmpty() ? null : file.dictionary(descendants.items().get(0));
            result.readCMap(file, font.get("Encoding"), cache);
            result.widths = PdfFontDecoder.cidWidths(file, font);
            if (descendant != null) {
                descriptor = file.dictionary(descendant.get("FontDescriptor"));
                var metrics = numbers(file, descendant.get("DW2"), 2);
                if (metrics != null) {
                    result.verticalOrigin = metrics[0];
                    result.verticalAdvance = metrics[1];
                }

                var gids = file.stream(descendant.get("CIDToGIDMap"));
                if (gids != null) {
                    result.cidToGid = cache.decode(gids);
                }
            }
        } else {
            var flags = flags(file, descriptor);
            var symbolic = (flags & 4) != 0 && (flags & 32) == 0;
            result.readEncoding(file, font, symbolic ? null : FontEncodings.STANDARD);
            result.widths = PdfFontDecoder.simpleWidths(file, font);
            result.standard = new PdfStandardFontMetrics(PdfStandardFonts.resolve(baseFont, contains(baseFont, "bold"), contains(baseFont, "italic") || contains(baseFont, "oblique")));
        }

        // The embedded program, else an installed font of the same family or class.
        var embedded = false;
        if (descriptor != null) {
            for (var key : new String[] {"FontFile2", "FontFile3", "FontFile"}) {
                var stream = file.stream(descriptor.get(key));
                if (stream != null) {
                    embedded = true;
                    var length1 = file.integer(stream.dictionary().get("Length1"));
                    result.program = cache.program(stream, length1 == null ? 0 : Math.clamp(length1, 0, Integer.MAX_VALUE));
                    break;
                }
            }
        }

        if (result.program == null) {
            result.chooseStandIn(file, cache, baseFont, descriptor);
            if (result.substitute == null) {
                result.problem = embedded
                    ? "PDF raster: text in an embedded font that cannot be read is left out; no installed font stands in."
                    : "PDF raster: text in a font that is not embedded is left out; no installed font stands in.";
            } else if (embedded) {
                result.note = "PDF raster: an embedded font that cannot be read is drawn with an installed font.";
            }
        }

        return result;
    }

    private static long flags(PdfFile file, PdfDictionary descriptor) {
        var flags = descriptor == null ? null : file.integer(descriptor.get("Flags"));
        return flags == null ? 0 : flags;
    }

    /** An array of so many finite numbers, or null. */
    private static double[] numbers(PdfFile file, PdfValue value, int count) {
        var array = file.array(value);
        if (array == null || array.items().size() != count) {
            return null;
        }

        var numbers = new double[count];
        for (var index = 0; index < count; index++) {
            var number = file.number(array.items().get(index));
            if (number == null || !Double.isFinite(number)) {
                return null;
            }

            numbers[index] = number;
        }

        return numbers;
    }

    /** The codes of a string. */
    List<Code> codes(byte[] bytes) {
        var codes = new ArrayList<Code>(bytes.length);
        if (!composite) {
            for (var b : bytes) {
                codes.add(new Code(b & 0xFF, b & 0xFF, b == 32));
            }

            return codes;
        }

        for (var at = 0; at < bytes.length;) {
            var length = codeLength(bytes, at);
            var code = number(bytes, at, length);
            at += length;
            codes.add(new Code((int) code, cid(code, length), length == 1 && code == 32));
        }

        return codes;
    }

    /** The advance of a code in text space (1 = the font size). */
    double width(int code, int cid) {
        if (charProcs != null) {
            var width = widths.apply(code);
            return width == null ? 0 : width * fontMatrix.a();
        }

        var width = widths.apply(composite ? cid : code);
        if (width == null && standard != null) {
            var point = codePoint(code);
            if (point != null) {
                width = standard.width(point);
            }
        }

        return (width == null ? 500 : width) / 1000;
    }

    /**
     * The TrueType program XPS text can embed: the PDF's own, or an installed font standing in that allows embedding (then
     * subset when written); null for other fonts, which XPS draws as outlines.
     */
    XpsFont embeddable() {
        if (program != null) {
            return program instanceof TrueTypeProgram own ? new XpsFont(own.data(), null, false) : null;
        }

        return substitute != null && substituteEmbeddable ? new XpsFont(substituteFont.data(), substituteFont, syntheticItalic) : null;
    }

    /** The glyph of {@link #embeddable} a code shows, or null when there is none to draw. */
    Integer glyphIndex(int code, int cid) {
        if (program instanceof TrueTypeProgram own) {
            var index = composite ? Integer.valueOf(compositeGlyph(cid)) : simpleGlyph(code);
            return index != null && index >= 0 && index < own.glyphCount() ? index : null;
        }

        var glyph = standInGlyph(code);
        return glyph == 0 ? null : glyph;
    }

    /** The stand-in's glyph for a code; one for a character it lacks (or a CID with no known character) is 0 and reported. */
    private int standInGlyph(int code) {
        var point = codePoint(code);
        var glyph = point == null || substituteFont == null ? 0 : substituteFont.glyphId(point);
        if (glyph == 0) {
            reportMissing(point);
        }

        return glyph;
    }

    private void reportMissing(Integer point) {
        missing |= point == null || !NetChar.isWhiteSpace((char) Math.min(point, 0xFFFF));
    }

    /** How much a glyph of {@link #embeddable} is stretched across: a stand-in to the width the PDF gives, as drawn. */
    double stretch(int code, int cid, int glyph) {
        if (program != null || substitute == null) {
            return 1;
        }

        var advance = substituteFont.advanceWidth(glyph) * substitute.matrix.a();
        var width = width(code, cid);
        return advance > 0 && width > 0 ? Math.clamp(width / advance, 0.25, 4) : 1;
    }

    /** The text a code stands for (ToUnicode, else its glyph name), empty when unknown. */
    String text(int code) {
        var text = toUnicode == null ? null : toUnicode.get(code);
        if (text != null) {
            return text;
        }

        var point = codePoint(code);
        return point != null && point >= 0 && point <= 0x10FFFF && (point < 0xD800 || point > 0xDFFF) ? Character.toString(point) : "";
    }

    /** The glyph name a code has in a simple font (Type 3 procedures are found by it). */
    String name(int code) {
        return code >= 0 && code < 256 ? names[code] : null;
    }

    /** The outline of a code, or null for nothing to draw. */
    Glyph glyph(int code, int cid) {
        var key = (long) code << 32 | cid & 0xFFFFFFFFL;
        if (!glyphs.containsKey(key)) {
            glyphs.put(key, findGlyph(code, cid));
        }

        return glyphs.get(key);
    }

    private Glyph findGlyph(int code, int cid) {
        if (program != null) {
            var glyph = composite ? Integer.valueOf(compositeGlyph(cid)) : simpleGlyph(code);
            var outline = glyph == null ? null : program.outline(glyph);
            return outline == null ? null : new Glyph(outline, program.matrixOf(glyph));
        }

        if (substitute == null) {
            return null;
        }

        var glyph = standInGlyph(code);
        if (glyph == 0) {
            return null;
        }

        var shape = substitute.outline(glyph);
        if (shape == null) {
            reportMissing(codePoint(code));
            return null;
        }

        // The installed font is stretched to the widths the PDF gives (as poppler does), and slanted for a missing italic.
        var matrix = new Affine(stretch(code, cid, glyph), 0, 0, 1, 0, 0).after(substitute.matrix);
        return new Glyph(shape, syntheticItalic ? new Affine(1, 0, 0.2, 1, 0, 0).after(matrix) : matrix);
    }

    private int compositeGlyph(int cid) {
        if (program instanceof CffProgram) {
            return program.glyphOfCid(cid);
        }

        if (cidToGid == null) {
            return cid;
        }

        return 2L * cid + 1 < cidToGid.length ? (cidToGid[2 * cid] & 0xFF) << 8 | cidToGid[2 * cid + 1] & 0xFF : 0;
    }

    private Integer simpleGlyph(int code) {
        var name = name(code);
        if (!(program instanceof TrueTypeProgram trueType)) {
            var glyph = name == null ? null : program.glyphOfName(name);
            glyph = glyph != null ? glyph : program.glyphOfCode(code);
            return glyph == null && program instanceof CffProgram ? Integer.valueOf(program.glyphOfCid(code)) : glyph;
        }

        // ISO 32000-1, 9.6.6.4, with the fallbacks viewers use for symbolic and cmap-less subsets.
        Integer glyph = null;
        if (name != null) {
            var point = codePointOf(name);
            if (point != null) {
                glyph = firstOf(trueType, 3, 1, point, 3, 10, point);
            }

            var mac = glyph == null && trueType.hasCmap(1, 0) ? Arrays.asList(FontEncodings.MAC_ROMAN).indexOf(name) : -1;
            if (mac >= 0) {
                glyph = trueType.lookup(1, 0, mac);
            }

            if (glyph == null) {
                glyph = trueType.glyphOfName(name);
            }
        }

        if (glyph == null && trueType.hasCmap(3, 0)) {
            glyph = firstOf(trueType, 3, 0, code, 3, 0, 0xF000 + code, 3, 0, 0xF100 + code, 3, 0, 0xF200 + code);
        }

        if (glyph == null) {
            glyph = firstOf(trueType, 1, 0, code, 3, 1, code, 3, 10, code);
        }

        if (glyph == null && !trueType.hasCmap(3, 0) && !trueType.hasCmap(3, 1) && !trueType.hasCmap(3, 10) && !trueType.hasCmap(1, 0)) {
            glyph = code;
        }

        return glyph;
    }

    /** The first glyph found by lookups given as platform, encoding and code in turn. */
    private static Integer firstOf(TrueTypeProgram program, int... lookups) {
        for (var index = 0; index < lookups.length; index += 3) {
            var glyph = program.lookup(lookups[index], lookups[index + 1], lookups[index + 2]);
            if (glyph != null) {
                return glyph;
            }
        }

        return null;
    }

    /** The character a code stands for: from ToUnicode, else from its glyph name. */
    private Integer codePoint(int code) {
        var text = toUnicode == null ? null : toUnicode.get(code);
        if (text != null && !text.isEmpty()) {
            var point = firstCharacter(text);
            return point != null && point == 0xFFFD ? null : point;
        }

        var name = name(code);
        return name == null ? null : codePointOf(name);
    }

    private static Integer codePointOf(String name) {
        var point = FontEncodings.CODE_POINTS.get(name);
        if (point != null) {
            return point;
        }

        var text = PdfGlyphNames.toUnicode(name);
        return text == null || text.isEmpty() ? null : firstCharacter(text);
    }

    /** The first character of a text; a lone surrogate (from a damaged map) is none. */
    private static Integer firstCharacter(String text) {
        var point = text.codePointAt(0);
        return point >= 0xD800 && point <= 0xDFFF ? null : point;
    }

    private static boolean contains(String text, String lowerCase) {
        return text.toLowerCase(Locale.ROOT).contains(lowerCase);
    }

    /** The glyph names of a simple font: a base encoding (the given table without one, null for the font's own) with {@code /Differences}. */
    private void readEncoding(PdfFile file, PdfDictionary font, String[] defaultTable) {
        var encoding = font.get("Encoding");
        var dictionary = file.dictionary(encoding);
        var baseName = file.name(encoding);
        if (baseName == null && dictionary != null) {
            baseName = file.name(dictionary.get("BaseEncoding"));
        }

        var table = switch (baseName == null ? "" : baseName) {
            case "WinAnsiEncoding" -> FontEncodings.WIN_ANSI;
            case "MacRomanEncoding" -> FontEncodings.MAC_ROMAN;
            case "StandardEncoding" -> FontEncodings.STANDARD;
            default -> defaultTable;
        };
        if (table != null) {
            for (var code = 0; code < 256; code++) {
                names[code] = ".notdef".equals(table[code]) ? null : table[code];
            }
        }

        var differences = dictionary == null ? null : file.array(dictionary.get("Differences"));
        if (differences == null) {
            return;
        }

        var code = 0;
        for (var item : differences.items().subList(0, Math.min(differences.items().size(), 4096))) {
            var number = file.integer(item);
            var name = file.name(item);
            if (number != null) {
                code = Math.clamp(number, 0, 256);
            } else if (name != null && code < 256) {
                names[code++] = name;
            }
        }
    }

    /** The CMap of a composite font: Identity-H/V, or an embedded CMap's code space and CID mappings. */
    private void readCMap(PdfFile file, PdfValue encoding, FontCache cache) {
        var name = file.name(encoding);
        if (name != null) {
            vertical = name.endsWith("-V");
            if (!"Identity-H".equals(name) && !"Identity-V".equals(name)) {
                note = "PDF raster: text in a predefined CMap other than Identity is read as two-byte codes.";
            }

            return;
        }

        var stream = file.stream(encoding);
        if (stream == null) {
            return;
        }

        var mode = file.integer(stream.dictionary().get("WMode"));
        vertical = mode != null && mode == 1;
        var parser = new PdfObjectParser(new PdfLexer(cache.decode(stream)));
        var operands = new ArrayList<PdfValue>();
        while (parser.peek(0).kind() != PdfTokenKind.END_OF_FILE && cidRanges.size() < MAX_CID_MAPPINGS) {
            if (parser.peek(0).kind() != PdfTokenKind.KEYWORD) {
                operands.add(parser.parseValue());
                if (operands.size() > 3 * MAX_CID_MAPPINGS) {
                    break;
                }

                continue;
            }

            switch (parser.advance().text()) {
                case "endcodespacerange" -> {
                    for (var index = 0; index + 1 < operands.size(); index += 2) {
                        var low = code(operands.get(index));
                        if (low != null && operands.get(index + 1) instanceof PdfString high && high.bytes().length == low.length && codespace.size() < MAX_CODESPACE_RANGES) {
                            codespace.add(new Range(low.length, number(low, 0, low.length), number(high.bytes(), 0, low.length), 0));
                        }
                    }
                }
                case "endcidrange" -> {
                    for (var index = 0; index + 2 < operands.size(); index += 3) {
                        var low = code(operands.get(index));
                        if (low != null && operands.get(index + 1) instanceof PdfString high && operands.get(index + 2) instanceof PdfInteger cid
                            && cid.value() >= 0 && cid.value() < 65_536) {
                            cidRanges.add(new Range(low.length, number(low, 0, low.length), number(high.bytes(), 0, high.bytes().length), (int) cid.value()));
                        }
                    }
                }
                case "endcidchar" -> {
                    for (var index = 0; index + 1 < operands.size(); index += 2) {
                        var bytes = code(operands.get(index));
                        if (bytes != null && operands.get(index + 1) instanceof PdfInteger cid && cid.value() >= 0 && cid.value() < 65_536) {
                            var value = number(bytes, 0, bytes.length);
                            cidRanges.add(new Range(bytes.length, value, value, (int) cid.value()));
                        }
                    }
                }
                default -> { }
            }

            operands.clear();
        }
    }

    /** A code of one to four bytes, or null. */
    private static byte[] code(PdfValue value) {
        return value instanceof PdfString text && text.bytes().length >= 1 && text.bytes().length <= 4 ? text.bytes() : null;
    }

    /** Bytes as an unsigned 32-bit number (of more than four the last count). */
    private static long number(byte[] bytes, int start, int length) {
        var value = 0L;
        for (var index = start; index < start + length; index++) {
            value = (value << 8 | bytes[index] & 0xFF) & 0xFFFFFFFFL;
        }

        return value;
    }

    /** The bytes of the next code: the shortest sequence that lies in a code space range (two bytes without one). */
    private int codeLength(byte[] bytes, int at) {
        if (codespace.isEmpty()) {
            return Math.min(2, bytes.length - at);
        }

        if (codespaceByLength == null) {
            codespaceByLength = byLength(codespace);
        }

        for (var length = 1; length <= 4 && at + length <= bytes.length; length++) {
            if (find(codespaceByLength[length], number(bytes, at, length)) != null) {
                return length;
            }
        }

        // Not in any range: as many bytes as the shortest range takes (ISO 32000-1, 9.7.6.3).
        var shortest = codespace.stream().mapToInt(Range::length).min().getAsInt();
        return Math.min(shortest, bytes.length - at);
    }

    /** Ranges by code length, each list sorted by the first code. */
    private static Range[][] byLength(List<Range> ranges) {
        var sorted = new Range[5][];
        for (var length = 0; length < sorted.length; length++) {
            var size = length;
            sorted[length] = ranges.stream().filter(range -> range.length == size).sorted(Comparator.comparingLong(Range::low)).toArray(Range[]::new);
        }

        return sorted;
    }

    /** The last range that starts at or before the code, if it holds it. */
    private static Range find(Range[] ranges, long code) {
        var from = 0;
        var to = ranges.length;
        while (from < to) {
            var middle = (from + to) / 2;
            if (ranges[middle].low <= code) {
                from = middle + 1;
            } else {
                to = middle;
            }
        }

        return from > 0 && code <= ranges[from - 1].high ? ranges[from - 1] : null;
    }

    /** The CID of a code; CIDs are 16-bit, anything beyond is CID 0. */
    private int cid(long code, int length) {
        var cid = code;
        if (!cidRanges.isEmpty()) {
            if (cidsByLength == null) {
                cidsByLength = byLength(cidRanges);
            }

            var range = find(cidsByLength[length], code);
            cid = range == null ? 0 : range.cid + code - range.low;
        }

        return cid <= 0xFFFF ? (int) cid : 0;
    }

    /** An installed font for one that is not embedded: the same family, else one of its class. */
    private void chooseStandIn(PdfFile file, FontCache cache, String baseFont, PdfDictionary descriptor) {
        var name = baseFont.length() > 7 && baseFont.charAt(6) == '+' ? baseFont.substring(7) : baseFont;
        var family = name.split("[-,]", -1)[0];
        var flags = flags(file, descriptor);
        var weight = descriptor == null ? null : file.number(descriptor.get("FontWeight"));
        var angle = descriptor == null ? null : file.number(descriptor.get("ItalicAngle"));
        var bold = contains(name, "bold") || contains(name, "black") || contains(name, "heavy") || weight != null && weight >= 600 || (flags & 0x40000) != 0;
        var italic = contains(name, "italic") || contains(name, "oblique") || angle != null && (angle < 0 || angle > 0) || (flags & 64) != 0;

        var candidates = new ArrayList<>(List.of(family, spaced(family)));
        var lower = family.toLowerCase(Locale.ROOT);
        if (lower.startsWith("helvetica") || lower.startsWith("arial")) {
            candidates.addAll(SANS);
        } else if (lower.startsWith("times")) {
            candidates.addAll(SERIF);
        } else if (lower.startsWith("courier")) {
            candidates.addAll(MONO);
        } else if ("ZapfDingbats".equals(family)) {
            candidates.add("Zapf Dingbats");
        } else if (!"Symbol".equals(family)) {
            candidates.addAll((flags & 1) != 0 ? MONO : (flags & 2) != 0 ? SERIF : SANS);
        }

        for (var candidate : candidates) {
            var match = candidate.isEmpty() ? null : cache.fonts.match(candidate, bold, italic);
            var found = match == null ? null : cache.standIn(match.face());
            if (found != null) {
                substitute = found;
                substituteFont = match.face().font();
                substituteEmbeddable = match.face().canEmbed();
                syntheticItalic = match.syntheticItalic();
                return;
            }
        }
    }

    /** "TimesNewRoman" as "Times New Roman". */
    private static String spaced(String name) {
        var builder = new StringBuilder(name.length() + 4);
        for (var index = 0; index < name.length(); index++) {
            if (index > 0 && Character.isUpperCase(name.charAt(index)) && Character.isLowerCase(name.charAt(index - 1))) {
                builder.append(' ');
            }

            builder.append(name.charAt(index));
        }

        return builder.toString();
    }
}
