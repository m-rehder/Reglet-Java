package com.maganati.reglet.internal;

import static com.maganati.reglet.internal.LittleEndian.f32;
import static com.maganati.reglet.internal.LittleEndian.i16;
import static com.maganati.reglet.internal.LittleEndian.i32;
import static com.maganati.reglet.internal.LittleEndian.slice;
import static com.maganati.reglet.internal.LittleEndian.u16;
import static com.maganati.reglet.internal.LittleEndian.u32;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.internal.Metafile.Box;
import com.maganati.reglet.internal.Metafile.Brush;
import com.maganati.reglet.internal.Metafile.Font;
import com.maganati.reglet.internal.Metafile.Palette;
import com.maganati.reglet.internal.Metafile.Pen;
import com.maganati.reglet.internal.Metafile.Point;
import com.maganati.reglet.internal.MetafileCanvas.ArcKind;
import com.maganati.reglet.internal.MetafileCanvas.ColorKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Plays the GDI records of an EMF picture onto a {@link MetafileCanvas} (ADR-0053 phase 6). */
final class EmfPlayer {
    /**
     * Points or rectangles one record may hold: the size limit of the picture is checked after a record, and a point of
     * four bytes becomes up to thirty characters, copied several times on the way.
     */
    private static final int MAX_RECORD_ITEMS = 1_000_000;

    private static final String OTHER_OPERATION = "bitmaps drawn with a raster operation other than copy are left out";
    private static final String UNKNOWN_RECORD = "EMF records of an unknown type are left out";

    private final MetafileCanvas canvas;
    private final Map<Integer, Object> objects = new HashMap<>();
    private boolean emfPlus;

    private EmfPlayer(MetafileCanvas canvas) {
        this.canvas = canvas;
    }

    static byte[] play(byte[] data, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        int deviceX = i32(data, 72);
        int deviceY = i32(data, 76);
        int mmX = i32(data, 80);
        int mmY = i32(data, 84);
        boolean device = deviceX > 0 && deviceY > 0 && mmX > 0 && mmY > 0;
        double pixelsPerMmX = device ? deviceX / (double) mmX : 96 / 25.4;
        double pixelsPerMmY = device ? deviceY / (double) mmY : 96 / 25.4;
        int frameLeft = i32(data, 24);
        int frameTop = i32(data, 28);
        int frameRight = i32(data, 32);
        int frameBottom = i32(data, 36);
        int left = i32(data, 8);
        int top = i32(data, 12);
        int right = i32(data, 16);
        int bottom = i32(data, 20);

        // The frame (hundredths of a millimetre) is the picture; the bounds (device pixels) stand in when it is empty.
        double x;
        double y;
        double width;
        double height;
        if (frameRight > frameLeft && frameBottom > frameTop) {
            x = frameLeft / 100.0 * pixelsPerMmX;
            y = frameTop / 100.0 * pixelsPerMmY;
            width = (frameRight - (double) frameLeft) / 100 * pixelsPerMmX;
            height = (frameBottom - (double) frameTop) / 100 * pixelsPerMmY;
        } else if (right >= left && bottom >= top) {
            x = left;
            y = top;
            width = right - (double) left + 1;
            height = bottom - (double) top + 1;
        } else {
            throw new ImageException("The EMF picture has no size.");
        }
        MetafileCanvas canvas = new MetafileCanvas(warn, x, y, width, height, width / pixelsPerMmX / 25.4 * 72, height / pixelsPerMmY / 25.4 * 72, 1,
            pixelsPerMmX, pixelsPerMmY, media);
        EmfPlayer player = new EmfPlayer(canvas);
        int offset = 0;
        while (offset + 8 <= data.length) {
            int type = i32(data, offset);
            long size = u32(data, offset + 4);
            if (size < 8 || size % 4 != 0 || size > data.length - offset) {
                canvas.report("damaged records at the end are left out");
                break;
            }
            byte[] record = slice(data, offset, (int) size);
            offset += (int) size;
            if (type == 14) {
                break;
            }
            try {
                player.record(type, record);
            } catch (RuntimeException exception) {
                if (!Metafile.isDamage(exception)) {
                    throw exception;
                }
                canvas.report("damaged records are left out");
            }
            canvas.checkSize();
        }
        // A dual picture is drawn from its GDI records; when they draw nothing, the picture is in the EMF+ records.
        if (player.emfPlus && canvas.elements() == 0) {
            throw new ImageException("The picture is drawn by EMF+ records, which are not translated.");
        }
        return canvas.finish();
    }

