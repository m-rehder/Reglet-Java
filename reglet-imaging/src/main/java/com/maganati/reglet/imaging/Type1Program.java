package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.NetFormat;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** A Type 1 font (FontFile): the eexec-encrypted Private dictionary with Subrs and CharStrings. */
final class Type1Program extends FontProgram {
    private final List<byte[]> charStrings = new ArrayList<>();
    private final Map<String, Integer> names = new HashMap<>();
    private final Map<Integer, String> encoding = new HashMap<>();
    private final List<byte[]> subrs = new ArrayList<>();
    private int lenIV = 4;

    @Override int glyphCount() {
        return this.charStrings.size();
    }

    @Override Integer glyphOfName(String name) {
        return this.names.get(name);
    }

    @Override Integer glyphOfCode(int code) {
        var name = this.encoding.get(code);
        return name != null ? glyphOfName(name) : null;
    }

    static FontProgram load(byte[] data, int length1) {
        // A PFB file: segments of clear text and binary, each with a six-byte header.
        if ((data[0] & 0xFF) == 0x80) {
            var joined = new ByteArrayOutputStream();
            var firstLength = 0;
            var at = 0;
            while (at + 6 <= data.length && (data[at] & 0xFF) == 0x80 && ((data[at + 1] & 0xFF) == 1 || (data[at + 1] & 0xFF) == 2)) {
                var length = (int) Math.min((data[at + 2] & 0xFF) | (data[at + 3] & 0xFF) << 8 | (data[at + 4] & 0xFF) << 16 | (data[at + 5] & 0xFFL) << 24, data.length - at - 6);
                if ((data[at + 1] & 0xFF) == 1 && firstLength == 0) {
                    firstLength = length;
                }

                joined.write(data, at + 6, length);
                at += 6 + length;
            }

            data = joined.toByteArray();
            length1 = firstLength;
        }

        var text = new String(data, StandardCharsets.ISO_8859_1);
        var eexec = text.indexOf("eexec");
        if (eexec < 0) {
            return null;
        }

        var binaryStart = length1 > eexec && length1 < data.length ? length1 : eexec + 5;
        while (binaryStart < data.length && ((data[binaryStart] & 0xFF) == ' ' || (data[binaryStart] & 0xFF) == '\r' || (data[binaryStart] & 0xFF) == '\n' || (data[binaryStart] & 0xFF) == '\t')) {
            binaryStart++;
        }

        var program = new Type1Program();
        program.readClearText(text.substring(0, eexec));
        var encrypted = Arrays.copyOfRange(data, binaryStart, data.length);
        if (encrypted.length >= 4 && hex(encrypted[0]) >= 0 && hex(encrypted[1]) >= 0 && hex(encrypted[2]) >= 0 && hex(encrypted[3]) >= 0) {
            encrypted = fromHex(encrypted);
        }

        program.readPrivate(decrypt(encrypted, 55665, 4));

        // Subroutines are decrypted once; a glyph may call one thousands of times.
        for (var index = 0; index < program.subrs.size(); index++) {
            var subr = program.subrs.get(index);
            program.subrs.set(index, subr == null ? null : program.plain(subr));
        }

        return program.charStrings.size() == 0 ? null : program;
    }

    private static int hex(byte b) {
        return b < 0 ? -1 : Character.digit((char) b, 16);
    }

    private static byte[] fromHex(byte[] hex) {
        var output = new ByteArrayOutputStream(hex.length / 2);
        var high = -1;
        for (var b : hex) {
            var value = hex(b);
            if (value < 0) {
                continue;
            }

            if (high < 0) {
                high = value;
            } else {
                output.write(high << 4 | value);
                high = -1;
            }
        }

        return output.toByteArray();
    }

    static byte[] decrypt(byte[] data, int key, int skip) {
        var r = key;
        var output = new byte[Math.max(data.length - skip, 0)];
        for (var index = 0; index < data.length; index++) {
            var cipher = (data[index] & 0xFF);
            var plain = (byte) (cipher ^ (r >> 8));
            r = ((cipher + r) * 52845 + 22719) & 0xFFFF;
            if (index >= skip) {
                output[index - skip] = plain;
            }
        }

        return output;
    }

