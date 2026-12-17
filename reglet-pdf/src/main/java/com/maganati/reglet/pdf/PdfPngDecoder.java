package com.maganati.reglet.pdf;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.pdf.internal.PdfStreamFilters;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Decodes PNG images for PDF embedding: all color types and bit depths of ISO/IEC 15948, with and without Adam7
 * interlacing. Palettes are expanded to RGB, 16-bit samples reduced to 8 bit; transparency becomes an alpha channel.
 */
final class PdfPngDecoder {
    private static final byte[] SIGNATURE = {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};

    /** Adam7 passes: start column, start row, column step, row step. */
    private static final int[][] ADAM7_PASSES = {{0, 0, 8, 8}, {4, 0, 8, 8}, {0, 4, 4, 8}, {2, 0, 4, 4}, {0, 2, 2, 4}, {1, 0, 2, 2}, {0, 1, 1, 2}};
    private static final int MAX_ARRAY_LENGTH = Integer.MAX_VALUE - 8;

    private PdfPngDecoder() {}

    static PdfImageData decode(byte[] data) {
        if (data.length < 8 || !Arrays.equals(data, 0, 8, SIGNATURE, 0, 8)) {
            throw new ImageException("Not a valid PNG file.");
        }
        int width = 0;
        int height = 0;
        int bitDepth = 0;
        int colorType = 0;
        int interlace = 0;
        byte[] palette = null;
        byte[] transparency = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream();

        int offset = 8;
        while (offset + 12 <= data.length) {
            int length = int32(data, offset);
            if (length < 0 || offset + 12L + length > data.length) {
                break;
            }
            String type = new String(data, offset + 4, 4, StandardCharsets.ISO_8859_1);
            int chunk = offset + 8;
            switch (type) {
                case "IHDR" -> {
                    // Only an IHDR as the first chunk is valid: ImageGuard checks the dimensions at exactly this position.
                    if (offset != 8) {
                        throw new ImageException("PNG contains an IHDR chunk at an invalid position.");
                    }
                    if (length < 13) {
                        throw new ImageException("PNG IHDR chunk is too short.");
                    }
                    width = int32(data, chunk);
                    height = int32(data, chunk + 4);
                    bitDepth = data[chunk + 8] & 0xFF;
                    colorType = data[chunk + 9] & 0xFF;
                    interlace = data[chunk + 12] & 0xFF;
                }
                case "PLTE" -> palette = Arrays.copyOfRange(data, chunk, chunk + length);
                case "tRNS" -> transparency = Arrays.copyOfRange(data, chunk, chunk + length);
                case "IDAT" -> idat.write(data, chunk, length);
                default -> {
                }
            }
            if (type.equals("IEND")) {
                break;
            }
            offset += 12 + length;
        }

        if (width == 0 && height == 0 && bitDepth == 0) {
            throw new ImageException("PNG does not start with an IHDR chunk.");
        }
        if (width <= 0 || height <= 0) {
            throw new ImageException("PNG has no valid dimensions.");
        }
        if (interlace != 0 && interlace != 1) {
            throw new ImageException("PNG interlace method " + interlace + " is invalid.");
        }
        int channels = switch (colorType) {
            case 0, 3 -> 1;
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> throw new ImageException("PNG color type " + colorType + " is invalid.");
        };
        // Allowed combinations of color type and bit depth (ISO/IEC 15948, table 11.1).
        boolean validDepth = switch (colorType) {
            case 0 -> bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8 || bitDepth == 16;
            case 3 -> bitDepth == 1 || bitDepth == 2 || bitDepth == 4 || bitDepth == 8;
            default -> bitDepth == 8 || bitDepth == 16;
        };
        if (!validDepth) {
            throw new ImageException("PNG bit depth " + bitDepth + " is invalid for color type " + colorType + ".");
        }
        if (colorType == 3 && palette == null) {
            throw new ImageException("PNG palette is missing.");
        }

        int bitsPerPixel = channels * bitDepth;
        // Decompress only as many bytes as the image dimensions allow (zlib bomb).
        int[][] passes = interlace == 1 ? ADAM7_PASSES : new int[][] {{0, 0, 1, 1}};
        long expectedLength = 0;
        for (int[] pass : passes) {
            int passWidth = passExtent(width, pass[0], pass[2]);
            int passHeight = passExtent(height, pass[1], pass[3]);
            if (passWidth > 0 && passHeight > 0) {
                expectedLength += passHeight * (rowBytes(passWidth, bitsPerPixel) + 1);
            }
        }
        int outputChannels = colorType == 2 || colorType == 3 || colorType == 6 ? 3 : 1;
        if (expectedLength > MAX_ARRAY_LENGTH || (long) width * height * outputChannels > MAX_ARRAY_LENGTH) {
            throw new ImageException("PNG is too large to decode.");
        }

        byte[] raw = new byte[(int) expectedLength];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(idat.toByteArray());
            int filled = 0;
            while (filled < raw.length) {
                int read = inflater.inflate(raw, filled, raw.length - filled);
                if (read == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) {
                    throw new ImageException("PNG data is incomplete or corrupted.");
                }
                filled += read;
            }
        } catch (DataFormatException exception) {
            throw new ImageException("PNG data is incomplete or corrupted.", exception);
        } finally {
            inflater.end();
        }

