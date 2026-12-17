package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** An sfnt font: TrueType outlines from {@code glyf}, or the CFF of an OpenType font. */
final class TrueTypeProgram extends FontProgram {
    /** How deep composite glyphs may nest. */
    private static final int MAX_DEPTH = 8;

    /** A cmap subtable. */
    private record Cmap(int platform, int encoding, int offset, int end) {}

    private final byte[] data;
    private final int glyf;
    private final int glyfLength;
    private final int[] loca;
    private final List<Cmap> cmaps = new ArrayList<>();
    private final ByteRange post;
    private Map<String, Integer> names;

    private TrueTypeProgram(byte[] data, int glyf, int glyfLength, int[] loca, int unitsPerEm, ByteRange post) {
        this.data = data;
        this.glyf = glyf;
        this.glyfLength = glyfLength;
        this.loca = loca;
        this.post = post;
        this.matrix = new Affine(1.0 / unitsPerEm, 0, 0, 1.0 / unitsPerEm, 0, 0);
    }

    @Override int glyphCount() {
        return this.loca.length - 1;
    }

    /** The font file the program was read from. */
    byte[] data() {
        return data;
    }

    static FontProgram load(byte[] data) {
        var start = 0;
        if (Bytes.u32(data, 0) == 0x74746366) {
            // A collection: the first font.
            start = (int) Math.min(Bytes.u32(data, 12), Integer.MAX_VALUE);
        }

        var tables = new HashMap<String, ByteRange>();
        var count = Bytes.u16(data, start + 4);
        for (var index = 0; index < count; index++) {
            var entry = start + 12 + index * 16;
            var tag = new String(data, entry, 4, StandardCharsets.US_ASCII);
            var offset = Bytes.u32(data, entry + 8);
            var length = Bytes.u32(data, entry + 12);
            if (offset < data.length) {
                // A table cut short by the file keeps what is there.
                tables.put(tag, new ByteRange((int) offset, (int) Math.min(offset + length, data.length)));
            }
        }

        var cff = tables.get("CFF ");
        var glyf = tables.get("glyf");
        var loca = tables.get("loca");
        if (glyf == null && cff != null) {
            return CffProgram.load(data, cff.start(), cff.end());
        }

        if (glyf == null || loca == null) {
            return null;
        }

        var unitsPerEm = 1000;
        var longOffsets = false;
        var head = tables.get("head");
        if (head != null && head.end() - head.start() >= 54) {
            var units = Bytes.u16(data, head.start() + 18);
            unitsPerEm = units >= 16 && units <= 16384 ? units : 1000;
            longOffsets = Bytes.s16(data, head.start() + 50) == 1;
        }

        // The glyph count is what maxp says and loca can hold (PDF subsets often lack maxp).
        var entrySize = longOffsets ? 4 : 2;
        var fit = (loca.end() - loca.start()) / entrySize - 1;
        var maxp = tables.get("maxp");
        var glyphs = maxp != null && maxp.end() - maxp.start() >= 6 ? Math.min(Bytes.u16(data, maxp.start() + 4), fit) : fit;
        glyphs = Math.clamp(glyphs, 0, MAX_GLYPHS);
        var offsets = new int[glyphs + 1];
        for (var index = 0; index <= glyphs; index++) {
            var value = longOffsets ? Bytes.u32(data, loca.start() + index * 4) : Bytes.u16(data, loca.start() + index * 2) * 2L;
            offsets[index] = (int) Math.min(value, glyf.end() - glyf.start());
        }

        var program = new TrueTypeProgram(data, glyf.start(), glyf.end() - glyf.start(), offsets, unitsPerEm, tables.get("post"));
        var cmap = tables.get("cmap");
        if (cmap != null && cmap.end() - cmap.start() >= 4) {
            var subtables = Bytes.u16(data, cmap.start() + 2);
            for (var index = 0; index < subtables && index < 64; index++) {
                var entry = cmap.start() + 4 + index * 8;
                if (entry + 8 > cmap.end()) {
                    break;
                }

                var offset = Bytes.u32(data, entry + 4);
                if (offset < cmap.end() - cmap.start()) {
                    program.cmaps.add(new Cmap(Bytes.u16(data, entry), Bytes.u16(data, entry + 2), cmap.start() + (int) offset, cmap.end()));
                }
            }
        }

        return program;
    }