    /** The first of two characters from a position on, or -1. */
    private static int indexOf(String text, char a, char b, int from) {
        var first = text.indexOf(a, from);
        var second = text.indexOf(b, from);
        return first < 0 ? second : second < 0 ? first : Math.min(first, second);
    }

    private static List<String> words(String text) {
        return Arrays.stream(text.split("[ \\r\\n\\t]+")).filter(word -> !word.isEmpty()).toList();
    }

    private void readClearText(String text) {
        var matrix = text.indexOf("/FontMatrix");
        if (matrix >= 0) {
            var open = indexOf(text, '[', '{', matrix);
            var close = open < 0 ? -1 : indexOf(text, ']', '}', open);
            if (close > open) {
                var values = words(text.substring(open + 1, close)).stream().mapToDouble(part -> {
                    var value = NetFormat.tryParseDouble(part);
                    return value != null ? value : Double.NaN;
                }).toArray();
                if (values.length == 6 && Arrays.stream(values).allMatch(Double::isFinite) && Math.abs(values[0] * values[3] - values[1] * values[2]) > 1e-12) {
                    this.matrix = new Affine(values[0], values[1], values[2], values[3], values[4], values[5]);
                }
            }
        }

        var encoding = text.indexOf("/Encoding");
        if (encoding < 0) {
            return;
        }

        var rest = text.substring(encoding);
        if (rest.startsWith("/Encoding StandardEncoding")) {
            for (var code = 0; code < 256; code++) {
                if (!".notdef".equals(FontEncodings.STANDARD[code])) {
                    this.encoding.put(code, FontEncodings.STANDARD[code]);
                }
            }

            return;
        }

        // dup <code> /<name> put, up to the readonly def that ends the array.
        var end = rest.indexOf(" def");
        var tokens = words(end < 0 ? rest : rest.substring(0, end));
        for (var index = 0; index + 3 < tokens.size(); index++) {
            var code = "dup".equals(tokens.get(index)) ? integer(tokens.get(index + 1)) : null;
            if (code != null && code >= 0 && code < 256 && tokens.get(index + 2).startsWith("/") && "put".equals(tokens.get(index + 3))) {
                this.encoding.put(code, tokens.get(index + 2).substring(1));
            }
        }
    }