        PixelTarget target = new PixelTarget(width, height, colorType, bitDepth, palette, transparency);
        int position = 0;
        for (int[] pass : passes) {
            int passWidth = passExtent(width, pass[0], pass[2]);
            int passHeight = passExtent(height, pass[1], pass[3]);
            if (passWidth == 0 || passHeight == 0) {
                continue;
            }
            int rowBytes = (int) rowBytes(passWidth, bitsPerPixel);
            int bytesPerPixel = Math.max(1, bitsPerPixel / 8);
            byte[] previous = new byte[rowBytes];
            byte[] current = new byte[rowBytes];
            for (int row = 0; row < passHeight; row++) {
                unfilter(raw[position] & 0xFF, raw, position + 1, rowBytes, current, previous, bytesPerPixel);
                position += rowBytes + 1;
                target.writeRow(current, passWidth, pass[1] + row * pass[3], pass[0], pass[2]);
                byte[] swap = previous;
                previous = current;
                current = swap;
            }
        }
        return target.toImageData();
    }

    private static int int32(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16) | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    /** Number of pixels of a pass along one axis. */
    private static int passExtent(int size, int start, int step) {
        return size <= start ? 0 : (size - start + step - 1) / step;
    }

    private static long rowBytes(int pixels, int bitsPerPixel) {
        return ((long) pixels * bitsPerPixel + 7) / 8;
    }

    private static void unfilter(int filter, byte[] source, int start, int length, byte[] result, byte[] previous, int bytesPerPixel) {
        for (int x = 0; x < length; x++) {
            int value = source[start + x] & 0xFF;
            int left = x >= bytesPerPixel ? result[x - bytesPerPixel] & 0xFF : 0;
            int up = previous[x] & 0xFF;
            int upLeft = x >= bytesPerPixel ? previous[x - bytesPerPixel] & 0xFF : 0;
            result[x] = (byte) switch (filter) {
                case 0 -> value;
                case 1 -> value + left;
                case 2 -> value + up;
                case 3 -> value + ((left + up) >> 1);
                case 4 -> value + PdfStreamFilters.paeth(left, up, upLeft);
                default -> throw new ImageException("Unknown PNG filter " + filter + ".");
            };
        }
    }

    /** Collects the decoded pixels as 8-bit color samples and an alpha channel (dropped when every pixel is opaque). */
    private static final class PixelTarget {
        private final int width;
        private final int height;
        private final int colorType;
        private final int bitDepth;
        private final byte[] palette;
        private final byte[] transparency;
        private final int channels;
        private final int outputChannels;
        private final byte[] samples;
        private final byte[] alpha;
        private final int[] colorKey;
        private final int[] values = new int[4];
        private boolean hasTransparency;

        PixelTarget(int width, int height, int colorType, int bitDepth, byte[] palette, byte[] transparency) {
            this.width = width;
            this.height = height;
            this.colorType = colorType;
            this.bitDepth = bitDepth;
            this.palette = palette;
            this.transparency = transparency;
            this.channels = switch (colorType) {
                case 0, 3 -> 1;
                case 2 -> 3;
                case 4 -> 2;
                default -> 4;
            };
            this.outputChannels = colorType == 2 || colorType == 3 || colorType == 6 ? 3 : 1;
            this.samples = new byte[width * height * outputChannels];
            this.alpha = new byte[width * height];
            // tRNS for grayscale/RGB: one 16-bit key value per channel in the image's bit depth.
            int keyChannels = colorType == 0 ? 1 : colorType == 2 ? 3 : 0;
            if (keyChannels > 0 && transparency != null && transparency.length >= keyChannels * 2) {
                colorKey = new int[keyChannels];
                for (int channel = 0; channel < keyChannels; channel++) {
                    colorKey[channel] = ((transparency[channel * 2] & 0xFF) << 8) | (transparency[channel * 2 + 1] & 0xFF);
                }
            } else {
                colorKey = null;
            }
        }

        void writeRow(byte[] row, int pixels, int y, int startX, int stepX) {
            for (int index = 0; index < pixels; index++) {
                for (int channel = 0; channel < channels; channel++) {
                    values[channel] = readSample(row, index * channels + channel);
                }
                int pixel = y * width + startX + index * stepX;
                int output = pixel * outputChannels;
                int alphaValue;
                switch (colorType) {
                    case 0 -> {
                        samples[output] = scale(values[0]);
                        alphaValue = colorKey != null && values[0] == colorKey[0] ? 0 : 255;
                    }
                    case 2 -> {
                        samples[output] = scale(values[0]);
                        samples[output + 1] = scale(values[1]);
                        samples[output + 2] = scale(values[2]);
                        alphaValue = colorKey != null && values[0] == colorKey[0] && values[1] == colorKey[1] && values[2] == colorKey[2] ? 0 : 255;
                    }
                    case 3 -> {
                        int entry = values[0] * 3;
                        if (entry + 2 >= palette.length) {
                            throw new ImageException("PNG palette index is outside the palette.");
                        }
                        samples[output] = palette[entry];
                        samples[output + 1] = palette[entry + 1];
                        samples[output + 2] = palette[entry + 2];
                        // tRNS for palette images: alpha per palette entry (missing = opaque).
                        alphaValue = transparency != null && values[0] < transparency.length ? transparency[values[0]] & 0xFF : 255;
                    }
                    case 4 -> {
                        samples[output] = scale(values[0]);
                        alphaValue = scale(values[1]) & 0xFF;
                    }
                    default -> {
                        samples[output] = scale(values[0]);
                        samples[output + 1] = scale(values[1]);
                        samples[output + 2] = scale(values[2]);
                        alphaValue = scale(values[3]) & 0xFF;
                    }
                }
                alpha[pixel] = (byte) alphaValue;
                if (alphaValue != 255) {
                    hasTransparency = true;
                }
            }
        }

        PdfImageData toImageData() {
            return new PdfImageData(width, height, outputChannels == 3 ? "/DeviceRGB" : "/DeviceGray", samples, hasTransparency ? alpha : null);
        }

        private int readSample(byte[] row, int sampleIndex) {
            return switch (bitDepth) {
                case 8 -> row[sampleIndex] & 0xFF;
                case 16 -> ((row[sampleIndex * 2] & 0xFF) << 8) | (row[sampleIndex * 2 + 1] & 0xFF);
                default -> {
                    int bit = sampleIndex * bitDepth;
                    int shift = 8 - bitDepth - (bit & 7);
                    yield ((row[bit >> 3] & 0xFF) >> shift) & ((1 << bitDepth) - 1);
                }
            };
        }

        /** Scales a gray, color or alpha sample to 8 bit. */
        private byte scale(int value) {
            return switch (bitDepth) {
                case 8 -> (byte) value;
                case 16 -> (byte) (value >> 8);
                default -> (byte) (value * 255 / ((1 << bitDepth) - 1));
            };
        }
    }
}