    private void record(int type, byte[] r) {
        MetafileState state = canvas.state();
        switch (type) {
            case 2, 85 -> canvas.poly(List.of(points(r, type == 85)), false, true);
            case 3, 86 -> canvas.poly(List.of(points(r, type == 86)), true, false);
            case 4, 87 -> canvas.poly(List.of(points(r, type == 87)), false, false);
            case 5, 88 -> canvas.polyTo(points(r, type == 88), true);
            case 6, 89 -> canvas.polyTo(points(r, type == 89), false);
            case 7, 90 -> canvas.poly(polyPoints(r, type == 90), false, false);
            case 8, 91 -> canvas.poly(polyPoints(r, type == 91), true, false);
            case 9 -> {
                if (i32(r, 8) == 0 || i32(r, 12) == 0) {
                    canvas.report(UNKNOWN_RECORD);
                    return;
                }
                state.windowWidth = i32(r, 8);
                state.windowHeight = i32(r, 12);
            }
            case 10 -> {
                state.windowX = i32(r, 8);
                state.windowY = i32(r, 12);
            }
            case 11 -> {
                if (i32(r, 8) == 0 || i32(r, 12) == 0) {
                    canvas.report(UNKNOWN_RECORD);
                    return;
                }
                state.viewportWidth = i32(r, 8);
                state.viewportHeight = i32(r, 12);
            }
            case 12 -> {
                state.viewportX = i32(r, 8);
                state.viewportY = i32(r, 12);
            }
            case 15 -> canvas.pixel(i32(r, 8), i32(r, 12), i32(r, 16));
            case 17 -> state.mapMode = i32(r, 8);
            case 18 -> state.opaque = i32(r, 8) == 2;
            case 19 -> state.evenOdd = i32(r, 8) != 2;
            case 22 -> state.textAlign = i32(r, 8);
            case 24 -> state.textColor = i32(r, 8);
            case 25 -> state.backColor = i32(r, 8);
            case 27 -> canvas.moveTo(i32(r, 8), i32(r, 12));
            case 29 -> canvas.excludeClip(i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20));
            case 30 -> canvas.intersectClip(i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20));
            case 31, 32 -> {
                if (i32(r, 12) == 0 || i32(r, 20) == 0 || i32(r, 8) == 0 || i32(r, 16) == 0) {
                    canvas.report(UNKNOWN_RECORD);
                } else if (type == 31) {
                    state.viewportWidth = state.viewportWidth * i32(r, 8) / i32(r, 12);
                    state.viewportHeight = state.viewportHeight * i32(r, 16) / i32(r, 20);
                } else {
                    state.windowWidth = state.windowWidth * i32(r, 8) / i32(r, 12);
                    state.windowHeight = state.windowHeight * i32(r, 16) / i32(r, 20);
                }
            }
            case 33 -> canvas.save();
            case 34 -> canvas.restore(i32(r, 8));
            case 35 -> state.world = transform(r);
            case 36 -> state.world = switch (i32(r, 32)) {
                case 1 -> Affine.IDENTITY;
                case 2 -> state.world.after(transform(r));
                case 3 -> transform(r).after(state.world);
                case 4 -> transform(r);
                default -> state.world;
            };
            case 37 -> select(i32(r, 8));
            case 38 -> objects.put(i32(r, 8), new Pen(i32(r, 12), i32(r, 16), i32(r, 24), i32(r, 16) == 0, null));
            case 39 -> objects.put(i32(r, 8), brush(i32(r, 12), i32(r, 16), i32(r, 20)));
            case 40 -> objects.remove(i32(r, 8));
            case 41 -> canvas.angleArc(i32(r, 8), i32(r, 12), u32(r, 16), f32(r, 20), f32(r, 24));
            case 42 -> canvas.ellipse(i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20));
            case 43 -> canvas.rectangle(i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20));
            case 44 -> canvas.roundRectangle(i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20), i32(r, 24), i32(r, 28));
            case 45, 46, 47, 55 -> {
                ArcKind kind = type == 45 ? ArcKind.ARC : type == 46 ? ArcKind.CHORD : type == 47 ? ArcKind.PIE : ArcKind.ARC_TO;
                canvas.arc(kind, i32(r, 8), i32(r, 12), i32(r, 16), i32(r, 20), i32(r, 24), i32(r, 28), i32(r, 32), i32(r, 36));
            }
            case 48 -> state.palette = objects.get(i32(r, 8)) instanceof Palette palette ? palette.colors() : null;
            case 49 -> objects.put(i32(r, 8), palette(r, 16, u16(r, 14)));
            case 56, 92 -> {
                List<Point> drawn = points(r, type == 92);
                canvas.polyDraw(drawn, slice(r, 28 + drawn.size() * (type == 92 ? 4 : 8), drawn.size()));
            }
            case 108 -> smallText(r);
            case 54 -> canvas.lineTo(i32(r, 8), i32(r, 12));
            case 57 -> state.clockwise = i32(r, 8) == 2;
            case 58 -> state.miterLimit = u32(r, 8);
            case 59 -> canvas.beginPath();
            case 61 -> canvas.closeFigure();
            case 62, 63, 64 -> {
                String path = canvas.takePath();
                if (path != null) {
                    canvas.shape(path, type != 64, type != 62);
                }
            }
            case 67 -> {
                String clip = canvas.takePath();
                if (clip != null) {
                    canvas.clip(clip, i32(r, 8), state.evenOdd);
                }
            }
            case 68 -> canvas.abortPath();
            // An EMR_COMMENT with EMF+ records.
            case 70 -> emfPlus |= r.length >= 16 && i32(r, 12) == 0x2B464D45;
            case 71, 74 -> fillRegion(type, r);
            case 75 -> clipRegion(r);
            case 76, 77, 114 -> blit(type, r);
            // SetDIBitsToDevice: the source rectangle drawn at its own size.
            case 80 -> picture(r, 48, 56, i32(r, 32), i32(r, 36), i32(r, 40), i32(r, 44), i32(r, 24), i32(r, 28), i32(r, 40), i32(r, 44), i32(r, 64),
                false, 1, ColorKey.NONE);
            case 81 -> {
                ColorKey key = MetafileCanvas.bitmapKey(i32(r, 68));
                if (key == null) {
                    canvas.report(OTHER_OPERATION);
                    return;
                }
                picture(r, 48, 56, i32(r, 32), i32(r, 36), i32(r, 40), i32(r, 44), i32(r, 24), i32(r, 28), i32(r, 72), i32(r, 76), i32(r, 64), false, 1, key);
            }
            case 82 -> objects.put(i32(r, 8), font(r));
            case 83, 84 -> text(r, type == 84);
            // CreateMonoBrush and CreateDIBPatternBrushPt: the bitmap's average colour.
            case 93, 94 -> objects.put(i32(r, 8), i32(r, 12) != 0 && type == 94
                ? new Brush(3, 0, 0)
                : canvas.patternBrush(slice(r, i32(r, 16), i32(r, 20)), slice(r, i32(r, 24), i32(r, 28))));
            case 95 -> objects.put(i32(r, 8), extendedPen(r));
            // Without effect on the drawing: brush origin, mapper flags, mixing modes, colour adjustment, the meta region,
            // palettes, flattening, colour management, layout and justification, end of path.
            case 1, 13, 16, 20, 21, 23, 28, 50, 51, 52, 60, 65, 98, 99, 100, 101, 104, 109, 111, 112, 113, 115, 119, 120, 121, 122 -> { }
            default -> canvas.report(switch (type) {
                case 26 -> "moved clipping regions are left out";
                case 53 -> "flood fills are left out";
                case 66 -> "widened paths are left out";
                case 72, 73 -> "framed and inverted regions are left out";
                case 78, 79, 116 -> "masked, parallelogram and transparent bitmap transfers are left out";
                case 96, 97 -> "PolyTextOut records are left out";
                case 118 -> "gradient fills are left out";
                default -> UNKNOWN_RECORD;
            });
        }
    }

    private void fillRegion(int type, byte[] r) {
        Brush brush = canvas.state().brush;
        if (type == 71) {
            Object created = objects.get(i32(r, 28));
            brush = (created != null ? created : stock(i32(r, 28))) instanceof Brush named ? named : null;
        }
        List<Box> fills = brush == null ? null : region(r, type == 71 ? 32 : 28, i32(r, 24));
        if (fills != null && !fills.isEmpty()) {
            canvas.fillArea(fills.stream().map(box -> canvas.rectanglePath(box.left(), box.top(), box.right(), box.bottom())).collect(Collectors.joining()), brush);
        }
    }

    private void clipRegion(byte[] r) {
        int size = i32(r, 8);
        int mode = i32(r, 12);
        if (size == 0) {
            if (mode == 5) {
                canvas.resetClip();
            }
            return;
        }
        List<Box> region = region(r, 16, size);
        if (region != null) {
            // A clipping region is in device units, which are the output's.
            canvas.clip(region.isEmpty() ? "M0 0Z" : MetafileCanvas.regionPath(region), mode, false);
        }
    }

    private void select(int handle) {
        Object selected = handle < 0 ? stock(handle) : objects.get(handle);
        if (selected instanceof Pen pen) {
            canvas.state().pen = pen;
        } else if (selected instanceof Brush brush) {
            canvas.state().brush = brush;
        } else if (selected instanceof Font font) {
            canvas.state().font = font;
        }
    }

    private static Object stock(int handle) {
        return switch (handle & 0x7FFFFFFF) {
            case 0, 18 -> Brush.WHITE;
            case 1 -> new Brush(0, 0xC0C0C0, 0);
            case 2 -> new Brush(0, 0x808080, 0);
            case 3 -> new Brush(0, 0x404040, 0);
            case 4 -> new Brush(0, 0, 0);
            case 5 -> new Brush(1, 0, 0);
            case 6 -> new Pen(0, 0, 0xFFFFFF, true, null);
            case 7, 19 -> Pen.BLACK;
            case 8 -> new Pen(5, 0, 0, true, null);
            case 10, 11, 12, 13, 14, 15, 16, 17 -> Font.DEFAULT;
            default -> null;
        };
    }

    /** A brush of LOGBRUSH: solid, null, hatched; other styles are kept as pattern brushes (reported when used). */
    static Brush brush(int style, int color, int hatch) {
        return style >= 0 && style <= 2 ? new Brush(style, color, hatch) : new Brush(3, color, 0);
    }

    /** LOGPALETTE entries (red, green, blue, flags) as colours. */
    static Palette palette(byte[] data, int at, int count) {
        int[] colors = new int[Math.min(count, (data.length - at) / 4)];
        for (int index = 0; index < colors.length; index++) {
            colors[index] = i32(data, at + index * 4) & 0xFFFFFF;
        }
        return new Palette(colors);
    }

    private static Pen extendedPen(byte[] r) {
        int style = i32(r, 28);
        boolean geometric = (style & 0xF0000) == 0x10000;
        long width = u32(r, 32);
        long count = u32(r, 48);
        double[] dashes = null;
        if ((style & 0xF) == 7 && count > 0 && count <= 16) {
            dashes = new double[(int) count];
            for (int index = 0; index < count; index++) {
                dashes[index] = u32(r, 52 + index * 4);
            }
        }
        // A pen of the null brush draws nothing; hatched and pattern pens are drawn in their colour.
        return new Pen(i32(r, 36) == 1 ? 5 : style, width, i32(r, 40), !geometric || width == 0, dashes);
    }

    private static Font font(byte[] r) {
        String face = new String(slice(r, 40, Math.min(64, r.length - 40)), StandardCharsets.UTF_16LE);
        int end = face.indexOf('\0');
        return new Font(i32(r, 12), i32(r, 20), i32(r, 28), r[32] != 0, r[33] != 0, r[34] != 0, r[35] & 0xFF, end >= 0 ? face.substring(0, end) : face);
    }

    private void text(byte[] r, boolean wide) {
        int count = Math.max(0, i32(r, 44));
        int options = i32(r, 52);
        Box box = i32(r, 64) > i32(r, 56) && i32(r, 68) > i32(r, 60) ? new Box(i32(r, 56), i32(r, 60), i32(r, 64), i32(r, 68)) : null;
        if ((options & 0x10) != 0) {
            canvas.report("text given as glyph numbers is left out");
            count = 0;
        }
        String text = count == 0 ? "" : characters(r, i32(r, 48), count, wide);
        double[] advances = null;
        double[] rises = null;
        int dx = i32(r, 72);
        boolean pairs = (options & 0x2000) != 0;
        int step = pairs ? 8 : 4;
        if (count > 0 && dx > 0 && dx + (long) count * step <= r.length) {
            advances = new double[count];
            rises = pairs ? new double[count] : null;
            for (int index = 0; index < count; index++) {
                advances[index] = i32(r, dx + index * step);
                if (pairs) {
                    rises[index] = i32(r, dx + index * 8 + 4);
                }
            }
        }
        canvas.text(i32(r, 36), i32(r, 40), text, advances, rises, (options & 0x2) != 0 ? box : null, (options & 0x4) != 0 ? box : null);
    }

    private String characters(byte[] r, int at, int count, boolean wide) {
        return wide ? new String(slice(r, at, Math.multiplyExact(count, 2)), StandardCharsets.UTF_16LE) : canvas.decode(slice(r, at, count));
    }

    /** EMR_SMALLTEXTOUT: a reference point, the options, an optional rectangle, 8- or 16-bit characters. */
    private void smallText(byte[] r) {
        int count = Math.max(0, i32(r, 16));
        int options = i32(r, 20);
        boolean hasBox = (options & 0x100) == 0;
        Box box = hasBox ? new Box(i32(r, 36), i32(r, 40), i32(r, 44), i32(r, 48)) : null;
        String text = characters(r, hasBox ? 52 : 36, count, (options & 0x200) == 0);
        canvas.text(i32(r, 8), i32(r, 12), text, null, null, (options & 0x2) != 0 ? box : null, (options & 0x4) != 0 ? box : null);
    }

    private void blit(int type, byte[] r) {
        int x = i32(r, 24);
        int y = i32(r, 28);
        int width = i32(r, 32);
        int height = i32(r, 36);
        int operation = i32(r, 40);
        int infoSize = i32(r, 88);
        if (type == 114) {
            // AlphaBlend: the constant alpha, and the bitmap's own when AC_SRC_ALPHA is set.
            picture(r, 84, 92, i32(r, 44), i32(r, 48), i32(r, 100), i32(r, 104), x, y, width, height, i32(r, 80), r[43] == 1, (r[42] & 0xFF) / 255.0, ColorKey.NONE);
            return;
        }
        if (infoSize == 0) {
            canvas.fill(operation, x, y, width, height);
            return;
        }
        ColorKey key = MetafileCanvas.bitmapKey(operation);
        if (key == null) {
            canvas.report(OTHER_OPERATION);
            return;
        }
        picture(r, 84, 92, i32(r, 44), i32(r, 48), type == 77 ? i32(r, 100) : width, type == 77 ? i32(r, 104) : height, x, y, width, height, i32(r, 80), false, 1, key);
    }

    /** A bitmap whose BITMAPINFO offset and size are at {@code infoAt}, its bits' at {@code bitsAt}. */
    private void picture(byte[] r, int infoAt, int bitsAt, int sourceX, int sourceY, int sourceWidth, int sourceHeight,
            double x, double y, double width, double height, int usage, boolean alpha, double opacity, ColorKey key) {
        if (i32(r, infoAt + 4) == 0) {
            return;
        }
        if (usage != 0) {
            canvas.report("bitmaps with palette indices are left out");
            return;
        }
        byte[] info = slice(r, i32(r, infoAt), i32(r, infoAt + 4));
        byte[] bits = slice(r, i32(r, bitsAt), i32(r, bitsAt + 4));
        // The source's y counts from the bottom row of a bottom-up bitmap.
        int bitmapHeight = info.length >= 12 && i32(info, 0) != 12 ? i32(info, 8) : 0;
        int top = bitmapHeight > 0 ? bitmapHeight - sourceY - Math.absExact(sourceHeight) : sourceY;
        canvas.picture(info, bits, sourceX, top, sourceWidth, sourceHeight, x, y, width, height, alpha, opacity, key);
    }

    /** The rectangles of RGNDATA at {@code at}; null for a damaged one. */
    private static List<Box> region(byte[] r, int at, int size) {
        if (size < 32 || at + (long) size > r.length) {
            return null;
        }
        int count = i32(r, at + 8);
        if (count < 0 || count > MAX_RECORD_ITEMS || 32 + (long) count * 16 > size) {
            return null;
        }
        List<Box> rectangles = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int place = at + 32 + index * 16;
            rectangles.add(new Box(i32(r, place), i32(r, place + 4), i32(r, place + 8), i32(r, place + 12)));
        }
        return rectangles;
    }

    /** The points of a Poly… record: bounds, count, points (32- or 16-bit). */
    private static List<Point> points(byte[] r, boolean small) {
        return readPoints(r, 28, i32(r, 24), small);
    }

    private static List<List<Point>> polyPoints(byte[] r, boolean small) {
        int polygons = i32(r, 24);
        int total = i32(r, 28);
        if (polygons < 0 || 32 + (long) polygons * 4 > r.length) {
            throw new IllegalArgumentException("polygons");
        }
        List<Point> all = readPoints(r, 32 + polygons * 4, total, small);
        List<List<Point>> result = new ArrayList<>(polygons);
        int start = 0;
        for (int index = 0; index < polygons; index++) {
            int count = i32(r, 32 + index * 4);
            if (count < 0 || start + (long) count > all.size()) {
                throw new IllegalArgumentException("polygon");
            }
            result.add(all.subList(start, start + count));
            start += count;
        }
        return result;
    }

    static List<Point> readPoints(byte[] r, int at, int count, boolean small) {
        int size = small ? 4 : 8;
        if (count < 0 || count > MAX_RECORD_ITEMS || at + (long) count * size > r.length) {
            throw new IllegalArgumentException("points");
        }
        List<Point> points = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int place = at + index * size;
            points.add(small ? new Point(i16(r, place), i16(r, place + 2)) : new Point(i32(r, place), i32(r, place + 4)));
        }
        return points;
    }

    private static Affine transform(byte[] r) {
        Affine transform = new Affine(f32(r, 8), f32(r, 12), f32(r, 16), f32(r, 20), f32(r, 24), f32(r, 28));
        return Double.isFinite(transform.a() + transform.b() + transform.c() + transform.d() + transform.e() + transform.f()) ? transform : Affine.IDENTITY;
    }
}
