package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import com.maganati.reglet.internal.NetFormat;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleBinaryOperator;

/** A CFF font (Type 2 charstrings): name-keyed with a charset and encoding, or CID-keyed with font dicts. */
final class CffProgram extends FontProgram {
    private final byte[] data;
    private final List<ByteRange> charStrings;
    private final List<ByteRange> globalSubrs;
    private final List<List<ByteRange>> localSubrs;
    private final byte[] fontDicts;
    private final int[] charset;
    private final boolean cid;
    private final Map<Integer, Integer> encoding = new HashMap<>();
    private Map<String, Integer> names;
    private Map<Integer, Integer> cids;
    private Affine[] fdMatrices = {};
    private final List<ByteRange> strings;

    private CffProgram(byte[] data, List<ByteRange> charStrings, List<ByteRange> globalSubrs, List<List<ByteRange>> localSubrs,
        byte[] fontDicts, int[] charset, boolean cid, List<ByteRange> strings) {
        this.data = data;
        this.charStrings = charStrings;
        this.globalSubrs = globalSubrs;
        this.localSubrs = localSubrs;
        this.fontDicts = fontDicts;
        this.charset = charset;
        this.cid = cid;
        this.strings = strings;
    }

    @Override int glyphCount() {
        return this.charStrings.size();
    }

    static FontProgram load(byte[] data, int start, int end) {
        if (end > data.length || end - start < 4) {
            return null;
        }

        var header = Bytes.u8(data, start + 2);
        var tops = index(data, index(data, start + header, end).end, end);
        var strings = index(data, tops.end, end);
        var globalSubrs = index(data, strings.end, end);
        if (tops.items.isEmpty()) {
            return null;
        }

        var top = dict(data, tops.items.get(0).start(), tops.items.get(0).end());
        var charStringsAt = top.get(17);
        if (charStringsAt == null || charStringsAt.length == 0) {
            return null;
        }

        var charStrings = index(data, start + (int) charStringsAt[0], end).items;
        if (charStrings.isEmpty() || charStrings.size() > MAX_GLYPHS) {
            return null;
        }

        var cid = top.containsKey(1230);
        var localSubrs = new ArrayList<List<ByteRange>>();
        var fdMatrices = new ArrayList<Affine>();
        var fontDicts = new byte[charStrings.size()];
        var fdArrayAt = top.get(1236);
        if (cid && fdArrayAt != null && fdArrayAt.length > 0) {
            // Font dicts may share a Private dict: its subroutines are read once.
            var fds = index(data, start + (int) fdArrayAt[0], end).items;
            var shared = new HashMap<ByteRange, List<ByteRange>>();
            for (var fd : fds.subList(0, Math.min(fds.size(), 256))) {
                var dict = dict(data, fd.start(), fd.end());
                var at = dict.get(18);
                var key = at != null && at.length >= 2 ? new ByteRange((int) at[0], (int) at[1]) : new ByteRange(-1, -1);
                var subrs = shared.get(key);
                if (subrs == null) {
                    subrs = subrs(data, start, end, dict);
                    shared.put(key, subrs);
                }

                localSubrs.add(subrs);
                fdMatrices.add(matrixOf(dict.get(1207)));
            }

            var fdSelectAt = top.get(1237);
            if (fdSelectAt != null && fdSelectAt.length > 0) {
                readFdSelect(data, start + (int) fdSelectAt[0], fontDicts, localSubrs.size());
            }
        } else {
            localSubrs.add(subrs(data, start, end, top));
        }

        var charset = readCharset(data, start, first(top.get(15)), charStrings.size());
        var program = new CffProgram(data, charStrings, globalSubrs.items, localSubrs, fontDicts, charset, cid, strings.items);
        var topMatrix = matrixOf(top.get(1207));
        if (topMatrix != null) {
            program.matrix = topMatrix;
        }

        // A font dict's matrix applies before the top one (as FreeType reads CID fonts); without a top one it stands alone.
        var outer = topMatrix != null ? topMatrix : Affine.IDENTITY;
        program.fdMatrices = fdMatrices.stream().map(own -> own != null ? outer.after(own) : null).toArray(Affine[]::new);

        if (!cid) {
            program.readEncoding(start, first(top.get(16)));
        }

        return program;
    }

    /** The first operand, 0 without one. */
    private static int first(double[] operands) {
        return operands != null && operands.length > 0 ? (int) operands[0] : 0;
    }

