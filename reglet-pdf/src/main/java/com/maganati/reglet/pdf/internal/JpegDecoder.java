package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.ImageException;
import java.util.Arrays;
import java.util.function.IntUnaryOperator;

/**
 * A JPEG decoder for PDF images (DCTDecode, ADR-0053 phase 7c): baseline and progressive Huffman-coded JPEG with
 * 8-bit samples, any sampling factors, restart intervals, the Adobe and JFIF colour conventions. It decodes as
 * libjpeg-turbo does by default (the integer inverse DCT, triangle ("fancy") upsampling of 2:1 components, the
 * integer YCbCr conversion), so that pages match what poppler draws. Data cut short leaves the rest of the image
 * mid-grey, as libjpeg does; damaged headers, arithmetic coding, lossless and 12-bit JPEGs are refused.
 */
public final class JpegDecoder {
    private static final int[] ZIG_ZAG = {
        0, 1, 8, 16, 9, 2, 3, 10, 17, 24, 32, 25, 18, 11, 4, 5, 12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6, 7, 14, 21,
        28, 35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51, 58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61,
        54, 47, 55, 62, 63,
    };

    private static final class Component {
        int id;
        int h;
        int v;
        int quantTable;
        int blocksPerLine;
        int blocksPerColumn;
        short[] coefficients = new short[0];
        int dcTable;
        int acTable;
        int predictor;
    }

    private static final class Huffman {
        // Codes of up to eight bits are found in one step: the value and length by the next eight bits.
        final byte[] fastLength = new byte[256];
        final byte[] fastValue = new byte[256];
        final int[] maxCode = new int[18];
        final int[] offset = new int[17];
        byte[] values = new byte[0];
    }

    public static JpegImage decode(byte[] data, Integer colorTransform, long maxSamples) {
        return decode(data, colorTransform, maxSamples, Long.MAX_VALUE);
    }

    public static JpegImage decode(byte[] data, Integer colorTransform, long maxSamples, long maxPixels) {
        try {
            return new Reader(data, maxSamples, maxPixels).read(colorTransform);
        } catch (ImageException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new ImageException("JPEG: the image is damaged.", exception);
        }
    }

    private static final class Reader {
        private final byte[] data;
        private final long maxSamples;
        private final long maxPixels;

        Reader(byte[] data, long maxSamples, long maxPixels) {
            this.data = data;
            this.maxSamples = maxSamples;
            this.maxPixels = maxPixels;
        }

        /** The blocks all scans may decode: a progressive JPEG has about ten scans; thousands are an attack. */
        private long blockBudget;

        private final int[][] quant = new int[4][];
        private final Huffman[] dc = new Huffman[4];
        private final Huffman[] ac = new Huffman[4];
        private Component[] components = new Component[0];
        private int width;
        private int height;
        private int maxH = 1;
        private int maxV = 1;
        private int mcusPerLine;
        private int mcusPerColumn;
        private boolean progressive;
        private boolean jfif;
        private int adobe = -1;
        private int restartInterval;
        private int at = 2;

        // The entropy-coded data.
        private int bits;
        private int bitCount;
        private boolean hitMarker;
        private int eobRun;

        JpegImage read(Integer colorTransform) {
            if (data.length < 4 || (data[0] & 0xFF) != 0xFF || (data[1] & 0xFF) != 0xD8) {
                throw new ImageException("JPEG: the data does not start with a JPEG marker.");
            }

            var frame = false;
            while (true) {
                var marker = nextMarker();
                if ((marker < 0 || marker == 0xD9)) {
                    break;
                }

                if ((marker == 0xD8 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7))) {
                    continue;
                }

                var length = this.at + 2 <= data.length ? u16(this.at) : 0;
                var start = this.at + 2;
                var end = this.at + length;
                if (length < 2 || end > data.length) {
                    // A segment past the end: what came before is all there is.
                    break;
                }

                switch (marker) {
                    case 0xE0:
                        jfif |= length >= 7 && (data[start] & 0xFF) == 'J' && (data[start + 1] & 0xFF) == 'F' && (data[start + 2] & 0xFF) == 'I' && (data[start + 3] & 0xFF) == 'F' && (data[start + 4] & 0xFF) == 0;
                        break;
                    case 0xEE:
                        if (length >= 14 && data[start] == 'A' && data[start + 1] == 'd' && data[start + 2] == 'o' && data[start + 3] == 'b' && data[start + 4] == 'e') {
                            adobe = data[start + 11] & 0xFF;
                        }
                        break;
                    case 0xDB:
                        readQuantTables(start, end);
                        break;
                    case 0xC4:
                        readHuffmanTables(start, end);
                        break;
                    case 0xDD:
                        restartInterval = u16(start);
                        break;
                    case 0xC0, 0xC1, 0xC2:
                        if (frame) {
                            throw new ImageException("JPEG: the image has more than one frame.");
                        }

                        readFrame(start, marker == 0xC2);
                        frame = true;
                        break;
                    case 0xC3, 0xC5, 0xC6, 0xC7, 0xC9, 0xCA, 0xCB, 0xCD, 0xCE, 0xCF:
                        throw new ImageException("JPEG: lossless, hierarchical and arithmetic-coded JPEG are not decoded.");
                    case 0xDA:
                        if (!frame) {
                            throw new ImageException("JPEG: a scan comes before the frame.");
                        }

                        this.at = end;
                        readScan(start);
                        continue;
                    default:
                        break;
                }

                this.at = end;
            }