    boolean hasCmap(int platform, int encoding) {
        return cmaps.stream().anyMatch(cmap -> cmap.platform == platform && cmap.encoding == encoding);
    }

    /** The glyph of a code in the cmap subtable of a platform and encoding, or null. */
    Integer lookup(int platform, int encoding, int code) {
        for (var cmap : cmaps) {
            if (cmap.platform == platform && cmap.encoding == encoding) {
                try {
                    var glyph = lookupIn(cmap.offset, cmap.end, code);
                    if (glyph != null && glyph > 0) {
                        return glyph;
                    }
                } catch (FontDamageException exception) {
                    // Damaged: as if it were not there.
                }
            }
        }

        return null;
    }

    private Integer lookupIn(int table, int end, int code) {
        var data = this.data;
        switch (Bytes.u16(data, table)) {
            case 0:
                return (code >= 0 && code < 256) && table + 6 + code < end ? Bytes.u8(data, table + 6 + code) : null;
            case 4:
                var segments = Bytes.u16(data, table + 6) / 2;
                var ends = table + 14;
                var starts = ends + segments * 2 + 2;
                var deltas = starts + segments * 2;
                var ranges = deltas + segments * 2;
                if (ranges + segments * 2 > end || (code < 0 || code > 0xFFFF)) {
                    return null;
                }

                // The segments are sorted by their end codes: the first that ends at or after the code.
                var low = 0;
                var high = segments;
                while (low < high) {
                    var middle = (low + high) / 2;
                    if (Bytes.u16(data, ends + middle * 2) < code) {
                        low = middle + 1;
                    } else {
                        high = middle;
                    }
                }

                if (low >= segments || code < Bytes.u16(data, starts + low * 2)) {
                    return null;
                }

                var first = Bytes.u16(data, starts + low * 2);
                var delta = Bytes.u16(data, deltas + low * 2);
                var range = Bytes.u16(data, ranges + low * 2);
                if (range == 0) {
                    return (code + delta) & 0xFFFF;
                }

                var at = ranges + low * 2 + range + (code - first) * 2;
                var glyph = at + 2 <= end ? Bytes.u16(data, at) : 0;
                return glyph == 0 ? null : (glyph + delta) & 0xFFFF;
            case 6:
                var firstCode = Bytes.u16(data, table + 6);
                var count = Bytes.u16(data, table + 8);
                return code >= firstCode && code < firstCode + count ? Bytes.u16(data, table + 10 + (code - firstCode) * 2) : null;
            case 12:
                // The groups are sorted by their first codes: the last that starts at or before the code.
                var groups = (int) Math.min(Bytes.u32(data, table + 12), Math.max(0, (end - table - 16) / 12));
                var from = 0;
                var to = groups;
                while (from < to) {
                    var middle = (from + to) / 2;
                    if (Bytes.u32(data, table + 16 + middle * 12) <= (code & 0xFFFFFFFFL)) {
                        from = middle + 1;
                    } else {
                        to = middle;
                    }
                }

                if (from == 0) {
                    return null;
                }

                var group = table + 16 + (from - 1) * 12;
                var start = Bytes.u32(data, group);
                if ((code & 0xFFFFFFFFL) > Bytes.u32(data, group + 4)) {
                    return null;
                }

                var found = Bytes.u32(data, group + 8) + (code - start);
                return found < MAX_GLYPHS ? (int) found : null;
            default:
                return null;
        }
    }

    /** A glyph by its name in a {@code post} table of format 2. */
    @Override Integer glyphOfName(String name) {
        if (this.names == null) {
            this.names = new HashMap<>();
            try {
                readPostNames(this.names);
            } catch (FontDamageException exception) {
                // Damaged: as if it were not there.
            }
        }

        return this.names.get(name);
    }