    private static Affine matrixOf(double[] m) {
        return m != null && m.length == 6 && Arrays.stream(m).allMatch(Double::isFinite) && Math.abs(m[0] * m[3] - m[1] * m[2]) > 1e-12 ? new Affine(m[0], m[1], m[2], m[3], m[4], m[5]) : null;
    }

    @Override Affine matrixOf(int glyph) {
        if (glyph < 0 || glyph >= this.fontDicts.length || this.fdMatrices.length == 0) {
            return this.matrix;
        }

        var own = this.fdMatrices[Math.min(this.fontDicts[glyph] & 0xFF, this.fdMatrices.length - 1)];
        return own != null ? own : this.matrix;
    }

    private static List<ByteRange> subrs(byte[] data, int start, int end, Map<Integer, double[]> fontDict) {
        var privateAt = fontDict.get(18);
        if (privateAt == null || privateAt.length < 2) {
            return List.of();
        }

        var size = (int) privateAt[0];
        var offset = (int) privateAt[1];
        if (size < 0 || offset < 0 || start + offset + size > end) {
            return List.of();
        }

        var privateDict = dict(data, start + offset, start + offset + size);
        var subrsAt = privateDict.get(19);
        return subrsAt != null && subrsAt.length > 0 ? index(data, start + offset + (int) subrsAt[0], end).items : List.of();
    }

    private static void readFdSelect(byte[] data, int at, byte[] fontDicts, int count) {
        switch (Bytes.u8(data, at)) {
            case 0:
                for (var glyph = 0; glyph < fontDicts.length; glyph++) {
                    fontDicts[glyph] = (byte) Math.min(Bytes.u8(data, at + 1 + glyph), Math.max(count - 1, 0));
                }

                break;
            case 3:
                var ranges = Bytes.u16(data, at + 1);
                var reached = 0;
                for (var index = 0; index < ranges; index++) {
                    // Ranges follow each other; one that goes back is damage (and could repeat the work).
                    var first = Math.max(Bytes.u16(data, at + 3 + index * 3), reached);
                    var fd = Bytes.u8(data, at + 5 + index * 3);
                    var next = Bytes.u16(data, at + 6 + index * 3);
                    reached = Math.max(reached, next);
                    for (var glyph = first; glyph < next && glyph < fontDicts.length; glyph++) {
                        fontDicts[glyph] = (byte) Math.min(fd, Math.max(count - 1, 0));
                    }
                }

                break;
            default:
                break;
        }
    }

    /** The SID (or CID) of each glyph. */
    private static int[] readCharset(byte[] data, int start, int offset, int glyphs) {
        var charset = new int[glyphs];
        if ((offset == 0 || offset == 1 || offset == 2)) {
            // ISOAdobe (and, as an approximation, the expert sets): glyph n is SID n.
            for (var glyph = 0; glyph < glyphs; glyph++) {
                charset[glyph] = offset == 0 && glyph <= 228 ? glyph : 0;
            }

            return charset;
        }

        var at = start + offset;
        var format = Bytes.u8(data, at++);
        var next = 1;
        while (next < glyphs) {
            if (format == 0) {
                charset[next++] = Bytes.u16(data, at);
                at += 2;
                continue;
            }

            var first = Bytes.u16(data, at);
            var left = format == 1 ? Bytes.u8(data, at + 2) : Bytes.u16(data, at + 2);
            at += format == 1 ? 3 : 4;
            if (!(format == 1 || format == 2)) {
                break;
            }

            for (var step = 0; step <= left && next < glyphs; step++) {
                charset[next++] = first + step;
            }
        }

        return charset;
    }

    private void readEncoding(int start, int offset) {
        if (offset == 0 || offset == 1) {
            // Standard (and, approximately, expert): code to name to glyph.
            for (var code = 0; code < 256; code++) {
                var name = FontEncodings.STANDARD[code];
                var glyph = ".notdef".equals(name) ? null : glyphOfName(name);
                if (glyph != null) {
                    this.encoding.put(code, glyph);
                }
            }

            return;
        }

        var at = start + offset;
        var format = Bytes.u8(this.data, at);
        if ((format & 0x7F) == 0) {
            var count = Bytes.u8(this.data, at + 1);
            for (var glyph = 1; glyph <= count && glyph < glyphCount(); glyph++) {
                this.encoding.putIfAbsent(Bytes.u8(this.data, at + 1 + glyph), glyph);
            }

            at += 2 + count;
        } else {
            var ranges = Bytes.u8(this.data, at + 1);
            var glyph = 1;
            for (var index = 0; index < ranges; index++) {
                var first = Bytes.u8(this.data, at + 2 + index * 2);
                var left = Bytes.u8(this.data, at + 3 + index * 2);
                for (var step = 0; step <= left && glyph < glyphCount(); step++) {
                    this.encoding.putIfAbsent(first + step, glyph++);
                }
            }

            at += 2 + ranges * 2;
        }

        if ((format & 0x80) != 0) {
            var supplements = Bytes.u8(this.data, at);
            for (var index = 0; index < supplements; index++) {
                var code = Bytes.u8(this.data, at + 1 + index * 3);
                var glyph = glyphOfName(stringOf(Bytes.u16(this.data, at + 2 + index * 3)));
                if (glyph != null) {
                    this.encoding.put(code, glyph);
                }
            }
        }
    }

