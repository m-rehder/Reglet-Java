package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageBlock;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ImageMetadata;
import com.maganati.reglet.internal.ImageMetadataReader;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Recovers the image XObjects of a page as PNG or JPEG image blocks (ADR-0033). */
final class PdfImageRecovery {
    private static final long[] CRC_TABLE = buildCrcTable();

    private PdfImageRecovery() {}

    static ImageBlock decode(PdfFile file, PdfStreamValue stream, List<ReadWarning> warnings) {
        try {
            PdfDictionary dictionary = stream.dictionary();
            List<String> filters = filterNames(file, dictionary.get("Filter"));
            if (filters.equals(List.of("DCTDecode")) || filters.equals(List.of("DCT"))) {
                ImageMetadata meta = ImageMetadataReader.read(stream.raw(), ImageMediaType.JPEG);
                if (meta.components() == 1 || meta.components() == 3) {
                    return new ImageBlock(stream.raw(), ImageMediaType.JPEG);
                }
                return skip(warnings, "a JPEG image that is neither gray nor RGB");
            }
            Double bits = file.number(dictionary.get("BitsPerComponent"));
            Double width = file.number(dictionary.get("Width"));
            Double height = file.number(dictionary.get("Height"));
            if (bits == null || bits != 8 || width == null || height == null || width < 1 || height < 1 || width * height > 50_000_000) {
                return skip(warnings, "an image that is not 8 bits per component");
            }
            Integer components = components(file, dictionary.get("ColorSpace"));
            if (components == null || filters.stream().anyMatch(name -> name.equals("DCTDecode") || name.equals("DCT") || name.equals("JPXDecode")
                    || name.equals("JBIG2Decode") || name.equals("CCITTFaxDecode"))) {
                return skip(warnings, "an image with an unsupported color space or filter");
            }
            byte[] samples = file.decodeStream(stream);
            int w = (int) (double) width;
            int h = (int) (double) height;
            if (samples.length < w * h * components) {
                return skip(warnings, "an image whose data is shorter than its size");
            }
            byte[] alpha = null;
            PdfStreamValue mask = file.stream(dictionary.get("SMask"));
            if (mask != null && Objects.equals(file.number(mask.dictionary().get("Width")), width) && Objects.equals(file.number(mask.dictionary().get("Height")), height)
                    && Objects.equals(file.number(mask.dictionary().get("BitsPerComponent")), 8.0)) {
                alpha = file.decodeStream(mask);
                if (alpha.length < w * h) {
                    alpha = null;
                }
            }
            return new ImageBlock(pngEncode(w, h, components, samples, alpha), ImageMediaType.PNG);
        } catch (UnsupportedFeatureException | IllegalArgumentException exception) {
            return skip(warnings, "an image that cannot be decoded");
        }
    }

    private static ImageBlock skip(List<ReadWarning> warnings, String what) {
        String message = "PDF: " + what + " is not recovered.";
        if (warnings.stream().noneMatch(warning -> warning.message().equals(message))) {
            warnings.add(new ReadWarning(message));
        }
        return null;
    }

    private static List<String> filterNames(PdfFile file, PdfValue value) {
        List<String> names = new ArrayList<>();
        String single = file.name(value);
        PdfArray array = single == null ? file.array(value) : null;
        if (single != null) {
            names.add(single);
        } else if (array != null) {
            for (PdfValue item : array.items()) {
                String name = file.name(item);
                if (name != null) {
                    names.add(name);
                }
            }
        }
        return names;
    }

    private static Integer components(PdfFile file, PdfValue colorSpace) {
        String name = file.name(colorSpace);
        if (name != null) {
            return switch (name) {
                case "DeviceGray", "G", "CalGray" -> 1;
                case "DeviceRGB", "RGB", "CalRGB" -> 3;
                default -> null;
            };
        }
        PdfArray array = file.array(colorSpace);
        if (array != null && array.items().size() >= 2 && "ICCBased".equals(file.name(array.items().get(0)))) {
            PdfStreamValue profile = file.stream(array.items().get(1));
            Double n = profile != null ? file.number(profile.dictionary().get("N")) : null;
            if (n != null && (n == 1 || n == 3)) {
                return (int) (double) n;
            }
        }
        return null;
    }

    private static long[] buildCrcTable() {
        long[] table = new long[256];
        for (int n = 0; n < 256; n++) {
            long c = n;
            for (int k = 0; k < 8; k++) {
                c = (c & 1) != 0 ? 0xEDB88320L ^ (c >>> 1) : c >>> 1;
            }
            table[n] = c;
        }
        return table;
    }

    private static void writeInt(ByteArrayOutputStream output, long value) {
        output.write((int) (value >>> 24));
        output.write((int) (value >>> 16));
        output.write((int) (value >>> 8));
        output.write((int) value);
    }

    private static void chunk(ByteArrayOutputStream output, String type, byte[] data) {
        writeInt(output, data.length);
        byte[] typed = new byte[4 + data.length];
        System.arraycopy(type.getBytes(StandardCharsets.US_ASCII), 0, typed, 0, 4);
        System.arraycopy(data, 0, typed, 4, data.length);
        output.writeBytes(typed);
        long crc = 0xFFFFFFFFL;
        for (byte b : typed) {
            crc = CRC_TABLE[(int) ((crc ^ b) & 0xFF)] ^ (crc >>> 8);
        }
        writeInt(output, crc ^ 0xFFFFFFFFL);
    }

    private static byte[] pngEncode(int width, int height, int components, byte[] samples, byte[] alpha) {
        int channels = components + (alpha == null ? 0 : 1);
        byte[] raw = new byte[height * (1 + width * channels)];
        int o = 0;
        for (int y = 0; y < height; y++) {
            raw[o++] = 0;
            for (int x = 0; x < width; x++) {
                for (int c = 0; c < components; c++) {
                    raw[o++] = samples[(y * width + x) * components + c];
                }
                if (alpha != null) {
                    raw[o++] = alpha[y * width + x];
                }
            }
        }
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        byte[] header = new byte[13];
        header[0] = (byte) (width >>> 24);
        header[1] = (byte) (width >>> 16);
        header[2] = (byte) (width >>> 8);
        header[3] = (byte) width;
        header[4] = (byte) (height >>> 24);
        header[5] = (byte) (height >>> 16);
        header[6] = (byte) (height >>> 8);
        header[7] = (byte) height;
        header[8] = 8;
        header[9] = (byte) (components == 1 ? (alpha == null ? 0 : 4) : (alpha == null ? 2 : 6));
        chunk(png, "IHDR", header);
        chunk(png, "IDAT", PdfStreamCompressor.compress(raw));
        chunk(png, "IEND", new byte[0]);
        return png.toByteArray();
    }
}
