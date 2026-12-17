package com.maganati.reglet.imaging;

import com.maganati.reglet.ImageException;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A JPEG 2000 decoder for PDF images (JPXDecode, ISO/IEC 15444-1, ADR-0053 phase 7d): JP2 files and bare codestreams,
 * tiles, any number of components with subsampling, the reversible 5/3 and irreversible 9/7 wavelets, every
 * progression order and progression changes, precincts, layers, all code-block styles (bypass, reset, termination,
 * vertically causal, segmentation symbols), SOP and EPH markers, packed packet headers (PPM, PPT), regions of
 * interest (max-shift), the reversible and irreversible component transforms, palettes and channel definitions. The
 * numbers follow OpenJPEG 2.5, which poppler decodes with: its reconstruction of truncated bit-planes, its 9/7
 * lifting in single precision (fused multiply-adds, as clang builds it for arm64) and its rounding. High-throughput
 * code-blocks (Part 15) are refused.
 */
final class JpxDecoder {
    /** Decodes a JPXDecode stream; null for a damaged one. {@code work[0]} is what it cost. */
    static JpxImage decode(byte[] data, boolean palette, long maxSamples, long maxWork, long[] work, boolean[] exceeded) {
        var decoding = new Decoding(maxSamples, maxWork);
        JpxImage image = null;
        try {
            image = decoding.run(data, palette);
        } catch (RuntimeException exception) {
            // Damaged or unsupported: the image is left out.
        }

        work[0] = decoding.work;
        exceeded[0] = decoding.exceeded;
        return decoding.exceeded ? null : image;
    }

    private static final int LAZY = 1;
    private static final int RESET = 2;
    private static final int TERM_ALL = 4;
    private static final int VERTICALLY_CAUSAL = 8;
    private static final int SEGMENTATION_SYMBOLS = 32;

    private static long u32(byte[] data, int at) {
        return (data[at] & 0xFFL) << 24 | (data[at + 1] & 0xFF) << 16 | (data[at + 2] & 0xFF) << 8 | (data[at + 3] & 0xFF);
    }

    private static int u16(byte[] data, int at) {
        return (data[at] & 0xFF) << 8 | (data[at + 1] & 0xFF);
    }

    private static long ceilDiv(long value, long divisor) {
        return (value + divisor - 1) / divisor;
    }

    private static long ceilDivPow2(long value, int exponent) {
        return (value + (1L << exponent) - 1) >> exponent;
    }

    private static ImageException damaged(String what) {
        return new ImageException("JPEG 2000: " + what);
    }

    /** Coding style of a component (SPcod or SPcoc). */
    private static final class Coding {
        int levels;
        int blockWidth;
        int blockHeight;
        int blockStyle;
        boolean reversible;
        int[] precinctWidth = {};
        int[] precinctHeight = {};
    }

    /** The tile-wide part of a COD segment and its default component coding. */
    private static final class Defaults {
        int order;
        int layers;
        int mct;
        boolean sop;
        boolean eph;
        Coding coding = new Coding();
    }

    private static final class Quantization {
        int style;
        int guard;
        int[] exponent = {};
        int[] mantissa = {};
    }

    private record Progression(int resolutionStart, int componentStart, int layerEnd, int resolutionEnd, int componentEnd, int order) {}

    /** Settings from a main or tile-part header; those of single components by component, as many as given. */
    private static final class Header {
        Defaults cod;
        Quantization qcd;
        final List<Progression> progressions = new ArrayList<>();
        private final Map<Integer, Coding> coc = new HashMap<>();
        private final Map<Integer, Quantization> qcc = new HashMap<>();
        private final Map<Integer, Integer> roi = new HashMap<>();

        Coding coc(int component) {
            return coc.get(component);
        }

        Quantization qcc(int component) {
            return qcc.get(component);
        }

        Integer roi(int component) {
            return this.roi.get(component);
        }

        void setCoc(int component, Coding coding) {
            coc.put(component, coding);
        }

        void setQcc(int component, Quantization quantization) {
            qcc.put(component, quantization);
        }

        void setRoi(int component, int shift) {
            this.roi.put(component, shift);
        }
    }

    private static final class Tile {
        private final int index;

        Tile(int index) {
            this.index = index;
        }

        final Header header = new Header();
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        ByteArrayOutputStream packetHeaders;
    }

    private static final class Segment {
        int maxPasses;
        int passes;
        int length;
        int newPasses;
        int newLength;
    }

    private static final class CodeBlock {
        long x0;
        long y0;
        long x1;
        long y1;
        int style;
        int bitplanes;
        int lengthBits = 3;
        final List<Segment> segments = new ArrayList<>();
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
    }

    private static final class Precinct {
        int wide;
        int high;
        CodeBlock[] blocks = new CodeBlock[0];
        TagTree inclusion;
        TagTree zeroPlanes;
    }

    private static final class Band {
        int orientation;
        long x0;
        long y0;
        long x1;
        long y1;
        int bitplanes;
        float stepSize;
        Precinct[] precincts = new Precinct[0];

        boolean empty() {
            return this.x0 >= this.x1 || this.y0 >= this.y1;
        }
    }

    private static final class Resolution {
        long x0;
        long y0;
        long x1;
        long y1;
        int precinctWidth;
        int precinctHeight;
        int wide;
        int high;
        Band[] bands = new Band[0];
    }

    private static final class TileComponent {
        long x0;
        long y0;
        long x1;
        long y1;
        int dx;
        int dy;
        Coding coding = new Coding();
        Quantization quantization = new Quantization();
        int roiShift;
        Resolution[] resolutions = new Resolution[0];
        int[] integers = {};
        float[] floats = {};

        int width() {
            return (int) (this.x1 - this.x0);
        }

        int height() {
            return (int) (this.y1 - this.y0);
        }
    }

    /** A tag tree (B.10.2): the leaves' values coded as the minimum over ever smaller grids. */
    private static final class TagTree {
        private final int[] parent;
        private final int[] value;
        private final int[] low;

        TagTree(int width, int height) {
            var count = 0;
            var sizes = new ArrayList<int[]>();
            int w = width, h = height;
            while (true) {
                sizes.add(new int[] {w, h});
                count += w * h;
                if (w * h <= 1) {
                    break;
                }

                w = (w + 1) / 2;
                h = (h + 1) / 2;
            }

            parent = new int[count];
            this.value = new int[count];
            this.low = new int[count];
            Arrays.fill(this.value, Integer.MAX_VALUE);
            var start = 0;
            for (var level = 0; level < sizes.size(); level++) {
                var levelWidth = sizes.get(level)[0];
                var levelHeight = sizes.get(level)[1];
                var next = start + levelWidth * levelHeight;
                for (var y = 0; y < levelHeight; y++) {
                    for (var x = 0; x < levelWidth; x++) {
                        parent[start + y * levelWidth + x] = level + 1 < sizes.size() ? next + y / 2 * sizes.get(level + 1)[0] + x / 2 : -1;
                    }
                }

                start = next;
            }
        }

        /** Whether the leaf's value is below the threshold, reading the bits that tell (as OpenJPEG's opj_tgt_decode). */
        boolean decode(HeaderBits bits, int leaf, int threshold, int[] path) {
            var depth = 0;
            var node = leaf;
            while (parent[node] >= 0) {
                path[depth++] = node;
                node = parent[node];
            }

            var low = 0;
            while (true) {
                if (low > this.low[node]) {
                    this.low[node] = low;
                } else {
                    low = this.low[node];
                }

                while (low < threshold && low < this.value[node]) {
                    if (bits.bit() != 0) {
                        this.value[node] = low;
                    } else {
                        low++;
                    }
                }

                this.low[node] = low;
                if (depth == 0) {
                    break;
                }

                node = path[--depth];
            }

            return this.value[node] < threshold;
        }
    }

    /** Packet header bits (B.10.1): after a byte 0xFF the next byte gives only seven bits. */
    private static final class HeaderBits {
        private final byte[] data;

        HeaderBits(byte[] data) {
            this.data = data;
        }

        int position;
        int end;
        private int buffer;
        private int count;

        void start(int position, int end) {
            this.position = position;
            this.end = end;
            this.buffer = 0;
            this.count = 0;
        }

        private void byteIn() {
            this.buffer = (this.buffer << 8) & 0xFFFF;
            this.count = this.buffer == 0xFF00 ? 7 : 8;
            if (this.position < this.end) {
                this.buffer |= (data[this.position++] & 0xFF);
            }
        }

        int bit() {
            if (this.count == 0) {
                byteIn();
            }

            this.count--;
            return (this.buffer >>> this.count) & 1;
        }

        int bits(int count) {
            var value = 0;
            for (var index = 0; index < count; index++) {
                value = value << 1 | bit();
            }

            return value;
        }

        void align() {
            if ((this.buffer & 0xFF) == 0xFF) {
                byteIn();
            }

            this.count = 0;
        }
    }

    /** Raw (bypass) coding passes: bits as they are, with a stuffed bit after 0xFF. */
    private static final class RawBits {
        private final byte[] data;
        private final int end;
        private int position;
        private int c;
        private int count;

