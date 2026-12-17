package com.maganati.reglet.internal;

import static com.maganati.reglet.internal.LittleEndian.i16;
import static com.maganati.reglet.internal.LittleEndian.i32;
import static com.maganati.reglet.internal.LittleEndian.slice;
import static com.maganati.reglet.internal.LittleEndian.tail;
import static com.maganati.reglet.internal.LittleEndian.u16;
import static com.maganati.reglet.internal.LittleEndian.u32;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.internal.Metafile.Box;
import com.maganati.reglet.internal.Metafile.Brush;
import com.maganati.reglet.internal.Metafile.Font;
import com.maganati.reglet.internal.Metafile.Other;
import com.maganati.reglet.internal.Metafile.Palette;
import com.maganati.reglet.internal.Metafile.Pen;
import com.maganati.reglet.internal.Metafile.Point;
import com.maganati.reglet.internal.MetafileCanvas.ArcKind;
import com.maganati.reglet.internal.MetafileCanvas.ColorKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Plays the records of a WMF picture onto a {@link MetafileCanvas} (ADR-0053 phase 6). The window of the file is mapped
 * onto the placeable bounds (or, without a placeable header, onto the first window the file sets, or else onto what its
 * records draw), as applications play a WMF into a rectangle.
 */
final class WmfPlayer {
    /** The key of a placeable header. */
    static final int PLACEABLE = 0x9AC6CDD7;

    /** Units an inch of a WMF without a placeable header: screen pixels. */
    private static final int PIXELS_PER_INCH = 96;

    private final MetafileCanvas canvas;

    /** The object table with its free slots, so that a full table is not searched for each new object. */
    private final List<Object> objects = new ArrayList<>();
    private final TreeSet<Integer> free = new TreeSet<>();

    private WmfPlayer(MetafileCanvas canvas) {
        this.canvas = canvas;
    }

    static byte[] play(byte[] data, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        int start = 0;
        Box box = null;
        double unitsPerInch = PIXELS_PER_INCH;
        if (i32(data, 0) == PLACEABLE) {
            box = new Box(i16(data, 6), i16(data, 8), i16(data, 10), i16(data, 12));
            unitsPerInch = u16(data, 14) > 0 ? u16(data, 14) : PIXELS_PER_INCH;
            start = 22;
        }
        if (data.length < start + 18 || u16(data, start + 2) != 9) {
            throw new ImageException("The WMF picture has no valid header.");
        }
        int first = start + 18;
        if (box == null || box.right() == box.left() || box.bottom() == box.top()) {
            box = firstWindow(data, first);
            if (box == null) {
                box = run(data, first, new Box(0, 0, 1, 1), unitsPerInch, message -> { }, null).extent();
            }
            if (box == null) {
                throw new ImageException("The WMF picture has no size.");
            }
        }
        return run(data, first, box, unitsPerInch, warn, media).finish();
    }

    private static MetafileCanvas run(byte[] data, int first, Box box, double unitsPerInch, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        double x = Math.min(box.left(), box.right());
        double y = Math.min(box.top(), box.bottom());
        double width = Math.abs(box.right() - box.left());
        double height = Math.abs(box.bottom() - box.top());
        MetafileCanvas canvas = new MetafileCanvas(warn, x, y, width, height, width / unitsPerInch * 72, height / unitsPerInch * 72,
            unitsPerInch / PIXELS_PER_INCH, 96 / 25.4, 96 / 25.4, media);
        MetafileState state = canvas.state();
        state.mapMode = 8;
        state.windowX = box.left();
        state.windowY = box.top();
        state.windowWidth = box.right() - box.left();
        state.windowHeight = box.bottom() - box.top();
        // The picture is played into the upright box: a window with a negative extent turns its axis round.
        state.viewportX = x;
        state.viewportY = y;
        state.viewportWidth = width;
        state.viewportHeight = height;

        WmfPlayer player = new WmfPlayer(canvas);
        int offset = first;
        while (offset + 6 <= data.length) {
            long size = u32(data, offset) * 2;
            if (size < 6 || size > data.length - offset) {
                canvas.report("damaged records at the end are left out");
                break;
            }
            int function = u16(data, offset + 4);
            byte[] parameters = slice(data, offset + 6, (int) size - 6);
            offset += (int) size;
            if (function == 0) {
                break;
            }
            try {
                player.record(function, parameters);
            } catch (RuntimeException exception) {
                if (!Metafile.isDamage(exception)) {
                    throw exception;
                }
                canvas.report("damaged records are left out");
            }
            canvas.checkSize();
        }
        return canvas;
    }

