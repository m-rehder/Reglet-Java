package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ReaderGuard;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Applies PDF stream filters: FlateDecode, LZWDecode, ASCII85Decode, ASCIIHexDecode and RunLengthDecode, with the
 * /DecodeParms predictors (TIFF 2, PNG 10–15). Image filters (DCT, JPX, CCITT) are rejected.
 */
public final class PdfStreamFilters {
    private PdfStreamFilters() {}

    public static byte[] decode(byte[] data, List<PdfFilter> filters) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(filters, "filters");
        for (PdfFilter filter : filters) {
            data = switch (filter.name()) {
                case "FlateDecode", "Fl" -> predictor(inflate(data), filter.params());
                case "LZWDecode", "LZW" -> predictor(lzw(data, earlyChange(filter.params())), filter.params());
                case "ASCII85Decode", "A85" -> ascii85(data);
                case "ASCIIHexDecode", "AHx" -> asciiHex(data);
                case "RunLengthDecode", "RL" -> runLength(data);
                default -> throw new UnsupportedFeatureException("PDF filter '" + filter.name() + "' is not supported when reading.");
            };
            ReaderGuard.checkDecodedLength(data.length, "PDF-Stream");
        }
        return data;
    }

    private static byte[] inflate(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[81920];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data);
            while (!inflater.finished()) {
                int read = inflater.inflate(buffer);
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break; // truncated stream: keep what was decoded, like ZLibStream
                }
                output.write(buffer, 0, read);
                ReaderGuard.checkDecodedLength(output.size(), "PDF-Stream (FlateDecode)");
            }
        } catch (DataFormatException exception) {
            throw new DocumentValidationException("PDF stream is corrupted (FlateDecode).", exception);
        } finally {
            inflater.end();
        }
        return output.toByteArray();
    }

    private static byte[] asciiHex(byte[] data) {
        String text = new String(data, StandardCharsets.ISO_8859_1);
        int end = text.indexOf('>');
        if (end >= 0) {
            text = text.substring(0, end);
        }
        StringBuilder hex = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F')) {
                hex.append(c);
            }
        }
        if (hex.length() % 2 != 0) {
            hex.append('0');
        }
        byte[] bytes = new byte[hex.length() / 2];
        for (int index = 0; index < bytes.length; index++) {
            bytes[index] = (byte) Integer.parseInt(hex.substring(index * 2, index * 2 + 2), 16);
        }
        return bytes;
    }

    private static byte[] ascii85(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length);
        int[] tuple = new int[5];
        int count = 0;
        for (byte b : data) {
            int value = b & 0xFF;
            if (value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32) {
                continue;
            }
            if (value == '~') {
                break;
            }
            if (value == 'z' && count == 0) {
                output.writeBytes(new byte[4]);
                ReaderGuard.checkDecodedLength(output.size(), "PDF-Stream (ASCII85Decode)");
                continue;
            }
            if (value < '!' || value > 'u') {
                throw new DocumentValidationException("Invalid character in ASCII85 stream.");
            }
            tuple[count++] = value - '!';
            if (count == 5) {
                writeAscii85Tuple(output, tuple, 4);
                count = 0;
            }
        }
        if (count > 0) {
            for (int index = count; index < 5; index++) {
                tuple[index] = 84;
            }
            writeAscii85Tuple(output, tuple, count - 1);
        }
        return output.toByteArray();
    }

    private static void writeAscii85Tuple(ByteArrayOutputStream output, int[] tuple, int byteCount) {
        long value = 0;
        for (int index = 0; index < 5; index++) {
            value = value * 85 + tuple[index];
        }
        for (int index = 0; index < byteCount; index++) {
            output.write((int) ((value >> ((3 - index) * 8)) & 0xFF));
        }
    }

    private static byte[] runLength(byte[] data) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length);
        int position = 0;
        while (position < data.length) {
            int length = data[position++] & 0xFF;
            if (length == 128) {
                break;
            }
            if (length < 128) {
                int count = Math.min(length + 1, data.length - position);
                output.write(data, position, count);
                position += count;
            } else if (position < data.length) {
                int value = data[position++] & 0xFF;
                for (int index = 0; index < 257 - length; index++) {
                    output.write(value);
                }
                ReaderGuard.checkDecodedLength(output.size(), "PDF-Stream (RunLengthDecode)");
            }
        }
        return output.toByteArray();
    }

    private static byte[] lzw(byte[] data, boolean earlyChange) {
        ByteArrayOutputStream output = new ByteArrayOutputStream(data.length * 2);
        List<byte[]> table = new ArrayList<>(4096);
        resetTable(table);
        int codeWidth = 9;
        int position = 0; // bit position
        byte[] previous = null;
        while (true) {
            int code = 0;
            boolean ended = false;
            for (int index = 0; index < codeWidth; index++) {
                int byteIndex = position >> 3;
                if (byteIndex >= data.length) {
                    ended = true;
                    break;
                }
                code = (code << 1) | ((data[byteIndex] >> (7 - (position & 7))) & 1);
                position++;
            }
            if (ended || code == 257) {
                break;
            }
            if (code == 256) {
                resetTable(table);
                codeWidth = 9;
                previous = null;
                continue;
            }
            byte[] entry;
            if (code < table.size() && table.get(code).length > 0) {
                entry = table.get(code);
            } else if (code == table.size() && previous != null) {
                entry = Arrays.copyOf(previous, previous.length + 1);
                entry[previous.length] = previous[0];
            } else {
                throw new DocumentValidationException("LZW code is outside the table.");
            }
            output.writeBytes(entry);
            ReaderGuard.checkDecodedLength(output.size(), "PDF-Stream (LZWDecode)");
            if (previous != null && table.size() < 4096) {
                byte[] added = Arrays.copyOf(previous, previous.length + 1);
                added[previous.length] = entry[0];
                table.add(added);
            }
            previous = entry;
            if (table.size() + (earlyChange ? 1 : 0) == (1 << codeWidth) && codeWidth < 12) {
                codeWidth++;
            }
        }
        return output.toByteArray();
    }

    private static void resetTable(List<byte[]> table) {
        table.clear();
        for (int index = 0; index < 256; index++) {
            table.add(new byte[] {(byte) index});
        }
        table.add(new byte[0]); // 256 Clear
        table.add(new byte[0]); // 257 EOD
    }

    private static boolean earlyChange(PdfDictionary parms) {
        Integer value = integer(parms, "EarlyChange");
        return value == null || value != 0;
    }

    private static byte[] predictor(byte[] data, PdfDictionary parms) {
        int predictor = orDefault(integer(parms, "Predictor"), 1);
        if (predictor <= 1) {
            return data;
        }
        int colors = orDefault(integer(parms, "Colors"), 1);
        int bitsPerComponent = orDefault(integer(parms, "BitsPerComponent"), 8);
        int columns = orDefault(integer(parms, "Columns"), 1);
        if (colors < 1 || colors > 32 || !(bitsPerComponent == 1 || bitsPerComponent == 2 || bitsPerComponent == 4 || bitsPerComponent == 8
                || bitsPerComponent == 16) || columns < 1) {
            throw new DocumentValidationException("PDF /DecodeParms contains invalid predictor values.");
        }
        long rowBits = (long) colors * bitsPerComponent * columns;
        if (rowBits > (long) ReaderGuard.MAX_DECODED_BYTES * 8) {
            throw new DocumentValidationException("PDF /DecodeParms describes a row that is too long.");
        }
        int bytesPerPixel = Math.max(1, (colors * bitsPerComponent + 7) / 8);
        int rowLength = (int) ((rowBits + 7) / 8);
        if (predictor == 2) {
            return tiffPredictor(data, colors, bitsPerComponent, rowLength);
        }
        if (predictor >= 10 && predictor <= 15) {
            return pngPredictor(data, bytesPerPixel, rowLength);
        }
        throw new UnsupportedFeatureException("PDF predictor " + predictor + " is not supported.");
    }

    private static int orDefault(Integer value, int fallback) {
        return value != null ? value : fallback;
    }

    private static byte[] pngPredictor(byte[] data, int bytesPerPixel, int rowLength) {
        int rowSize = rowLength + 1;
        int rows = data.length / rowSize;
        byte[] result = new byte[rows * rowLength];
        byte[] previous = new byte[rowLength];
        int position = 0;
        for (int row = 0; row < rows; row++) {
            int filter = data[position++] & 0xFF;
            int target = row * rowLength;
            for (int index = 0; index < rowLength; index++) {
                int raw = data[position + index] & 0xFF;
                int left = index >= bytesPerPixel ? result[target + index - bytesPerPixel] & 0xFF : 0;
                int up = previous[index] & 0xFF;
                int upLeft = index >= bytesPerPixel ? previous[index - bytesPerPixel] & 0xFF : 0;
                result[target + index] = (byte) switch (filter) {
                    case 0 -> raw;
                    case 1 -> raw + left;
                    case 2 -> raw + up;
                    case 3 -> raw + ((left + up) >> 1);
                    case 4 -> raw + paeth(left, up, upLeft);
                    default -> throw new DocumentValidationException("Unknown PNG predictor filter " + filter + ".");
                };
            }
            position += rowLength;
            previous = Arrays.copyOfRange(result, target, target + rowLength);
        }
        return result;
    }

    private static byte[] tiffPredictor(byte[] data, int colors, int bitsPerComponent, int rowLength) {
        if (bitsPerComponent != 8 && bitsPerComponent != 16) {
            throw new UnsupportedFeatureException("TIFF predictor with " + bitsPerComponent + " bits is not supported.");
        }
        int rows = data.length / rowLength;
        byte[] result = data.clone();
        int sampleSize = bitsPerComponent / 8;
        for (int row = 0; row < rows; row++) {
            int start = row * rowLength;
            for (int column = colors * sampleSize; column + sampleSize <= rowLength; column += sampleSize) {
                for (int part = 0; part < sampleSize; part++) {
                    result[start + column + part] = (byte) (result[start + column + part] + result[start + column - colors * sampleSize + part]);
                }
            }
        }
        return result;
    }

    public static int paeth(int a, int b, int c) {
        int p = a + b - c;
        int pa = Math.abs(p - a);
        int pb = Math.abs(p - b);
        int pc = Math.abs(p - c);
        if (pa <= pb && pa <= pc) {
            return a;
        }
        return pb <= pc ? b : c;
    }

    private static Integer integer(PdfDictionary dictionary, String key) {
        PdfValue value = dictionary != null ? dictionary.get(key) : null;
        if (value instanceof PdfInteger integer && integer.value() >= Integer.MIN_VALUE && integer.value() <= Integer.MAX_VALUE) {
            return (int) integer.value();
        }
        if (value instanceof PdfReal real && Math.abs(real.value() % 1) < 1e-9 && real.value() >= Integer.MIN_VALUE && real.value() <= Integer.MAX_VALUE) {
            return (int) real.value();
        }
        if (value instanceof PdfInteger || value instanceof PdfReal) {
            throw new DocumentValidationException("PDF value /" + key + " is outside the valid range.");
        }
        return null;
    }
}