            if (!frame) {
                throw new ImageException("JPEG: the image has no frame.");
            }

            return output(colorTransform);
        }

        private int u16(int at) {
            return (data[at] & 0xFF) << 8 | (data[at + 1] & 0xFF);
        }

        /** The next marker from {@code _at} on (fill bytes skipped), or -1 at the end. */
        private int nextMarker() {
            while (this.at + 1 < data.length) {
                if ((data[this.at] & 0xFF) == 0xFF && !((data[this.at + 1] & 0xFF) == 0x00 || (data[this.at + 1] & 0xFF) == 0xFF)) {
                    var marker = (data[this.at + 1] & 0xFF);
                    this.at += 2;
                    return marker;
                }

                this.at++;
            }

            return -1;
        }

        private void readQuantTables(int at, int end) {
            while (at < end) {
                var precision = (data[at] & 0xFF) >> 4;
                var id = (data[at] & 0xFF) & 3;
                at++;
                var table = new int[64];
                for (var k = 0; k < 64; k++) {
                    table[ZIG_ZAG[k]] = precision == 0 ? (data[at + k] & 0xFF) : u16(at + 2 * k);
                }

                at += precision == 0 ? 64 : 128;
                this.quant[id] = table;
            }
        }

        private void readHuffmanTables(int at, int end) {
            while (at + 17 <= end) {
                var kind = (data[at] & 0xFF) >> 4;
                var id = (data[at] & 0xFF) & 3;
                var counts = new int[17];
                var total = 0;
                for (var length = 1; length <= 16; length++) {
                    counts[length] = (data[at + length] & 0xFF);
                    total += counts[length];
                }

                at += 17;
                if (total > 256 || at + total > end) {
                    throw new ImageException("JPEG: a Huffman table is damaged.");
                }

                var table = new Huffman();
                table.values = Arrays.copyOfRange(data, at, at + total);
                at += total;

                // Canonical codes: each length's codes follow the last of the shorter ones.
                var code = 0;
                var index = 0;
                for (var length = 1; length <= 16; length++) {
                    table.offset[length] = index - code;
                    for (var count = 0; count < counts[length]; count++) {
                        if (length <= 8) {
                            var shift = 8 - length;
                            for (var fill = 0; fill < 1 << shift; fill++) {
                                table.fastLength[(code << shift) | fill] = (byte) length;
                                table.fastValue[(code << shift) | fill] = table.values[index];
                            }
                        }

                        code++;
                        index++;
                    }

                    table.maxCode[length] = counts[length] > 0 ? code - 1 : -1;
                    code <<= 1;
                }

                table.maxCode[17] = Integer.MAX_VALUE;
                (kind == 0 ? this.dc : ac)[id] = table;
            }
        }