        RawBits(byte[] data, int start, int end) {
            this.data = data;
            this.position = start;
            this.end = end;
        }

        // Past the end the decoder reads 0xFF, as OpenJPEG's synthetic end marker gives it.
        private int byteAt(int at) {
            return at < end ? (data[at] & 0xFF) : 0xFF;
        }

        int bit() {
            if (this.count == 0) {
                if (this.c == 0xFF) {
                    if (byteAt(this.position) > 0x8F) {
                        this.c = 0xFF;
                        this.count = 8;
                    } else {
                        this.c = byteAt(this.position++);
                        this.count = 7;
                    }
                } else {
                    this.c = byteAt(this.position++);
                    this.count = 8;
                }
            }

            this.count--;
            return (this.c >> this.count) & 1;
        }
    }

    private static final class Decoding {
        private final long maxSamples;
        private final long maxWork;

        Decoding(long maxSamples, long maxWork) {
            this.maxSamples = maxSamples;
            this.maxWork = maxWork;
        }

        long work;
        boolean exceeded;

        private byte[] data = new byte[0];
        private int components;
        private long x0, y0, x1, y1, tileX0, tileY0, tileWidth, tileHeight;
        private int tilesWide, tilesHigh;
        private int[] precision = {};
        private boolean[] signed = {};
        private int[] dx = {};
        private int[] dy = {};
        private Header main = new Header();
        private final ByteArrayOutputStream ppm = new ByteArrayOutputStream();
        private byte[] packedHeaders;
        private int ppmPosition;
        private boolean hasPpm;

        void spend(long units) {
            this.work += units;
            if (this.work > maxWork) {
                this.exceeded = true;
                throw new ImageException("JPEG 2000: the image takes more work than the limit allows.");
            }
        }

        private ImageException tooLarge() {
            this.exceeded = true;
            return new ImageException("JPEG 2000: the image is larger than the limit allows.");
        }

        JpxImage run(byte[] data, boolean palette) {
            this.data = data;
            if (data.length >= 12 && u32(data, 0) == 12 && u32(data, 4) == 0x6A502020) {
                return file(palette);
            }

            return new JpxImage(codestream(0, data.length), 0);
        }

        /** The box at an offset: type, start of the contents, end and the next offset; null at the end. */
        private int[] box(int position, int end) {
            if (position + 8 > end) {
                return null;
            }

            var length = u32(this.data, position);
            var type = (int) u32(this.data, position + 4);
            var header = 8;
            if (length == 1) {
                if (position + 16 > end) {
                    return null;
                }

                length = u32(this.data, position + 8) << 32 | u32(this.data, position + 12);
                header = 16;
            } else if (length == 0) {
                length = end - position;
            }

            if (length < header || length > end - position) {
                // A box running past the end (a codestream cut short) is read to the end.
                length = end - position;
                if (length < header) {
                    return null;
                }
            }

            return new int[] {type, position + header, (int) (position + length), (int) (position + length)};
        }

        /** A JP2 file: the header box (colour, palette, component mapping, channel definitions) and the codestream. */
        private JpxImage file(boolean palette) {
            var colorSpace = 0;
            var hasColor = false;
            int[] entries = null;
            int[] channelPrecision = {};
            boolean[] channelSigned = {};
            int[][] mapping = null;
            int[][] definitions = null;
            JpxComponent[] components = null;
            for (var outer = box(0, this.data.length); outer != null; outer = box(outer[3], this.data.length)) {
                var type = outer[0];
                var start = outer[1];
                var end = outer[2];
                if (type == 0x6A703268) {
                    for (var inner = box(start, end); inner != null; inner = box(inner[3], end)) {
                        var from = inner[1];
                        var to = inner[2];
                        switch (inner[0]) {
                            case 0x636F6C72:
                                if (hasColor || to - from < 3) {
                                    break;
                                }

                                // Only the first colour specification counts; an ICC profile (method 2) gives no enumerated space.
                                hasColor = true;
                                if ((this.data[from] & 0xFF) == 1 && to - from >= 7) {
                                    colorSpace = (int) Math.min(u32(this.data, from + 3), Integer.MAX_VALUE);
                                }

                                break;
                            case 0x70636C72:
                                if (to - from < 3) {
                                    break;
                                }

                                var count = u16(this.data, from);
                                var channels = (this.data[from + 2] & 0xFF);
                                if (count < 1 || count > 1024 || channels < 1 || to - from < 3 + channels) {
                                    throw damaged("a palette is damaged.");
                                }

                                channelPrecision = new int[channels];
                                channelSigned = new boolean[channels];
                                for (var channel = 0; channel < channels; channel++) {
                                    channelPrecision[channel] = ((this.data[from + 3 + channel] & 0xFF) & 0x7F) + 1;
                                    if (channelPrecision[channel] > 31) {
                                        throw damaged("a palette is damaged.");
                                    }

                                    channelSigned[channel] = (this.data[from + 3 + channel] & 0xFF) >> 7 != 0;
                                }

                                entries = new int[count * channels];
                                var at = from + 3 + channels;
                                for (var entry = 0; entry < count; entry++) {
                                    for (var channel = 0; channel < channels; channel++) {
                                        var bytes = Math.min((channelPrecision[channel] + 7) >> 3, 4);
                                        var value = 0;
                                        for (var index = 0; index < bytes; index++) {
                                            value = value << 8 | (at < to ? (this.data[at] & 0xFF) : 0);
                                            at++;
                                        }

                                        entries[entry * channels + channel] = value;
                                    }
                                }

                                break;
                            case 0x636D6170:
                                mapping = new int[(to - from) / 4][];
                                for (var index = 0; index < mapping.length; index++) {
                                    var at4 = from + 4 * index;
                                    mapping[index] = new int[] {u16(this.data, at4), (this.data[at4 + 2] & 0xFF), (this.data[at4 + 3] & 0xFF)};
                                }

                                break;
                            case 0x63646566:
                                if (to - from < 2) {
                                    break;
                                }

                                var number = Math.min(u16(this.data, from), (to - from - 2) / 6);
                                definitions = new int[number][];
                                for (var index = 0; index < number; index++) {
                                    var at6 = from + 2 + 6 * index;
                                    definitions[index] = new int[] {u16(this.data, at6), u16(this.data, at6 + 2), u16(this.data, at6 + 4)};
                                }

                                break;
                            default:
                                break;
                        }
                    }
                } else if (type == 0x6A703263) {
                    components = codestream(start, end);
                    break;
                }
            }

            if (components == null) {
                throw damaged("the file has no codestream.");
            }

            if (palette && entries != null) {
                components = palette(components, entries, channelPrecision, channelSigned, mapping);
            }

            if (palette && definitions != null) {
                define(components, definitions);
            }

            return new JpxImage(components, colorSpace);
        }

        /** Components mapped through the palette (as OpenJPEG's opj_jp2_apply_pclr). */
        private JpxComponent[] palette(JpxComponent[] components, int[] entries, int[] precision, boolean[] signed, int[][] mapping) {
            var channels = precision.length;
            if (mapping == null || mapping.length < channels) {
                throw damaged("a palette has no component mapping.");
            }

            var count = entries.length / channels;
            long total = 0;
            var result = new JpxComponent[channels];
            for (var channel = 0; channel < channels; channel++) {
                var component = mapping[channel][0];
                var type = mapping[channel][1];
                var column = mapping[channel][2];
                if (component >= components.length || (type != 0 && column != channel) || column >= channels) {
                    throw damaged("a component mapping is damaged.");
                }

                // The component the channel maps to counts, not the first: they may differ in size.
                var source = components[component];
                total += source.data().length;
                if (total > maxSamples) {
                    throw tooLarge();
                }

                spend(source.data().length);
                var samples = new int[source.data().length];
                for (var index = 0; index < samples.length; index++) {
                    samples[index] = type == 0 ? source.data()[index] : entries[Math.clamp(source.data()[index], 0, count - 1) * channels + column];
                }

                result[channel] = new JpxComponent(source.width(), source.height(), source.dx(), source.dy(), precision[channel], signed[channel], samples);
            }

            return result;
        }

        /** Colour channels put in the order the channel definitions give (as OpenJPEG's opj_jp2_apply_cdef). */
        private void define(JpxComponent[] components, int[][] definitions) {
            for (var index = 0; index < definitions.length; index++) {
                var channel = definitions[index][0];
                var type = definitions[index][1];
                var association = definitions[index][2];
                if (channel >= components.length || (association == 0 || association == 65535)) {
                    continue;
                }

                var target = association - 1;
                if (target >= components.length || channel == target || type != 0) {
                    continue;
                }

                var next0 = components[target];
                var next1 = components[channel];
                components[channel] = next0;
                components[target] = next1;
                spend(definitions.length - index);
                for (var later = index + 1; later < definitions.length; later++) {
                    if (definitions[later][0] == channel) {
                        definitions[later][0] = target;
                    } else if (definitions[later][0] == target) {
                        definitions[later][0] = channel;
                    }
                }
            }
        }

