package com.maganati.reglet.html.internal;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.function.Consumer;
import com.maganati.reglet.ImageMediaType;
import com.maganati.reglet.ResourceLimits;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.internal.ImageReading;

/** The picture of a {@code data:} URI. */
public final class HtmlDataUri {
    private HtmlDataUri() {}

    public record DataImage(byte[] data, ImageMediaType type) {}

    /** The picture of a {@code data:} URI (PNG, JPEG, SVG; GIF, BMP and TIFF converted), charged against {@code media}. */
    public static DataImage decode(String source, Consumer<String> warn, ReaderGuard.MediaBudget media) {
        if (source == null || !source.regionMatches(true, 0, "data:", 0, 5)) {
            return null;
        }

        int comma = source.indexOf(',');
        if (comma < 0) {
            warn.accept("HTML: an image data: URI cannot be decoded.");
            return null;
        }

        String header = source.substring(5, comma).toLowerCase(Locale.ROOT);
        ImageMediaType type = switch (header.split(";", -1)[0]) {
            case "image/png" -> ImageMediaType.PNG;
            case "image/jpeg", "image/jpg" -> ImageMediaType.JPEG;
            case "image/svg+xml" -> ImageMediaType.SVG;
            // Converted to PNG below (ADR-0053).
            case "image/gif", "image/bmp", "image/x-ms-bmp", "image/tiff" -> ImageMediaType.PNG;
            default -> null;
        };
        if (type == null) {
            warn.accept("HTML: an image of a type other than PNG, JPEG, SVG, GIF, BMP or TIFF is not read.");
            return null;
        }

        String payload = source.substring(comma + 1);
        if (payload.length() > ResourceLimits.DEFAULT.maxImageBytes() * 4 / 3 + 16) {
            warn.accept("HTML: an image exceeds the size limit and is not read.");
            return null;
        }

        byte[] bytes = header.contains(";base64") ? fromBase64(payload.replace(" ", "")) : unescape(payload);
        if (bytes == null) {
            warn.accept("HTML: an image data: URI cannot be decoded.");
            return null;
        }

        // The bytes decide the type: BMP, GIF and TIFF become PNG, a picture under another MIME type is taken as it is.
        ImageReading.Picture picture = ImageReading.forReading(bytes, type, "HTML", "data: URI", warn, media);
        return picture == null ? null : new DataImage(picture.data(), picture.type());
    }

    /** {@code Convert.FromBase64String}: tab, CR and LF are ignored, the rest must be complete base64; null otherwise. */
    private static byte[] fromBase64(String text) {
        String compact = text.replaceAll("[\\t\\r\\n]", "");
        if (compact.length() % 4 != 0) {
            return null;
        }
        try {
            return Base64.getDecoder().decode(compact);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /**
     * The UTF-8 bytes of {@code Uri.UnescapeDataString(text)}: percent escapes become their bytes.
     * shortcut: an escape sequence that is no valid UTF-8 gives its bytes here, .NET keeps it as text; upgrade if
     * such SVGs turn up.
     */
    private static byte[] unescape(String text) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream result = new java.io.ByteArrayOutputStream(utf8.length);
        for (int index = 0; index < utf8.length; index++) {
            if (utf8[index] == '%' && index + 2 < utf8.length
                    && Character.digit(utf8[index + 1], 16) >= 0 && Character.digit(utf8[index + 2], 16) >= 0) {
                result.write(Character.digit(utf8[index + 1], 16) * 16 + Character.digit(utf8[index + 2], 16));
                index += 2;
            } else {
                result.write(utf8[index]);
            }
        }
        return result.toByteArray();
    }
}