        private void readFrame(int at, boolean progressive) {
            if ((data[at] & 0xFF) != 8) {
                throw new ImageException("JPEG: only 8-bit JPEG is decoded.");
            }

            this.progressive = progressive;
            this.height = u16(at + 1);
            this.width = u16(at + 3);
            var count = (data[at + 5] & 0xFF);
            if (this.width == 0 || this.height == 0 || (count == 0 || count == 2 || count > 4)) {
                throw new ImageException("JPEG: the frame's size or component count is not supported.");
            }

            if ((long) this.width * this.height * count > maxSamples || (long) this.width * this.height > maxPixels) {
                throw new ImageException("JPEG: the image has more pixels than the limit allows.");
            }

            components = new Component[count];
            for (var index = 0; index < count; index++) {
                var spec = at + 6 + index * 3;
                var component = new Component();
                component.id = data[spec] & 0xFF;
                component.h = (data[spec + 1] & 0xFF) >> 4;
                component.v = data[spec + 1] & 15;
                component.quantTable = data[spec + 2] & 3;
                if ((component.h < 1 || component.h > 4) || (component.v < 1 || component.v > 4)) {
                    throw new ImageException("JPEG: a sampling factor is out of range.");
                }

                components[index] = component;
            }

            maxH = Arrays.stream(components).mapToInt(component -> component.h).max().getAsInt();
            maxV = Arrays.stream(components).mapToInt(component -> component.v).max().getAsInt();
            mcusPerLine = (this.width + 8 * maxH - 1) / (8 * maxH);
            mcusPerColumn = (this.height + 8 * maxV - 1) / (8 * maxV);
            for (var component : components) {
                component.blocksPerLine = mcusPerLine * component.h;
                component.blocksPerColumn = mcusPerColumn * component.v;
                component.coefficients = new short[Math.multiplyExact(component.blocksPerLine * component.blocksPerColumn, 64)];
                blockBudget += 16L * component.blocksPerLine * component.blocksPerColumn;
            }

            blockBudget += 1_000_000;
        }

        private void readScan(int at) {
            var count = (data[at] & 0xFF);
            if ((count < 1 || count > 4) || count > components.length) {
                throw new ImageException("JPEG: a scan has no components or more than the frame.");
            }

            var scan = new Component[count];
            for (var index = 0; index < count; index++) {
                var id = (data[at + 1 + index * 2] & 0xFF);
                var tables = (data[at + 2 + index * 2] & 0xFF);
                var component = Arrays.stream(components).filter(candidate -> candidate.id == id).findFirst()
                    .orElseThrow(() -> new ImageException("JPEG: a scan names a component the frame does not have."));
                component.dcTable = tables >> 4 & 3;
                component.acTable = tables & 3;
                scan[index] = component;
            }

            var parameters = at + 1 + count * 2;
            var spectralStart = (data[parameters] & 0xFF);
            var spectralEnd = Math.min(data[parameters + 1] & 0xFF, 63);
            var successiveHigh = (data[parameters + 2] & 0xFF) >> 4;
            var successiveLow = (data[parameters + 2] & 0xFF) & 15;
            if (!this.progressive) {
                spectralStart = 0;
                spectralEnd = 63;
                successiveHigh = 0;
                successiveLow = 0;
            }

            for (var component : scan) {
                component.predictor = 0;
            }

            this.bits = 0;
            bitCount = 0;
            hitMarker = false;
            eobRun = 0;

            // One component alone is coded block by block over its own extent; several are interleaved in MCUs.
            int units;
            int unitsPerLine;
            if (count == 1) {
                var component = scan[0];
                unitsPerLine = (int) Math.ceil(Math.ceil(this.width * component.h / (double) maxH) / 8);
                units = unitsPerLine * (int) Math.ceil(Math.ceil(this.height * component.v / (double) maxV) / 8);
            } else {
                unitsPerLine = mcusPerLine;
                units = mcusPerLine * mcusPerColumn;
            }

            blockBudget -= (long) units * Arrays.stream(scan).mapToInt(component -> count == 1 ? 1 : component.h * component.v).sum();
            if (blockBudget < 0) {
                throw new ImageException("JPEG: the scans take more work than the limit allows.");
            }

            for (var unit = 0; unit < units; unit++) {
                if (restartInterval > 0 && unit > 0 && unit % restartInterval == 0) {
                    restart(scan);
                }

                if (count == 1) {
                    decodeBlock(scan[0], unit / unitsPerLine, unit % unitsPerLine, spectralStart, spectralEnd, successiveHigh, successiveLow);
                    continue;
                }

                var row = unit / unitsPerLine;
                var column = unit % unitsPerLine;
                for (var component : scan) {
                    for (var v = 0; v < component.v; v++) {
                        for (var h = 0; h < component.h; h++) {
                            decodeBlock(component, row * component.v + v, column * component.h + h, spectralStart, spectralEnd, successiveHigh, successiveLow);
                        }
                    }
                }
            }

            // The scan ends at the next marker.
            while (this.at + 1 < data.length && !((data[this.at] & 0xFF) == 0xFF && (!((data[this.at + 1] & 0xFF) == 0x00 || (data[this.at + 1] & 0xFF) == 0xFF) && !((data[this.at + 1] & 0xFF) >= 0xD0 && (data[this.at + 1] & 0xFF) <= 0xD7)))) {
                this.at++;
            }
        }

