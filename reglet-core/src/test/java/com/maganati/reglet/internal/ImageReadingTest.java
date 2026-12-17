package com.maganati.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.ImageConversion;
import com.maganati.reglet.ImageException;
import com.maganati.reglet.ImageMediaType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.CRC32;
import java.util.zip.InflaterInputStream;
import org.junit.jupiter.api.Test;

/** The picture conversion against .NET ({@code parity/images/cases.tsv}) and Pillow/libtiff ({@code *.rgba}). */
class ImageReadingTest {
    private static final Path IMAGES = images();

    @Test
    void translatesAndDecodesLikeDotNet() throws Exception {
        for (String line : Files.readAllLines(IMAGES.resolve("cases.tsv"))) {
            String[] parts = line.split("\t", 2);
            byte[] data = parts[0].startsWith("@") ? Files.readAllBytes(IMAGES.resolve(parts[0].substring(1))) : Base64.getDecoder().decode(parts[0]);
            assertEquals(parts[1], describe(data), parts[0].substring(0, Math.min(parts[0].length(), 80)));
        }
    }

    @Test
    void decodesLikeTheReferenceDecoders() throws IOException {
        int count = 0;
        List<Path> files;
        try (Stream<Path> list = Files.list(IMAGES)) {
            files = list.toList();
        }
        for (Path expectedPath : files) {
            String name = expectedPath.getFileName().toString();
            if (!name.endsWith(".rgba")) {
                continue;
            }
            String stem = name.substring(0, name.length() - 5);
            Path image = files.stream().filter(file -> !file.equals(expectedPath) && file.getFileName().toString().startsWith(stem + ".")).findFirst().orElseThrow();
            byte[] expected = Files.readAllBytes(expectedPath);
            ImageReading.Raster raster = ImageReading.decode(Files.readAllBytes(image), null);
            assertEquals(expected.length, raster.pixels().length, name);
            // 16-bit samples and CMYK are rounded differently by Pillow.
            int tolerance = name.contains("16") || name.contains("cmyk") ? 2 : 0;
            for (int i = 0; i < expected.length; i++) {
                int alpha = i - i % 4 + 3;
                // Pillow leaves colour under full transparency as it is stored; only visible pixels are compared.
                if (i != alpha && expected[alpha] == 0 && raster.pixels()[alpha] == 0) {
                    continue;
                }
                assertTrue(Math.abs((raster.pixels()[i] & 0xFF) - (expected[i] & 0xFF)) <= tolerance, name + " byte " + i);
            }
            assertEquals(name.contains("animated"), raster.moreFrames(), name);
            count++;
        }
        assertTrue(count >= 33, "fixtures: " + count);
    }

    @Test
    void sharesAPixelBudgetPerDocument() throws IOException {
        byte[] gif = Files.readAllBytes(IMAGES.resolve("gif-plain.gif"));
        ImageReading.Raster raster = ImageReading.decode(gif, null);
        ReaderGuard.MediaBudget media = new ReaderGuard.MediaBudget();
        media.chargePixels(ReaderGuard.MAX_CONVERTED_PIXELS_PER_DOCUMENT - raster.width() * raster.height());
        List<String> warnings = new ArrayList<>();
        assertEquals(ImageMediaType.PNG, ImageReading.forReading(gif, ImageMediaType.PNG, "HTML", "x", warnings::add, media).type());
        assertNull(ImageReading.forReading(gif, ImageMediaType.PNG, "HTML", "x", warnings::add, media));
        assertTrue(warnings.size() == 1 && warnings.get(0).contains("converted images of the document"), warnings.toString());
        assertNull(ImageReading.forReading("no picture".getBytes(StandardCharsets.UTF_8), ImageMediaType.PNG, "HTML", "x", warnings::add, new ReaderGuard.MediaBudget()));
        assertNotNull(ImageReading.forReading("<svg/>".getBytes(StandardCharsets.UTF_8), ImageMediaType.SVG, "HTML", "x", warnings::add, new ReaderGuard.MediaBudget()));
    }