        /** A codestream: the main header, the tile-parts, then each tile decoded into the components. */
        private JpxComponent[] codestream(int start, int end) {
            if (end - start < 4 || u16(this.data, start) != 0xFF4F) {
                throw damaged("the codestream does not start with SOC.");
            }

            var position = start + 2;
            var sawSize = false;
            while (true) {
                if (position + 4 > end) {
                    throw damaged("the main header ends early.");
                }

                var marker = u16(this.data, position);
                if (marker == 0xFF90) {
                    break;
                }

                var length = u16(this.data, position + 2);
                var from = position + 4;
                var to = position + 2 + length;
                if (length < 2 || to > end || (marker >> 8) != 0xFF) {
                    throw damaged("a marker segment of the main header is damaged.");
                }

                if (marker == 0xFF51) {
                    size(from, to);
                    sawSize = true;
                } else if (!sawSize) {
                    throw damaged("the main header does not start with SIZ.");
                } else if (marker == 0xFF60) {
                    // Packed packet headers of the tile-parts, in the order of their Zppm (read in the order given).
                    hasPpm = true;
                    for (var at = from + 1; at < to; at++) {
                        ppm.write(this.data[at]);
                    }
                } else {
                    markerSegment(main, marker, from, to);
                }

                position = to;
            }

            if (main.cod == null || main.qcd == null) {
                throw damaged("the main header has no COD or QCD.");
            }

            packedHeaders = ppm.toByteArray();

            // The tile-parts, in order: each tile's bodies (and packed headers) joined.
            var tiles = new HashMap<Integer, Tile>();
            var order = new ArrayList<Tile>();
            while (position + 12 <= end && u16(this.data, position) == 0xFF90) {
                var index = u16(this.data, position + 4);
                var partLength = u32(this.data, position + 6);
                if (u16(this.data, position + 2) != 10 || index >= this.tilesWide * this.tilesHigh || (partLength > 0 && partLength < 14)) {
                    throw damaged("a tile-part header is damaged.");
                }

                var partEnd = partLength == 0
                    ? end >= position + 2 && u16(this.data, end - 2) == 0xFFD9 ? end - 2 : end
                    : (int) Math.min(position + partLength, end);
                var tile = tiles.get(index);
                if (tile == null) {
                    tile = new Tile(index);
                    tiles.put(index, tile);
                    order.add(tile);
                }

                spend(1);
                position += 12;
                while (position + 2 <= partEnd && u16(this.data, position) != 0xFF93) {
                    if (position + 4 > partEnd) {
                        throw damaged("a tile-part header ends early.");
                    }

                    var marker = u16(this.data, position);
                    var length = u16(this.data, position + 2);
                    var to = position + 2 + length;
                    if (length < 2 || to > partEnd || (marker >> 8) != 0xFF) {
                        throw damaged("a marker segment of a tile-part header is damaged.");
                    }

                    if (marker == 0xFF61) {
                        if (tile.packetHeaders == null) {
                            tile.packetHeaders = new ByteArrayOutputStream();
                        }

                        for (var at = position + 5; at < to; at++) {
                            tile.packetHeaders.write(this.data[at]);
                        }
                    } else {
                        markerSegment(tile.header, marker, position + 4, to);
                    }

                    position = to;
                }

                position = Math.min(position + 2, partEnd);
                for (var at = position; at < partEnd; at++) {
                    tile.body.write(this.data[at]);
                }

                if (hasPpm) {
                    // Each tile-part's packet headers, prefixed by their length.
                    if (ppmPosition + 4 > packedHeaders.length) {
                        throw damaged("the packed packet headers end early.");
                    }

                    var count = u32(packedHeaders, ppmPosition);
                    ppmPosition += 4;
                    count = Math.min(count, packedHeaders.length - ppmPosition);
                    if (tile.packetHeaders == null) {
                        tile.packetHeaders = new ByteArrayOutputStream();
                    }

                    tile.packetHeaders.write(packedHeaders, ppmPosition, (int) count);
                    ppmPosition += (int) count;
                }

                position = partEnd;
            }

            // The image's components; tiles without data stay 0, as OpenJPEG leaves them.
            var components = new JpxComponent[this.components];
            for (var component = 0; component < this.components; component++) {
                var width = (int) (ceilDiv(this.x1, this.dx[component]) - ceilDiv(this.x0, this.dx[component]));
                var height = (int) (ceilDiv(this.y1, this.dy[component]) - ceilDiv(this.y0, this.dy[component]));
                components[component] = new JpxComponent(width, height, this.dx[component], this.dy[component], this.precision[component], this.signed[component], new int[Math.multiplyExact(width, height)]);
            }

            for (var tile : order) {
                decodeTile(tile, components);
            }

            return components;
        }

        /** The image and tile size (SIZ). */
        private void size(int from, int to) {
            if (to - from < 38) {
                throw damaged("SIZ is damaged.");
            }

            var capabilities = u16(this.data, from);
            if ((capabilities & 0x4000) != 0) {
                throw damaged("high-throughput codestreams (Part 15) are not supported.");
            }

            this.x1 = u32(this.data, from + 2);
            this.y1 = u32(this.data, from + 6);
            this.x0 = u32(this.data, from + 10);
            this.y0 = u32(this.data, from + 14);
            tileWidth = u32(this.data, from + 18);
            tileHeight = u32(this.data, from + 22);
            tileX0 = u32(this.data, from + 26);
            tileY0 = u32(this.data, from + 30);
            this.components = u16(this.data, from + 34);
            if (this.x0 >= this.x1 || this.y0 >= this.y1 || tileWidth == 0 || tileHeight == 0 || tileX0 > this.x0 || tileY0 > this.y0
                || tileX0 + tileWidth <= this.x0 || tileY0 + tileHeight <= this.y0 || this.components < 1 || to - from < 36 + 3 * this.components) {
                throw damaged("SIZ is damaged.");
            }

            var tilesWide = ceilDiv(this.x1 - tileX0, tileWidth);
            var tilesHigh = ceilDiv(this.y1 - tileY0, tileHeight);
            if (tilesWide > 65535 || tilesHigh > 65535 || tilesWide * tilesHigh > 65535) {
                throw damaged("the image has more than 65,535 tiles.");
            }

            this.tilesWide = (int) tilesWide;
            this.tilesHigh = (int) tilesHigh;
            this.precision = new int[this.components];
            this.signed = new boolean[this.components];
            this.dx = new int[this.components];
            this.dy = new int[this.components];
            long samples = 0;
            for (var component = 0; component < this.components; component++) {
                var at = from + 36 + 3 * component;
                this.precision[component] = ((this.data[at] & 0xFF) & 0x7F) + 1;
                this.signed[component] = (this.data[at] & 0xFF) >> 7 != 0;
                this.dx[component] = (this.data[at + 1] & 0xFF);
                this.dy[component] = (this.data[at + 2] & 0xFF);
                if (this.precision[component] > 31 || this.dx[component] == 0 || this.dy[component] == 0) {
                    throw damaged("SIZ is damaged.");
                }

                // Each side on its own first: their product could overflow.
                var width = ceilDiv(this.x1, this.dx[component]) - ceilDiv(this.x0, this.dx[component]);
                var height = ceilDiv(this.y1, this.dy[component]) - ceilDiv(this.y0, this.dy[component]);
                if (width > maxSamples || height > maxSamples || width * height > maxSamples - samples) {
                    throw tooLarge();
                }

                if (width == 0 || height == 0) {
                    throw damaged("a component has no samples.");
                }

                samples += width * height;
            }

            spend(samples);
            main = new Header();
        }

        private int componentIndex(int[] at) {
            if (this.components < 257) {
                return this.data[at[0]++] & 0xFF;
            }

            at[0] += 2;
            return u16(this.data, at[0] - 2);
        }