        /** At a restart marker the bits, predictions and end-of-band runs start over. */
        private void restart(Component[] scan) {
            this.bits = 0;
            bitCount = 0;
            eobRun = 0;
            for (var component : scan) {
                component.predictor = 0;
            }

            // Find the RSTn marker; data cut short or damaged goes on without it, as libjpeg resynchronizes.
            hitMarker = false;
            while (this.at + 1 < data.length) {
                if ((data[this.at] & 0xFF) == 0xFF && ((data[this.at + 1] & 0xFF) >= 0xD0 && (data[this.at + 1] & 0xFF) <= 0xD7)) {
                    this.at += 2;
                    return;
                }

                if ((data[this.at] & 0xFF) == 0xFF && !((data[this.at + 1] & 0xFF) == 0x00 || (data[this.at + 1] & 0xFF) == 0xFF)) {
                    hitMarker = true;
                    return;
                }

                this.at++;
            }
        }

        private void decodeBlock(Component component, int blockRow, int blockColumn, int start, int end, int high, int low) {
            if (blockRow >= component.blocksPerColumn || blockColumn >= component.blocksPerLine) {
                return;
            }

            var offset = (blockRow * component.blocksPerLine + blockColumn) * 64;
            var block = component.coefficients;
            if (!this.progressive) {
                decodeBaseline(component, block, offset);
            } else if (start == 0) {
                // A DC scan (progressive DC scans have no AC part).
                if (high == 0) {
                    var size = dcSize(component);
                    component.predictor += size == 0 ? 0 : extend(receive(size), size);
                    block[offset + 0] = (short) (component.predictor << low);
                } else if (bit() == 1) {
                    block[offset + 0] |= (short) (1 << low);
                }
            } else if (high == 0) {
                decodeAcFirst(component, block, offset, start, end, low);
            } else {
                decodeAcRefine(component, block, offset, start, end, low);
            }
        }

        private void decodeBaseline(Component component, short[] block, int offset) {
            var size = dcSize(component);
            component.predictor += size == 0 ? 0 : extend(receive(size), size);
            block[offset + 0] = (short) component.predictor;
            var table = ac[component.acTable];
            for (var k = 1; k < 64;) {
                var symbol = decode(table);
                var run = symbol >> 4;
                var bits = symbol & 15;
                if (bits == 0) {
                    if (run < 15) {
                        break;
                    }

                    k += 16;
                    continue;
                }

                k += run;
                if (k > 63) {
                    break;
                }

                block[offset + ZIG_ZAG[k]] = (short) extend(receive(bits), bits);
                k++;
            }
        }

        /** A DC difference's size; beyond 16 bits it is damage and read as no difference. */
        private int dcSize(Component component) {
            var size = decode(this.dc[component.dcTable]);
            return size <= 16 ? size : 0;
        }

        private void decodeAcFirst(Component component, short[] block, int offset, int start, int end, int low) {
            if (eobRun > 0) {
                eobRun--;
                return;
            }

            var table = ac[component.acTable];
            for (var k = start; k <= end;) {
                var symbol = decode(table);
                var run = symbol >> 4;
                var bits = symbol & 15;
                if (bits == 0) {
                    if (run < 15) {
                        eobRun = (1 << run) - 1;
                        if (run > 0) {
                            eobRun += receive(run);
                        }

                        break;
                    }

                    k += 16;
                    continue;
                }

                k += run;
                if (k > 63) {
                    break;
                }

                block[offset + ZIG_ZAG[k]] = (short) (extend(receive(bits), bits) * (1 << low));
                k++;
            }
        }

