package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfFilter;
import com.maganati.reglet.pdf.internal.PdfInteger;
import com.maganati.reglet.pdf.internal.PdfStreamFilters;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;

/**
 * The checks of MalformedInputChecks and ReviewFindingChecks on package-private PDF types (the rest is in reglet-compat
 * MalformedInputTest and ReviewFindingTest).
 */
class PdfMalformedInputTest {
    private static byte[] zlib(byte[] data, int repeat) {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DeflaterOutputStream zlib = new DeflaterOutputStream(compressed, new Deflater(Deflater.BEST_SPEED))) {
            for (int index = 0; index < repeat; index++) {
                zlib.write(data);
            }
        } catch (java.io.IOException exception) {
            throw new java.io.UncheckedIOException(exception);
        }
        return compressed.toByteArray();
    }

    @Test
    void flateBombIsRejected() {
        byte[] bomb = zlib(new byte[1 << 20], 300);
        assertThrows(DocumentValidationException.class, () -> PdfStreamFilters.decode(bomb, List.of(new PdfFilter("FlateDecode", null))));
    }

    @Test
    void invalidPredictorIsRejected() {
        PdfDictionary parameters = new PdfDictionary(Map.of("Predictor", new PdfInteger(2), "Columns", new PdfInteger(0)));
        assertThrows(DocumentValidationException.class,
                () -> PdfStreamFilters.decode(zlib(new byte[] {1, 2, 3}, 1), List.of(new PdfFilter("FlateDecode", parameters))));
    }

    @Test
    void streamWithoutLengthDropsCrLf() {
        // /Length as an indirect reference: the reader searches for "endstream"; CRLF before it is not part of the data.
        byte[] pdf = pdf("<< /Type /Catalog >>", "<< /Length 3 0 R >>\nstream\r\nabc\r\nendstream", "3");
        PdfStreamValue stream = assertInstanceOf(PdfStreamValue.class, PdfFile.load(pdf).object(2));
        assertArrayEquals("abc".getBytes(StandardCharsets.ISO_8859_1), stream.raw());
    }

    @Test
    void pngSecondIhdrIsRejected() {
        byte[] png = png(0, new byte[] {0, 0}, "IHDR", ihdr(60000, 60000, 0));
        assertThrows(ImageException.class, () -> PdfPngDecoder.decode(png));
    }

    @Test
    void pngPaletteTransparencyBecomesSoftMask() {
        // One pixel with palette entry 0 (black), fully transparent: the color stays, the alpha becomes the soft mask.
        byte[] png = png(3, new byte[] {0, 0}, "PLTE", new byte[3], "tRNS", new byte[1]);
        PdfImageData decoded = PdfPngDecoder.decode(png);
        assertArrayEquals(new byte[3], decoded.samples());
        assertArrayEquals(new byte[1], decoded.alpha());
    }

    @Test
    void deeplyNestedSignatureOctetsAreRejected() {
        // A constructed OCTET STRING nested 200,000 times: joining it must not recurse once per level.
        int levels = 200_000;
        byte[] der = new byte[levels * 6 + 3];
        ByteBuffer buffer = ByteBuffer.wrap(der);
        for (int level = 0; level < levels; level++) {
            der[level * 6] = 0x24;
            der[level * 6 + 1] = (byte) 0x84;
            buffer.putInt(level * 6 + 2, (levels - 1 - level) * 6 + 3);
        }
        der[der.length - 3] = 0x04;
        der[der.length - 2] = 0x01;
        der[der.length - 1] = 0x41;
        DocumentValidationException exception = assertThrows(DocumentValidationException.class, () -> DerNode.parse(der, 0, der.length).octetValue());
        assertTrue(exception.getMessage().contains("nested too deeply"), exception.getMessage());
    }

    @Test
    void pngChunkLengthIsValidated() {
        // ReviewFindingChecks: a chunk length of Int32.MaxValue fails cleanly instead of overflowing.
        byte[] png = new byte[20];
        System.arraycopy(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}, 0, png, 0, 8);
        ByteBuffer.wrap(png).putInt(8, Integer.MAX_VALUE);
        System.arraycopy("IHDR".getBytes(StandardCharsets.US_ASCII), 0, png, 12, 4);
        assertThrows(ImageException.class, () -> PdfPngDecoder.decode(png));
    }

    /** A PDF with a classic xref table from the given objects (number = index + 1). */
    private static byte[] pdf(String... objects) {
        StringBuilder builder = new StringBuilder("%PDF-1.7\n");
        int[] offsets = new int[objects.length];
        for (int index = 0; index < objects.length; index++) {
            offsets[index] = builder.length();
            builder.append(index + 1).append(" 0 obj\n").append(objects[index]).append("\nendobj\n");
        }
        int xref = builder.length();
        builder.append("xref\n0 ").append(objects.length + 1).append("\n0000000000 65535 f \n");
        for (int offset : offsets) {
            builder.append(String.format("%010d 00000 n \n", offset));
        }
        builder.append("trailer\n<< /Size ").append(objects.length + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        return builder.toString().getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] ihdr(int width, int height, int colorType) {
        return ByteBuffer.allocate(13).putInt(width).putInt(height).put((byte) 8).put((byte) colorType).array();
    }

    /** A 1×1 8-bit PNG; the extra chunks (type, data, type, data …) stand between IHDR and IDAT; CRCs are zero (unchecked). */
    private static byte[] png(int colorType, byte[] scanlines, Object... extra) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.writeBytes(new byte[] {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(output, "IHDR", ihdr(1, 1, colorType));
        for (int index = 0; index < extra.length; index += 2) {
            chunk(output, (String) extra[index], (byte[]) extra[index + 1]);
        }
        chunk(output, "IDAT", zlib(scanlines, 1));
        chunk(output, "IEND", new byte[0]);
        return output.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream output, String type, byte[] data) {
        output.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        output.writeBytes(type.getBytes(StandardCharsets.US_ASCII));
        output.writeBytes(data);
        output.writeBytes(new byte[4]);
    }
}