    @Test
    void boundsHostileMetafiles() {
        // Long text placed a character at a time, deeply saved contexts and a full object table stay linear.
        ByteArrayOutputStream records = new ByteArrayOutputStream();
        for (int i = 0; i < 0xFFFF + 200_000; i++) {
            records.writeBytes(wmfRecord(0x2FC, 8));
        }
        byte[] text = wmfRecord(0xA32, 8 + 3 * 30_000);
        ByteBuffer.wrap(text).order(ByteOrder.LITTLE_ENDIAN).putShort(10, (short) 30_000);
        for (int i = 14; i < text.length; i++) {
            text[i] = i < 14 + 30_000 ? (byte) 'a' : (byte) 0xFF;
        }
        records.writeBytes(text);
        for (int i = 0; i < 5000; i++) {
            records.writeBytes(wmfRecord(0x1E, 0));
        }
        assertTimeout(Duration.ofSeconds(5), () -> {
            List<String> warnings = new ArrayList<>();
            ImageConversion.toSvg(wmf(records.toByteArray()), warnings);
            assertTrue(warnings.contains("objects beyond the object table are left out") && warnings.contains("device contexts saved too deeply are not kept"), warnings.toString());
        });

        // A picture whose translation outgrows the image size limit is refused.
        ByteArrayOutputStream ellipses = new ByteArrayOutputStream();
        byte[] ellipse = wmfRecord(0x418, 8);
        ellipse[6] = 99;
        ellipse[8] = 99;
        for (int i = 0; i < 400_000; i++) {
            ellipses.writeBytes(ellipse);
        }
        assertThrows(ImageException.class, () -> ImageConversion.toSvg(wmf(ellipses.toByteArray())));
    }

    private static byte[] wmfRecord(int function, int parameters) {
        ByteBuffer record = ByteBuffer.allocate(6 + parameters).order(ByteOrder.LITTLE_ENDIAN);
        return record.putInt(record.capacity() / 2).putShort((short) function).array();
    }

    private static byte[] wmf(byte[] records) {
        ByteBuffer file = ByteBuffer.allocate(40 + records.length).order(ByteOrder.LITTLE_ENDIAN);
        file.putInt(0x9AC6CDD7).putShort(10, (short) 1000).putShort(12, (short) 1000).putShort(14, (short) 1000);
        return file.putShort(22, (short) 1).putShort(24, (short) 9).putShort(26, (short) 0x300).put(40, records).array();
    }

    private static String describe(byte[] data) throws IOException {
        try {
            if (!ImageConversion.isMetafile(data)) {
                ImageReading.Raster raster = ImageReading.decode(data, null);
                return "raster\t" + raster.width() + " " + raster.height() + " " + raster.hasAlpha() + " " + raster.moreFrames() + " " + crc(raster.pixels());
            }
        } catch (ImageException exception) {
            return "error\t" + exception.getMessage().split(":")[0];
        }
        List<String> warnings = new ArrayList<>();
        try {
            String svg = new String(ImageConversion.toSvg(data, warnings), StandardCharsets.UTF_8);
            // The deflated bytes of a PNG differ from .NET's: its header and pixels are compared.
            svg = Pattern.compile("data:image/png;base64,([^\"]*)").matcher(svg).replaceAll(match -> "png:" + png(Base64.getDecoder().decode(match.group(1))));
            return "svg\t" + String.join("|", warnings) + "\t" + svg.replace("\n", "~");
        } catch (ImageException exception) {
            return "error\t" + exception.getMessage().split(":")[0] + "\t" + String.join("|", warnings);
        }
    }

    private static String png(byte[] png) {
        int length = ByteBuffer.wrap(png).getInt(33);
        try (InputStream pixels = new InflaterInputStream(new ByteArrayInputStream(png, 41, length))) {
            return HexFormat.of().formatHex(png, 16, 26) + ":" + crc(pixels.readAllBytes());
        } catch (IOException exception) {
            return Integer.toString(png.length);
        }
    }

    private static String crc(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return String.format("%08x", crc.getValue());
    }

    private static Path images() {
        try {
            return Path.of(ImageReadingTest.class.getResource("/parity/images/cases.tsv").toURI()).getParent();
        } catch (URISyntaxException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