        /** A refinement scan of AC coefficients (ISO 10918-1, G.1.2.3), as libjpeg's decode_mcu_AC_refine. */
        private void decodeAcRefine(Component component, short[] block, int offset, int start, int end, int low) {
            var plus = 1 << low;
            var minus = -1 << low;
            var k = start;
            if (eobRun == 0) {
                var table = ac[component.acTable];
                for (; k <= end; k++) {
                    var symbol = decode(table);
                    var run = symbol >> 4;
                    var value = symbol & 15;
                    if (value != 0) {
                        value = bit() == 1 ? plus : minus;
                    } else if (run != 15) {
                        eobRun = 1 << run;
                        if (run > 0) {
                            eobRun += receive(run);
                        }

                        break;
                    }

                    do {
                        var position = offset + ZIG_ZAG[k];
                        if (block[position] != 0) {
                            refine(block, position, plus, minus);
                        } else if (--run < 0) {
                            break;
                        }

                        k++;
                    } while (k <= end);

                    if (value != 0 && k <= 63) {
                        block[offset + ZIG_ZAG[k]] = (short) value;
                    }
                }
            }

            if (eobRun > 0) {
                for (; k <= end; k++) {
                    var position = offset + ZIG_ZAG[k];
                    if (block[position] != 0) {
                        refine(block, position, plus, minus);
                    }
                }

                eobRun--;
            }
        }

        private void refine(short[] block, int position, int plus, int minus) {
            if (bit() == 1 && (block[position] & plus) == 0) {
                block[position] += (short) (block[position] >= 0 ? plus : minus);
            }
        }

        /** Fills the bit buffer to at least 16 bits; past a marker it reads zeros, as libjpeg does. */
        private void fill() {
            while (bitCount <= 24) {
                var next = 0;
                if (!hitMarker && this.at < data.length) {
                    if ((data[this.at] & 0xFF) == 0xFF) {
                        var following = this.at + 1 < data.length ? (data[this.at + 1] & 0xFF) : 0xD9;
                        if (following == 0x00) {
                            next = 0xFF;
                            this.at += 2;
                        } else if (following == 0xFF) {
                            // Fill bytes before a marker.
                            this.at++;
                            continue;
                        } else {
                            hitMarker = true;
                        }
                    } else {
                        next = (data[this.at++] & 0xFF);
                    }
                } else {
                    hitMarker = true;
                }

                this.bits |= next << (24 - bitCount);
                bitCount += 8;
            }
        }

        private int bit() {
            if (bitCount < 1) {
                fill();
            }

            var bit = this.bits >>> 31;
            this.bits <<= 1;
            bitCount--;
            return bit;
        }

        private int receive(int count) {
            if (count == 0) {
                return 0;
            }

            if (bitCount < count) {
                fill();
            }

            var value = this.bits >>> (32 - count);
            this.bits <<= count;
            bitCount -= count;
            return value;
        }

        private static int extend(int value, int size) {
            return value < 1 << (size - 1) ? value - (1 << size) + 1 : value;
        }

        private int decode(Huffman table) {
            if (table == null) {
                throw new ImageException("JPEG: a scan uses a Huffman table that is not defined.");
            }

            if (bitCount < 16) {
                fill();
            }

            var peek = this.bits >>> 24;
            int length = (table.fastLength[peek] & 0xFF);
            if (length > 0) {
                this.bits <<= length;
                bitCount -= length;
                return (table.fastValue[peek] & 0xFF);
            }

            // Longer codes bit by bit; a code no table holds (damage) decodes as 0.
            var code = this.bits >>> 23;
            length = 9;
            while (length <= 16 && code > table.maxCode[length]) {
                length++;
                code = this.bits >>> (32 - length);
            }

            this.bits <<= Math.min(length, 16);
            bitCount -= Math.min(length, 16);
            if (length > 16) {
                return 0;
            }

            var index = table.offset[length] + code;
            return index >= 0 && index < table.values.length ? (table.values[index] & 0xFF) : 0;
        }