        /** A marker segment of a main or tile-part header; others (TLM, PLM, PLT, CRG, COM) are skipped. */
        private void markerSegment(Header header, int marker, int from, int to) {
            var next = new int[] {from};
            var at = from;
            switch (marker) {
                case 0xFF50:
                    throw damaged("high-throughput codestreams (Part 15) are not supported.");
                case 0xFF52:
                    if (to - from < 10) {
                        throw damaged("COD is damaged.");
                    }

                    var style = (this.data[at] & 0xFF);
                    header.cod = new Defaults();
                    header.cod.order = (this.data[at + 1] & 0xFF);
                    header.cod.layers = u16(this.data, at + 2);
                    header.cod.mct = (this.data[at + 4] & 0xFF);
                    header.cod.sop = (style & 2) != 0;
                    header.cod.eph = (style & 4) != 0;
                    header.cod.coding = readCoding(at + 5, to, (style & 1) != 0);
                    if (header.cod.layers == 0 || header.cod.order > 4) {
                        throw damaged("COD is damaged.");
                    }

                    break;
                case 0xFF53:
                    if (at + (this.components < 257 ? 1 : 2) > to) {
                        throw damaged("COC is damaged.");
                    }

                    var coded = componentIndex(next);
                    at = next[0];
                    if (coded >= this.components || at >= to) {
                        throw damaged("COC is damaged.");
                    }

                    header.setCoc(coded, readCoding(at + 1, to, ((this.data[at] & 0xFF) & 1) != 0));
                    break;
                case 0xFF5C:
                    header.qcd = readQuantization(at, to);
                    break;
                case 0xFF5D:
                    if (at + (this.components < 257 ? 1 : 2) > to) {
                        throw damaged("QCC is damaged.");
                    }

                    var quantized = componentIndex(next);
                    at = next[0];
                    if (quantized >= this.components) {
                        throw damaged("QCC is damaged.");
                    }

                    header.setQcc(quantized, readQuantization(at, to));
                    break;
                case 0xFF5E:
                    if (at + (this.components < 257 ? 1 : 2) > to) {
                        throw damaged("RGN is damaged.");
                    }

                    var shifted = componentIndex(next);
                    at = next[0];
                    if (shifted >= this.components || at + 2 > to) {
                        throw damaged("RGN is damaged.");
                    }

                    header.setRoi(shifted, (this.data[at + 1] & 0xFF));
                    break;
                case 0xFF5F:
                    var size = this.components < 257 ? 7 : 9;
                    for (; at + size <= to; at += size) {
                        var entry = new int[] {at};
                        var resolutionStart = (this.data[entry[0]++] & 0xFF);
                        var componentStart = componentIndex(entry);
                        var layerEnd = u16(this.data, entry[0]);
                        entry[0] += 2;
                        var resolutionEnd = (this.data[entry[0]++] & 0xFF);
                        var componentEnd = componentIndex(entry);
                        if (componentEnd == 0) {
                            componentEnd = this.components < 257 ? 256 : 16384;
                        }

                        // At most 32 changes, main and tile together, as OpenJPEG takes.
                        if ((header == main ? 0 : main.progressions.size()) + header.progressions.size() >= 32) {
                            throw damaged("more than 32 progression order changes.");
                        }

                        header.progressions.add(new Progression(resolutionStart, componentStart, layerEnd, resolutionEnd, componentEnd, (this.data[entry[0]] & 0xFF)));
                        spend(1);
                    }

                    break;
                default:
                    break;
            }
        }

        private Coding readCoding(int at, int to, boolean precincts) {
            if (to - at < 5) {
                throw damaged("a coding style is damaged.");
            }

            var coding = new Coding();
            coding.levels = (this.data[at] & 0xFF);
            coding.blockWidth = ((this.data[at + 1] & 0xFF) & 0xF) + 2;
            coding.blockHeight = ((this.data[at + 2] & 0xFF) & 0xF) + 2;
            coding.blockStyle = (this.data[at + 3] & 0xFF);
            coding.reversible = (this.data[at + 4] & 0xFF) == 1;
            if (coding.levels > 32 || coding.blockWidth > 10 || coding.blockHeight > 10 || coding.blockWidth + coding.blockHeight > 12 || (this.data[at + 4] & 0xFF) > 1) {
                throw damaged("a coding style is damaged.");
            }

            if ((coding.blockStyle & 0x40) != 0) {
                throw damaged("high-throughput code-blocks (Part 15) are not supported.");
            }

            coding.precinctWidth = new int[coding.levels + 1];
            coding.precinctHeight = new int[coding.levels + 1];
            for (var resolution = 0; resolution <= coding.levels; resolution++) {
                if (!precincts) {
                    coding.precinctWidth[resolution] = 15;
                    coding.precinctHeight[resolution] = 15;
                    continue;
                }

                if (at + 5 + resolution >= to) {
                    throw damaged("a coding style is damaged.");
                }

                var size = (this.data[at + 5 + resolution] & 0xFF);
                coding.precinctWidth[resolution] = size & 0xF;
                coding.precinctHeight[resolution] = size >> 4;
                if (resolution > 0 && (coding.precinctWidth[resolution] == 0 || coding.precinctHeight[resolution] == 0)) {
                    throw damaged("a coding style is damaged.");
                }
            }

            return coding;
        }

        private Quantization readQuantization(int at, int to) {
            if (at >= to) {
                throw damaged("a quantization is damaged.");
            }

            var quantization = new Quantization();
            quantization.style = this.data[at] & 0x1F;
            quantization.guard = (this.data[at] & 0xFF) >> 5;
            var count = switch (quantization.style) {
                case 0 -> to - at - 1;
                case 1 -> to - at >= 3 ? 1 : 0;
                case 2 -> (to - at - 1) / 2;
                default -> throw damaged("a quantization is damaged.");
            };
            count = Math.min(count, 97);
            if (count == 0) {
                throw damaged("a quantization is damaged.");
            }

            quantization.exponent = new int[count];
            quantization.mantissa = new int[count];
            for (var band = 0; band < count; band++) {
                if (quantization.style == 0) {
                    quantization.exponent[band] = (this.data[at + 1 + band] & 0xFF) >> 3;
                } else {
                    var value = u16(this.data, at + 1 + 2 * band);
                    quantization.exponent[band] = value >> 11;
                    quantization.mantissa[band] = value & 0x7FF;
                }
            }

            return quantization;
        }

        /** A band's step exponent and mantissa (derived ones as OpenJPEG computes them). */
        private static int[] step(Quantization quantization, int band) {
            if (quantization.style == 1) {
                var exponent = band == 0 ? quantization.exponent[0] : Math.max(quantization.exponent[0] - (band - 1) / 3, 0);
                return new int[] {exponent, quantization.mantissa[0]};
            }

            if (band >= quantization.exponent.length) {
                throw damaged("a quantization has too few step sizes.");
            }

            return new int[] {quantization.exponent[band], quantization.mantissa[band]};
        }

        /** The first setting given. */
        @SafeVarargs
        private static <T> T first(T... settings) {
            for (var setting : settings) {
                if (setting != null) {
                    return setting;
                }
            }

            return null;
        }

        private void decodeTile(Tile tile, JpxComponent[] components) {
            var column = tile.index % this.tilesWide;
            var row = tile.index / this.tilesWide;
            var tx0 = Math.max(tileX0 + column * tileWidth, this.x0);
            var ty0 = Math.max(tileY0 + row * tileHeight, this.y0);
            var tx1 = Math.min(tileX0 + (column + 1) * tileWidth, this.x1);
            var ty1 = Math.min(tileY0 + (row + 1) * tileHeight, this.y1);
            var defaults = tile.header.cod != null ? tile.header.cod : main.cod;
            var parts = new TileComponent[this.components];
            for (var component = 0; component < this.components; component++) {
                var part = new TileComponent();
                part.x0 = ceilDiv(tx0, this.dx[component]);
                part.y0 = ceilDiv(ty0, this.dy[component]);
                part.x1 = ceilDiv(tx1, this.dx[component]);
                part.y1 = ceilDiv(ty1, this.dy[component]);
                part.dx = this.dx[component];
                part.dy = this.dy[component];
                part.coding = first(tile.header.coc(component), tile.header.cod == null ? null : tile.header.cod.coding, main.coc(component), main.cod.coding);
                part.quantization = first(tile.header.qcc(component), tile.header.qcd, main.qcc(component), main.qcd);
                part.roiShift = first(tile.header.roi(component), main.roi(component), 0);

                // A tile-component costs its structures even when it is tiny (many tiles of many components).
                spend(1000);
                layout(part, this.precision[component]);
                parts[component] = part;
            }

            readPackets(tile, parts, defaults, tx0, ty0, tx1, ty1);

            var tier1 = new Tier1(this);
            for (var component = 0; component < this.components; component++) {
                var part = parts[component];
                if (part.coding.reversible) {
                    part.integers = new int[Math.multiplyExact(part.width(), part.height())];
                } else {
                    part.floats = new float[Math.multiplyExact(part.width(), part.height())];
                }

                for (var resolution = 0; resolution < part.resolutions.length; resolution++) {
                    for (var band : part.resolutions[resolution].bands) {
                        // Where the band starts in the tile-component (as OpenJPEG lays the sub-bands out).
                        var offsetX = 0;
                        var offsetY = 0;
                        if (resolution > 0) {
                            var previous = part.resolutions[resolution - 1];
                            offsetX = (band.orientation & 1) != 0 ? (int) (previous.x1 - previous.x0) : 0;
                            offsetY = (band.orientation & 2) != 0 ? (int) (previous.y1 - previous.y0) : 0;
                        }

                        for (var precinct : band.precincts) {
                            for (var block : precinct.blocks) {
                                tier1.decode(block, band, part, offsetX + (int) (block.x0 - band.x0), offsetY + (int) (block.y0 - band.y0));
                            }
                        }
                    }
                }

                // Each level transforms its own resolution only: two passes over its rows and columns.
                spend(Arrays.stream(part.resolutions).skip(1).mapToLong(resolution -> 2 * (resolution.x1 - resolution.x0 + 1) * (resolution.y1 - resolution.y0 + 1)).sum());
                if (part.coding.reversible) {
                    Wavelet.inverse53(part);
                } else {
                    Wavelet.inverse97(part);
                }
            }

            // The component transform of the first three components, when they have the same size and transform.
            if (defaults.mct == 1 && this.components >= 3 && parts[0].width() == parts[1].width() && parts[0].width() == parts[2].width()
                && parts[0].height() == parts[1].height() && parts[0].height() == parts[2].height()
                && parts[0].coding.reversible == parts[1].coding.reversible && parts[0].coding.reversible == parts[2].coding.reversible) {
                spend((long) parts[0].width() * parts[0].height());
                if (parts[0].coding.reversible) {
                    var y = parts[0].integers;
                    var u = parts[1].integers;
                    var v = parts[2].integers;
                    for (var index = 0; index < y.length; index++) {
                        var g = y[index] - ((u[index] + v[index]) >> 2);
                        var next0 = v[index] + g;
                        var next1 = g;
                        var next2 = u[index] + g;
                        y[index] = next0;
                        u[index] = next1;
                        v[index] = next2;
                    }
                } else {
                    var y = parts[0].floats;
                    var u = parts[1].floats;
                    var v = parts[2].floats;
                    for (var index = 0; index < y.length; index++) {
                        var luma = y[index];
                        var cb = u[index];
                        var cr = v[index];
                        y[index] = Math.fma(cr, 1.402f, luma);
                        u[index] = Math.fma(-cr, 0.71414f, Math.fma(-cb, 0.34413f, luma));
                        v[index] = Math.fma(cb, 1.772f, luma);
                    }
                }
            }

            // Level shift and clamp (rounding to even, as lrintf), into the image.
            for (var component = 0; component < this.components; component++) {
                var part = parts[component];
                var target = components[component];
                var precision = this.precision[component];
                var min = this.signed[component] ? -(1L << (precision - 1)) : 0L;
                var max = this.signed[component] ? (1L << (precision - 1)) - 1 : (1L << precision) - 1;
                var shift = this.signed[component] ? 0L : 1L << (precision - 1);
                var left = (int) (part.x0 - ceilDiv(this.x0, this.dx[component]));
                var top = (int) (part.y0 - ceilDiv(this.y0, this.dy[component]));
                for (var y = 0; y < part.height(); y++) {
                    for (var x = 0; x < part.width(); x++) {
                        var index = y * part.width() + x;
                        long value;
                        if (part.coding.reversible) {
                            value = part.integers[index];
                        } else {
                            var real = part.floats[index];
                            value = real > Integer.MAX_VALUE ? max - shift : real < Integer.MIN_VALUE ? min - shift : (long) Math.rint(real);
                        }

                        target.data()[(top + y) * target.width() + left + x] = (int) Math.clamp(value + shift, min, max);
                    }
                }
            }
        }