    private String stringOf(int sid) {
        if (sid < FontEncodings.CFF_STRINGS.length) {
            return FontEncodings.CFF_STRINGS[sid];
        }

        var index = sid - FontEncodings.CFF_STRINGS.length;
        return index < this.strings.size() ? new String(this.data, this.strings.get(index).start(), this.strings.get(index).end() - this.strings.get(index).start(), StandardCharsets.ISO_8859_1) : "";
    }

    @Override Integer glyphOfName(String name) {
        if (this.cid) {
            return null;
        }

        if (this.names == null) {
            this.names = new HashMap<>();
            for (var glyph = 0; glyph < this.charset.length; glyph++) {
                this.names.putIfAbsent(stringOf(this.charset[glyph]), glyph);
            }
        }

        return this.names.get(name);
    }

    @Override Integer glyphOfCode(int code) {
        return this.encoding.get(code);
    }

    @Override int glyphOfCid(int cid) {
        if (!this.cid) {
            return cid;
        }

        if (cids == null) {
            cids = new HashMap<>();
            for (var glyph = 0; glyph < this.charset.length; glyph++) {
                cids.putIfAbsent(this.charset[glyph], glyph);
            }
        }

        return cids.getOrDefault(cid, 0);
    }

    /** An INDEX: its items as byte ranges and where it ends. */
    private record Index(List<ByteRange> items, int end) {}

    static Index index(byte[] data, int at, int end) {
        var count = Bytes.u16(data, at);
        if (count == 0) {
            return new Index(List.of(), at + 2);
        }

        var size = Bytes.u8(data, at + 2);
        if (size < 1 || size > 4) {
            throw new FontDamageException();
        }

        var offsets = at + 3;
        var baseAt = offsets + (count + 1) * size - 1;
        var items = new ArrayList<ByteRange>(count);
        var previous = Bytes.offset(data, offsets, size);
        for (var index = 1; index <= count; index++) {
            var next = Bytes.offset(data, offsets + index * size, size);
            if (next < previous || baseAt + (long) next > end) {
                throw new FontDamageException();
            }

            items.add(new ByteRange(baseAt + previous, baseAt + next));
            previous = next;
        }

        return new Index(items, baseAt + previous);
    }

    /** A DICT: operands by operator (escaped operators as 1200 + the second byte). */
    static Map<Integer, double[]> dict(byte[] data, int at, int end) {
        var result = new HashMap<Integer, double[]>();
        var operands = new ArrayList<Double>();
        while (at < end) {
            var b0 = Bytes.u8(data, at);
            if (b0 <= 21) {
                var op = b0 == 12 ? 1200 + Bytes.u8(data, ++at) : b0;
                at++;
                result.put(op, operands.stream().mapToDouble(Double::doubleValue).toArray());
                operands.clear();
                continue;
            }

            if (operands.size() > 48) {
                throw new FontDamageException();
            }

            switch (b0) {
                case 28:
                    operands.add((double) Bytes.s16(data, at + 1));
                    at += 3;
                    break;
                case 29:
                    operands.add((double) (int) Bytes.u32(data, at + 1));
                    at += 5;
                    break;
                case 30:
                    at = real(data, at + 1, end, operands);
                    break;
                default:
                    if (b0 >= 32 && b0 <= 246) {
                        operands.add((double) (b0 - 139));
                    } else if (b0 >= 247 && b0 <= 250) {
                        operands.add((double) ((b0 - 247) * 256 + Bytes.u8(data, ++at) + 108));
                    } else if (b0 >= 251 && b0 <= 254) {
                        operands.add((double) (-(b0 - 251) * 256 - Bytes.u8(data, ++at) - 108));
                    }

                    at++;
                    break;
            }
        }

        return result;
    }