        private JpegImage output(Integer colorTransform) {
            // The planes of each component, cut to its sampled size, then brought to the image size.
            var planes = new byte[components.length][];
            for (var index = 0; index < components.length; index++) {
                var component = components[index];
                var quant = this.quant[component.quantTable];
                if (quant == null) {
                    throw new ImageException("JPEG: a quantization table is not defined.");
                }
                var width = (int) Math.ceil(this.width * component.h / (double) maxH);
                var height = (int) Math.ceil(this.height * component.v / (double) maxV);
                var plane = samples(component, quant, width, height);
                planes[index] = upsample(plane, width, height, maxH / component.h, maxV / component.v, maxH % component.h == 0 && maxV % component.v == 0, component);
            }

            var count = components.length;
            var pixels = this.width * this.height;
            var samples = new byte[pixels * count];
            var transform = transform(colorTransform);
            for (var pixel = 0; pixel < pixels; pixel++) {
                var at = pixel * count;
                if (count == 1) {
                    samples[at] = planes[0][pixel];
                    continue;
                }

                if (!transform) {
                    for (var component = 0; component < count; component++) {
                        samples[at + component] = planes[component][pixel];
                    }

                    continue;
                }

                // YCbCr to RGB as libjpeg computes it; YCCK to CMYK takes the complement of that RGB and keeps K.
                int y = planes[0][pixel] & 0xFF, cb = planes[1][pixel] & 0xFF, cr = planes[2][pixel] & 0xFF;
                var red = clamp(y + RED_FROM_CR[cr]);
                var green = clamp(y + ((BLUE_TO_GREEN[cb] + RED_TO_GREEN[cr]) >> 16));
                var blue = clamp(y + BLUE_FROM_CB[cb]);
                samples[at] = count == 3 ? red : (byte) ~red;
                samples[at + 1] = count == 3 ? green : (byte) ~green;
                samples[at + 2] = count == 3 ? blue : (byte) ~blue;
                if (count == 4) {
                    samples[at + 3] = planes[3][pixel];
                }
            }

            return new JpegImage(this.width, this.height, count, samples);
        }

        /** Whether the components are YCbCr (or YCCK): the Adobe marker, then the PDF's parameter, then libjpeg's guess. */
        private boolean transform(Integer colorTransform) {
            if (components.length < 3) {
                return false;
            }

            if (adobe >= 0) {
                return adobe != 0;
            }

            if (colorTransform != null) {
                return colorTransform != 0;
            }

            if (components.length == 4) {
                return false;
            }

            if (jfif) {
                return true;
            }

            return !(components[0].id == 'R' && components[1].id == 'G' && components[2].id == 'B');
        }

        /** The inverse DCT of each block, the component's samples cut to their sampled size. */
        private static byte[] samples(Component component, int[] quant, int width, int height) {
            var stride = component.blocksPerLine * 8;
            var plane = new byte[stride * component.blocksPerColumn * 8];
            var work = new int[64];
            for (var row = 0; row < component.blocksPerColumn; row++) {
                if (row * 8 >= height) {
                    break;
                }

                for (var column = 0; column < component.blocksPerLine; column++) {
                    if (column * 8 >= width) {
                        break;
                    }

                    inverseDct(component.coefficients, (row * component.blocksPerLine + column) * 64, quant, work, plane, row * 8 * stride + column * 8, stride);
                }
            }

            var cut = new byte[width * height];
            for (var y = 0; y < height; y++) {
                System.arraycopy(plane, y * stride, cut, y * width, width);
            }

            return cut;
        }

        /** A sampled component brought to the image size: libjpeg's triangle filter for 2:1, replication otherwise. */
        private byte[] upsample(byte[] plane, int width, int height, int factorX, int factorY, boolean integral, Component component) {
            if (factorX == 1 && factorY == 1 && integral) {
                return plane;
            }

            // libjpeg smooths only planes more than two samples wide; narrower ones are replicated below.
            var output = new byte[this.width * this.height];
            if (integral && factorX == 2 && factorY == 1 && width > 2) {
                var row = new byte[width * 2];
                for (var y = 0; y < this.height; y++) {
                    horizontal(plane, y * width, width, row);
                    System.arraycopy(row, 0, output, y * this.width, this.width);
                }

                return output;
            }

            if (integral && factorX == 2 && factorY == 2 && width > 2) {
                var row = new byte[width * 2];
                for (var y = 0; y < this.height; y++) {
                    var source = y / 2;
                    var neighbour = Math.clamp(y % 2 == 0 ? source - 1 : source + 1, 0, height - 1);
                    both(plane, source * width, neighbour * width, width, row);
                    System.arraycopy(row, 0, output, y * this.width, this.width);
                }

                return output;
            }

            if (integral && factorX == 1 && factorY == 2) {
                for (var y = 0; y < this.height; y++) {
                    var source = y / 2;
                    var neighbour = Math.clamp(y % 2 == 0 ? source - 1 : source + 1, 0, height - 1);
                    var bias = y % 2 == 0 ? 1 : 2;
                    for (var x = 0; x < this.width; x++) {
                        output[y * this.width + x] = (byte) (((plane[source * width + x] & 0xFF) * 3 + (plane[neighbour * width + x] & 0xFF) + bias) >> 2);
                    }
                }

                return output;
            }

            // Other factors: each sample repeated (libjpeg's int_upsample); uneven ones by the nearest sample.
            for (var y = 0; y < this.height; y++) {
                var source = Math.min(y * component.v / maxV, height - 1);
                for (var x = 0; x < this.width; x++) {
                    output[y * this.width + x] = plane[source * width + Math.min(x * component.h / maxH, width - 1)];
                }
            }

            return output;
        }