        /** The resolutions, sub-bands, precincts and code-blocks of a tile-component (as OpenJPEG's opj_tcd_init_tile). */
        private void layout(TileComponent part, int precision) {
            var coding = part.coding;
            part.resolutions = new Resolution[coding.levels + 1];
            for (var r = 0; r <= coding.levels; r++) {
                var level = coding.levels - r;
                var resolution = new Resolution();
                resolution.x0 = ceilDivPow2(part.x0, level);
                resolution.y0 = ceilDivPow2(part.y0, level);
                resolution.x1 = ceilDivPow2(part.x1, level);
                resolution.y1 = ceilDivPow2(part.y1, level);
                resolution.precinctWidth = coding.precinctWidth[r];
                resolution.precinctHeight = coding.precinctHeight[r];
                part.resolutions[r] = resolution;
                var pdx = resolution.precinctWidth;
                var pdy = resolution.precinctHeight;
                var startX = resolution.x0 >> pdx << pdx;
                var startY = resolution.y0 >> pdy << pdy;
                var endX = ceilDivPow2(resolution.x1, pdx) << pdx;
                var endY = ceilDivPow2(resolution.y1, pdy) << pdy;
                var wide = resolution.x0 == resolution.x1 ? 0 : (endX - startX) >> pdx;
                var high = resolution.y0 == resolution.y1 ? 0 : (endY - startY) >> pdy;
                if (wide > maxSamples || high > maxSamples || wide * high > maxSamples) {
                    throw tooLarge();
                }

                resolution.wide = (int) wide;
                resolution.high = (int) high;
                spend(128 * wide * high);

                long groupX, groupY;
                int groupWidth, groupHeight;
                if (r == 0) {
                    groupX = startX;
                    groupY = startY;
                    groupWidth = pdx;
                    groupHeight = pdy;
                } else {
                    groupX = ceilDivPow2(startX, 1);
                    groupY = ceilDivPow2(startY, 1);
                    groupWidth = pdx - 1;
                    groupHeight = pdy - 1;
                }

                var blockWidth = Math.min(coding.blockWidth, groupWidth);
                var blockHeight = Math.min(coding.blockHeight, groupHeight);
                resolution.bands = new Band[r == 0 ? 1 : 3];
                for (var b = 0; b < resolution.bands.length; b++) {
                    var orientation = r == 0 ? 0 : b + 1;
                    var band = new Band();
                    band.orientation = orientation;
                    if (r == 0) {
                        band.x0 = resolution.x0;
                        band.y0 = resolution.y0;
                        band.x1 = resolution.x1;
                        band.y1 = resolution.y1;
                    } else {
                        var bx = orientation & 1;
                        var by = orientation >> 1;
                        band.x0 = ceilDivPow2(part.x0 - ((long) bx << level), level + 1);
                        band.y0 = ceilDivPow2(part.y0 - ((long) by << level), level + 1);
                        band.x1 = ceilDivPow2(part.x1 - ((long) bx << level), level + 1);
                        band.y1 = ceilDivPow2(part.y1 - ((long) by << level), level + 1);
                    }

                    // Steps: the decoder's gain is 0 for the 9/7 wavelet (OpenJPEG's BUG_WEIRD_TWO_INVK compensation).
                    var steps = step(part.quantization, r == 0 ? 0 : 3 * (r - 1) + orientation);
                    var exponent = steps[0];
                    var mantissa = steps[1];
                    var gain = !coding.reversible || orientation == 0 ? 0 : orientation == 3 ? 2 : 1;
                    band.stepSize = (float) ((1.0 + mantissa / 2048.0) * Math.pow(2.0, precision + gain - exponent));
                    band.bitplanes = exponent + part.quantization.guard - 1;
                    resolution.bands[b] = band;
                    band.precincts = new Precinct[resolution.wide * resolution.high];
                    for (var p = 0; p < band.precincts.length; p++) {
                        var precinct = new Precinct();
                        band.precincts[p] = precinct;
                        if (band.empty()) {
                            continue;
                        }

                        var cellX = groupX + ((long) (p % resolution.wide) << groupWidth);
                        var cellY = groupY + ((long) (p / resolution.wide) << groupHeight);
                        var x0 = Math.max(cellX, band.x0);
                        var y0 = Math.max(cellY, band.y0);
                        var x1 = Math.min(cellX + (1L << groupWidth), band.x1);
                        var y1 = Math.min(cellY + (1L << groupHeight), band.y1);
                        if (x0 >= x1 || y0 >= y1) {
                            continue;
                        }

                        var blockX = x0 >> blockWidth << blockWidth;
                        var blockY = y0 >> blockHeight << blockHeight;
                        precinct.wide = (int) (((ceilDivPow2(x1, blockWidth) << blockWidth) - blockX) >> blockWidth);
                        precinct.high = (int) (((ceilDivPow2(y1, blockHeight) << blockHeight) - blockY) >> blockHeight);
                        spend(128L * precinct.wide * precinct.high);
                        precinct.blocks = new CodeBlock[precinct.wide * precinct.high];
                        for (var k = 0; k < precinct.blocks.length; k++) {
                            var startBlockX = blockX + ((long) (k % precinct.wide) << blockWidth);
                            var startBlockY = blockY + ((long) (k / precinct.wide) << blockHeight);
                            var block = new CodeBlock();
                            block.x0 = Math.max(startBlockX, x0);
                            block.y0 = Math.max(startBlockY, y0);
                            block.x1 = Math.min(startBlockX + (1L << blockWidth), x1);
                            block.y1 = Math.min(startBlockY + (1L << blockHeight), y1);
                            block.style = coding.blockStyle;
                            precinct.blocks[k] = block;
                        }
                    }
                }
            }
        }