    private static int real(byte[] data, int at, int end, List<Double> operands) {
        var text = new StringBuilder();
        while (at < end && text.length() < 64) {
            var b = Bytes.u8(data, at++);
            for (var nibble : new int[] {b >> 4, b & 0xF}) {
                switch (nibble) {
                    case 0, 1, 2, 3, 4, 5, 6, 7, 8, 9: text.append((char) ('0' + nibble)); break;
                    case 0xA: text.append('.'); break;
                    case 0xB: text.append('E'); break;
                    case 0xC: text.append("E-"); break;
                    case 0xE: text.append('-'); break;
                    case 0xF:
                        var value = NetFormat.tryParseDouble(text.toString());
                        operands.add(value != null ? value : 0.0);
                        return at;
                    default: break;
                }
            }
        }

        operands.add(0.0);
        return at;
    }

    @Override RasterPath read(int glyph) {
        var builder = new OutlineBuilder();
        run(builder, glyph, 0);
        builder.finish();
        return builder.path;
    }

    private void run(OutlineBuilder builder, int glyph, int depth) {
        var range = this.charStrings.get(glyph);
        var local = this.localSubrs.get(Math.min((this.fontDicts[glyph] & 0xFF), this.localSubrs.size() - 1));
        new Type2Interpreter(this, builder, local, depth).execute(range.start(), range.end(), 0);
    }

    /** The Type 2 charstring machine (Adobe TN 5177): outlines only; hints are skipped. */
    private static final class Type2Interpreter {
        private final CffProgram font;
        private final OutlineBuilder builder;
        private final List<ByteRange> local;
        private final int depth;

        Type2Interpreter(CffProgram font, OutlineBuilder builder, List<ByteRange> local, int depth) {
            this.font = font;
            this.builder = builder;
            this.local = local;
            this.depth = depth;
        }

        private final double[] stack = new double[48];
        private final double[] storage = new double[32];
        private int count;
        private int stems;
        private boolean widthDone;
        private boolean ended;
        private int operations;