        /** libjpeg's h2v1_fancy_upsample: each sample makes two, weighted 3:1 toward its neighbours. */
        private static void horizontal(byte[] input, int from, int width, byte[] output) {
            if (width == 1) {
                output[0] = output[1] = input[from];
                return;
            }

            output[0] = input[from];
            output[1] = (byte) (((input[from] & 0xFF) * 3 + (input[from + 1] & 0xFF) + 2) >> 2);
            for (var x = 1; x < width - 1; x++) {
                var value = (input[from + x] & 0xFF) * 3;
                output[2 * x] = (byte) ((value + (input[from + x - 1] & 0xFF) + 1) >> 2);
                output[2 * x + 1] = (byte) ((value + (input[from + x + 1] & 0xFF) + 2) >> 2);
            }

            var last = width - 1;
            output[2 * last] = (byte) (((input[from + last] & 0xFF) * 3 + (input[from + last - 1] & 0xFF) + 1) >> 2);
            output[2 * last + 1] = input[from + last];
        }

        /** libjpeg's h2v2_fancy_upsample for one output row: 3:1 down the column, then 3:1 across. */
        private static void both(byte[] plane, int near, int far, int width, byte[] output) {
            var sum = (plane[near] & 0xFF) * 3 + (plane[far] & 0xFF);
            if (width == 1) {
                output[0] = (byte) ((sum * 4 + 8) >> 4);
                output[1] = (byte) ((sum * 4 + 7) >> 4);
                return;
            }

            var next = (plane[near + 1] & 0xFF) * 3 + (plane[far + 1] & 0xFF);
            output[0] = (byte) ((sum * 4 + 8) >> 4);
            output[1] = (byte) ((sum * 3 + next + 7) >> 4);
            var last = sum;
            sum = next;
            for (var x = 1; x < width - 1; x++) {
                next = (plane[near + x + 1] & 0xFF) * 3 + (plane[far + x + 1] & 0xFF);
                output[2 * x] = (byte) ((sum * 3 + last + 8) >> 4);
                output[2 * x + 1] = (byte) ((sum * 3 + next + 7) >> 4);
                last = sum;
                sum = next;
            }

            output[2 * (width - 1)] = (byte) ((sum * 3 + last + 8) >> 4);
            output[2 * (width - 1) + 1] = (byte) ((sum * 4 + 7) >> 4);
        }
    }

    private static byte clamp(int value) {
        return (byte) Math.clamp(value, 0, 255);
    }

    // libjpeg's YCbCr tables (jdcolor.c): 16 fraction bits, rounded once.
    private static final int[] RED_FROM_CR = table(index -> (fix(1.40200) * (index - 128) + (1 << 15)) >> 16);
    private static final int[] BLUE_FROM_CB = table(index -> (fix(1.77200) * (index - 128) + (1 << 15)) >> 16);
    private static final int[] RED_TO_GREEN = table(index -> -fix(0.71414) * (index - 128));
    private static final int[] BLUE_TO_GREEN = table(index -> -fix(0.34414) * (index - 128) + (1 << 15));

    private static int fix(double value) {
        return (int) (value * 65536 + 0.5);
    }

    private static int[] table(IntUnaryOperator value) {
        var table = new int[256];
        Arrays.setAll(table, value);
        return table;
    }

    private static final int CONST_BITS = 13;
    private static final int PASS1_BITS = 2;

    /** libjpeg's jpeg_idct_islow (jidctint.c): the integer inverse DCT with 13 fraction bits. */
    private static void inverseDct(short[] block, int start, int[] quant, int[] work, byte[] output, int at, int stride) {
        var t = new int[8];
        for (var column = 0; column < 8; column++) {
            if (block[start + 8 + column] == 0 && block[start + 16 + column] == 0 && block[start + 24 + column] == 0 && block[start + 32 + column] == 0
                && block[start + 40 + column] == 0 && block[start + 48 + column] == 0 && block[start + 56 + column] == 0) {
                var dc = block[start + 0 + column] * quant[0 + column] << PASS1_BITS;
                for (var row = 0; row < 8; row++) {
                    work[row * 8 + column] = dc;
                }

                continue;
            }

            butterfly(block[start + 0 + column] * quant[0 + column], block[start + 8 + column] * quant[8 + column], block[start + 16 + column] * quant[16 + column], block[start + 24 + column] * quant[24 + column], block[start + 32 + column] * quant[32 + column], block[start + 40 + column] * quant[40 + column], block[start + 48 + column] * quant[48 + column], block[start + 56 + column] * quant[56 + column], t);
            final int shift = CONST_BITS - PASS1_BITS;
            work[column] = descale(t[0] + t[7], shift);
            work[56 + column] = descale(t[0] - t[7], shift);
            work[8 + column] = descale(t[1] + t[6], shift);
            work[48 + column] = descale(t[1] - t[6], shift);
            work[16 + column] = descale(t[2] + t[5], shift);
            work[40 + column] = descale(t[2] - t[5], shift);
            work[24 + column] = descale(t[3] + t[4], shift);
            work[32 + column] = descale(t[3] - t[4], shift);
        }

        for (var row = 0; row < 8; row++) {
            var w = row * 8;
            butterfly(work[w], work[w + 1], work[w + 2], work[w + 3], work[w + 4], work[w + 5], work[w + 6], work[w + 7], t);
            final int shift = CONST_BITS + PASS1_BITS + 3;
            var o = at + row * stride;
            output[o] = sample(descale(t[0] + t[7], shift));
            output[o + 7] = sample(descale(t[0] - t[7], shift));
            output[o + 1] = sample(descale(t[1] + t[6], shift));
            output[o + 6] = sample(descale(t[1] - t[6], shift));
            output[o + 2] = sample(descale(t[2] + t[5], shift));
            output[o + 5] = sample(descale(t[2] - t[5], shift));
            output[o + 3] = sample(descale(t[3] + t[4], shift));
            output[o + 4] = sample(descale(t[3] - t[4], shift));
        }
    }

    private static void butterfly(int in0, int in1, int in2, int in3, int in4, int in5, int in6, int in7, int[] t) {
        // Even part.
        var z1 = (in2 + in6) * 4433;
        var tmp2 = z1 + in6 * -15137;
        var tmp3 = z1 + in2 * 6270;
        var tmp0 = (in0 + in4) << CONST_BITS;
        var tmp1 = (in0 - in4) << CONST_BITS;
        var tmp10 = tmp0 + tmp3;
        var tmp13 = tmp0 - tmp3;
        var tmp11 = tmp1 + tmp2;
        var tmp12 = tmp1 - tmp2;

        // Odd part.
        tmp0 = in7;
        tmp1 = in5;
        tmp2 = in3;
        tmp3 = in1;
        z1 = tmp0 + tmp3;
        var z2 = tmp1 + tmp2;
        var z3 = tmp0 + tmp2;
        var z4 = tmp1 + tmp3;
        var z5 = (z3 + z4) * 9633;
        tmp0 *= 2446;
        tmp1 *= 16819;
        tmp2 *= 25172;
        tmp3 *= 12299;
        z1 *= -7373;
        z2 *= -20995;
        z3 = z3 * -16069 + z5;
        z4 = z4 * -3196 + z5;
        tmp0 += z1 + z3;
        tmp1 += z2 + z4;
        tmp2 += z2 + z3;
        tmp3 += z1 + z4;
        t[0] = tmp10;
        t[1] = tmp11;
        t[2] = tmp12;
        t[3] = tmp13;
        t[4] = tmp0;
        t[5] = tmp1;
        t[6] = tmp2;
        t[7] = tmp3;
    }

    private static int descale(int value, int shift) {
        return (value + (1 << (shift - 1))) >> shift;
    }

    private static byte sample(int value) {
        return (byte) Math.clamp(value + 128, 0, 255);
    }
}