    private void readPostNames(Map<String, Integer> names) {
        var post = this.post;
        if (post == null || post.end() - post.start() < 34 || Bytes.u32(this.data, post.start()) != 0x00020000) {
            return;
        }

        var count = Math.min(Bytes.u16(this.data, post.start() + 32), glyphCount());
        var strings = new ArrayList<String>();
        var at = post.start() + 34 + Bytes.u16(this.data, post.start() + 32) * 2;
        var end = post.end();
        while (at < end && strings.size() < MAX_GLYPHS) {
            var length = Bytes.u8(this.data, at);
            if (at + 1 + length > end) {
                break;
            }

            strings.add(new String(this.data, at + 1, length, StandardCharsets.US_ASCII));
            at += 1 + length;
        }

        for (var glyph = 0; glyph < count; glyph++) {
            var index = Bytes.u16(this.data, post.start() + 34 + glyph * 2);
            var name = index < 258 ? FontEncodings.MAC_GLYPHS[index] : index - 258 < strings.size() ? strings.get(index - 258) : null;
            if (name != null) {
                names.putIfAbsent(name, glyph);
            }
        }
    }

    @Override RasterPath read(int glyph) {
        var path = new RasterPath();
                addGlyph(path, glyph, Affine.IDENTITY, 0, new int[1], new int[1]);
        return path;
    }

    private void addGlyph(RasterPath path, int glyph, Affine transform, int depth, int[] points, int[] components) {
        effort++;
        if (glyph < 0 || glyph >= glyphCount() || depth > MAX_DEPTH || ++components[0] > MAX_COMPONENTS) {
            throw new FontDamageException();
        }

        var start = this.loca[glyph];
        var end = this.loca[glyph + 1];
        if (end <= start) {
            return; // an empty glyph, a space
        }

        var at = this.glyf + start;
        var limit = this.glyf + end;
        var contours = Bytes.s16(this.data, at);
        if (contours >= 0) {
            addSimple(path, at, limit, contours, transform, points);
            return;
        }

        // A composite: components placed by offsets (point matching is taken as no offset) and a 2×2 transform.
        at += 10;
        for (var component = 0; component < 256; component++) {
            var flags = Bytes.u16(this.data, at);
            var index = Bytes.u16(this.data, at + 2);
            at += 4;
            double dx, dy;
            if ((flags & 1) != 0) {
                dx = Bytes.s16(this.data, at);
                dy = Bytes.s16(this.data, at + 2);
                at += 4;
            } else {
                dx = (byte) Bytes.u8(this.data, at);
                dy = (byte) Bytes.u8(this.data, at + 1);
                at += 2;
            }

            if ((flags & 2) == 0) {
                dx = 0;
                dy = 0;
            }

            double a = 1, b = 0, c = 0, d = 1;
            if ((flags & 8) != 0) {
                a = d = f2Dot14(at);
                at += 2;
            } else if ((flags & 0x40) != 0) {
                a = f2Dot14(at);
                d = f2Dot14(at + 2);
                at += 4;
            } else if ((flags & 0x80) != 0) {
                a = f2Dot14(at);
                b = f2Dot14(at + 2);
                c = f2Dot14(at + 4);
                d = f2Dot14(at + 6);
                at += 8;
            }

            addGlyph(path, index, transform.after(new Affine(a, b, c, d, dx, dy)), depth + 1, points, components);
            if ((flags & 0x20) == 0 || at >= limit) {
                break;
            }
        }
    }

    private double f2Dot14(int at) {
        return Bytes.s16(this.data, at) / 16384.0;
    }