        /** The precinct whose first corner is at (x, y), or -1. */
        private static int at(TileComponent part, long[] tile, int resolution, long x, long y) {
            var tx0 = tile[0];
            var ty0 = tile[1];
            var tx1 = tile[2];
            var ty1 = tile[3];
            if (resolution >= part.resolutions.length) {
                return -1;
            }

            var res = part.resolutions[resolution];
            var level = part.resolutions.length - 1 - resolution;
            var scaleX = (long) part.dx << level;
            var scaleY = (long) part.dy << level;
            var rx0 = ceilDiv(tx0, scaleX);
            var ry0 = ceilDiv(ty0, scaleY);
            var rx1 = ceilDiv(tx1, scaleX);
            var ry1 = ceilDiv(ty1, scaleY);
            var px = res.precinctWidth + level;
            var py = res.precinctHeight + level;
            if (px > 40 || py > 40) {
                return -1;
            }

            if (!(y % ((long) part.dy << py) == 0 || (y == ty0 && ((ry0 << level) % (1L << py)) != 0))) {
                return -1;
            }

            if (!(x % ((long) part.dx << px) == 0 || (x == tx0 && ((rx0 << level) % (1L << px)) != 0))) {
                return -1;
            }

            if (res.wide == 0 || res.high == 0 || rx0 == rx1 || ry0 == ry1) {
                return -1;
            }

            var i = (ceilDiv(x, scaleX) >> res.precinctWidth) - (rx0 >> res.precinctWidth);
            var j = (ceilDiv(y, scaleY) >> res.precinctHeight) - (ry0 >> res.precinctHeight);
            if (i < 0 || j < 0 || i >= res.wide || j >= res.high) {
                return -1;
            }

            return (int) (i + j * res.wide);
        }

        private record Packet(int layer, int resolution, int component, int precinct) {}

        /** Reads a packet unless an earlier progression did. */
        private void packet(PacketReader reader, Set<Packet> read, TileComponent[] parts, int layer, int resolution, int component, int precinct) {
            // A packet remembered for a progression change costs its entry in the set.
            spend(read == null ? 1 : 32);
            if (read == null || read.add(new Packet(layer, resolution, component, precinct))) {
                reader.read(parts[component].resolutions[resolution], layer, precinct);
            }
        }

