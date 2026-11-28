package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.WriteResult;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.BiFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Port of PngDecoderChecks: every bit depth, Adam7 interlacing and transparency as a soft mask. */
class PdfPngDecoderTest {
    private static int u(byte value) {
        return value & 0xFF;
    }

    @Test
    void decodesLowBitDepthGray() {
        for (int depth : new int[] {1, 2, 4}) {
            int max = (1 << depth) - 1;
            PdfImageData decoded = PdfPngDecoder.decode(TestImages.png(11, 3, 0, depth, (x, y) -> new int[] {(x + y) % (max + 1)}));
            assertEquals("/DeviceGray", decoded.colorSpace());
            assertEquals(11 * 3, decoded.samples().length);
            for (int y = 0; y < 3; y++) {
                for (int x = 0; x < 11; x++) {
                    assertEquals((x + y) % (max + 1) * 255 / max, u(decoded.samples()[y * 11 + x]), depth + "-bit gray (" + x + "," + y + ")");
                }
            }
            assertNull(decoded.alpha());
        }
    }

    @Test
    void decodesLowBitDepthPalettes() {
        for (int depth : new int[] {1, 2, 4, 8}) {
            int entries = 1 << depth;
            byte[] palette = new byte[entries * 3];
            for (int index = 0; index < entries; index++) {
                palette[index * 3] = (byte) (index * 7);
                palette[index * 3 + 1] = (byte) (255 - index);
                palette[index * 3 + 2] = (byte) (index * 3);
            }
            PdfImageData decoded = PdfPngDecoder.decode(TestImages.png(13, 2, 3, depth, (x, y) -> new int[] {(x * 3 + y) % entries}, false, palette, null));
            assertEquals("/DeviceRGB", decoded.colorSpace());
            for (int y = 0; y < 2; y++) {
                for (int x = 0; x < 13; x++) {
                    int index = (x * 3 + y) % entries;
                    int offset = (y * 13 + x) * 3;
                    for (int channel = 0; channel < 3; channel++) {
                        assertEquals(palette[index * 3 + channel], decoded.samples()[offset + channel], depth + "-bit palette (" + x + "," + y + ")");
                    }
                }
            }
        }
    }

    @Test
    void decodesSixteenBitImages() {
        PdfImageData decoded = PdfPngDecoder.decode(TestImages.png(5, 4, 2, 16, (x, y) -> new int[] {x * 10000, y * 15000, 0xABCD}));
        assertEquals(5 * 4 * 3, decoded.samples().length);
        int offset = (2 * 5 + 3) * 3;
        assertTrue(u(decoded.samples()[offset]) == (3 * 10000) >> 8 && u(decoded.samples()[offset + 1]) == (2 * 15000) >> 8 && u(decoded.samples()[offset + 2]) == 0xAB);
        PdfImageData gray = PdfPngDecoder.decode(TestImages.png(3, 3, 4, 16, (x, y) -> new int[] {0x8000, x == 1 ? 0 : 0xFFFF}));
        assertEquals("/DeviceGray", gray.colorSpace());
        for (byte sample : gray.samples()) {
            assertEquals(0x80, u(sample));
        }
        assertTrue(gray.alpha() != null && gray.alpha()[1] == 0 && u(gray.alpha()[0]) == 255);
    }

    @Test
    void decodesInterlacedImages() {
        for (int[] size : new int[][] {{1, 1}, {3, 2}, {9, 9}, {17, 5}}) {
            BiFunction<Integer, Integer, int[]> color = (x, y) -> new int[] {(x * 31) & 0xFF, (y * 17) & 0xFF, (x ^ y) & 0xFF};
            byte[] progressive = PdfPngDecoder.decode(TestImages.png(size[0], size[1], 2, 8, color)).samples();
            byte[] interlaced = PdfPngDecoder.decode(TestImages.png(size[0], size[1], 2, 8, color, true, null, null)).samples();
            assertArrayEquals(progressive, interlaced, size[0] + "x" + size[1]);
        }
        byte[] palette = {(byte) 255, 0, 0, 0, (byte) 255, 0, 0, 0, (byte) 255, (byte) 255, (byte) 255, (byte) 255};
        PdfImageData twoBit = PdfPngDecoder.decode(TestImages.png(10, 7, 3, 2, (x, y) -> new int[] {(x + 2 * y) % 4}, true, palette, null));
        for (int y = 0; y < 7; y++) {
            for (int x = 0; x < 10; x++) {
                assertEquals(palette[((x + 2 * y) % 4) * 3 + 1], twoBit.samples()[(y * 10 + x) * 3 + 1], "interlaced 2-bit palette (" + x + "," + y + ")");
            }
        }
    }