    private void addSimple(RasterPath path, int at, int limit, int contours, Affine transform, int[] points) {
        var data = this.data;
        var ends = new int[contours];
        var count = 0;
        for (var index = 0; index < contours; index++) {
            ends[index] = Bytes.u16(data, at + 10 + index * 2);
            if (index > 0 && ends[index] < count) {
                throw new FontDamageException();
            }

            count = ends[index] + 1;
        }

        points[0] += count;
        effort += count;
        if (points[0] > MAX_GLYPH_POINTS) {
            throw new FontDamageException();
        }

        var cursor = at + 10 + contours * 2;
        cursor += 2 + Bytes.u16(data, cursor);
        var flags = new byte[count];
        for (var index = 0; index < count;) {
            var flag = (byte) Bytes.u8(data, cursor++);
            flags[index++] = flag;
            if ((flag & 8) != 0) {
                for (var repeat = Bytes.u8(data, cursor++); repeat > 0 && index < count; repeat--) {
                    flags[index++] = flag;
                }
            }
        }

        var xs = new int[count];
        var ys = new int[count];
        var value = 0;
        for (var index = 0; index < count; index++) {
            var flag = (flags[index] & 0xFF);
            if ((flag & 2) != 0) {
                var step = Bytes.u8(data, cursor++);
                value += (flag & 0x10) != 0 ? step : -step;
            } else if ((flag & 0x10) == 0) {
                value += Bytes.s16(data, cursor);
                cursor += 2;
            }

            xs[index] = value;
        }

        value = 0;
        for (var index = 0; index < count; index++) {
            var flag = (flags[index] & 0xFF);
            if ((flag & 4) != 0) {
                var step = Bytes.u8(data, cursor++);
                value += (flag & 0x20) != 0 ? step : -step;
            } else if ((flag & 0x20) == 0) {
                value += Bytes.s16(data, cursor);
                cursor += 2;
            }

            ys[index] = value;
        }

        if (cursor > limit + 3) {
            throw new FontDamageException();
        }

        var first = 0;
        for (var last : ends) {
            addContour(path, xs, ys, flags, first, last, transform);
            first = last + 1;
        }
    }

    /** A closed contour of quadratic splines: two off-curve points imply an on-curve point between them. */
    private static void addContour(RasterPath path, int[] xs, int[] ys, byte[] flags, int first, int last, Affine transform) {
        var count = last - first + 1;
        if (count < 2) {
            return;
        }

        // Start at an on-curve point, or between the first two off-curve points.
        var begin = 0;
        while (begin < count && (flags[first + begin] & 1) == 0) {
            begin++;
        }

        Point start;
        if (begin == count) {
            start = new Point((xs[first] + xs[first + 1]) / 2.0, (ys[first] + ys[first + 1]) / 2.0);
            begin = 1;
        } else {
            start = new Point(xs[first + begin], ys[first + begin]);
            begin++;
        }

        var mapped = Point.map(transform, start.x(), start.y());
        path.moveTo(mapped.x(), mapped.y());
        var current = start;
        Point control = null;
        for (var step = 0; step < count; step++) {
            var index = first + (begin + step) % count;
            var point = new Point(xs[index], ys[index]);
            if ((flags[index] & 1) != 0) {
                if (control != null) {
                    quad(path, current, control, point, transform);
                } else {
                    var to = Point.map(transform, point.x(), point.y());
                    path.lineTo(to.x(), to.y());
                }

                current = point;
                control = null;
            } else if (control != null) {
                var middle = new Point((control.x() + point.x()) / 2, (control.y() + point.y()) / 2);
                quad(path, current, control, middle, transform);
                current = middle;
                control = point;
            } else {
                control = point;
            }
        }

        if (control != null) {
            quad(path, current, control, start, transform);
        }

        path.close();
    }

    private static void quad(RasterPath path, Point from, Point control, Point to, Affine transform) {
        var c1 = Point.map(transform, from.x() + 2.0 / 3 * (control.x() - from.x()), from.y() + 2.0 / 3 * (control.y() - from.y()));
        var c2 = Point.map(transform, to.x() + 2.0 / 3 * (control.x() - to.x()), to.y() + 2.0 / 3 * (control.y() - to.y()));
        var end = Point.map(transform, to.x(), to.y());
        path.curveTo(c1.x(), c1.y(), c2.x(), c2.y(), end.x(), end.y());
    }
}
