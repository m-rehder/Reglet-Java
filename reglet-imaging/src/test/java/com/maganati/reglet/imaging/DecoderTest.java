package com.maganati.reglet.imaging;

import com.maganati.reglet.pdf.internal.JpegDecoder;
import com.maganati.reglet.pdf.internal.JpegImage;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Port of the decoder part of RasterChecks.Images: the image decoders against libjpeg, libtiff, OpenJPEG and the JBIG2 test files. */
class DecoderTest {
    private static Path directory(String name) {
        try {
            return Path.of(DecoderTest.class.getResource("/" + name).toURI());
        } catch (URISyntaxException exception) {
            throw new AssertionError(exception);
        }
    }

    private static List<Path> files(String directory, String pattern, int least) throws IOException {
        try (var files = Files.newDirectoryStream(directory(directory), pattern)) {
            var list = new ArrayList<Path>();
            files.forEach(list::add);
            assertTrue(list.size() >= least, directory + " fixtures: " + list.size());
            return list;
        }
    }

    private static byte[] raw(Path file) throws IOException {
        return Files.readAllBytes(file.resolveSibling(file.getFileName().toString().replaceAll("\\.\\w+$", ".raw")));
    }

    @Test
    void jpegAsLibjpeg() throws IOException {
        for (var file : files("jpeg", "*.jpg", 15)) {
            assertArrayEquals(raw(file), JpegDecoder.decode(Files.readAllBytes(file), null, 100_000_000).samples(), file.toString());
        }
    }

    @Test
    void ccittAsLibtiff() throws IOException {
        var reference = Files.readAllBytes(directory("ccitt").resolve("reference.raw"));
        var columns = 203;
        for (var line : Files.readAllLines(directory("ccitt").resolve("cases.txt"))) {
            if (line.startsWith("#")) {
                continue;
            }

            var parts = line.split(" ");
            var data = Files.readAllBytes(directory("ccitt").resolve(parts[0] + ".bin"));
            var bits = CcittDecoder.decode(data, Integer.parseInt(parts[1]), columns, 77, parts[2].equals("true"), parts[3].equals("true"), true);
            for (var at = 0; at < reference.length; at++) {
                var x = at % columns;
                assertEquals(reference[at], bits[at / columns * ((columns + 7) / 8) + x / 8] >> (7 - x % 8) & 1, parts[0] + " pixel " + at);
            }
        }
    }

    @Test
    void jbig2AsTheReferenceImage() throws IOException {
        for (var file : files("jbig2", "*.jb2", 110)) {
            var name = file.getFileName().toString();
            if (name.endsWith(".globals.jb2")) {
                continue;
            }

            var globals = file.resolveSibling(name.replace(".jb2", ".globals.jb2"));
            var annex = name.equals("annex-h.jb2");
            var width = annex ? 64 : 399;
            var bits = Jbig2Decoder.decode(Files.readAllBytes(file), Files.exists(globals) ? Files.readAllBytes(globals) : null, width, annex ? 56 : 400,
                50_000_000, 1_000_000_000, new long[1]);
            var expected = Files.readAllBytes(directory("jbig2").resolve(annex ? "annex-h.raw" : "bitmap.raw"));
            assertEquals(expected.length, bits.length, name);
            var rowBytes = (width + 7) / 8;
            var lastMask = width % 8 == 0 ? 0xFF : 0xFF00 >> width % 8 & 0xFF;
            for (var at = 0; at < bits.length; at++) {
                var mask = at % rowBytes == rowBytes - 1 ? lastMask : 0xFF;
                assertEquals(expected[at] & mask, bits[at] & mask, name + " byte " + at);
            }
        }
    }

    @Test
    void jpxAsOpenJpeg() throws IOException {
        for (var file : files("jpx", "*.{j2k,jp2}", 44)) {
            var image = JpxDecoder.decode(Files.readAllBytes(file), true, 50_000_000, 1_000_000_000, new long[1], new boolean[1]);
            assertNotNull(image, file.toString());

            // As opj_decompress writes it: each component in turn, one or two bytes a sample, little-endian, cut to the precision.
            var actual = new ByteArrayOutputStream();
            for (var component : image.components()) {
                for (var sample : component.data()) {
                    var value = sample & (int) ((1L << component.precision()) - 1);
                    actual.write(value);
                    if (component.precision() > 8) {
                        actual.write(value >> 8);
                    }
                }
            }

            assertArrayEquals(raw(file), actual.toByteArray(), file.toString());
        }
    }
}