    @Test
    void keepsAlphaAsSoftMask() throws IOException {
        byte[] png = TestImages.png(4, 1, 6, 8, (x, y) -> new int[] {200, 100, 50, x * 85});
        PdfImageData decoded = PdfPngDecoder.decode(png);
        assertTrue(u(decoded.samples()[0]) == 200 && u(decoded.samples()[1]) == 100 && u(decoded.samples()[2]) == 50, "the color is not laid over white");
        assertArrayEquals(new byte[] {0, 85, (byte) 170, (byte) 255}, decoded.alpha());
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().image(png, ImageMediaType.PNG).build(), buffer);
        String text = buffer.toString(StandardCharsets.ISO_8859_1);
        Matcher mask = Pattern.compile("/SMask (\\d+) 0 R").matcher(text);
        assertTrue(mask.find(), "the image references a soft mask");
        assertTrue(Pattern.compile("\n" + mask.group(1) + " 0 obj\n<<[^>]*/ColorSpace /DeviceGray /BitsPerComponent 8").matcher(text).find(), "the soft mask is a gray image");
        PdfImageData palette = PdfPngDecoder.decode(TestImages.png(2, 1, 3, 4, (x, y) -> new int[] {x}, false, new byte[] {10, 20, 30, 40, 50, 60}, new byte[] {0}));
        assertTrue(palette.alpha() != null && palette.alpha()[0] == 0 && u(palette.alpha()[1]) == 255 && palette.samples()[0] == 10);
    }

    @Test
    void turnsColorKeyIntoSoftMask() {
        PdfImageData gray = PdfPngDecoder.decode(TestImages.png(3, 1, 0, 16, (x, y) -> new int[] {x == 0 ? 0x1234 : x == 1 ? 0x1235 : 0xFFFF}, false, null, new byte[] {0x12, 0x34}));
        assertTrue(gray.alpha() != null && gray.alpha()[0] == 0 && u(gray.alpha()[1]) == 255 && u(gray.alpha()[2]) == 255, "a 16-bit key compares all 16 bits");
        PdfImageData rgb = PdfPngDecoder.decode(TestImages.png(2, 1, 2, 8, (x, y) -> x == 0 ? new int[] {1, 2, 3} : new int[] {1, 2, 4}, false, null, new byte[] {0, 1, 0, 2, 0, 3}));
        assertTrue(rgb.alpha() != null && rgb.alpha()[0] == 0 && u(rgb.alpha()[1]) == 255);
        PdfImageData low = PdfPngDecoder.decode(TestImages.png(4, 1, 0, 2, (x, y) -> new int[] {x}, false, null, new byte[] {0, 2}));
        assertNotNull(low.alpha());
        int zeros = 0;
        for (byte value : low.alpha()) {
            zeros += value == 0 ? 1 : 0;
        }
        assertTrue(low.alpha()[2] == 0 && zeros == 1, "a 2-bit gray key uses the native sample value");
    }

    @Test
    void omitsSoftMaskForOpaqueImages() throws IOException {
        assertNull(PdfPngDecoder.decode(TestImages.png(3, 3, 6, 8, (x, y) -> new int[] {1, 2, 3, 255})).alpha());
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(PortableDocument.create().image(TestImages.rgbPng(4, 2, 255, 0, 0), ImageMediaType.PNG).build(), buffer);
        assertFalse(buffer.toString(StandardCharsets.ISO_8859_1).contains("/SMask"));
    }

    @Test
    void rejectsInvalidDepthCombinations() {
        for (int[] pair : new int[][] {{2, 4}, {3, 16}, {6, 1}, {4, 2}, {0, 3}}) {
            int colorType = pair[0];
            int channels = switch (colorType) {
                case 0, 3 -> 1;
                case 2 -> 3;
                case 4 -> 2;
                default -> 4;
            };
            byte[] png = TestImages.png(1, 1, colorType, 8, (x, y) -> new int[channels], false, colorType == 3 ? new byte[3] : null, null);
            png[24] = (byte) pair[1];
            assertThrows(ImageException.class, () -> PdfPngDecoder.decode(png), "color type " + colorType + " with " + pair[1] + " bit");
        }
    }

    @Test
    void writesInterlacedPaletteImageInWarnMode() throws IOException {
        byte[] png = TestImages.png(20, 20, 3, 4, (x, y) -> new int[] {(x / 5 + y / 5) % 3}, true, new byte[] {(byte) 255, 0, 0, 0, (byte) 128, 0, 0, 0, (byte) 255}, null);
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(PortableDocument.create().image(png, ImageMediaType.PNG).build(), buffer);
        assertFalse(result.hasWarnings(), result.warnings().toString());
        assertTrue(String.join("\n", PdfDump.of(buffer.toByteArray())).contains("/Im1 Do"), "the image is drawn");
    }
}