        /** The packets of a tile in its progression order or orders (B.12), each read once. */
        private void readPackets(Tile tile, TileComponent[] parts, Defaults defaults, long tx0, long ty0, long tx1, long ty1) {
            var body = tile.body.toByteArray();
            var headers = tile.packetHeaders == null ? null : tile.packetHeaders.toByteArray();
            var reader = new PacketReader(this, body, headers, defaults.sop, defaults.eph);
            var resolutions = Arrays.stream(parts).mapToInt(part -> part.resolutions.length).max().getAsInt();
            // A tile's progression changes come after the main header's (as OpenJPEG reads them).
            List<Progression> progressions = new ArrayList<>(main.progressions);
            progressions.addAll(tile.header.progressions);
            Set<Packet> read = null;
            if (progressions.isEmpty()) {
                progressions = List.of(new Progression(0, 0, defaults.layers, resolutions, this.components, defaults.order));
            } else {
                read = new HashSet<>();
            }

            // The smallest steps between precinct corners over all components and resolutions.
            long stepX = Long.MAX_VALUE, stepY = Long.MAX_VALUE;
            for (var part : parts) {
                for (var r = 0; r < part.resolutions.length; r++) {
                    var level = part.resolutions.length - 1 - r;
                    stepX = Math.min(stepX, (long) part.dx << Math.min(part.resolutions[r].precinctWidth + level, 40));
                    stepY = Math.min(stepY, (long) part.dy << Math.min(part.resolutions[r].precinctHeight + level, 40));
                }
            }

            var corners = new long[] {tx0, ty0, tx1, ty1};
            for (var progression : progressions) {
                var layers = Math.min(progression.layerEnd, defaults.layers);
                var resolutionEnd = Math.min(progression.resolutionEnd, resolutions);
                var componentEnd = Math.min(progression.componentEnd, this.components);
                if (layers <= 0 || progression.resolutionStart >= resolutionEnd || progression.componentStart >= componentEnd) {
                    continue;
                }

                switch (progression.order) {
                    case 0:
                        for (var l = 0; l < layers; l++) {
                            for (var r = progression.resolutionStart; r < resolutionEnd; r++) {
                                for (var c = progression.componentStart; c < componentEnd; c++) {
                                    spend(1);
                                    if (r < parts[c].resolutions.length) {
                                        var res = parts[c].resolutions[r];
                                        for (var p = 0; p < res.wide * res.high; p++) {
                                            packet(reader, read, parts, l, r, c, p);
                                        }
                                    }
                                }
                            }
                        }

                        break;
                    case 1:
                        for (var r = progression.resolutionStart; r < resolutionEnd; r++) {
                            for (var l = 0; l < layers; l++) {
                                for (var c = progression.componentStart; c < componentEnd; c++) {
                                    spend(1);
                                    if (r < parts[c].resolutions.length) {
                                        var res = parts[c].resolutions[r];
                                        for (var p = 0; p < res.wide * res.high; p++) {
                                            packet(reader, read, parts, l, r, c, p);
                                        }
                                    }
                                }
                            }
                        }

                        break;
                    case 2:
                        for (var r = progression.resolutionStart; r < resolutionEnd; r++) {
                            for (var y = ty0; y < ty1; y += stepY - y % stepY) {
                                for (var x = tx0; x < tx1; x += stepX - x % stepX) {
                                    spend(1);
                                    for (var c = progression.componentStart; c < componentEnd; c++) {
                                        spend(1);
                                        var p = at(parts[c], corners, r, x, y);
                                        if (p >= 0) {
                                            for (var l = 0; l < layers; l++) {
                                                packet(reader, read, parts, l, r, c, p);
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        break;
                    case 3:
                        for (var y = ty0; y < ty1; y += stepY - y % stepY) {
                            for (var x = tx0; x < tx1; x += stepX - x % stepX) {
                                spend(1);
                                for (var c = progression.componentStart; c < componentEnd; c++) {
                                    for (var r = progression.resolutionStart; r < resolutionEnd; r++) {
                                        spend(1);
                                        var p = at(parts[c], corners, r, x, y);
                                        if (p >= 0) {
                                            for (var l = 0; l < layers; l++) {
                                                packet(reader, read, parts, l, r, c, p);
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        break;
                    case 4:
                        for (var c = progression.componentStart; c < componentEnd; c++) {
                            for (var y = ty0; y < ty1; y += stepY - y % stepY) {
                                for (var x = tx0; x < tx1; x += stepX - x % stepX) {
                                    spend(1);
                                    for (var r = progression.resolutionStart; r < resolutionEnd; r++) {
                                        spend(1);
                                        var p = at(parts[c], corners, r, x, y);
                                        if (p >= 0) {
                                            for (var l = 0; l < layers; l++) {
                                                packet(reader, read, parts, l, r, c, p);
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        break;
                    default:
                        break;
                }
            }
        }
    }

    /** Packet headers and bodies (B.9, B.10): inclusion, zero bit-planes, passes and lengths, then the data. */
    private static final class PacketReader {
        private final Decoding decoding;
        private final byte[] body;
        private final byte[] headers;
        private final boolean sop;
        private final boolean eph;

        PacketReader(Decoding decoding, byte[] body, byte[] headers, boolean sop, boolean eph) {
            this.decoding = decoding;
            this.body = body;
            this.headers = headers;
            this.sop = sop;
            this.eph = eph;
            this.bits = new HeaderBits(headers != null ? headers : body);
        }

        private int bodyAt;
        private int headerAt;
        private final HeaderBits bits;
        private final List<CodeBlock> newBlocks = new ArrayList<>();
        private final List<Segment> newSegments = new ArrayList<>();
        private final int[] path = new int[64];

        void read(Resolution resolution, int layer, int precinctIndex) {
            if (sop && bodyAt + 6 <= body.length && (body[bodyAt] & 0xFF) == 0xFF && (body[bodyAt + 1] & 0xFF) == 0x91) {
                bodyAt += 6;
            }

            var source = headers != null ? headers : body;
            this.bits.start(headers == null ? bodyAt : headerAt, source.length);
            newBlocks.clear();
            newSegments.clear();
            if (this.bits.bit() != 0) {
                for (var band : resolution.bands) {
                    if (band.empty()) {
                        continue;
                    }

                    // The tag trees, made when the precinct's first packet comes.
                    var precinct = band.precincts[precinctIndex];
                    if (precinct.blocks.length > 0 && precinct.inclusion == null) {
                        precinct.inclusion = new TagTree(precinct.wide, precinct.high);
                        precinct.zeroPlanes = new TagTree(precinct.wide, precinct.high);
                    }

                    for (var index = 0; index < precinct.blocks.length; index++) {
                        var block = precinct.blocks[index];
                        decoding.spend(1);
                        var first = block.segments.size() == 0;
                        var included = first ? precinct.inclusion.decode(this.bits, index, layer + 1, this.path) : this.bits.bit() != 0;
                        if (!included) {
                            continue;
                        }

                        if (first) {
                            var zero = 0;
                            while (!precinct.zeroPlanes.decode(this.bits, index, zero, this.path)) {
                                if (++zero > 74) {
                                    throw damaged("a code-block has too many zero bit-planes.");
                                }
                            }

                            block.bitplanes = band.bitplanes + 1 - zero;
                            block.lengthBits = 3;
                        }

                        var passes = passes();
                        while (this.bits.bit() != 0) {
                            block.lengthBits++;
                        }

                        Segment segment;
                        if (first) {
                            segment = newSegment(block, decoding);
                        } else {
                            segment = block.segments.get(block.segments.size() - 1);
                            if (segment.passes + segment.newPasses == segment.maxPasses) {
                                segment = newSegment(block, decoding);
                            }
                        }

                        while (true) {
                            var take = Math.min(segment.maxPasses - segment.passes, passes);
                            var bits = block.lengthBits + log2(take);
                            if (bits > 32) {
                                throw damaged("a code-block length takes more than 32 bits.");
                            }

                            segment.newPasses = take;
                            segment.newLength = this.bits.bits(bits);
                            if (segment.newLength < 0) {
                                throw damaged("a code-block length is out of range.");
                            }

                            newBlocks.add(block);
                            newSegments.add(segment);
                            passes -= take;
                            if (passes <= 0) {
                                break;
                            }

                            segment = newSegment(block, decoding);
                        }
                    }
                }
            }

            this.bits.align();
            var position = this.bits.position;
            if (eph && position + 2 <= source.length && (source[position] & 0xFF) == 0xFF && (source[position + 1] & 0xFF) == 0x92) {
                position += 2;
            }

            if (headers == null) {
                bodyAt = position;
            } else {
                headerAt = position;
            }

            // The bodies: data cut short is taken as far as it goes.
            for (var index = 0; index < newSegments.size(); index++) {
                var block = newBlocks.get(index);
                var segment = newSegments.get(index);
                var length = Math.min(segment.newLength, body.length - bodyAt);
                block.data.write(body, bodyAt, length);

                decoding.spend(length);
                bodyAt += length;
                segment.length += length;
                segment.passes += segment.newPasses;
                segment.newPasses = 0;
            }
        }

        private static int log2(int value) {
            return value <= 1 ? 0 : 31 - Integer.numberOfLeadingZeros(value);
        }

        /** The number of new passes (Table B.4). */
        private int passes() {
            if (this.bits.bit() == 0) {
                return 1;
            }

            if (this.bits.bit() == 0) {
                return 2;
            }

            var two = this.bits.bits(2);
            if (two != 3) {
                return 3 + two;
            }

            var five = this.bits.bits(5);
            return five != 31 ? 6 + five : 37 + this.bits.bits(7);
        }

        /** A code-block's next codeword segment, as long as its style allows (as OpenJPEG's opj_t2_init_seg). */
        private static Segment newSegment(CodeBlock block, Decoding decoding) {
            if (block.segments.size() > 255) {
                throw damaged("a code-block has too many segments.");
            }

            decoding.spend(1);
            var style = block.style;
            int max;
            if ((style & TERM_ALL) != 0) {
                max = 1;
            } else if ((style & LAZY) != 0) {
                max = block.segments.size() == 0 ? 10 : (block.segments.get(block.segments.size() - 1).maxPasses == 1 || block.segments.get(block.segments.size() - 1).maxPasses == 10) ? 2 : 1;
            } else {
                max = 109;
            }

            var segment = new Segment();
            segment.maxPasses = max;
            block.segments.add(segment);
            return segment;
        }
    }

    /**
     * Tier-1 decoding of a code-block (annex D) as OpenJPEG's opj_t1_decode_cblk: values twice as large as the
     * coefficients, a coded bit-plane reconstructed at half its next step; then the region of interest shifted down
     * and the values dequantized into the tile-component.
     */
    private static final class Tier1 {
        private final Decoding decoding;

        Tier1(Decoding decoding) {
            this.decoding = decoding;
        }

        private static final int SIGNIFICANT = 1;
        private static final int NEGATIVE = 2;
        private static final int VISITED = 4;
        private static final int REFINED = 8;
        private static final int AGGREGATION = 17;
        private static final int UNIFORM = 18;

        private int[] values = new int[4096];
        private byte[] flags = new byte[66 * 66];
        private final byte[] contexts = new byte[19];
        private int width;
        private int height;
        private int stride;

        void decode(CodeBlock block, Band band, TileComponent part, int x, int y) {
            var width = (int) (block.x1 - block.x0);
            var height = (int) (block.y1 - block.y0);
            if (width <= 0 || height <= 0 || block.segments.size() == 0) {
                return;
            }

            this.width = width;
            this.height = height;
            this.stride = width + 2;
            if (values.length < width * height) {
                values = new int[width * height];
            }

            if (flags.length < this.stride * (height + 2)) {
                flags = new byte[this.stride * (height + 2)];
            }

            Arrays.fill(values, 0, width * height, 0);
            Arrays.fill(flags, 0, this.stride * (height + 2), (byte) 0);
            resetContexts();
            var style = block.style;
            var plane = part.roiShift + block.bitplanes;
            if (plane >= 31) {
                throw damaged("a code-block has more than 30 bit-planes.");
            }

            var data = block.data.toByteArray();
            var passType = 2;
            var offset = 0;
            for (var segment : block.segments) {
                var raw = plane <= block.bitplanes - 4 && passType < 2 && (style & LAZY) != 0;
                var arithmetic = new Jbig2Decoder.Arithmetic(data, offset, offset + segment.length);
                var bits = new RawBits(data, offset, offset + segment.length);
                offset += segment.length;
                for (var pass = 0; pass < segment.passes && plane >= 1; pass++) {
                    decoding.spend((long) width * height);
                    switch (passType) {
                        case 0:
                            significance(arithmetic, raw ? bits : null, plane, band.orientation, style);
                            break;
                        case 1:
                            refinement(arithmetic, raw ? bits : null, plane, style);
                            break;
                        default:
                            cleanup(arithmetic, plane, band.orientation, style);
                            break;
                    }

                    if ((style & RESET) != 0 && !raw) {
                        resetContexts();
                    }

                    if (++passType == 3) {
                        passType = 0;
                        plane--;
                    }
                }
            }

            var roi = part.roiShift;
            var half = 0.5f * band.stepSize;
            for (var row = 0; row < height; row++) {
                for (var column = 0; column < width; column++) {
                    var value = values[row * width + column];
                    if (roi > 0) {
                        var magnitude = Math.abs(value);
                        if (roi >= 31) {
                            value = 0;
                        } else if (magnitude >= 1 << roi) {
                            magnitude >>= roi;
                            value = value < 0 ? -magnitude : magnitude;
                        }
                    }

                    var target = (y + row) * part.width() + x + column;
                    if (part.coding.reversible) {
                        part.integers[target] = value / 2;
                    } else {
                        part.floats[target] = value * half;
                    }
                }
            }
        }

        private void resetContexts() {
            Arrays.fill(contexts, (byte) 0);
            contexts[UNIFORM] = 46 << 1;
            contexts[AGGREGATION] = 3 << 1;
            contexts[0] = 4 << 1;
        }

        private int flag(int at) {
            return (flags[at] & 0xFF) & SIGNIFICANT;
        }

        /** The zero coding context (Table D.1); vertically causal coding ignores the stripe below. */
        private int zeroContext(int at, int orientation, boolean causal) {
            var stride = this.stride;
            var h = flag(at - 1) + flag(at + 1);
            var v = flag(at - stride) + (causal ? 0 : flag(at + stride));
            var d = flag(at - stride - 1) + flag(at - stride + 1) + (causal ? 0 : flag(at + stride - 1) + flag(at + stride + 1));
            if (orientation == 3) {
                var hv = h + v;
                return d >= 3 ? 8 : d == 2 ? hv >= 1 ? 7 : 6 : d == 1 ? hv >= 2 ? 5 : hv == 1 ? 4 : 3 : hv >= 2 ? 2 : hv;
            }

            if (orientation == 1) {
                var next0 = v;
                var next1 = h;
                h = next0;
                v = next1;
            }

            return h == 2 ? 8 : h == 1 ? v >= 1 ? 7 : d >= 1 ? 6 : 5 : v == 2 ? 4 : v == 1 ? 3 : d >= 2 ? 2 : d;
        }

        private int contribution(int at) {
            return ((flags[at] & 0xFF) & SIGNIFICANT) == 0 ? 0 : ((flags[at] & 0xFF) & NEGATIVE) != 0 ? -1 : 1;
        }

        /** A sign (Table D.3): 1 for negative. */
        private int sign(Jbig2Decoder.Arithmetic arithmetic, int at, boolean causal) {
            var h = Math.clamp(contribution(at - 1) + contribution(at + 1), -1, 1);
            var v = Math.clamp(contribution(at - this.stride) + (causal ? 0 : contribution(at + this.stride)), -1, 1);
            // Table D.3: contexts 9 to 13, the negative half mirrored.
            var flip = h < 0 || h == 0 && v < 0 ? 1 : 0;
            var context = h == 0 ? 9 + Math.abs(v) : 12 + h * v;
            return arithmetic.decode(contexts, context) ^ flip;
        }

        private void set(int at, int index, int negative, int value) {
            flags[at] |= (byte) (SIGNIFICANT | (negative != 0 ? NEGATIVE : 0));
            values[index] = negative != 0 ? -value : value;
        }

        private void significance(Jbig2Decoder.Arithmetic arithmetic, RawBits raw, int plane, int orientation, int style) {
            var one = 1 << plane;
            var value = one | one >> 1;
            var causalStyle = (style & VERTICALLY_CAUSAL) != 0;
            for (var top = 0; top < this.height; top += 4) {
                for (var x = 0; x < this.width; x++) {
                    for (var y = top; y < Math.min(top + 4, this.height); y++) {
                        var at = (y + 1) * this.stride + x + 1;
                        if (((flags[at] & 0xFF) & SIGNIFICANT) != 0) {
                            continue;
                        }

                        var causal = causalStyle && (y & 3) == 3;
                        var context = zeroContext(at, orientation, causal);
                        if (context == 0) {
                            continue;
                        }

                        flags[at] |= VISITED;
                        if ((raw == null ? arithmetic.decode(contexts, context) : raw.bit()) != 0) {
                            set(at, y * this.width + x, raw == null ? sign(arithmetic, at, causal) : raw.bit(), value);
                        }
                    }
                }
            }
        }

        private void refinement(Jbig2Decoder.Arithmetic arithmetic, RawBits raw, int plane, int style) {
            var half = (1 << plane) >> 1;
            var causalStyle = (style & VERTICALLY_CAUSAL) != 0;
            for (var top = 0; top < this.height; top += 4) {
                for (var x = 0; x < this.width; x++) {
                    for (var y = top; y < Math.min(top + 4, this.height); y++) {
                        var at = (y + 1) * this.stride + x + 1;
                        if (((flags[at] & 0xFF) & (SIGNIFICANT | VISITED)) != SIGNIFICANT) {
                            continue;
                        }

                        int bit;
                        if (raw != null) {
                            bit = raw.bit();
                        } else {
                            var causal = causalStyle && (y & 3) == 3;
                            var stride = this.stride;
                            var neighbours = flag(at - 1) | flag(at + 1) | flag(at - stride - 1) | flag(at - stride) | flag(at - stride + 1)
                                | (causal ? 0 : flag(at + stride - 1) | flag(at + stride) | flag(at + stride + 1));
                            var context = ((flags[at] & 0xFF) & REFINED) != 0 ? 16 : neighbours != 0 ? 15 : 14;
                            bit = arithmetic.decode(contexts, context);
                        }

                        var index = y * this.width + x;
                        values[index] += (bit ^ (values[index] < 0 ? 1 : 0)) != 0 ? half : -half;
                        flags[at] |= REFINED;
                    }
                }
            }
        }

        private void cleanup(Jbig2Decoder.Arithmetic arithmetic, int plane, int orientation, int style) {
            var one = 1 << plane;
            var value = one | one >> 1;
            var causalStyle = (style & VERTICALLY_CAUSAL) != 0;
            for (var top = 0; top < this.height; top += 4) {
                for (var x = 0; x < this.width; x++) {
                    var y = top;
                    if (top + 4 <= this.height) {
                        // Run mode: four samples not yet coded, insignificant, with insignificant neighbours.
                        var run = true;
                        for (var k = 0; k < 4 && run; k++) {
                            var at = (top + k + 1) * this.stride + x + 1;
                            run = ((flags[at] & 0xFF) & (SIGNIFICANT | VISITED)) == 0 && zeroContext(at, orientation, causalStyle && k == 3) == 0;
                        }

                        if (run) {
                            if (arithmetic.decode(contexts, AGGREGATION) == 0) {
                                continue;
                            }

                            var first = arithmetic.decode(contexts, UNIFORM) << 1;
                            first |= arithmetic.decode(contexts, UNIFORM);
                            y = top + first;
                            var at = (y + 1) * this.stride + x + 1;
                            set(at, y * this.width + x, sign(arithmetic, at, causalStyle && (y & 3) == 3), value);
                            y++;
                        }
                    }

                    for (; y < Math.min(top + 4, this.height); y++) {
                        var at = (y + 1) * this.stride + x + 1;
                        if (((flags[at] & 0xFF) & (SIGNIFICANT | VISITED)) != 0) {
                            continue;
                        }

                        var causal = causalStyle && (y & 3) == 3;
                        if (arithmetic.decode(contexts, zeroContext(at, orientation, causal)) != 0) {
                            set(at, y * this.width + x, sign(arithmetic, at, causal), value);
                        }
                    }
                }
            }

            for (var index = 0; index < this.stride * (this.height + 2); index++) {
                flags[index] &= (byte) ~VISITED;
            }

            if ((style & SEGMENTATION_SYMBOLS) != 0) {
                for (var symbol = 0; symbol < 4; symbol++) {
                    arithmetic.decode(contexts, UNIFORM);
                }
            }
        }
    }

    /**
     * The inverse wavelets (annex F), each resolution's rows then its columns: the 5/3 in integers, the 9/7 in single
     * precision with OpenJPEG's steps (its scaling by K and 2/K, and fused multiply-adds as clang contracts them).
     */
    private static final class Wavelet {
        private static final float ALPHA = -1.586134342f;
        private static final float BETA = -0.052980118f;
        private static final float GAMMA = 0.882911075f;
        private static final float DELTA = 0.443506852f;
        private static final float K = 1.230174105f;
        private static final float TWO_INV_K = 1.625732422f;

        private interface Line {
            void lift(int start, int step, int n, int low, int parity);
        }

        static void inverse53(TileComponent part) {
            var buffer = new int[2 * Math.max(part.width(), part.height()) + 2];
            inverse(part, (start, step, n, low, parity) -> lift53(part.integers, start, step, n, low, parity, buffer));
        }

        static void inverse97(TileComponent part) {
            var buffer = new float[2 * Math.max(part.width(), part.height()) + 2];
            inverse(part, (start, step, n, low, parity) -> lift97(part.floats, start, step, n, low, parity, buffer));
        }

        private static void inverse(TileComponent part, Line line) {
            var resolutions = part.resolutions;
            var width = (int) (resolutions[0].x1 - resolutions[0].x0);
            var height = (int) (resolutions[0].y1 - resolutions[0].y0);
            for (var r = 1; r < resolutions.length; r++) {
                var lowWidth = width;
                var lowHeight = height;
                width = (int) (resolutions[r].x1 - resolutions[r].x0);
                height = (int) (resolutions[r].y1 - resolutions[r].y0);
                var parityX = (int) (resolutions[r].x0 & 1);
                var parityY = (int) (resolutions[r].y0 & 1);
                for (var row = 0; row < height; row++) {
                    line.lift(row * part.width(), 1, width, lowWidth, parityX);
                }

                for (var column = 0; column < width; column++) {
                    line.lift(column, part.width(), height, lowHeight, parityY);
                }
            }
        }

        private static void lift53(int[] data, int start, int step, int n, int low, int parity, int[] x) {
            if (n <= 1) {
                // A lone sample on an odd coordinate is halved (as OpenJPEG does it, towards 0).
                if (n == 1 && parity == 1) {
                    data[start] /= 2;
                }

                return;
            }

            var high = n - low;
            for (var i = 0; i < low; i++) {
                x[parity + 2 * i] = data[start + i * step];
            }

            for (var i = 0; i < high; i++) {
                x[1 - parity + 2 * i] = data[start + (low + i) * step];
            }

            for (var k = parity; k < n; k += 2) {
                var left = k == 0 ? 1 : k - 1;
                var right = k + 1 >= n ? k - 1 : k + 1;
                x[k] -= (x[left] + x[right] + 2) >> 2;
            }

            for (var k = 1 - parity; k < n; k += 2) {
                var left = k == 0 ? 1 : k - 1;
                var right = k + 1 >= n ? k - 1 : k + 1;
                x[k] += (x[left] + x[right]) >> 1;
            }

            for (var k = 0; k < n; k++) {
                data[start + k * step] = x[k];
            }
        }

        private static void lift97(float[] data, int start, int step, int n, int low, int parity, float[] x) {
            if (n <= 1) {
                return;
            }

            var high = n - low;
            var a = parity;
            var b = 1 - parity;
            for (var i = 0; i < low; i++) {
                x[a + 2 * i] = data[start + i * step] * K;
            }

            for (var i = 0; i < high; i++) {
                x[b + 2 * i] = data[start + (low + i) * step] * TWO_INV_K;
            }

            step(x, a, b, low, Math.min(low, high - a), -DELTA);
            step(x, b, a, high, Math.min(high, low - b), -GAMMA);
            step(x, a, b, low, Math.min(low, high - a), -BETA);
            step(x, b, a, high, Math.min(high, low - b), -ALPHA);
            for (var k = 0; k < n; k++) {
                data[start + k * step] = x[k];
            }
        }

        /** A lifting step on the samples of one parity from their neighbours (OpenJPEG's opj_v8dwt_decode_step2). */
        private static void step(float[] x, int target, int other, int count, int paired, float c) {
            var end = Math.min(count, paired);
            for (var i = 0; i < end; i++) {
                var at = target + 2 * i;
                x[at] = Math.fma(x[i == 0 ? other : at - 1] + x[at + 1], c, x[at]);
            }

            if (paired < count) {
                var at = target + 2 * paired;
                x[at] = Math.fma(x[at - 1], c + c, x[at]);
            }
        }
    }
}