        void execute(int at, int end, int level) {
            if (level > 10) {
                throw new FontDamageException();
            }

            var data = font.data;
            while (at < end && !ended) {
                font.effort++;
                if (++operations > 100_000) {
                    throw new FontDamageException();
                }

                var b0 = data[at] & 0xFF;
                if (b0 >= 32 || b0 == 28) {
                    double value;
                    if (b0 == 28) {
                        value = Bytes.s16(data, at + 1);
                        at += 3;
                    } else if (b0 <= 246) {
                        value = b0 - 139;
                        at++;
                    } else if (b0 <= 250) {
                        value = (b0 - 247) * 256 + Bytes.u8(data, at + 1) + 108;
                        at += 2;
                    } else if (b0 <= 254) {
                        value = -(b0 - 251) * 256 - Bytes.u8(data, at + 1) - 108;
                        at += 2;
                    } else {
                        value = (int) Bytes.u32(data, at + 1) / 65536.0;
                        at += 5;
                    }

                    push(value);
                    continue;
                }

                at++;
                switch (b0) {
                    case 1, 3, 18, 23: // hstem, vstem, hstemhm, vstemhm
                        width(this.count % 2 == 1);
                        stems += this.count / 2;
                        this.count = 0;
                        break;
                    case 19, 20: // hintmask, cntrmask: stems before it are vstems
                        width(this.count % 2 == 1);
                        stems += this.count / 2;
                        this.count = 0;
                        at += (stems + 7) / 8;
                        break;
                    case 21: // rmoveto
                        width(this.count > 2);
                        builder.moveBy(arg(this.count - 2), arg(this.count - 1));
                        this.count = 0;
                        break;
                    case 22: // hmoveto
                        width(this.count > 1);
                        builder.moveBy(arg(this.count - 1), 0);
                        this.count = 0;
                        break;
                    case 4: // vmoveto
                        width(this.count > 1);
                        builder.moveBy(0, arg(this.count - 1));
                        this.count = 0;
                        break;
                    case 5: // rlineto
                        for (var index = 0; index + 1 < this.count; index += 2) {
                            builder.lineBy(stack[index], stack[index + 1]);
                        }

                        this.count = 0;
                        break;
                    case 6, 7: // hlineto, vlineto: alternating
                        var horizontal = b0 == 6;
                        for (var index = 0; index < this.count; index++, horizontal = !horizontal) {
                            builder.lineBy(horizontal ? stack[index] : 0, horizontal ? 0 : stack[index]);
                        }

                        this.count = 0;
                        break;
                    case 8: // rrcurveto
                        for (var index = 0; index + 5 < this.count; index += 6) {
                            curve(index);
                        }

                        this.count = 0;
                        break;
                    case 24: // rcurveline
                        var curves = 0;
                        for (; curves + 6 <= this.count - 2; curves += 6) {
                            curve(curves);
                        }

                        if (curves + 1 < this.count) {
                            builder.lineBy(stack[curves], stack[curves + 1]);
                        }

                        this.count = 0;
                        break;
                    case 25: // rlinecurve
                        var lines = 0;
                        for (; lines + 2 <= this.count - 6; lines += 2) {
                            builder.lineBy(stack[lines], stack[lines + 1]);
                        }

                        if (lines + 5 < this.count) {
                            curve(lines);
                        }

                        this.count = 0;
                        break;
                    case 26: { // vvcurveto
                            var index = 0;
                            var dx1 = this.count % 4 == 1 ? stack[index++] : 0;
                            for (; index + 3 < this.count; index += 4, dx1 = 0) {
                                builder.curveBy(dx1, stack[index], stack[index + 1], stack[index + 2], 0, stack[index + 3]);
                            }

                            this.count = 0;
                            break;
                        }

                    case 27: { // hhcurveto
                            var index = 0;
                            var dy1 = this.count % 4 == 1 ? stack[index++] : 0;
                            for (; index + 3 < this.count; index += 4, dy1 = 0) {
                                builder.curveBy(stack[index], dy1, stack[index + 1], stack[index + 2], stack[index + 3], 0);
                            }

                            this.count = 0;
                            break;
                        }

                    case 30, 31: { // vhcurveto, hvcurveto: alternating, the last may end with a free coordinate
                            var horizontalStart = b0 == 31;
                            for (var index = 0; index + 3 < this.count; index += 4, horizontalStart = !horizontalStart) {
                                var last = index + 5 == this.count ? stack[index + 4] : 0;
                                if (horizontalStart) {
                                    builder.curveBy(stack[index], 0, stack[index + 1], stack[index + 2], last, stack[index + 3]);
                                } else {
                                    builder.curveBy(0, stack[index], stack[index + 1], stack[index + 2], stack[index + 3], last);
                                }
                            }

                            this.count = 0;
                            break;
                        }

                    case 10: // callsubr
                        callSubr(local, at, level);
                        break;
                    case 29: // callgsubr
                        callSubr(font.globalSubrs, at, level);
                        break;
                    case 11: // return
                        return;
                    case 14: // endchar, with four arguments an accented character (seac)
                        width((this.count == 1 || this.count == 5));
                        if (this.count >= 4) {
                            var adx = arg(this.count - 4);
                            var ady = arg(this.count - 3);
                            var baseCode = (int) arg(this.count - 2);
                            var accentCode = (int) arg(this.count - 1);
                            accent(baseCode, accentCode, adx, ady);
                        }

                        ended = true;
                        return;
                    case 12:
                        escape(Bytes.u8(data, at++));
                        break;
                    default:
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
            return index >= 0 && index < this.count ? stack[index] : 0;
        }

        /** The first operand of the first stack-clearing operator may be the advance width; it is dropped. */
        private void width(boolean present) {
            if (!widthDone && present && this.count > 0) {
                System.arraycopy(stack, 1, stack, 0, this.count - 1);
                this.count--;
            }

            widthDone = true;
        }

        private void curve(int index) {
            builder.curveBy(stack[index], stack[index + 1], stack[index + 2], stack[index + 3], stack[index + 4], stack[index + 5]);
        }

        private void callSubr(List<ByteRange> subrs, int at, int level) {
            if (this.count == 0) {
                throw new FontDamageException();
            }

            var bias = subrs.size() < 1240 ? 107 : subrs.size() < 33900 ? 1131 : 32768;
            var index = (int) stack[--this.count] + bias;
            if (index < 0 || index >= subrs.size()) {
                throw new FontDamageException();
            }

            execute(subrs.get(index).start(), subrs.get(index).end(), level + 1);
        }

        private void accent(int baseCode, int accentCode, double adx, double ady) {
            if (depth > 0 || (baseCode < 0 || baseCode > 255) || (accentCode < 0 || accentCode > 255)) {
                return;
            }

            var baseGlyph = font.glyphOfName(FontEncodings.STANDARD[baseCode]);
            if (baseGlyph != null) {
                builder.finish();
                font.run(builder.nested(0, 0), baseGlyph, depth + 1);
            }

            var accentGlyph = font.glyphOfName(FontEncodings.STANDARD[accentCode]);
            if (accentGlyph != null) {
                builder.finish();
                font.run(builder.nested(adx, ady), accentGlyph, depth + 1);
            }
        }

        private void escape(int op) {
            switch (op) {
                case 35: // flex
                    if (this.count >= 12) {
                        curve(0);
                        curve(6);
                    }

                    this.count = 0;
                    break;
                case 34: // hflex
                    if (this.count >= 7) {
                        var s = stack;
                        builder.curveBy(s[0], 0, s[1], s[2], s[3], 0);
                        builder.curveBy(s[4], 0, s[5], -s[2], s[6], 0);
                    }

                    this.count = 0;
                    break;
                case 36: // hflex1
                    if (this.count >= 9) {
                        var s = stack;
                        builder.curveBy(s[0], s[1], s[2], s[3], s[4], 0);
                        builder.curveBy(s[5], 0, s[6], s[7], s[8], -(s[1] + s[3] + s[7]));
                    }

                    this.count = 0;
                    break;
                case 37: // flex1: the last point moves along the axis the curve travels most
                    if (this.count >= 11) {
                        var s = stack;
                        var dx = s[0] + s[2] + s[4] + s[6] + s[8];
                        var dy = s[1] + s[3] + s[5] + s[7] + s[9];
                        builder.curveBy(s[0], s[1], s[2], s[3], s[4], s[5]);
                        if (Math.abs(dx) > Math.abs(dy)) {
                            builder.curveBy(s[6], s[7], s[8], s[9], s[10], -dy);
                        } else {
                            builder.curveBy(s[6], s[7], s[8], s[9], -dx, s[10]);
                        }
                    }

                    this.count = 0;
                    break;
                case 3: binary((a, b) -> a != 0 && b != 0 ? 1 : 0); break; // and
                case 4: binary((a, b) -> a != 0 || b != 0 ? 1 : 0); break; // or
                case 5: push(pop() == 0 ? 1 : 0); break; // not
                case 9: push(Math.abs(pop())); break;
                case 10: binary((a, b) -> a + b); break;
                case 11: binary((a, b) -> a - b); break;
                case 12: binary((a, b) -> b == 0 ? 0 : a / b); break;
                case 14: push(-pop()); break;
                case 15: binary((a, b) -> a == b ? 1 : 0); break;
                case 18: pop(); break; // drop
                case 20: // put
                    var slot = (int) pop();
                    var stored = pop();
                    if (slot >= 0 && slot < 32) {
                        storage[slot] = stored;
                    }

                    break;
                case 21: // get
                    var from = (int) pop();
                    push((from >= 0 && from < 32) ? storage[from] : 0);
                    break;
                case 22: // ifelse
                    var v2 = pop();
                    var v1 = pop();
                    var s2 = pop();
                    var s1 = pop();
                    push(v1 <= v2 ? s1 : s2);
                    break;
                case 23: push(0.5); break; // random: a fixed value keeps the output the same
                case 24: binary((a, b) -> a * b); break;
                case 26: push(Math.sqrt(Math.max(pop(), 0))); break;
                case 27: var top = pop(); push(top); push(top); break; // dup
                case 28: var y = pop(); var x = pop(); push(y); push(x); break; // exch
                case 29: // index
                    var i = (int) pop();
                    push(i < 0 || i >= this.count ? (this.count > 0 ? stack[this.count - 1] : 0) : stack[this.count - 1 - i]);
                    break;
                case 30: // roll
                    var shift = (int) pop();
                    var n = (int) pop();
                    if (n > 0 && n <= this.count) {
                        var part = Arrays.copyOfRange(stack, this.count - n, this.count);
                        for (var k = 0; k < n; k++) {
                            stack[this.count - n + ((k + shift) % n + n) % n] = part[k];
                        }
                    }

                    break;
                default:
                    this.count = 0;
                    break;
            }

        }

        private double pop() {
            if (this.count == 0) {
                throw new FontDamageException();
            }

            return stack[--this.count];
        }

        private void binary(DoubleBinaryOperator function) {
            var b = pop();
            var a = pop();
            push(function.applyAsDouble(a, b));
        }
    }
}