    /** The first SetWindowOrg and SetWindowExt of the file, as bounds; null without an extent. */
    private static Box firstWindow(byte[] data, int first) {
        Point origin = null;
        Point extent = null;
        int offset = first;
        while (offset + 6 <= data.length && (extent == null || origin == null)) {
            long size = u32(data, offset) * 2;
            if (size < 6 || size > data.length - offset) {
                break;
            }
            int function = u16(data, offset + 4);
            if (size >= 10 && function == 0x20B && origin == null) {
                origin = new Point(i16(data, offset + 8), i16(data, offset + 6));
            } else if (size >= 10 && function == 0x20C && i16(data, offset + 6) != 0 && i16(data, offset + 8) != 0) {
                extent = new Point(i16(data, offset + 8), i16(data, offset + 6));
            }
            offset += (int) size;
        }
        if (extent == null) {
            return null;
        }
        double x = origin == null ? 0 : origin.x();
        double y = origin == null ? 0 : origin.y();
        return new Box(x, y, x + extent.x(), y + extent.y());
    }

    private void record(int function, byte[] p) {
        MetafileState state = canvas.state();
        switch (function) {
            case 0x20B -> {
                state.windowY = i16(p, 0);
                state.windowX = i16(p, 2);
            }
            case 0x20C -> {
                if (i16(p, 0) == 0 || i16(p, 2) == 0) {
                    unknown(function);
                    return;
                }
                state.windowHeight = i16(p, 0);
                state.windowWidth = i16(p, 2);
            }
            case 0x20F -> {
                state.windowY += i16(p, 0);
                state.windowX += i16(p, 2);
            }
            case 0x410 -> {
                if (i16(p, 0) == 0 || i16(p, 2) == 0 || i16(p, 4) == 0 || i16(p, 6) == 0) {
                    unknown(function);
                    return;
                }
                state.windowHeight = state.windowHeight * i16(p, 2) / i16(p, 0);
                state.windowWidth = state.windowWidth * i16(p, 6) / i16(p, 4);
            }
            case 0x102 -> state.opaque = u16(p, 0) == 2;
            case 0x106 -> state.evenOdd = u16(p, 0) != 2;
            case 0x12E -> state.textAlign = u16(p, 0);
            case 0x209 -> state.textColor = i32(p, 0);
            case 0x201 -> state.backColor = i32(p, 0);
            case 0x1E -> canvas.save();
            case 0x127 -> canvas.restore(i16(p, 0));
            case 0x2FA -> create(new Pen(u16(p, 0), i16(p, 2), i32(p, 6), i16(p, 2) == 0, null));
            case 0x2FC -> create(EmfPlayer.brush(u16(p, 0), i32(p, 2), u16(p, 6)));
            case 0x2FB -> create(font(p));
            case 0xF7 -> create(EmfPlayer.palette(p, 4, u16(p, 2)));
            case 0x234 -> {
                if (object(u16(p, 0)) instanceof Palette palette) {
                    state.palette = palette.colors();
                }
            }
            case 0x142 -> {
                // DIBCreatePatternBrush: the bitmap's average colour.
                int info = (u16(p, 0) == 5 || u16(p, 0) == 6) && u16(p, 2) == 0 ? infoLength(tail(p, 4)) : -1;
                create(info < 0 ? new Brush(3, 0, 0) : canvas.patternBrush(slice(p, 4, info), tail(p, 4 + info)));
            }
            case 0x1F9 -> create(new Brush(3, 0, 0));
            case 0x6FF -> create(new Other("region"));
            case 0x12D -> {
                Object selected = object(u16(p, 0));
                if (selected instanceof Pen pen) {
                    state.pen = pen;
                } else if (selected instanceof Brush brush) {
                    state.brush = brush;
                } else if (selected instanceof Font font) {
                    state.font = font;
                } else if (selected instanceof Other) {
                    canvas.report("clipping regions are left out");
                }
            }
            case 0x1F0 -> {
                int slot = u16(p, 0);
                if (object(slot) != null) {
                    objects.set(slot, null);
                    free.add(slot);
                }
            }
            case 0x214 -> canvas.moveTo(i16(p, 2), i16(p, 0));
            case 0x213 -> canvas.lineTo(i16(p, 2), i16(p, 0));
            case 0x325 -> canvas.poly(List.of(points(p, 2, i16(p, 0))), false, false);
            case 0x324 -> canvas.poly(List.of(points(p, 2, i16(p, 0))), true, false);
            case 0x538 -> {
                int count = u16(p, 0);
                List<List<Point>> figures = new ArrayList<>(count);
                int at = 2 + count * 2;
                for (int figure = 0; figure < count; figure++) {
                    int points = u16(p, 2 + figure * 2);
                    figures.add(points(p, at, points));
                    at += points * 4;
                }
                canvas.poly(figures, true, false);
            }
            case 0x41B -> canvas.rectangle(i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            case 0x418 -> canvas.ellipse(i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            case 0x61C -> canvas.roundRectangle(i16(p, 10), i16(p, 8), i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            case 0x817, 0x81A, 0x830 -> {
                ArcKind kind = function == 0x817 ? ArcKind.ARC : function == 0x81A ? ArcKind.PIE : ArcKind.CHORD;
                canvas.arc(kind, i16(p, 14), i16(p, 12), i16(p, 10), i16(p, 8), i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            }
            case 0x41F -> canvas.pixel(i16(p, 6), i16(p, 4), i32(p, 0));
            case 0x416 -> canvas.intersectClip(i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            case 0x415 -> canvas.excludeClip(i16(p, 6), i16(p, 4), i16(p, 2), i16(p, 0));
            case 0x521 -> {
                int length = Math.max(0, i16(p, 0));
                int after = 2 + (length + 1 & ~1);
                canvas.text(i16(p, after + 2), i16(p, after), canvas.decode(slice(p, 2, length)), null, null, null, null);
            }
            case 0xA32 -> text(p);
            case 0x61D -> canvas.fill(i32(p, 0), i16(p, 10), i16(p, 8), i16(p, 6), i16(p, 4));
            case 0xF43 -> picture(i32(p, 0), tail(p, 22), u16(p, 4), i16(p, 12), i16(p, 10), i16(p, 8), i16(p, 6), i16(p, 20), i16(p, 18), i16(p, 16), i16(p, 14));
            // DIBStretchBlt and DIBBitBlt carry a bitmap when the record is longer than their parameters.
            case 0xB41 -> {
                if (p.length > 22) {
                    picture(i32(p, 0), tail(p, 20), 0, i16(p, 10), i16(p, 8), i16(p, 6), i16(p, 4), i16(p, 18), i16(p, 16), i16(p, 14), i16(p, 12));
                } else {
                    canvas.fill(i32(p, 0), i16(p, 20), i16(p, 18), i16(p, 16), i16(p, 14));
                }
            }
            case 0x940 -> {
                if (p.length > 18) {
                    picture(i32(p, 0), tail(p, 16), 0, i16(p, 6), i16(p, 4), i16(p, 10), i16(p, 8), i16(p, 14), i16(p, 12), i16(p, 10), i16(p, 8));
                } else {
                    canvas.fill(i32(p, 0), i16(p, 16), i16(p, 14), i16(p, 12), i16(p, 10));
                }
            }
            // Without effect on the drawing: map mode (the window decides), mixing modes, mapper flags, character spacing
            // and justification, palettes, escapes (comments, embedded EMF copies), the viewport, layout.
            case 0x103, 0x104, 0x105, 0x107, 0x108, 0x20A, 0x231, 0x35, 0x37, 0x436, 0x139, 0x626, 0x20D, 0x20E, 0x211, 0x412, 0x149 -> { }
            case 0x419, 0x548 -> canvas.report("flood fills are left out");
            case 0x228, 0x429, 0x12A, 0x12B -> canvas.report("filled, framed and inverted regions are left out");
            case 0x12C, 0x220 -> canvas.report("clipping regions are left out");
            case 0x922, 0xB23, 0xD33 -> canvas.report("device-dependent bitmaps are left out");
            default -> unknown(function);
        }
    }

    private void unknown(int function) {
        canvas.report(String.format("WMF records of function 0x%03X are left out", function));
    }

    private Object object(int slot) {
        return slot < objects.size() ? objects.get(slot) : null;
    }

    /** A new object takes the lowest free slot of the object table. */
    private void create(Object created) {
        Integer slot = free.pollFirst();
        if (slot != null) {
            objects.set(slot, created);
        } else if (objects.size() < 0xFFFF) {
            objects.add(created);
        } else {
            canvas.report("objects beyond the object table are left out");
        }
    }

    private static Font font(byte[] p) {
        String face = p.length > 18 ? new String(p, 18, Math.min(32, p.length - 18), StandardCharsets.ISO_8859_1) : "";
        int end = face.indexOf('\0');
        return new Font(i16(p, 0), i16(p, 4), i16(p, 8), p[10] != 0, p[11] != 0, p[12] != 0, p[13] & 0xFF, end >= 0 ? face.substring(0, end) : face);
    }

    private void text(byte[] p) {
        int count = Math.max(0, i16(p, 4));
        int options = u16(p, 6);
        int at = 8;
        Box box = null;
        if ((options & 0x6) != 0) {
            box = new Box(i16(p, 8), i16(p, 10), i16(p, 12), i16(p, 14));
            at += 8;
        }
        String text = canvas.decode(slice(p, at, count));
        int dx = at + (count + 1 & ~1);
        boolean pairs = (options & 0x2000) != 0;
        int step = pairs ? 4 : 2;
        double[] advances = null;
        double[] rises = null;
        if (count > 0 && dx + count * step <= p.length) {
            advances = new double[count];
            rises = pairs ? new double[count] : null;
            for (int index = 0; index < count; index++) {
                advances[index] = i16(p, dx + index * step);
                if (pairs) {
                    rises[index] = i16(p, dx + index * 4 + 2);
                }
            }
        }
        canvas.text(i16(p, 2), i16(p, 0), text, advances, rises, (options & 0x2) != 0 ? box : null, (options & 0x4) != 0 ? box : null);
    }

    /** A DIB (BITMAPINFO and bits together) into a logical rectangle. */
    private void picture(int operation, byte[] dib, int usage, int sourceX, int sourceY, int sourceWidth, int sourceHeight,
            double x, double y, double width, double height) {
        ColorKey key = MetafileCanvas.bitmapKey(operation);
        if (key == null) {
            canvas.report("bitmaps drawn with a raster operation other than copy are left out");
            return;
        }
        if (usage != 0) {
            canvas.report("bitmaps with palette indices are left out");
            return;
        }
        int info = infoLength(dib);
        if (info < 0) {
            canvas.report("a damaged bitmap is left out");
            return;
        }
        int bitmapHeight = i32(dib, 0) == 12 ? i16(dib, 6) : i32(dib, 8);
        int top = bitmapHeight > 0 ? bitmapHeight - sourceY - Math.abs(sourceHeight) : sourceY;
        canvas.picture(slice(dib, 0, info), tail(dib, info), sourceX, top, sourceWidth, sourceHeight, x, y, width, height, false, 1, key);
    }

    /** The length of a DIB's BITMAPINFO (header, masks and colours); -1 for an unknown header. */
    private static int infoLength(byte[] dib) {
        int headerSize = i32(dib, 0);
        if (headerSize == 12) {
            int bits = u16(dib, 10);
            return 12 + (bits <= 8 ? (1 << bits) * 3 : 0);
        }
        if (headerSize < 40) {
            return -1;
        }
        int bits = u16(dib, 14);
        int compression = i32(dib, 16);
        int used = i32(dib, 32);
        int colors = used > 0 && used <= 256 ? used : bits <= 8 ? 1 << bits : 0;
        int masks = headerSize == 40 && compression == 3 ? 12 : headerSize == 40 && compression == 6 ? 16 : 0;
        return Math.addExact(headerSize, colors * 4 + masks);
    }

    private static List<Point> points(byte[] p, int at, int count) {
        return EmfPlayer.readPoints(p, at, count, true);
    }
}