    private static Integer integer(String token) {
        try {
            return Integer.valueOf(token);
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** Reads /lenIV, /Subrs and /CharStrings from the decrypted Private part. */
    private void readPrivate(byte[] data) {
        var at = 0;
        var tokens = new ArrayList<String>();
        var section = 0; // 1: Subrs, 2: CharStrings
        while (at < data.length) {
            var b = (data[at] & 0xFF);
            if ((b == ' ' || b == '\r' || b == '\n' || b == '\t')) {
                at++;
                continue;
            }

            var start = at;
            while (at < data.length && !((data[at] & 0xFF) == ' ' || (data[at] & 0xFF) == '\r' || (data[at] & 0xFF) == '\n' || (data[at] & 0xFF) == '\t')) {
                at++;
            }

            var token = new String(data, start, at - start, StandardCharsets.ISO_8859_1);
            switch (token) {
                case "/Subrs":
                    section = 1;
                    break;
                case "/CharStrings":
                    section = 2;
                    break;
                default:
                    break;
            }

            var last = tokens.isEmpty() ? null : tokens.get(tokens.size() - 1);
            var number = "/lenIV".equals(last) ? integer(token) : null;
            if (number != null && number >= -1 && number <= 16) {
                this.lenIV = number;
            }

            // <length> RD <binary>: the binary follows one space after the RD token.
            var length = last != null && ("RD".equals(token) || "-|".equals(token)) ? integer(last) : null;
            if (length != null && length >= 0 && (long) at + 1 + length <= data.length) {
                var binary = Arrays.copyOfRange(data, at + 1, at + 1 + length);
                at += 1 + length;
                var before = tokens.size() >= 2 ? tokens.get(tokens.size() - 2) : "";
                var subr = section == 1 ? integer(before) : null;
                if (subr != null && subr >= 0 && subr < 65_536) {
                    while (this.subrs.size() <= subr) {
                        this.subrs.add(null);
                    }

                    this.subrs.set(subr, binary);
                } else if (section == 2 && before.startsWith("/") && this.charStrings.size() < MAX_GLYPHS) {
                    this.names.putIfAbsent(before.substring(1), this.charStrings.size());
                    this.charStrings.add(binary);
                }

                tokens.clear();
                continue;
            }

            tokens.add(token);
            if (tokens.size() > 8) {
                tokens.remove(0);
            }
        }
    }

    private byte[] plain(byte[] charString) {
        return this.lenIV < 0 ? charString : decrypt(charString, 4330, this.lenIV);
    }

    @Override RasterPath read(int glyph) {
        var builder = new OutlineBuilder();
        new Type1Interpreter(this, builder, 0).execute(plain(this.charStrings.get(glyph)), 0);
        builder.finish();
        return builder.path;
    }

    /** The Type 1 charstring machine (Adobe Type 1 Font Format, chapter 6) with flex and accented characters. */
    private static final class Type1Interpreter {
        private final Type1Program font;
        private final OutlineBuilder builder;
        private final int depth;

        Type1Interpreter(Type1Program font, OutlineBuilder builder, int depth) {
            this.font = font;
            this.builder = builder;
            this.depth = depth;
        }

        private final double[] stack = new double[24];
        private final Deque<Double> results = new ArrayDeque<>();
        private final List<Point> flex = new ArrayList<>();
        private int count;
        private boolean flexing;
        private boolean ended;
        private int operations;
        private Point flexOrigin;

        void execute(byte[] code, int level) {
            if (level > 10) {
                throw new FontDamageException();
            }

            var at = 0;
            while (at < code.length && !ended) {
                font.effort++;
                if (++operations > 100_000) {
                    throw new FontDamageException();
                }

                int v = (code[at++] & 0xFF);
                if (v >= 32) {
                    double value;
                    if (v <= 246) {
                        value = v - 139;
                    } else if (v <= 250) {
                        value = (v - 247) * 256 + Bytes.u8(code, at++) + 108;
                    } else if (v <= 254) {
                        value = -(v - 251) * 256 - Bytes.u8(code, at++) - 108;
                    } else {
                        value = (int) Bytes.u32(code, at);
                        at += 4;
                    }

                    push(value);
                    continue;
                }

                switch (v) {
                    case 13: // hsbw: side bearing and width; the glyph starts at the side bearing
                        builder.setPoint(builder.x() + arg(0), builder.y());
                        this.count = 0;
                        break;
                    case 9: // closepath
                        builder.finish();
                        this.count = 0;
                        break;
                    case 21: // rmoveto
                        moveBy(arg(0), arg(1));
                        break;
                    case 22: // hmoveto
                        moveBy(arg(0), 0);
                        break;
                    case 4: // vmoveto
                        moveBy(0, arg(0));
                        break;
                    case 5:
                        builder.lineBy(arg(0), arg(1));
                        this.count = 0;
                        break;
                    case 6:
                        builder.lineBy(arg(0), 0);
                        this.count = 0;
                        break;
                    case 7:
                        builder.lineBy(0, arg(0));
                        this.count = 0;
                        break;
                    case 8:
                        builder.curveBy(arg(0), arg(1), arg(2), arg(3), arg(4), arg(5));
                        this.count = 0;
                        break;
                    case 30: // vhcurveto
                        builder.curveBy(0, arg(0), arg(1), arg(2), arg(3), 0);
                        this.count = 0;
                        break;
                    case 31: // hvcurveto
                        builder.curveBy(arg(0), 0, arg(1), arg(2), 0, arg(3));
                        this.count = 0;
                        break;
                    case 10: // callsubr
                        var index = this.count > 0 ? (int) stack[--this.count] : -1;
                        var subr = index < 0 || index >= font.subrs.size() ? null : font.subrs.get(index);
                        if (subr == null) {
                            throw new FontDamageException();
                        }

                        execute(subr, level + 1);
                        break;
                    case 11: // return
                        return;
                    case 14: // endchar
                        builder.finish();
                        ended = true;
                        return;
                    case 12:
                        escape(Bytes.u8(code, at++));
                        break;
                    default: // hstem, vstem and the rest only hint
                        this.count = 0;
                        break;
                }
            }
        }

        private void push(double value) {
            if (this.count >= stack.length) {
                throw new FontDamageException();
            }

            stack[this.count++] = value;
        }

        private double arg(int index) {
            return index < this.count ? stack[index] : 0;
        }

        private void moveBy(double dx, double dy) {
            if (flexing) {
                // Inside flex the moves collect the curve points.
                builder.setPoint(builder.x() + dx, builder.y() + dy);
                flex.add(new Point(builder.x(), builder.y()));
            } else {
                builder.moveBy(dx, dy);
            }

            this.count = 0;
        }

        private void escape(int op) {
            switch (op) {
                case 6: // seac: asb adx ady bchar achar
                    var asb = arg(0);
                    var adx = arg(1);
                    var ady = arg(2);
                    var baseCode = (int) arg(3);
                    var accentCode = (int) arg(4);
                    this.count = 0;
                    if (depth == 0 && (baseCode >= 0 && baseCode < 256) && (accentCode >= 0 && accentCode < 256)) {
                        builder.finish();
                        var baseGlyph = font.glyphOfName(FontEncodings.STANDARD[baseCode]);
                        if (baseGlyph != null) {
                            new Type1Interpreter(font, builder.nested(0, 0), 1).execute(font.plain(font.charStrings.get(baseGlyph)), 0);
                        }

                        var accentGlyph = font.glyphOfName(FontEncodings.STANDARD[accentCode]);
                        if (accentGlyph != null) {
                            // As FreeType places it: the accent's own side bearing applies from adx - asb.
                            new Type1Interpreter(font, builder.nested(adx - asb, ady), 1)
                                .execute(font.plain(font.charStrings.get(accentGlyph)), 0);
                        }
                    }

                    ended = true;
                    break;
                case 7: // sbw
                    builder.setPoint(builder.x() + arg(0), builder.y() + arg(1));
                    this.count = 0;
                    break;
                case 12: // div
                    if (this.count >= 2) {
                        var divisor = stack[--this.count];
                        stack[this.count - 1] = divisor == 0 ? 0 : stack[this.count - 1] / divisor;
                    }

                    break;
                case 16: // callothersubr: flex (0, 1, 2), hint replacement (3) and the rest
                    var other = this.count > 0 ? (int) stack[--this.count] : -1;
                    var arguments = this.count > 0 ? Math.min((int) stack[--this.count], this.count) : 0;
                    var values = Arrays.copyOfRange(stack, this.count - arguments, this.count);
                    this.count -= arguments;
                    switch (other) {
                        case 1:
                            flexing = true;
                            flex.clear();
                            flexOrigin = new Point(builder.x(), builder.y());
                            break;
                        case 0:
                            // A reference point, then the two curves' control and end points.
                            if (flexing && flex.size() >= 7) {
                                draw(flex, 1);
                                draw(flex, 4);
                            }

                            flexing = false;
                            break;
                        default:
                            break;
                    }

                    for (var index = values.length - 1; index >= 0; index--) {
                        results.push(values[index]);
                    }

                    break;
                case 17: // pop
                    push(results.size() > 0 ? results.pop() : 0);
                    break;
                default: // dotsection, vstem3, hstem3, setcurrentpoint (the point is kept already)
                    this.count = 0;
                    break;
            }
        }

        /** One flex curve from three collected points, drawn from where the flex began. */
        private void draw(List<Point> points, int first) {
            var start = first == 1 ? flexOrigin : points.get(first - 1);
            var c1 = points.get(first);
            var c2 = points.get(first + 1);
            var end = points.get(first + 2);
            builder.setPoint(start.x(), start.y());
            builder.curveBy(c1.x() - start.x(), c1.y() - start.y(), c2.x() - c1.x(), c2.y() - c1.y(), end.x() - c2.x(), end.y() - c2.y());
        }
    }
}
